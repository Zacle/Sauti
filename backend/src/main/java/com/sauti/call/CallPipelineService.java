package com.sauti.call;

import com.sauti.agent.Agent;
import com.sauti.agent.AgentBusinessIdentity;
import com.sauti.agent.AgentRepository;
import com.sauti.agent.AgentVariableRepository;
import com.sauti.agent.OperatingHoursSchedule;
import com.sauti.call.CallDtos.SimulatedTurnResponse;
import com.sauti.dashboard.DashboardEventPublisher;
import com.sauti.llm.ConversationOrchestrator;
import com.sauti.session.CallSession;
import com.sauti.nlp.LanguageDetector;
import com.sauti.session.CallSessionStore;
import jakarta.persistence.EntityNotFoundException;
import java.time.OffsetDateTime;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class CallPipelineService {
    /** A WhatsApp conversation ends once the customer has been quiet this long. */
    public static final java.time.Duration WHATSAPP_CONVERSATION_IDLE = java.time.Duration.ofHours(24);
    private static final Logger LOGGER = LoggerFactory.getLogger(CallPipelineService.class);
    private static final Consumer<String> NO_TEXT_DELTAS = ignored -> { };
    private final CallRepository callRepository;
    private final CallTurnRepository callTurnRepository;
    private final AgentRepository agentRepository;
    private final AgentVariableRepository agentVariableRepository;
    private final StreamingSttProvider sttProvider;
    private final LanguageDetector languageDetector;
    private final ConversationOrchestrator conversationOrchestrator;
    private final StreamingTtsProvider ttsProvider;
    private final CallSessionStore callSessionStore;
    private final DashboardEventPublisher dashboardEventPublisher;
    private final PostCallAnalysisService postCallAnalysisService;
    /** Optional so tests that build this service by hand need not supply one; Spring always does. */
    private org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final java.util.concurrent.ConcurrentMap<java.util.UUID, String> realtimeCallerTranscripts = new java.util.concurrent.ConcurrentHashMap<>();

    public CallPipelineService(
            CallRepository callRepository,
            CallTurnRepository callTurnRepository,
            AgentRepository agentRepository,
            AgentVariableRepository agentVariableRepository,
            StreamingSttProvider sttProvider,
            LanguageDetector languageDetector,
            ConversationOrchestrator conversationOrchestrator,
            StreamingTtsProvider ttsProvider,
            CallSessionStore callSessionStore,
            DashboardEventPublisher dashboardEventPublisher,
            PostCallAnalysisService postCallAnalysisService
    ) {
        this.callRepository = callRepository;
        this.callTurnRepository = callTurnRepository;
        this.agentRepository = agentRepository;
        this.agentVariableRepository = agentVariableRepository;
        this.sttProvider = sttProvider;
        this.languageDetector = languageDetector;
        this.conversationOrchestrator = conversationOrchestrator;
        this.ttsProvider = ttsProvider;
        this.callSessionStore = callSessionStore;
        this.dashboardEventPublisher = dashboardEventPublisher;
        this.postCallAnalysisService = postCallAnalysisService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEventPublisher(org.springframework.context.ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Call startTestCall(java.util.UUID tenantId, java.util.UUID agentId) {
        return startTestCall(tenantId, agentId, null);
    }

    @Transactional
    public Call startTestCall(java.util.UUID tenantId, java.util.UUID agentId, String ttsVoiceId) {
        return startTestCall(tenantId, agentId, ttsVoiceId, null);
    }

    @Transactional
    public Call startTestCall(
            java.util.UUID tenantId,
            java.util.UUID agentId,
            String ttsVoiceId,
            String preferredLanguage
    ) {
        var agent = agentRepository.findByIdAndTenantId(agentId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Agent not found"));
        synchronizeBusinessHours(agent);
        if (ttsVoiceId != null) {
            agent.updateTtsVoiceId(ttsVoiceId);
            agentRepository.save(agent);
        }
        var language = preferredLanguage == null || preferredLanguage.isBlank()
                ? agent.getDefaultLanguage()
                : preferredLanguage.trim().toLowerCase(java.util.Locale.ROOT);
        if (!agent.getSupportedLanguages().contains(language)) {
            throw new IllegalArgumentException("Requested test-call language is not supported");
        }
        var callSid = "TEST-" + java.util.UUID.randomUUID();
        var call = callRepository.save(new Call(agent.getTenant(), agent, callSid, "Browser test", "test"));
        call.selectLanguage(language);
        callSessionStore.createIfAbsent(callSid, CallSession.fromCall(call, ""));
        var opening = instantGreeting(agent, language);
        if (!opening.isBlank()) {
            call.appendAgentMessage(language, opening);
            callTurnRepository.save(new CallTurn(
                    call, 1, "", opening, language, 0, 0, 0, false
            ));
        }
        dashboardEventPublisher.callStarted(call);
        return callRepository.save(call);
    }

    @Transactional
    public Call startWebCall(String publicAgentId) {
        return startWebCall(publicAgentId, null);
    }

    @Transactional
    public Call startWebCall(String publicAgentId, String preferredLanguage) {
        var agent = agentRepository.findByWebVoicePublicId(publicAgentId)
                .filter(Agent::isActive)
                .filter(Agent::isWebVoiceEnabled)
                .orElseThrow(() -> new EntityNotFoundException("Web Voice agent not found"));
        synchronizeBusinessHours(agent);
        var language = preferredLanguage == null || preferredLanguage.isBlank()
                ? agent.getDefaultLanguage()
                : preferredLanguage.trim().toLowerCase(java.util.Locale.ROOT);
        if (!agent.getSupportedLanguages().contains(language)) {
            throw new IllegalArgumentException("Requested Web Voice language is not supported");
        }
        var callSid = "WEB-" + java.util.UUID.randomUUID();
        var call = new Call(agent.getTenant(), agent, callSid, "Web visitor", "web");
        call.selectLanguage(language);
        if (!agent.isAvailableAt(OffsetDateTime.now())) call.markAfterHours();
        call = callRepository.save(call);
        callSessionStore.createIfAbsent(callSid, CallSession.fromCall(call, ""));
        var opening = instantGreeting(agent, language);
        if (!opening.isBlank()) {
            call.appendAgentMessage(language, opening);
            callTurnRepository.save(new CallTurn(
                    call, 1, "", opening, language, 0, 0, 0, false
            ));
        }
        dashboardEventPublisher.callStarted(call);
        return callRepository.save(call);
    }

    @Transactional
    public Call startInboundCall(String twilioNumber, String twilioCallSid, String callerNumber) {
        Agent agent = agentRepository.findByTwilioPhoneNumber(twilioNumber)
                .filter(Agent::isActive)
                .orElseThrow(() -> new EntityNotFoundException("No active agent for this phone number"));
        synchronizeBusinessHours(agent);
        var call = callRepository.findByTwilioCallSid(twilioCallSid)
                .orElseGet(() -> {
                    var created = new Call(agent.getTenant(), agent, twilioCallSid, callerNumber, "inbound");
                    if (!agent.isAvailableAt(OffsetDateTime.now())) created.markAfterHours();
                    return callRepository.save(created);
                });
        callSessionStore.createIfAbsent(twilioCallSid, CallSession.fromCall(call, ""));
        if (openingGreeting(call).isBlank()) {
            // After hours the caller first hears the after-hours message, unless the agent answers normally.
            var opening = call.isAfterHours() && !"answer".equals(agent.getAfterHoursBehavior())
                    ? afterHoursOpening(agent, agent.getDefaultLanguage())
                    : instantGreeting(agent, agent.getDefaultLanguage());
            if (!opening.isBlank()) {
                call.appendAgentMessage(agent.getDefaultLanguage(), opening);
                var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
                callTurnRepository.save(new CallTurn(
                        call, turnIndex, "", opening, agent.getDefaultLanguage(), 0, 0, 0, false
                ));
                callRepository.save(call);
            }
        }
        dashboardEventPublisher.callStarted(call);
        return call;
    }

    /** The active agent that answers calls to this number, if any. */
    @Transactional(readOnly = true)
    public java.util.Optional<Agent> inboundAgent(String number) {
        return agentRepository.findByTwilioPhoneNumber(number).filter(Agent::isActive);
    }

    /**
     * Records a call to an agent's number that was turned away before anyone spoke: the workspace is
     * blocked, or the agent could not be started. It shows in the call list but is never billed.
     */
    @Transactional
    public Call recordUnansweredInboundCall(Agent agent, String callControlId, String callerNumber, String reason) {
        var call = callRepository.findByTwilioCallSid(callControlId)
                .orElseGet(() -> new Call(agent.getTenant(), agent, callControlId, callerNumber, "inbound"));
        call.markUnanswered(reason);
        realtimeCallerTranscripts.remove(call.getId());
        var saved = callRepository.save(call);
        callSessionStore.delete(callControlId);
        dashboardEventPublisher.callEnded(saved);
        publish(CallNeedsAttention.missed(saved.getId()));
        return saved;
    }

    @Transactional
    public Call startOutboundCall(Agent agent, String callControlId, String targetNumber) {
        synchronizeBusinessHours(agent);
        var call = callRepository.findByTwilioCallSid(callControlId)
                .orElseGet(() -> callRepository.save(
                        new Call(agent.getTenant(), agent, callControlId, targetNumber, "outbound")
                ));
        callSessionStore.createIfAbsent(callControlId, CallSession.fromCall(call, ""));
        if (openingGreeting(call).isBlank()) {
            var opening = instantGreeting(agent, agent.getDefaultLanguage());
            if (!opening.isBlank()) {
                call.appendAgentMessage(agent.getDefaultLanguage(), opening);
                var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
                callTurnRepository.save(new CallTurn(
                        call, turnIndex, "", opening, agent.getDefaultLanguage(), 0, 0, 0, false
                ));
                callRepository.save(call);
            }
        }
        dashboardEventPublisher.callStarted(call);
        return call;
    }

    @Transactional
    public Call startWhatsAppConversation(String phoneNumberId, String customerNumber) {
        return startWhatsAppConversation(phoneNumberId, customerNumber, null);
    }

    /**
     * The open conversation record for this customer, or a new one. A conversation continues while the
     * customer keeps writing: it ends once they have been quiet for 24 hours (from their previous message,
     * or from its start when that is not known).
     */
    @Transactional
    public Call startWhatsAppConversation(String phoneNumberId, String customerNumber,
                                          OffsetDateTime previousCustomerMessageAt) {
        var agent = agentRepository.findByWhatsappPhoneNumberId(phoneNumberId)
                .filter(Agent::isActive)
                .filter(Agent::isWhatsappEnabled)
                .orElseThrow(() -> new EntityNotFoundException("No active WhatsApp agent for this phone number"));
        synchronizeBusinessHours(agent);
        var existing = callRepository
                .findFirstByAgent_IdAndDirectionAndCallerNumberAndOutcomeOrderByStartedAtDesc(
                        agent.getId(), "whatsapp", customerNumber, "active"
                );
        if (existing.isPresent()) {
            var call = existing.get();
            var lastActivity = previousCustomerMessageAt == null || previousCustomerMessageAt.isBefore(call.getStartedAt())
                    ? call.getStartedAt() : previousCustomerMessageAt;
            if (lastActivity.isAfter(OffsetDateTime.now().minus(WHATSAPP_CONVERSATION_IDLE))) {
                callSessionStore.createIfAbsent(call.getTwilioCallSid(), CallSession.fromCall(call, ""));
                return call;
            }
            expireWhatsAppConversation(call);
        }
        var callSid = "WA-" + java.util.UUID.randomUUID();
        var call = new Call(agent.getTenant(), agent, callSid, customerNumber, "whatsapp");
        call.selectLanguage(agent.getDefaultLanguage());
        if (!agent.isAvailableAt(OffsetDateTime.now())) call.markAfterHours();
        call = callRepository.save(call);
        callSessionStore.createIfAbsent(callSid, CallSession.fromCall(call, ""));
        dashboardEventPublisher.callStarted(call);
        return call;
    }

    /**
     * Ends the open WhatsApp conversation record with this customer, if there is one, so its analysis and
     * follow-ups run. Returns whether one was ended.
     */
    @Transactional
    public boolean endWhatsAppConversation(java.util.UUID agentId, String customerNumber) {
        return endWhatsAppConversation(agentId, customerNumber, "conversation_expired");
    }

    /**
     * Ends the open WhatsApp call record with the given outcome ("conversation_expired" after 24 quiet
     * hours, "conversation_closed" when the team closes it), so its analysis and follow-ups run.
     */
    @Transactional
    public boolean endWhatsAppConversation(java.util.UUID agentId, String customerNumber, String outcome) {
        var existing = callRepository.findFirstByAgent_IdAndDirectionAndCallerNumberAndOutcomeOrderByStartedAtDesc(
                agentId, "whatsapp", customerNumber, "active");
        existing.ifPresent(call -> expireWhatsAppConversation(call, outcome));
        return existing.isPresent();
    }

    private void expireWhatsAppConversation(Call call) {
        expireWhatsAppConversation(call, "conversation_expired");
    }

    private void expireWhatsAppConversation(Call call, String outcome) {
        call.complete(outcome);
        analyzePostCall(call);
        archiveSession(call);
        callRepository.save(call);
        dashboardEventPublisher.callEnded(call);
    }

    @Transactional
    public SimulatedTurnResponse processTextTurn(java.util.UUID tenantId, String twilioCallSid, String transcript) {
        return processTextTurn(tenantId, twilioCallSid, transcript, 0);
    }

    private void synchronizeBusinessHours(Agent agent) {
        agentVariableRepository.findByAgentIdAndKey(agent.getId(), "business_hours")
                .filter(com.sauti.agent.AgentVariable::isFilled)
                .map(com.sauti.agent.AgentVariable::getValue)
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .ifPresent(value -> {
                    OperatingHoursSchedule.validate(value);
                    if (!value.equals(agent.getOperatingHours())) {
                        agent.configureAvailability(value, agent.getAfterHoursBehavior(), agent.getAfterHoursMessage());
                    }
                });
    }

    @Transactional
    public SimulatedTurnResponse processTextTurn(
            java.util.UUID tenantId,
            String twilioCallSid,
            String transcript,
            int sttLatencyMs
    ) {
        Call call = callRepository.findByTwilioCallSidAndTenantId(twilioCallSid, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        var response = processTranscriptTurn(call, transcript, Math.max(0, sttLatencyMs), false);
        return new SimulatedTurnResponse(
                response.language(),
                response.text(),
                call.getTranscript(),
                response.outcome(),
                response.acceptedTranscript()
        );
    }

    @Transactional
    public Call completeTestCall(java.util.UUID tenantId, java.util.UUID callId, String requestedOutcome) {
        return completeTestCall(tenantId, callId, requestedOutcome, "", "");
    }

    @Transactional
    public Call completeTestCall(
            java.util.UUID tenantId,
            java.util.UUID callId,
            String requestedOutcome,
            String providerCallControlId,
            String providerCallLegId
    ) {
        var call = callRepository.findByIdAndTenantId(callId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (!"test".equals(call.getDirection())) {
            throw new IllegalArgumentException("Only browser test calls can be completed here");
        }
        if (call.isActive()) {
            var outcome = java.util.Set.of("completed", "no-response", "max-duration", "failed").contains(requestedOutcome)
                    ? requestedOutcome
                    : "completed";
            call.complete(outcome);
        }
        retainTelnyxRecordingCorrelation(call, providerCallControlId, providerCallLegId);
        analyzePostCall(call);
        archiveSession(call);
        dashboardEventPublisher.callEnded(call);
        return callRepository.save(call);
    }

    @Transactional
    public Call correlateTestCall(
            java.util.UUID tenantId,
            java.util.UUID callId,
            String providerCallControlId,
            String providerCallLegId
    ) {
        var call = callRepository.findByIdAndTenantId(callId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (!"test".equals(call.getDirection())) {
            throw new IllegalArgumentException("Only browser test calls can be correlated here");
        }
        retainTelnyxRecordingCorrelation(call, providerCallControlId, providerCallLegId);
        return callRepository.save(call);
    }

    private void retainTelnyxRecordingCorrelation(
            Call call,
            String providerCallControlId,
            String providerCallLegId
    ) {
        if (providerCallControlId != null && !providerCallControlId.isBlank()) {
            call.awaitTelnyxRecording(providerCallControlId);
            return;
        }
        call.awaitTelnyxRecordingByCallLegId(providerCallLegId);
    }

    @Transactional
    public void markTestCallInterrupted(java.util.UUID tenantId, java.util.UUID callId) {
        var call = callRepository.findByIdAndTenantId(callId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (!"test".equals(call.getDirection()) || !call.isActive()) {
            throw new IllegalArgumentException("The browser test call is not active");
        }
        callSessionStore.markInterrupted(call.getTwilioCallSid());
    }

    @Transactional
    public ReminderResult addTestReminder(java.util.UUID tenantId, java.util.UUID callId) {
        var call = callRepository.findByIdAndTenantId(callId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (!"test".equals(call.getDirection()) || !call.isActive()) {
            throw new IllegalArgumentException("The browser test call is not active");
        }
        var language = call.getLanguageDetected() == null
                ? call.getAgent().getDefaultLanguage()
                : call.getLanguageDetected();
        var text = switch (language) {
            case "sw" -> "Bado uko hapo?";
            case "fr" -> "Êtes-vous toujours là ?";
            case "ar" -> "هل ما زلت معي؟";
            default -> "Are you still there?";
        };
        call.appendAgentMessage(language, text);
        var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
        callTurnRepository.save(new CallTurn(call, turnIndex, "", text, language, 0, 0, 0, false));
        callSessionStore.appendAssistantMessage(call.getTwilioCallSid(), text, java.util.List.of());
        callRepository.save(call);
        return new ReminderResult(language, text);
    }

    @Transactional
    public ReminderResult addTestFarewell(java.util.UUID tenantId, java.util.UUID callId) {
        var call = callRepository.findByIdAndTenantId(callId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (!"test".equals(call.getDirection()) || !call.isActive()) {
            throw new IllegalArgumentException("The browser test call is not active");
        }
        var language = call.getLanguageDetected() == null
                ? call.getAgent().getDefaultLanguage()
                : call.getLanguageDetected();
        var text = switch (language) {
            case "sw" -> "Asante kwa kupiga simu. Kwa kuwa sikusikii, nitakata simu sasa. Kwaheri.";
            case "fr" -> "Merci de votre appel. Comme je ne vous entends plus, je vais raccrocher maintenant. Au revoir.";
            case "ar" -> "شكرًا لاتصالك. بما أنني لا أسمع ردًا، سأنهي المكالمة الآن. مع السلامة.";
            default -> "Thank you for calling. Since I cannot hear a response, I will end the call now. Goodbye.";
        };
        call.appendAgentMessage(language, text);
        var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
        callTurnRepository.save(new CallTurn(call, turnIndex, "", text, language, 0, 0, 0, false));
        callSessionStore.appendAssistantMessage(call.getTwilioCallSid(), text, java.util.List.of());
        callRepository.save(call);
        return new ReminderResult(language, text);
    }

    @Transactional
    public void appendAutomatedAgentMessage(String twilioCallSid, String language, String text) {
        var call = callRepository.findByTwilioCallSid(twilioCallSid)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (text == null || text.isBlank()) return;
        call.appendAgentMessage(language, text);
        var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
        callTurnRepository.save(new CallTurn(call, turnIndex, "", text, language, 0, 0, 0, false));
        callSessionStore.appendAssistantMessage(call.getTwilioCallSid(), text, java.util.List.of());
        callRepository.save(call);
    }

    @Transactional
    public void recordRealtimeTranscript(
            java.util.UUID tenantId,
            java.util.UUID callId,
            String role,
            String text,
            boolean interrupted
    ) {
        if (text == null || text.isBlank()) return;
        var call = callRepository.findByIdAndTenantId(callId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        if (!call.isActive()) return;
        var normalized = text.trim();
        if ("caller".equalsIgnoreCase(role)) {
            // Several VAD items may belong to one caller answer (phone numbers
            // are commonly split at short pauses). Preserve every accepted
            // fragment until the next agent response instead of retaining only
            // the last fragment in the durable transcript.
            realtimeCallerTranscripts.merge(callId, normalized, (existing, fragment) ->
                    existing.isBlank() ? fragment : existing + " " + fragment
            );
            callSessionStore.appendUserMessage(call.getTwilioCallSid(), normalized);
            return;
        }
        if (!"agent".equalsIgnoreCase(role)) return;
        normalized = VoiceOutputGuard.speechText(text);
        if (normalized.isBlank()) {
            LOGGER.warn("Blocked non-speech provider output from agent transcript for callId={}", callId);
            return;
        }

        var previous = callTurnRepository.findFirstByCall_IdOrderByTurnIndexDesc(callId).orElse(null);
        if (previous != null && previous.getCallerTranscript().isBlank()
                && normalized.equals(previous.getAgentResponse())) {
            return;
        }
        var caller = realtimeCallerTranscripts.remove(callId);
        if (caller == null) caller = "";
        var language = call.getLanguageDetected() == null
                ? call.getAgent().getDefaultLanguage()
                : call.getLanguageDetected();
        if (caller.isBlank()) call.appendAgentMessage(language, normalized);
        else call.appendTurn(language, caller, normalized);
        var turnIndex = callTurnRepository.countByCall_Id(callId) + 1;
        callTurnRepository.save(new CallTurn(call, turnIndex, caller, normalized, language, 0, 0, 0, interrupted));
        callSessionStore.appendAssistantMessage(call.getTwilioCallSid(), normalized, java.util.List.of());
        callRepository.save(call);
    }

    @Transactional
    public void completeActiveCall(String twilioCallSid, String outcome) {
        completeActiveCall(twilioCallSid, outcome, "");
    }

    @Transactional
    public void completeActiveCall(String twilioCallSid, String outcome, String providerCallControlId) {
        callRepository.findByTwilioCallSid(twilioCallSid)
                .ifPresent(call -> {
                    realtimeCallerTranscripts.remove(call.getId());
                    // Turned away before anyone spoke: nothing to meter, analyse or send to integrations.
                    if ("unanswered".equals(call.getOutcome())) return;
                    if (call.isActive()) {
                        // A caller handed to the team member ended up transferred, not just "completed".
                        call.complete("completed".equals(outcome) && "completed".equals(call.getTransferStatus())
                                ? "transferred" : outcome);
                    }
                    var recordingCallControlId = providerCallControlId == null || providerCallControlId.isBlank()
                            ? (twilioCallSid.startsWith("v3:") ? twilioCallSid : "")
                            : providerCallControlId;
                    call.awaitTelnyxRecording(recordingCallControlId);
                    analyzePostCall(call);
                    archiveSession(call);
                    callRepository.save(call);
                    dashboardEventPublisher.callEnded(call);
                });
    }

    /**
     * Ends a call whose hang-up never arrived. It is billed up to {@code endedAt}, not up to now, and
     * then goes through the usual end-of-call work (analysis, integrations).
     */
    @Transactional
    public void closeStaleCall(java.util.UUID callId, OffsetDateTime endedAt) {
        callRepository.findById(callId).filter(Call::isActive).ifPresent(call -> {
            call.complete("completed", endedAt);
            callRepository.save(call);
            completeActiveCall(call.getTwilioCallSid(), "completed");
        });
    }

    @Transactional
    public void updateProviderStatus(String twilioCallSid, String callStatus, Integer durationSeconds, String recordingUrl, String recordingSid) {
        callRepository.findByTwilioCallSid(twilioCallSid)
                .ifPresent(call -> {
                    call.applyProviderStatus(callStatus, durationSeconds, recordingUrl, recordingSid);
                    if (isTerminalProviderStatus(callStatus)) {
                        archiveSession(call);
                        analyzePostCall(call);
                    }
                    callRepository.save(call);
                    if (isTerminalProviderStatus(callStatus)) {
                        dashboardEventPublisher.callEnded(call);
                    }
                });
    }

    @Transactional
    public TurnResult processTurn(Call call, byte[] audioPayload) {
        if (!call.isActive()) {
            return new TurnResult(
                    call.getLanguageDetected() == null ? call.getAgent().getDefaultLanguage() : call.getLanguageDetected(),
                    "",
                    new byte[0],
                    ""
            );
        }
        long sttStart = System.nanoTime();
        String callerTranscript = sttProvider.transcribe(audioPayload);
        int sttMs = elapsedMs(sttStart);

        return processTranscriptTurn(call, callerTranscript, sttMs, true);
    }

    @Transactional
    public TurnResult processLiveTranscriptTurn(Call call, String callerTranscript) {
        return processTranscriptTurn(call, callerTranscript, 0, false);
    }

    @Transactional
    public TurnResult processLiveTranscriptTurn(
            Call call,
            String callerTranscript,
            Consumer<String> textDeltaConsumer
    ) {
        return processTranscriptTurn(call, callerTranscript, 0, false, textDeltaConsumer);
    }

    @Transactional
    public TurnResult processLiveTranscriptTurn(String callSid, String callerTranscript) {
        var call = callRepository.findByTwilioCallSid(callSid)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        return processTranscriptTurn(call, callerTranscript, 0, false);
    }

    @Transactional
    public TurnResult processLiveTranscriptTurn(
            String callSid,
            String callerTranscript,
            Consumer<String> textDeltaConsumer
    ) {
        var call = callRepository.findByTwilioCallSid(callSid)
                .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        return processTranscriptTurn(call, callerTranscript, 0, false, textDeltaConsumer);
    }

    private TurnResult processTranscriptTurn(Call call, String callerTranscript, int sttMs, boolean synthesizeAudio) {
        return processTranscriptTurn(call, callerTranscript, sttMs, synthesizeAudio, NO_TEXT_DELTAS);
    }

    private TurnResult processTranscriptTurn(
            Call call,
            String callerTranscript,
            int sttMs,
            boolean synthesizeAudio,
            Consumer<String> textDeltaConsumer
    ) {
        if (!call.isActive()) {
            return new TurnResult(
                    call.getLanguageDetected() == null ? call.getAgent().getDefaultLanguage() : call.getLanguageDetected(),
                    "",
                    new byte[0],
                    "",
                    false
            );
        }
        if (isNonSpeechTranscript(callerTranscript)) {
            return new TurnResult(
                    call.getLanguageDetected() == null ? call.getAgent().getDefaultLanguage() : call.getLanguageDetected(),
                    "",
                    new byte[0],
                    "",
                    false
            );
        }
        if (looksLikeShortOffLanguageNoise(call, callerTranscript)) {
            return new TurnResult(
                    call.getLanguageDetected() == null ? call.getAgent().getDefaultLanguage() : call.getLanguageDetected(),
                    "",
                    new byte[0],
                    "",
                    false
            );
        }
        if (looksLikeUnreliableFirstCallerTranscript(call, callerTranscript)) {
            var language = call.getLanguageDetected() == null || call.getLanguageDetected().isBlank()
                    ? call.getAgent().getDefaultLanguage()
                    : call.getLanguageDetected();
            return new TurnResult(language, localizedClarification(language), new byte[0], "", false);
        }
        if (looksLikeTranscriptDrift(call, callerTranscript)) {
            return recoverFromTranscriptDrift(call, callerTranscript, sttMs, synthesizeAudio);
        }

        if (call.getAgent().isDetectVoicemail()
                && hasNoCallerTurns(call)
                && looksLikeVoicemail(callerTranscript)) {
            call.appendTurn(call.getAgent().getDefaultLanguage(), callerTranscript, "");
            var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
            callTurnRepository.save(new CallTurn(call, turnIndex, callerTranscript, "",
                    call.getAgent().getDefaultLanguage(), sttMs, 0, 0, false));
            call.complete("voicemail");
            analyzePostCall(call);
            archiveSession(call);
            callRepository.save(call);
            dashboardEventPublisher.callEnded(call);
            return new TurnResult(call.getAgent().getDefaultLanguage(), "", new byte[0], "voicemail");
        }

        if (call.getAgent().isHandleCallScreening()
                && hasNoCallerTurns(call)
                && looksLikeCallScreening(callerTranscript)) {
            String response = "This is " + call.getAgent().getName() + " calling on behalf of "
                    + agentBusinessName(call.getAgent()) + " about your requested service.";
            call.appendTurn(call.getAgent().getDefaultLanguage(), callerTranscript, response);
            var turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
            callTurnRepository.save(new CallTurn(call, turnIndex, callerTranscript, response,
                    call.getAgent().getDefaultLanguage(), sttMs, 0, 0, false));
            return new TurnResult(call.getAgent().getDefaultLanguage(), response, new byte[0], "");
        }

        String language = languageDetector.detect(
                callerTranscript,
                call.getLanguageDetected() == null
                        ? call.getAgent().getDefaultLanguage()
                        : call.getLanguageDetected(),
                call.getAgent().getSupportedLanguages()
        );

        long llmStart = System.nanoTime();
        var conversationTurn = textDeltaConsumer == NO_TEXT_DELTAS
                ? conversationOrchestrator.handleUserUtterance(call, language, callerTranscript)
                : conversationOrchestrator.handleUserUtterance(call, language, callerTranscript, textDeltaConsumer);
        if (conversationTurn == null) {
            conversationTurn = conversationOrchestrator.handleUserUtterance(call, language, callerTranscript);
        }
        String response = conversationTurn.responseText();
        int llmMs = elapsedMs(llmStart);

        long ttsStart = System.nanoTime();
        byte[] audio = synthesizeAudio ? ttsProvider.synthesize(language, response) : new byte[0];
        int ttsMs = elapsedMs(ttsStart);

        var interrupted = callSessionStore.consumeInterrupted(call.getTwilioCallSid());
        if (call.getAgent().isSaveTranscript() || "test".equals(call.getDirection())) {
            call.appendTurn(language, callerTranscript, response);
            int turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
            callTurnRepository.save(new CallTurn(call, turnIndex, callerTranscript, response, language, sttMs, llmMs, ttsMs, interrupted));
        }
        var outcome = conversationTurn.outcome();
        if ((outcome == null || outcome.isBlank()) && looksLikeConversationEnding(callerTranscript)) {
            outcome = "completed";
        }
        if ((outcome == null || outcome.isBlank()) && looksLikeConversationEnding(response)) {
            outcome = "completed";
        }
        if (outcome != null && !outcome.isBlank()) {
            call.complete(outcome);
            analyzePostCall(call);
            if (synthesizeAudio) {
                archiveSession(call);
            }
            callRepository.save(call);
            dashboardEventPublisher.callEnded(call);
        }
        return new TurnResult(language, response, audio, outcome == null ? "" : outcome);
    }

    private TurnResult recoverFromTranscriptDrift(Call call, String callerTranscript, int sttMs, boolean synthesizeAudio) {
        var language = call.getLanguageDetected() == null || call.getLanguageDetected().isBlank()
                ? call.getAgent().getDefaultLanguage()
                : call.getLanguageDetected();
        var outcome = looksLikeConversationEnding(callerTranscript) ? "completed" : "";
        var response = outcome.isBlank()
                ? localizedClarification(language)
                : localizedGoodbye(language);
        long ttsStart = System.nanoTime();
        byte[] audio = synthesizeAudio ? ttsProvider.synthesize(language, response) : new byte[0];
        int ttsMs = elapsedMs(ttsStart);
        var interrupted = callSessionStore.consumeInterrupted(call.getTwilioCallSid());
        if (call.getAgent().isSaveTranscript() || "test".equals(call.getDirection())) {
            call.appendTurn(language, callerTranscript, response);
            int turnIndex = callTurnRepository.countByCall_Id(call.getId()) + 1;
            callTurnRepository.save(new CallTurn(call, turnIndex, callerTranscript, response, language, sttMs, 0, ttsMs, interrupted));
        }
        if (!outcome.isBlank()) {
            call.complete(outcome);
            analyzePostCall(call);
            if (synthesizeAudio) {
                archiveSession(call);
            }
            callRepository.save(call);
            dashboardEventPublisher.callEnded(call);
        }
        return new TurnResult(language, response, audio, outcome);
    }

    public String resolveGreeting(Agent agent) {
        var result = agent.getGreetingMessage()
                .replace("{{agent_name}}", agent.getName())
                .replace("{{timezone}}", agent.getTimezone());
        for (var variable : agentVariableRepository.findAllByAgentIdOrderByRequiredDescDisplayLabelAsc(agent.getId())) {
            if (variable.isFilled()) {
                result = result.replace("{{" + variable.getKey() + "}}", variable.getValue());
            }
        }
        var tenantBusinessName = agent.getTenant().getBusinessName();
        var configuredBusinessName = agentBusinessName(agent);
        if (tenantBusinessName != null
                && !tenantBusinessName.isBlank()
                && configuredBusinessName != null
                && !configuredBusinessName.isBlank()
                && !tenantBusinessName.equalsIgnoreCase(configuredBusinessName)) {
            result = result.replaceAll(
                    "(?i)" + java.util.regex.Pattern.quote(tenantBusinessName),
                    java.util.regex.Matcher.quoteReplacement(configuredBusinessName)
            );
        } else if (tenantBusinessName != null
                && !tenantBusinessName.isBlank()
                && (configuredBusinessName == null || configuredBusinessName.isBlank())) {
            result = result.replaceAll(
                    "(?i)\\s+(?:from|de|chez|kutoka)\\s+" + java.util.regex.Pattern.quote(tenantBusinessName),
                    ""
            );
        }
        return result;
    }

    public String managedVoiceGreeting(Agent agent) {
        return instantGreeting(agent, agent.getDefaultLanguage());
    }

    public String managedVoiceGreeting(Agent agent, String language) {
        return instantGreeting(agent, language);
    }

    @Transactional(readOnly = true)
    public String managedVoiceGreeting(java.util.UUID tenantId, java.util.UUID agentId) {
        var agent = agentRepository.findByIdAndTenantId(agentId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Agent not found"));
        return managedVoiceGreeting(agent);
    }

    private String instantGreeting(Agent agent, String language) {
        var resolvedLanguage = language == null || language.isBlank() ? agent.getDefaultLanguage() : language;
        if (resolvedLanguage.equals(agent.getDefaultLanguage())) {
            var configured = resolveGreeting(agent).trim();
            if (!configured.isBlank() && !looksLikeGreetingInstruction(configured)) return configured;
        }
        var business = agentBusinessName(agent);
        if (business.isBlank()) {
            return switch (resolvedLanguage) {
                case "fr" -> "Bonjour, c'est " + agent.getName() + ". Comment puis-je vous aider ?";
                case "sw" -> "Habari, ni " + agent.getName() + ". Ninaweza kukusaidiaje?";
                case "ar" -> "مرحبًا، معك " + agent.getName() + ". كيف يمكنني مساعدتك؟";
                default -> "Hello, this is " + agent.getName() + ". How can I help?";
            };
        }
        return switch (resolvedLanguage) {
            case "fr" -> "Bonjour, c'est " + agent.getName() + " de " + business + ". Comment puis-je vous aider ?";
            case "sw" -> "Habari, ni " + agent.getName() + " kutoka " + business + ". Ninaweza kukusaidiaje?";
            case "ar" -> "مرحبًا، معك " + agent.getName() + " من " + business + ". كيف يمكنني مساعدتك؟";
            default -> "Hello, this is " + agent.getName() + " from " + business + ". How can I help?";
        };
    }

    /**
     * What a caller hears first outside opening hours when the agent does not answer normally: the
     * owner's own after-hours message, or a short default in the agent's language.
     */
    public String afterHoursOpening(Agent agent, String language) {
        var configured = agent.getAfterHoursMessage() == null ? "" : agent.getAfterHoursMessage().trim();
        if (!configured.isBlank()) return renderPlaceholders(agent, configured);
        var business = agentBusinessName(agent);
        var takesMessages = "take_message".equals(agent.getAfterHoursBehavior());
        var resolvedLanguage = language == null || language.isBlank() ? agent.getDefaultLanguage() : language;
        return switch (resolvedLanguage) {
            case "fr" -> (business.isBlank() ? "Merci de votre appel. " : "Merci d'avoir appelé " + business + ". ")
                    + (takesMessages
                    ? "Nous sommes fermés pour le moment, mais je peux prendre un message pour l'équipe. Quel est votre nom ?"
                    : "Nous sommes fermés pour le moment. Merci de rappeler pendant nos heures d'ouverture. Au revoir.");
            case "sw" -> (business.isBlank() ? "Asante kwa kupiga simu. " : "Asante kwa kupiga simu " + business + ". ")
                    + (takesMessages
                    ? "Tumefunga kwa sasa, lakini naweza kuchukua ujumbe kwa timu. Jina lako ni nani?"
                    : "Tumefunga kwa sasa. Tafadhali piga tena wakati wa saa za kazi. Kwaheri.");
            case "ar" -> (business.isBlank() ? "شكرًا لاتصالك. " : "شكرًا لاتصالك بـ" + business + ". ")
                    + (takesMessages
                    ? "نحن مغلقون الآن، لكن يمكنني أخذ رسالة للفريق. ما اسمك؟"
                    : "نحن مغلقون الآن. يرجى الاتصال مجددًا خلال ساعات العمل. مع السلامة.");
            default -> (business.isBlank() ? "Thank you for calling. " : "Thank you for calling " + business + ". ")
                    + (takesMessages
                    ? "We're closed right now, but I can take a message for the team. May I have your name?"
                    : "We're closed right now. Please call again during our opening hours. Goodbye.");
        };
    }

    private String renderPlaceholders(Agent agent, String text) {
        var result = text.replace("{{agent_name}}", agent.getName()).replace("{{timezone}}", agent.getTimezone());
        for (var variable : agentVariableRepository.findAllByAgentIdOrderByRequiredDescDisplayLabelAsc(agent.getId())) {
            if (variable.isFilled()) result = result.replace("{{" + variable.getKey() + "}}", variable.getValue());
        }
        return result.replaceAll("\\{\\{[a-z0-9_]+}}", "").replaceAll("\\s{2,}", " ").trim();
    }

    private String agentBusinessName(Agent agent) {
        return agentVariableRepository.findByAgentIdAndKey(agent.getId(), "business_name")
                .filter(com.sauti.agent.AgentVariable::isFilled)
                .map(com.sauti.agent.AgentVariable::getValue)
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .orElseGet(() -> AgentBusinessIdentity.fromPrompt(agent));
    }

    private boolean looksLikeGreetingInstruction(String greeting) {
        var normalized = greeting.toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("generate the opening")
                || normalized.contains("generate a greeting")
                || normalized.contains("do not use a fixed script")
                || normalized.contains("adapt naturally")
                || normalized.contains("mention {{agent_name}}")
                || normalized.contains("ask one simple opening question");
    }

    @Transactional(readOnly = true)
    public String openingGreeting(Call call) {
        return callTurnRepository.findByCall_IdOrderByTurnIndexAsc(call.getId()).stream()
                .map(CallTurn::getAgentResponse)
                .filter(response -> response != null && !response.isBlank())
                .findFirst()
                .orElse("");
    }

    private boolean hasNoCallerTurns(Call call) {
        return callTurnRepository.findByCall_IdOrderByTurnIndexAsc(call.getId()).stream()
                .noneMatch(turn -> turn.getCallerTranscript() != null && !turn.getCallerTranscript().isBlank());
    }

    private boolean hasEnoughCallerHistoryForLanguageLock(Call call) {
        return callTurnRepository.findByCall_IdOrderByTurnIndexAsc(call.getId()).stream()
                .filter(turn -> turn.getCallerTranscript() != null && !turn.getCallerTranscript().isBlank())
                .limit(2)
                .count() >= 2;
    }

    private void archiveSession(Call call) {
        if (!call.getAgent().isSaveTranscript()) {
            callTurnRepository.findByCall_IdAndTenant_Id(call.getId(), call.getTenant().getId())
                    .forEach(CallTurn::redactContent);
            call.discardTranscriptContent();
            deleteSessionAfterCommit(call.getTwilioCallSid());
            return;
        }
        callSessionStore.snapshotForArchive(call.getTwilioCallSid())
                .ifPresent(json -> {
                    call.archiveConversation(json);
                    deleteSessionAfterCommit(call.getTwilioCallSid());
                });
    }

    private void deleteSessionAfterCommit(String callSid) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    callSessionStore.delete(callSid);
                }
            });
            return;
        }
        callSessionStore.delete(callSid);
    }

    private boolean isTerminalProviderStatus(String callStatus) {
        if (callStatus == null || callStatus.isBlank()) {
            return false;
        }
        return switch (callStatus) {
            case "completed", "failed", "busy", "no-answer", "canceled" -> true;
            default -> false;
        };
    }

    private boolean looksLikeVoicemail(String transcript) {
        if (transcript == null) return false;
        String value = transcript.toLowerCase(java.util.Locale.ROOT);
        return value.contains("leave a message")
                || value.contains("after the tone")
                || value.contains("not available")
                || value.contains("record your message")
                || value.contains("voicemail")
                || value.contains("laissez un message")
                || value.contains("après le bip")
                || value.contains("messagerie")
                || value.contains("acha ujumbe")
                || value.contains("baada ya mlio")
                || value.contains("hapatikani")
                || value.contains("اترك رسالة")
                || value.contains("بعد الصافرة")
                || value.contains("غير متاح")
                || value.contains("البريد الصوتي");
    }

    private boolean looksLikeCallScreening(String transcript) {
        if (transcript == null) return false;
        String value = transcript.toLowerCase(java.util.Locale.ROOT);
        return value.contains("who is calling")
                || value.contains("what is this call about")
                || value.contains("state your name")
                || value.contains("reason for your call")
                || value.contains("qui appelle")
                || value.contains("objet de votre appel")
                || value.contains("donnez votre nom")
                || value.contains("nani anapiga simu")
                || value.contains("sababu ya simu")
                || value.contains("من المتصل")
                || value.contains("سبب الاتصال")
                || value.contains("اذكر اسمك");
    }

    boolean looksLikeConversationEnding(String transcript) {
        if (transcript == null) return false;
        String value = java.text.Normalizer.normalize(transcript, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(java.util.Locale.ROOT)
                .trim();
        return value.matches(".*\\b(goodbye|bye|no thanks|no thank you|nothing else|that is all|that's all|all good|have a good day|have a nice day)\\b.*")
                || value.contains("au revoir")
                || value.contains("c'est tout")
                || value.contains("rien d'autre")
                || value.contains("non merci")
                || value.contains("bonne journee")
                || value.contains("bonne journée")
                || value.contains("excellente journee")
                || value.contains("excellente journée")
                || value.contains("excellent jour")
                || value.contains("a tres bientot")
                || value.contains("Ã  trÃ¨s bientÃ´t")
                || value.contains("bonne journee a vous")
                || value.contains("bonne journée à vous")
                || value.contains("orevoir")
                || value.contains("kwaheri")
                || value.contains("hayo tu")
                || value.contains("hamna lingine")
                || value.contains("مع السلامة")
                || value.contains("هذا كل شيء");
    }

    boolean looksLikeTranscriptDrift(Call call, String transcript) {
        if (call == null || transcript == null || transcript.isBlank()) return false;
        var lockedLanguage = call.getLanguageDetected();
        if (lockedLanguage == null || lockedLanguage.isBlank() || "en".equals(lockedLanguage)) return false;
        if (!hasEnoughCallerHistoryForLanguageLock(call)) return false;

        var value = transcript.trim();
        var wordCount = value.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split("\\s+").length;
        if (wordCount > 5) return false;
        var lower = value.toLowerCase(java.util.Locale.ROOT);
        if (!"ar".equals(lockedLanguage) && containsArabicScript(value)) return true;
        if ("fr".equals(lockedLanguage) && lower.matches(".*\\b(thank you|thanks|bye|hello|yes it is|good day)\\b.*")) return true;
        if ("fr".equals(lockedLanguage) && lower.matches(".*\\b(s[eé]rio|nao|não|obrigado|obrigada)\\b.*")) return true;
        return false;
    }

    boolean looksLikeShortOffLanguageNoise(Call call, String transcript) {
        if (call == null || transcript == null || transcript.isBlank()) return false;
        var language = call.getLanguageDetected() == null || call.getLanguageDetected().isBlank()
                ? call.getAgent().getDefaultLanguage()
                : call.getLanguageDetected();
        if (language == null || language.isBlank() || "en".equals(language)) return false;
        var normalized = transcript.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}' ]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isBlank()) return true;
        if (normalized.split("\\s+").length > 2) return false;
        if (!hasNoCallerTurns(call) && hasEnoughCallerHistoryForLanguageLock(call)) return false;
        return java.util.Set.of(
                "hi",
                "hello",
                "yes",
                "yeah",
                "yep",
                "ok",
                "okay",
                "finally",
                "version",
                "thanks",
                "thank you",
                "terima kasih",
                "terimakasih"
        ).contains(normalized);
    }

    boolean looksLikeUnreliableFirstCallerTranscript(Call call, String transcript) {
        if (call == null || transcript == null || transcript.isBlank()) return false;
        if (!hasNoCallerTurns(call)) return false;
        var language = call.getLanguageDetected() == null || call.getLanguageDetected().isBlank()
                ? call.getAgent().getDefaultLanguage()
                : call.getLanguageDetected();
        if (language == null || language.isBlank() || "en".equals(language)) return false;

        var normalized = transcript.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}' ]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isBlank()) return true;
        var words = normalized.split("\\s+");
        if ("ar".equals(language)) {
            return !containsArabicScript(transcript) && words.length <= 4;
        }
        if (!"fr".equals(language)) return false;
        if (containsArabicScript(transcript)) return true;
        if (words.length > 4) return false;
        return !hasFrenchCue(normalized);
    }

    private boolean hasFrenchCue(String normalized) {
        return normalized.matches(".*\\b(bonjour|salut|merci|oui|non|je|j|me|m|mon|ma|moi|vous|votre|est|ce|que|comment|allez|appelle|rendez|information|informations|disponible|disponibilite|disponibilites|consultation|prendre|verifier|v[eé]rifier|savoir|ouvert|heure|jour|nom|zacharie|zakari)\\b.*");
    }

    private boolean containsArabicScript(String value) {
        return value.codePoints().anyMatch(codePoint ->
                (codePoint >= 0x0600 && codePoint <= 0x06FF)
                        || (codePoint >= 0x0750 && codePoint <= 0x077F)
                        || (codePoint >= 0x08A0 && codePoint <= 0x08FF)
        );
    }

    private String localizedClarification(String language) {
        return switch (language == null ? "" : language) {
            case "fr" -> "Je n'ai pas bien saisi. Vous pouvez répéter ça en français, s'il vous plaît ?";
            case "ar" -> "I did not catch that clearly. Could you repeat it, please?";
            default -> "I did not catch that clearly. Could you repeat that, please?";
        };
    }

    private String localizedGoodbye(String language) {
        return switch (language == null ? "" : language) {
            case "fr" -> "Je vous en prie. Bonne journée, au revoir.";
            case "ar" -> "Thank you for calling. Goodbye.";
            default -> "You're welcome. Goodbye.";
        };
    }

    private boolean isNonSpeechTranscript(String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return true;
        }
        return transcript.codePoints().noneMatch(Character::isLetterOrDigit);
    }

    private void analyzePostCall(Call call) {
        postCallAnalysisService.schedule(call);
        if (isAfterHoursMessageOrClosedCall(call)) publish(CallNeedsAttention.afterHours(call.getId()));
    }

    /**
     * A phone call that came in after hours to an agent that plays the closed message or takes a
     * message. An agent set to answer normally after hours handles the call as it would in the day.
     */
    public static boolean isAfterHoursMessageOrClosedCall(Call call) {
        if (!call.isAfterHours() || !"inbound".equals(call.getDirection())) return false;
        var behaviour = call.getAgent().getAfterHoursBehavior();
        return "closed".equals(behaviour) || "take_message".equals(behaviour);
    }

    private void publish(CallNeedsAttention event) {
        if (eventPublisher != null) eventPublisher.publishEvent(event);
    }

    private int elapsedMs(long startNanos) {
        return (int) ((System.nanoTime() - startNanos) / 1_000_000);
    }

    public record TurnResult(String language, String text, byte[] audio, String outcome, boolean acceptedTranscript) {
        public TurnResult(String language, String text, byte[] audio, String outcome) {
            this(language, text, audio, outcome, true);
        }
    }

    public record ReminderResult(String language, String text) {
    }
}
