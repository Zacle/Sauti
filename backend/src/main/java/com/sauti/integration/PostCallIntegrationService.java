package com.sauti.integration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sauti.billing.CommunicationUsageMeteringService;
import com.sauti.call.Call;
import com.sauti.call.CallRepository;
import com.sauti.call.CallIntakeNoteService;
import com.sauti.calendar.BookingRepository;
import com.sauti.tool.WebhookDestinationValidator;
import com.sauti.webhook.WebhookDeliveryService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import jakarta.mail.MessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

@Service
public class PostCallIntegrationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(PostCallIntegrationService.class);
    /** The longest an integration waits for a call's transcript and summary before going without them. */
    static final java.time.Duration RECORD_WAIT_LIMIT = java.time.Duration.ofMinutes(12);
    private static final List<String> POST_CALL_PROVIDERS = List.of(
            "custom_webhook", "email", "slack", "google_sheets", "hubspot", "salesforce");
    /** Browser test calls still notify (email, Slack, webhook marked as a test) but leave these records alone. */
    static final List<String> TEST_CALL_SKIPPED_PROVIDERS = List.of("hubspot", "salesforce", "google_sheets");
    private static final DateTimeFormatter EMAIL_TIME = DateTimeFormatter.ofPattern(
            "d MMM uuuu 'at' h:mm a '·' VV '(UTC'xxx')'",
            Locale.ENGLISH
    );
    private final PostCallJobRepository jobs;
    private final IntegrationDeliveryRepository deliveries;
    private final AgentIntegrationRepository bindings;
    private final IntegrationConnectionRepository connections;
    private final CallRepository calls;
    private final BookingRepository bookings;
    private final WhatsAppTemplateParameterMapper whatsappTemplateParameters;
    private final CallIntakeNoteService intakeNotes;
    private final IntegrationService integrationService;
    private final ProviderOAuthService oauth;
    private final GoogleSheetsApiClient googleSheets;
    private final GoogleSheetsCustomerSyncService googleSheetsCustomers;
    private final ObjectMapper objectMapper;
    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final WebhookDestinationValidator destinationValidator;
    private final WebhookDeliveryService tenantWebhooks;
    private final CommunicationUsageMeteringService usageMetering;
    private final com.sauti.billing.BillingAccessPolicy billingAccess;
    private final IntegrationFailureAlertService failureAlerts;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final TransactionTemplate transactions;
    private final String emailFrom;
    private final String graphApiBaseUrl;
    private final String dashboardBaseUrl;

    public PostCallIntegrationService(PostCallJobRepository jobs,
                                      IntegrationDeliveryRepository deliveries,
                                      AgentIntegrationRepository bindings,
                                      IntegrationConnectionRepository connections,
                                      CallRepository calls,
                                      BookingRepository bookings,
                                      WhatsAppTemplateParameterMapper whatsappTemplateParameters,
                                      CallIntakeNoteService intakeNotes,
                                      IntegrationService integrationService,
                                      ProviderOAuthService oauth,
                                      GoogleSheetsApiClient googleSheets,
                                      GoogleSheetsCustomerSyncService googleSheetsCustomers,
                                      ObjectMapper objectMapper,
                                      JavaMailSender mailSender,
                                      TemplateEngine templateEngine,
                                      WebhookDestinationValidator destinationValidator,
                                      WebhookDeliveryService tenantWebhooks,
                                      CommunicationUsageMeteringService usageMetering,
                                      com.sauti.billing.BillingAccessPolicy billingAccess,
                                      IntegrationFailureAlertService failureAlerts,
                                      PlatformTransactionManager transactionManager,
                                      @Value("${sauti.email.from}") String emailFrom,
                                      @Value("${sauti.whatsapp.graph-api-base-url:https://graph.facebook.com/v23.0}") String graphApiBaseUrl,
                                      @Value("${sauti.dashboard.base-url}") String dashboardBaseUrl) {
        this.jobs = jobs;
        this.deliveries = deliveries;
        this.bindings = bindings;
        this.connections = connections;
        this.calls = calls;
        this.bookings = bookings;
        this.whatsappTemplateParameters = whatsappTemplateParameters;
        this.intakeNotes = intakeNotes;
        this.integrationService = integrationService;
        this.oauth = oauth;
        this.googleSheets = googleSheets;
        this.googleSheetsCustomers = googleSheetsCustomers;
        this.objectMapper = objectMapper;
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.destinationValidator = destinationValidator;
        this.tenantWebhooks = tenantWebhooks;
        this.usageMetering = usageMetering;
        this.billingAccess = billingAccess;
        this.failureAlerts = failureAlerts;
        this.transactions = new TransactionTemplate(transactionManager);
        this.emailFrom = emailFrom;
        this.graphApiBaseUrl = graphApiBaseUrl.replaceFirst("/+$", "");
        this.dashboardBaseUrl = dashboardBaseUrl.replaceFirst("/+$", "");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void enqueue(UUID tenantId, UUID callId, boolean test) {
        var existing = jobs.findByCallId(callId);
        if (existing.isEmpty()) {
            jobs.save(new PostCallJob(tenantId, callId, test));
            calls.findById(callId).ifPresent(tenantWebhooks::callCompleted);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void analysisCompleted(UUID callId) {
        jobs.findByCallId(callId).ifPresent(job -> {
            job.ready();
            jobs.save(job);
        });
        calls.findById(callId).ifPresent(tenantWebhooks::callAnalysed);
    }

    @Scheduled(fixedDelayString = "${sauti.integrations.worker-delay-ms:5000}")
    @Transactional
    public void prepareDeliveries() {
        jobs.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
                List.of("pending_analysis", "ready"), OffsetDateTime.now()).forEach(job -> {
            try {
                var call = calls.findById(job.getCallId()).orElseThrow();
                // Released once the call record is complete (transcript and summary); this limit only
                // matters if that work never reports back, and outlasts its retries (about 8 minutes).
                if ("pending_analysis".equals(job.getStatus())
                        && job.getNextAttemptAt().plus(RECORD_WAIT_LIMIT).isAfter(OffsetDateTime.now())) return;
                bindings.findAllByTenantIdAndAgentIdAndEnabledTrue(job.getTenantId(), call.getAgent().getId())
                        .stream().filter(binding -> POST_CALL_PROVIDERS.contains(binding.getProvider()))
                        .filter(binding -> binding.getConnectionId() != null || "email".equals(binding.getProvider()))
                        .forEach(binding -> {
                            if (!deliveries.existsByAgentIntegrationIdAndCallId(binding.getId(), call.getId())) {
                                deliveries.save(new IntegrationDelivery(job, binding));
                            }
                        });
                job.completed();
            } catch (Exception exception) {
                job.failed(exception.getMessage());
            }
        });
    }

    /**
     * Each delivery runs in its own transaction. A failure inside a transactional collaborator
     * (credentials, OAuth refresh, calendar lookups) marks the surrounding transaction
     * rollback-only, so when all deliveries shared one transaction the whole batch rolled back
     * on commit and the retry bookkeeping was never saved. The delivery then stayed due and was
     * re-attempted every few seconds forever, which raised the stale-queue alert. The failure is
     * now recorded in a fresh transaction so back-off and the failed state persist.
     */
    @Scheduled(fixedDelayString = "${sauti.integrations.delivery-delay-ms:5000}")
    public void deliverDue() {
        var dueIds = transactions.execute(status -> deliveries
                .findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(
                        List.of("pending", "retrying"), OffsetDateTime.now())
                .stream().map(IntegrationDelivery::getId).toList());
        if (dueIds == null) return;
        dueIds.forEach(this::deliverIsolated);
    }

    private void deliverIsolated(UUID deliveryId) {
        Integer responseCode = null;
        String failure = null;
        boolean permanent = false;
        try {
            transactions.executeWithoutResult(status ->
                    deliveries.findById(deliveryId).ifPresent(this::deliver));
        } catch (PermanentDeliveryFailure exception) {
            responseCode = exception.statusCode();
            failure = exception.getMessage();
            permanent = true;
        } catch (ProviderException exception) {
            responseCode = exception.statusCode;
            failure = exception.getMessage();
        } catch (Exception exception) {
            failure = safeMessage(exception);
        }
        if (failure == null) return;
        LOGGER.warn("Integration delivery {} failed{}: {}", deliveryId, permanent ? " (not retrying)" : "", failure);
        var statusCode = responseCode;
        var message = failure;
        var stop = permanent;
        var stopped = transactions.execute(status -> deliveries.findById(deliveryId).map(delivery -> {
            if (stop) delivery.failedPermanently(statusCode, message);
            else delivery.retry(statusCode, message);
            return "failed".equals(delivery.getStatus());
        }).orElse(false));
        if (Boolean.TRUE.equals(stopped)) {
            try {
                failureAlerts.deliveryFailed(deliveryId);
            } catch (RuntimeException exception) {
                LOGGER.warn("Could not raise the failure alert for delivery {}: {}", deliveryId, safeMessage(exception));
            }
        }
    }

    private void deliver(IntegrationDelivery delivery) {
        try {
            var call = calls.findById(delivery.getCallId()).orElseThrow();
            var binding = bindings.findById(delivery.getAgentIntegrationId()).orElseThrow(() ->
                    new PermanentDeliveryFailure("This integration was removed from the agent"));
            var connection = binding.getConnectionId() == null ? null
                    : connections.findById(binding.getConnectionId()).orElseThrow(() ->
                            new PermanentDeliveryFailure("This integration was disconnected. Reconnect it, then retry."));
            if ("whatsapp".equals(delivery.getProvider())) {
                var held = billingAccess.automatedMessagesBlockedReason(call.getTenant().getId());
                if (held != null) {
                    delivery.skipped(held);
                    return;
                }
            }
            if (isTest(call) && TEST_CALL_SKIPPED_PROVIDERS.contains(delivery.getProvider())) {
                // The workspace's decision: browser test calls never write to real CRM records or sheets.
                delivery.skipped("Test call: not written to " + providerLabel(delivery.getProvider()));
                return;
            }
            var payload = payload(call, isTest(call));
            int responseCode = switch (delivery.getProvider()) {
                case "email" -> sendEmail(call, map(binding.getConfiguration()));
                case "slack" -> post(String.valueOf(integrationService.credentials(connection).get("webhookUrl")),
                        slackPayload(call), Map.of());
                case "custom_webhook" -> sendWebhook(delivery, connection, payload);
                case "whatsapp" -> sendWhatsApp(call, connection);
                case "google_sheets" -> appendSheet(call, binding, connection);
                case "hubspot" -> syncHubSpot(call, connection);
                case "salesforce" -> syncSalesforce(call, connection);
                default -> throw new IllegalStateException(
                        delivery.getProvider() + " delivery requires its OAuth provider adapter");
            };
            if ("whatsapp".equals(delivery.getProvider())) {
                usageMetering.meterOutboundMessage(
                        call.getTenant().getId(), call.getAgent().getId(), "whatsapp", "",
                        "post-call-delivery:" + delivery.getId(), "template");
            }
            delivery.delivered(responseCode);
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(safeMessage(exception), exception);
        }
    }

    private int sendEmail(Call call, Map<String, Object> configuration) throws MessagingException {
        var recipients = stringList(configuration.get("recipients"));
        if (recipients.isEmpty()) recipients = List.of(call.getTenant().getEmail());
        var context = new Context();
        context.setVariable("businessName", call.getTenant().getBusinessName());
        context.setVariable("agentName", call.getAgent().getName());
        context.setVariable("testCall", isTest(call));
        context.setVariable("outcome", displayValue(call.getOutcome(), "Completed"));
        context.setVariable("summary", displayValue(call.getCallSummary(), "The call completed without an AI-generated summary."));
        context.setVariable("callerPhone", displayValue(callerPhone(call), "Not captured"));
        context.setVariable("intent", displayValue(call.getIntent(), "Not classified"));
        context.setVariable("sentiment", displayValue(call.getSentiment(), "Not classified"));
        context.setVariable("startedAt", callTime(call));
        context.setVariable("duration", duration(call.getDurationSeconds()));
        context.setVariable("callUrl", dashboardBaseUrl + "/calls?call=" + call.getId());
        context.setVariable("hasRecording", call.getRecordingUrl() != null && !call.getRecordingUrl().isBlank());
        context.setVariable("recordingUrl", value(call.getRecordingUrl()));
        var html = templateEngine.process("email/call-summary", context);
        var message = mailSender.createMimeMessage();
        var helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(emailFrom);
        helper.setTo(recipients.toArray(String[]::new));
        helper.setSubject((isTest(call) ? "[TEST] " : "") + "Call completed: " + call.getAgent().getName());
        helper.setText(html, true);
        mailSender.send(message);
        return 202;
    }

    private int sendWhatsApp(Call call, IntegrationConnection connection) {
        if (!"whatsapp".equalsIgnoreCase(call.getDirection())) {
            throw new IllegalArgumentException(
                    "WhatsApp confirmations can only be sent in a customer-started WhatsApp conversation");
        }
        if (call.getCallerNumber() == null || call.getCallerNumber().isBlank()) {
            throw new IllegalArgumentException("Call has no recipient phone number");
        }
        var config = map(connection.getConfiguration());
        var credentials = integrationService.credentials(connection);
        var booking = bookings.findFirstByTenantIdAndCall_IdAndAgent_IdOrderByCreatedAtDesc(
                        call.getTenant().getId(), call.getId(), call.getAgent().getId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "No booking created by this WhatsApp conversation is available for confirmation"));
        var template = new LinkedHashMap<String, Object>();
        template.put("name", required(config, "templateName"));
        template.put("language", Map.of("code", required(config, "templateLanguage")));
        var components = whatsappTemplateParameters.components(config, booking);
        if (!components.isEmpty()) template.put("components", components);
        var message = Map.of(
                "messaging_product", "whatsapp", "to", call.getCallerNumber(),
                "type", "template", "template", template);
        return post(graphApiBaseUrl + "/" + required(config, "phoneNumberId") + "/messages", message,
                Map.of("Authorization", "Bearer " + credentials.get("accessToken")));
    }

    private int appendSheet(Call call, AgentIntegration binding, IntegrationConnection connection) {
        var config = new LinkedHashMap<>(map(connection.getConfiguration()));
        config.putAll(map(binding.getConfiguration()));
        var spreadsheet = required(config, "spreadsheetId");
        var range = required(config, "range");
        var appendRange = String.valueOf(config.getOrDefault("appendRange", "")).trim();
        if (appendRange.isBlank()) appendRange = range;
        googleSheetsCustomers.syncConfirmedBookingCustomer(call, config);
        var columns = stringList(config.get("appendColumns"));
        if (columns.isEmpty()) columns = List.of("callId", "startedAt", "callerPhone", "outcome", "summary", "sentiment");
        if (!columns.contains("callId")) {
            var idempotentColumns = new java.util.ArrayList<String>();
            idempotentColumns.add("callId");
            idempotentColumns.addAll(columns);
            columns = List.copyOf(idempotentColumns);
        }
        var values = columns.stream().map(column -> callValue(call, column)).toList();
        var callIdColumn = columns.indexOf("callId");
        var existing = googleSheets.values(
                call.getTenant().getId(), call.getAgent().getId(), spreadsheet, appendRange
        ).path("values");
        for (var row : existing) {
            if (call.getId().toString().equals(row.path(callIdColumn).asText())) return 200;
        }
        return googleSheets.appendValues(
                call.getTenant().getId(), call.getAgent().getId(), spreadsheet, appendRange, values
        );
    }

    private int syncHubSpot(Call call, IntegrationConnection connection) {
        var token = oauth.accessToken(call.getTenant().getId(), call.getAgent().getId(), "hubspot");
        var headers = Map.of("Authorization", "Bearer " + token);
        var name = callerName(call);
        var nameParts = splitName(name);
        var phone = knownCallerPhone(call);
        // Without a number there is nothing to match on: a new contact is created rather than one
        // matched (or saved) on a placeholder.
        var contactId = phone.isBlank() ? "" : requestJson("POST",
                "https://api.hubapi.com/crm/v3/objects/contacts/search", Map.of(
                "filterGroups", List.of(Map.of("filters", List.of(Map.of(
                        "propertyName", "phone", "operator", "EQ", "value", phone)))),
                "properties", List.of("phone", "firstname", "lastname"), "limit", 1), headers)
                .body().path("results").path(0).path("id").asText("");
        var properties = new LinkedHashMap<String, Object>();
        if (!phone.isBlank()) properties.put("phone", phone);
        properties.put("firstname", nameParts[0]);
        properties.put("lastname", nameParts[1]);
        if (contactId.isBlank()) {
            contactId = requestJson("POST", "https://api.hubapi.com/crm/v3/objects/contacts",
                    Map.of("properties", properties), headers).body().path("id").asText("");
        } else {
            requestJson("PATCH", "https://api.hubapi.com/crm/v3/objects/contacts/" + urlPart(contactId),
                    Map.of("properties", properties), headers);
        }
        if (contactId.isBlank()) throw new IllegalStateException("HubSpot returned no contact ID");
        var noteBody = crmNote(call);
        var note = Map.of(
                "properties", Map.of(
                        "hs_timestamp", OffsetDateTime.now().toInstant().toString(),
                        "hs_note_body", noteBody),
                "associations", List.of(Map.of(
                        "to", Map.of("id", contactId),
                        "types", List.of(Map.of(
                                "associationCategory", "HUBSPOT_DEFINED",
                                "associationTypeId", 202)))));
        return requestJson("POST", "https://api.hubapi.com/crm/v3/objects/notes", note, headers).statusCode();
    }

    private int syncSalesforce(Call call, IntegrationConnection connection) {
        var credentials = integrationService.credentials(connection);
        var token = oauth.accessToken(call.getTenant().getId(), call.getAgent().getId(), "salesforce");
        var instanceUrl = required(credentials, "instanceUrl").replaceFirst("/+$", "");
        var headers = Map.of("Authorization", "Bearer " + token);
        var phone = knownCallerPhone(call);
        var contactId = "";
        if (!phone.isBlank()) {
            var queryUrl = instanceUrl + "/services/data/v61.0/query?q=" + urlPart(
                    "SELECT Id FROM Contact WHERE Phone = '" + phone.replace("\\", "\\\\").replace("'", "\\'")
                            + "' LIMIT 1");
            contactId = requestJson("GET", queryUrl, null, headers)
                    .body().path("records").path(0).path("Id").asText("");
        }
        var nameParts = splitName(callerName(call));
        var contactBody = new LinkedHashMap<String, Object>();
        contactBody.put("FirstName", nameParts[0]);
        contactBody.put("LastName", nameParts[1]);
        if (!phone.isBlank()) contactBody.put("Phone", phone);
        contactBody.put("Description", value(call.getCallSummary()));
        var contactRequest = contactId.isBlank()
                ? Map.of("method", "POST", "url", "/services/data/v61.0/sobjects/Contact",
                        "referenceId", "contact", "body", contactBody)
                : Map.of("method", "PATCH", "url", "/services/data/v61.0/sobjects/Contact/" + contactId,
                        "referenceId", "contact", "body", contactBody);
        var whoId = contactId.isBlank() ? "@{contact.id}" : contactId;
        var taskRequest = Map.of(
                "method", "POST", "url", "/services/data/v61.0/sobjects/Task",
                "referenceId", "callNote", "body", Map.of(
                        "WhoId", whoId, "Subject", "Sauti call — " + value(call.getOutcome()),
                        "Description", crmNote(call), "Status", "Completed", "Priority", "Normal",
                        "ActivityDate", LocalDate.now().toString()));
        var composite = List.of(contactRequest, taskRequest);
        // allOrNone: a contact saved without its call note would make a retry add a second contact
        // update and leave the note missing; all-or-nothing keeps a retry clean.
        var response = requestJson("POST", instanceUrl + "/services/data/v61.0/composite", Map.of(
                "allOrNone", true, "compositeRequest", composite), headers);
        requireCompositeSuccess(response.body());
        return response.statusCode();
    }

    /**
     * Salesforce answers a composite request with 200 even when a step inside it failed; each step
     * reports its own status. A failed step is a failed delivery, not a delivered one.
     */
    static void requireCompositeSuccess(com.fasterxml.jackson.databind.JsonNode body) {
        com.fasterxml.jackson.databind.JsonNode failed = null;
        for (var step : body.path("compositeResponse")) {
            if (step.path("httpStatusCode").asInt(0) / 100 == 2) continue;
            // A step rolled back only because another one failed says PROCESSING_HALTED; the other
            // step carries the real reason, so prefer it.
            var halted = "PROCESSING_HALTED".equals(step.path("body").path(0).path("errorCode").asText(""));
            if (failed == null || !halted) failed = step;
            if (!halted) break;
        }
        if (failed == null) return;
        var status = failed.path("httpStatusCode").asInt(0);
        var error = failed.path("body").path(0);
        var detail = error.path("message").asText(error.path("errorCode").asText(""));
        var message = "Salesforce rejected the "
                + ("contact".equals(failed.path("referenceId").asText()) ? "contact" : "call note")
                + " (HTTP " + status + ")" + (detail.isBlank() ? "" : ": " + detail);
        throw PermanentDeliveryFailure.isPermanentStatus(status)
                ? new PermanentDeliveryFailure(status, message)
                : new ProviderException(status, message);
    }

    private JsonResponse requestJson(String method, String url, Map<String, ?> payload, Map<String, String> headers) {
        try {
            destinationValidator.validateHttpsPublicUrl(url);
            var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json");
            headers.forEach(builder::header);
            if (payload != null) {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(payload)));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            var response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw providerFailure(response.statusCode(),
                        "Provider returned HTTP " + response.statusCode() + ": " + trimProviderError(response.body()));
            }
            return new JsonResponse(response.statusCode(),
                    response.body().isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(response.body()));
        } catch (ProviderException | PermanentDeliveryFailure exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Provider request was interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("Provider request failed", exception);
        }
    }

    /**
     * The analysed call, sent to the workspace's own endpoint with the authentication it chose. The
     * signature is computed over the exact bytes sent, so the receiver can verify the body as it arrives.
     */
    private int sendWebhook(IntegrationDelivery delivery, IntegrationConnection connection, Map<String, Object> payload) {
        var configuration = map(connection.getConfiguration());
        var url = String.valueOf(configuration.getOrDefault("webhookUrl", "")).trim();
        if (url.isBlank()) throw new PermanentDeliveryFailure("The webhook URL is missing. Add it in Integrations.");
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not build the webhook body", exception);
        }
        var headers = new LinkedHashMap<String, String>();
        headers.put("X-Sauti-Event", "call.analysed");
        headers.put("X-Sauti-Delivery", delivery.getId().toString());
        headers.putAll(CustomWebhookAuth.headers(configuration, integrationService.credentials(connection), body));
        return postBytes(url, body, headers);
    }

    private int post(String url, Map<String, ?> payload, Map<String, String> headers) {
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not build the request body", exception);
        }
        return postBytes(url, body, headers);
    }

    private int postBytes(String url, byte[] body, Map<String, String> headers) {
        try {
            destinationValidator.validateHttpsPublicUrl(url);
            var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body));
            headers.forEach(builder::header);
            var response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                throw providerFailure(response.statusCode(), "Provider returned HTTP " + response.statusCode());
            }
            return response.statusCode();
        } catch (ProviderException | PermanentDeliveryFailure exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Provider request was interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("Provider request failed", exception);
        }
    }

    private Map<String, Object> payload(Call call, boolean test) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("event", "call.analysed");
        payload.put("test", test);
        payload.put("callId", call.getId());
        payload.put("agentId", call.getAgent().getId());
        payload.put("callerPhone", callerPhone(call));
        payload.put("collectedDetails", intakeNotes.notes(call, ""));
        payload.put("direction", call.getDirection());
        payload.put("outcome", call.getOutcome());
        payload.put("summary", call.getCallSummary());
        payload.put("sentiment", call.getSentiment());
        payload.put("intent", call.getIntent());
        payload.put("transcript", call.getTranscript());
        payload.put("recordingUrl", call.getRecordingUrl());
        payload.put("startedAt", call.getStartedAt());
        payload.put("endedAt", call.getEndedAt());
        return payload;
    }

    private String slackText(Call call) {
        return "%sCall %s\nAgent: %s\nCaller: %s\nOutcome: %s\nSentiment: %s\nSummary: %s".formatted(
                isTest(call) ? "[TEST] " : "", call.getId(), call.getAgent().getName(),
                value(call.getCallerNumber()), value(call.getOutcome()), value(call.getSentiment()),
                value(call.getCallSummary()));
    }

    private Map<String, Object> slackPayload(Call call) {
        var callUrl = dashboardBaseUrl + "/calls?call=" + call.getId();
        var actions = new java.util.ArrayList<Map<String, Object>>();
        actions.add(Map.of("type", "button", "text", Map.of("type", "plain_text", "text", "View transcript"),
                "url", callUrl, "action_id", "view_call"));
        if (call.getRecordingUrl() != null && !call.getRecordingUrl().isBlank()) {
            actions.add(Map.of("type", "button", "text", Map.of("type", "plain_text", "text", "Listen to recording"),
                    "url", call.getRecordingUrl(), "action_id", "listen_recording"));
        }
        var blocks = new java.util.ArrayList<Map<String, Object>>();
        blocks.add(Map.of("type", "header", "text", Map.of("type", "plain_text",
                "text", (isTest(call) ? "[TEST] " : "") + call.getAgent().getName() + " — " + value(call.getOutcome()))));
        blocks.add(Map.of("type", "section", "fields", List.of(
                Map.of("type", "mrkdwn", "text", "*Caller*\n" + value(call.getCallerNumber())),
                Map.of("type", "mrkdwn", "text", "*Sentiment*\n" + value(call.getSentiment())))));
        blocks.add(Map.of("type", "section", "text", Map.of("type", "mrkdwn",
                "text", "*Summary*\n" + value(call.getCallSummary()))));
        blocks.add(Map.of("type", "actions", "elements", actions));
        return Map.of("text", slackText(call), "blocks", blocks);
    }

    private String callerName(Call call) {
        return bookings.findFirstByCall_Id(call.getId()).map(booking -> booking.getCallerName())
                .filter(name -> name != null && !name.isBlank())
                .orElseGet(() -> intakeNotes.notes(call, "").getOrDefault("caller_name", "Sauti Caller"));
    }

    private String callerPhone(Call call) {
        var collected = intakeNotes.notes(call, "").get("caller_phone");
        return collected == null || collected.isBlank() ? value(call.getCallerNumber()) : collected;
    }

    /** The caller's number, or blank when none is known (never the "—" display placeholder). */
    private String knownCallerPhone(Call call) {
        var phone = callerPhone(call);
        return phone == null || phone.isBlank() || "—".equals(phone) ? "" : phone.trim();
    }

    private String[] splitName(String name) {
        var normalized = name == null ? "" : name.trim();
        if (normalized.isBlank()) return new String[]{"Sauti", "Caller"};
        var separator = normalized.lastIndexOf(' ');
        return separator < 0
                ? new String[]{"", normalized}
                : new String[]{normalized.substring(0, separator), normalized.substring(separator + 1)};
    }

    private String crmNote(Call call) {
        return """
                Summary: %s
                Outcome: %s
                Sentiment: %s
                Collected details: %s
                Transcript: %s/calls?call=%s
                Recording: %s
                """.formatted(value(call.getCallSummary()), value(call.getOutcome()), value(call.getSentiment()),
                intakeNotes.notes(call, ""), dashboardBaseUrl, call.getId(), value(call.getRecordingUrl()));
    }

    private static RuntimeException providerFailure(int statusCode, String message) {
        return PermanentDeliveryFailure.isPermanentStatus(statusCode)
                ? new PermanentDeliveryFailure(statusCode, message)
                : new ProviderException(statusCode, message);
    }

    private String trimProviderError(String body) {
        if (body == null) return "";
        return body.length() <= 500 ? body : body.substring(0, 500);
    }

    private Map<String, Object> map(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try { return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {}); }
        catch (Exception exception) { throw new IllegalStateException("Stored integration configuration is invalid"); }
    }
    private List<String> stringList(Object value) {
        if (value instanceof String text) {
            return java.util.Arrays.stream(text.split(",")).map(String::trim).filter(item -> !item.isBlank()).toList();
        }
        if (!(value instanceof List<?> values)) return List.of();
        return values.stream().map(String::valueOf).filter(item -> !item.isBlank()).toList();
    }
    private Object callValue(Call call, String column) {
        return switch (column) {
            case "callId" -> call.getId();
            case "agentId" -> call.getAgent().getId();
            case "callerPhone" -> callerPhone(call);
            case "direction" -> call.getDirection();
            case "outcome" -> value(call.getOutcome());
            case "summary" -> value(call.getCallSummary());
            case "sentiment" -> value(call.getSentiment());
            case "intent" -> value(call.getIntent());
            case "transcript" -> value(call.getTranscript());
            case "recordingUrl" -> value(call.getRecordingUrl());
            case "endedAt" -> value(call.getEndedAt());
            case "startedAt" -> value(call.getStartedAt());
            default -> throw new PermanentDeliveryFailure("Unsupported Google Sheets append column: " + column);
        };
    }
    private static String required(Map<String, Object> values, String key) {
        var value = values.get(key);
        if (value == null || String.valueOf(value).isBlank()) throw new PermanentDeliveryFailure(key + " is required");
        return String.valueOf(value);
    }
    private static String urlPart(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
    private static String providerLabel(String provider) {
        return switch (provider) {
            case "hubspot" -> "HubSpot";
            case "salesforce" -> "Salesforce";
            case "google_sheets" -> "Google Sheets";
            default -> provider;
        };
    }
    private static boolean isTest(Call call) { return "test".equals(call.getDirection()); }
    private String callTime(Call call) {
        if (call.getStartedAt() == null) return "Start time unavailable";
        var timezone = safeTimezone(call.getAgent().getTimezone());
        return call.getStartedAt().atZoneSameInstant(timezone).format(EMAIL_TIME);
    }
    private String duration(Integer seconds) {
        if (seconds == null || seconds <= 0) return "Under 1 minute";
        var minutes = seconds / 60;
        var remainder = seconds % 60;
        if (minutes == 0) return remainder + " seconds";
        if (remainder == 0) return minutes + (minutes == 1 ? " minute" : " minutes");
        return minutes + (minutes == 1 ? " minute " : " minutes ") + remainder + " seconds";
    }
    private ZoneId safeTimezone(String timezone) {
        try {
            return ZoneId.of(timezone == null || timezone.isBlank() ? "UTC" : timezone);
        } catch (RuntimeException ignored) {
            return ZoneId.of("UTC");
        }
    }
    private String displayValue(String value, String fallback) {
        if (value == null || value.isBlank()) return fallback;
        return value.replace('_', ' ');
    }
    private static String value(Object value) { return value == null ? "—" : String.valueOf(value); }
    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private static final class ProviderException extends RuntimeException {
        private final int statusCode;
        private ProviderException(int statusCode, String message) { super(message); this.statusCode = statusCode; }
    }
    private record JsonResponse(int statusCode, com.fasterxml.jackson.databind.JsonNode body) {}
}
