package com.sauti.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sauti.agent.Agent;
import com.sauti.agent.AgentRepository;
import com.sauti.auth.application.AuthRateLimitService;
import com.sauti.call.Call;
import com.sauti.call.CallPipelineService;
import com.sauti.call.CallRepository;
import com.sauti.call.CallTransferService;
import com.sauti.testsupport.TestAccounts;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * FR10 phase 1: the business hears about missed calls, transfers that didn't connect and after-hours calls.
 * Not transactional, because the alerts are raised once each call change commits.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CallAlertFlowTest {
    @Autowired MockMvc mvc;
    @Autowired TestAccounts accounts;
    @Autowired ObjectMapper json;
    @Autowired AgentRepository agents;
    @Autowired CallRepository calls;
    @Autowired CallPipelineService pipeline;
    @Autowired CallTransferService transfers;
    @Autowired CallAlertRepository alerts;
    @Autowired WorkspaceNotificationRepository notifications;
    @MockitoBean AuthRateLimitService rateLimits;

    @Test
    void aMissedCallReachesTheBellAndQueuesOneEmailToTheOwner() throws Exception {
        var owner = owner("Missed Clinic");
        var agent = agent(owner);
        var sid = "v3:missed-" + UUID.randomUUID();

        var call = pipeline.recordUnansweredInboundCall(agent, sid, "+254711111111", "agent_unavailable");
        // A replayed ring for the same call doesn't alert twice.
        pipeline.recordUnansweredInboundCall(agent, sid, "+254711111111", "agent_unavailable");

        assertThat(alerts.findAllByCallId(call.getId())).singleElement().satisfies(alert -> {
            assertThat(alert.getKind()).isEqualTo("missed");
            assertThat(alert.getReason()).isEqualTo("agent_unavailable");
            assertThat(alert.getStatus()).isEqualTo("pending");
            assertThat(alert.getRecipientEmail()).isEqualTo(owner.email());
        });
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(owner.workspaceId()))
                .singleElement().satisfies(notification -> {
                    assertThat(notification.getType()).isEqualTo("call.missed");
                    assertThat(notification.getTitle()).isEqualTo("Missed call from +254711111111");
                    assertThat(notification.getMessage()).contains("Front desk couldn't start", "Call them back");
                    assertThat(notification.getHref()).isEqualTo("/calls?call=" + call.getId());
                    assertThat(notification.getResourceId()).isEqualTo(call.getId());
                });
    }

    @Test
    void callsTurnedAwayForTheSameWorkspaceWideReasonAreEmailedOnceADay() throws Exception {
        var owner = owner("Paused Clinic");
        var agent = agent(owner);

        var first = pipeline.recordUnansweredInboundCall(agent, "v3:paused-" + UUID.randomUUID(), "+254700000001", "billing_blocked");
        var second = pipeline.recordUnansweredInboundCall(agent, "v3:paused-" + UUID.randomUUID(), "+254700000002", "billing_blocked");

        assertThat(alerts.findAllByCallId(first.getId())).extracting(CallAlert::getStatus).containsExactly("pending");
        assertThat(alerts.findAllByCallId(second.getId())).extracting(CallAlert::getStatus).containsExactly("no_email");
        // Every turned-away caller is still listed, so each can be called back.
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(owner.workspaceId()))
                .hasSize(2)
                .allSatisfy(notification -> assertThat(notification.getMessage()).contains("calls are paused on your plan"));
    }

    @Test
    void theSwitchesTurnEachChannelOffAndOlderClientsLeaveThemAlone() throws Exception {
        var owner = owner("Switch Clinic");
        var agent = agent(owner);

        mvc.perform(get(owner.path("/tenant/notification-preferences")).header("Authorization", owner.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consoleMissedCallAlertsEnabled").value(true))
                .andExpect(jsonPath("$.emailMissedCallAlertsEnabled").value(true))
                .andExpect(jsonPath("$.consoleTransferAlertsEnabled").value(true))
                .andExpect(jsonPath("$.emailTransferAlertsEnabled").value(true))
                .andExpect(jsonPath("$.consoleAfterHoursAlertsEnabled").value(true))
                .andExpect(jsonPath("$.alertEmail").value(owner.email()));

        preferences(owner, """
                {"consoleBookingNotificationsEnabled":true,"emailBookingNotificationsEnabled":true,
                 "consoleMissedCallAlertsEnabled":true,"emailMissedCallAlertsEnabled":false}
                """)
                .andExpect(jsonPath("$.emailMissedCallAlertsEnabled").value(false))
                .andExpect(jsonPath("$.emailTransferAlertsEnabled").value(true));
        var bellOnly = pipeline.recordUnansweredInboundCall(agent, "v3:switch-" + UUID.randomUUID(), "+254700000003", "not_handled");
        assertThat(alerts.findAllByCallId(bellOnly.getId())).extracting(CallAlert::getStatus).containsExactly("no_email");

        // A client that only knows the booking switches doesn't reset the call alert switches.
        preferences(owner, """
                {"consoleBookingNotificationsEnabled":false,"emailBookingNotificationsEnabled":true}
                """)
                .andExpect(jsonPath("$.consoleBookingNotificationsEnabled").value(false))
                .andExpect(jsonPath("$.emailMissedCallAlertsEnabled").value(false))
                .andExpect(jsonPath("$.consoleMissedCallAlertsEnabled").value(true));

        preferences(owner, """
                {"consoleBookingNotificationsEnabled":true,"emailBookingNotificationsEnabled":true,
                 "consoleMissedCallAlertsEnabled":false}
                """);
        var silent = pipeline.recordUnansweredInboundCall(agent, "v3:switch-" + UUID.randomUUID(), "+254700000004", "not_handled");
        assertThat(alerts.findAllByCallId(silent.getId())).isEmpty();
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(owner.workspaceId())).hasSize(1);
    }

    @Test
    void aTransferNobodyAnsweredTellsTheTeamToCallBack() throws Exception {
        var owner = owner("Transfer Clinic");
        var agent = agent(owner);
        var call = new Call(agent.getTenant(), agent, "v3:transfer-" + UUID.randomUUID(), "+254700000005", "inbound");
        call.requestTransfer("+254799999999");
        calls.saveAndFlush(call);

        transfers.handleDialResult(call.getId(), "no-answer", "leg-1");
        // The leg's hang-up arrives too: still one alert.
        transfers.handleDialResult(call.getId(), "failed", "leg-1");

        assertThat(alerts.findAllByCallId(call.getId())).singleElement().satisfies(alert -> {
            assertThat(alert.getKind()).isEqualTo("transfer_failed");
            assertThat(alert.getReason()).isEqualTo("no_answer");
            assertThat(alert.getStatus()).isEqualTo("pending");
        });
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(owner.workspaceId()))
                .singleElement().satisfies(notification -> {
                    assertThat(notification.getType()).isEqualTo("call.transfer_failed");
                    assertThat(notification.getTitle()).isEqualTo("Transfer didn't connect");
                    assertThat(notification.getMessage())
                            .isEqualTo("+254700000005 asked Front desk for a person, but nobody answered. Call them back.");
                });
    }

    @Test
    void aConnectedTransferRaisesNothing() throws Exception {
        var owner = owner("Connected Clinic");
        var agent = agent(owner);
        var call = new Call(agent.getTenant(), agent, "v3:connected-" + UUID.randomUUID(), "+254700000006", "inbound");
        call.requestTransfer("+254799999999");
        calls.saveAndFlush(call);

        transfers.handleDialResult(call.getId(), "answered", "leg-1");
        transfers.handleDialResult(call.getId(), "failed", "leg-1"); // the team member hangs up later

        assertThat(alerts.findAllByCallId(call.getId())).isEmpty();
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(owner.workspaceId())).isEmpty();
    }

    @Test
    void anAfterHoursMessageReachesTheBellButIsNotEmailed() throws Exception {
        var owner = owner("Night Clinic");
        var agent = agent(owner);
        agent.configureAvailability(agent.getOperatingHours(), "take_message", null);
        agents.saveAndFlush(agent);
        var call = new Call(agent.getTenant(), agent, "v3:night-" + UUID.randomUUID(), "+254700000007", "inbound");
        call.markAfterHours();
        calls.saveAndFlush(call);

        pipeline.completeActiveCall(call.getTwilioCallSid(), "completed");
        pipeline.completeActiveCall(call.getTwilioCallSid(), "completed");

        assertThat(alerts.findAllByCallId(call.getId())).singleElement().satisfies(alert -> {
            assertThat(alert.getKind()).isEqualTo("after_hours");
            assertThat(alert.getReason()).isEqualTo("take_message");
            assertThat(alert.getStatus()).isEqualTo("no_email");
            assertThat(alert.getRecipientEmail()).isNull();
        });
        assertThat(notifications.findTop50ByTenant_IdOrderByCreatedAtDesc(owner.workspaceId()))
                .singleElement().satisfies(notification -> {
                    assertThat(notification.getType()).isEqualTo("call.after_hours");
                    assertThat(notification.getTitle()).isEqualTo("After-hours call from +254700000007");
                    assertThat(notification.getMessage()).isEqualTo("Front desk took a message. Open the call to read it.");
                });
    }

    @Test
    void anAgentThatAnswersNormallyAfterHoursRaisesNothing() throws Exception {
        var owner = owner("Late Clinic");
        var agent = agent(owner); // after-hours behaviour "answer" by default
        var call = new Call(agent.getTenant(), agent, "v3:late-" + UUID.randomUUID(), "+254700000008", "inbound");
        call.markAfterHours();
        calls.saveAndFlush(call);

        pipeline.completeActiveCall(call.getTwilioCallSid(), "completed");

        assertThat(alerts.findAllByCallId(call.getId())).isEmpty();
    }

    private org.springframework.test.web.servlet.ResultActions preferences(TestAccounts.Member owner, String body) throws Exception {
        return mvc.perform(put(owner.path("/tenant/notification-preferences")).header("Authorization", owner.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private TestAccounts.Member owner(String name) {
        return accounts.owner(name, "alerts-" + System.nanoTime() + "@example.com", "KE");
    }

    private Agent agent(TestAccounts.Member owner) throws Exception {
        var created = mvc.perform(post(owner.path("/agents/setup")).header("Authorization", owner.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"agent":{"name":"Front desk","greetingMessage":"Hello.",
                                  "systemPrompt":"You answer the phone.","defaultLanguage":"en","supportedLanguages":["en"]}}
                                """))
                .andExpect(status().isCreated()).andReturn();
        var id = UUID.fromString(json.readTree(created.getResponse().getContentAsString()).path("id").asText());
        return agents.findById(id).orElseThrow();
    }
}
