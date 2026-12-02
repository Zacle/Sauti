package com.sauti.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sauti.agent.AgentRepository;
import com.sauti.agent.AgentVariableService;
import com.sauti.billing.CommunicationUsageMeteringService;
import com.sauti.call.Call;
import com.sauti.call.CallIntakeNoteService;
import com.sauti.call.CallRepository;
import com.sauti.calendar.BookingRepository;
import com.sauti.tool.AgentToolRepository;
import com.sauti.tool.CalendarCredentialRepository;
import com.sauti.tool.CredentialEncryption;
import com.sauti.tool.WebhookDestinationValidator;
import com.sauti.webhook.WebhookDeliveryService;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityNotFoundException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.thymeleaf.TemplateEngine;

/** FR8 phase 1: post-call deliveries authenticate, stop on refusals, and can be sent again. */
class PostCallDeliveryOutcomeTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    // --- the delivery record -------------------------------------------------------------------

    @Test
    void aRefusedDeliveryFailsAtOnceInsteadOfUsingUpItsAttempts() {
        var delivery = delivery("custom_webhook");

        delivery.failedPermanently(401, "Provider returned HTTP 401");

        assertThat(delivery.getStatus()).isEqualTo("failed");
        assertThat(delivery.getAttempts()).isEqualTo(1);
        assertThat(delivery.getResponseCode()).isEqualTo(401);
    }

    @Test
    void aFailedDeliveryCanBeSentAgainWithFreshAttempts() {
        var delivery = delivery("slack");
        for (int i = 0; i < IntegrationDelivery.MAX_ATTEMPTS; i++) delivery.retry(503, "Provider returned HTTP 503");
        assertThat(delivery.getStatus()).isEqualTo("failed");

        delivery.requeue();

        assertThat(delivery.getStatus()).isEqualTo("pending");
        assertThat(delivery.getAttempts()).isZero();
        assertThat(delivery.getLastError()).isNull();
        assertThat(delivery.getNextAttemptAt()).isNotNull();
    }

    @Test
    void onlyAFailedDeliveryCanBeSentAgain() {
        var delivery = delivery("slack");
        delivery.delivered(200);

        assertThatThrownBy(delivery::requeue).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void timeoutsAndRateLimitsAreStillRetriedButOtherRefusalsAreNot() {
        assertThat(PermanentDeliveryFailure.isPermanentStatus(400)).isTrue();
        assertThat(PermanentDeliveryFailure.isPermanentStatus(401)).isTrue();
        assertThat(PermanentDeliveryFailure.isPermanentStatus(404)).isTrue();
        assertThat(PermanentDeliveryFailure.isPermanentStatus(408)).isFalse();
        assertThat(PermanentDeliveryFailure.isPermanentStatus(429)).isFalse();
        assertThat(PermanentDeliveryFailure.isPermanentStatus(500)).isFalse();
        assertThat(PermanentDeliveryFailure.isPermanentStatus(503)).isFalse();
    }

    // --- custom webhook authentication ----------------------------------------------------------

    @Test
    void webhookAuthUsesTheChosenType() {
        var body = "{\"event\":\"call.analysed\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(CustomWebhookAuth.headers(Map.of("authType", "bearer"), Map.of("authToken", "t0k"), body))
                .containsEntry("Authorization", "Bearer t0k");
        assertThat(CustomWebhookAuth.headers(Map.of("authType", "api_key"), Map.of("apiKey", "k3y"), body))
                .containsEntry("X-API-Key", "k3y");
        assertThat(CustomWebhookAuth.headers(Map.of("authType", "hmac"), Map.of("hmacSecret", "s3cret"), body))
                .containsEntry("X-Sauti-Signature", "sha256=" + hmac("s3cret", body));
        assertThat(CustomWebhookAuth.headers(Map.of("authType", "none"), Map.of(), body)).isEmpty();
        assertThat(CustomWebhookAuth.headers(Map.of(), Map.of(), body)).isEmpty();
    }

    @Test
    void aMissingWebhookSecretIsAPermanentFailureNotAnEmptyHeader() {
        assertThatThrownBy(() -> CustomWebhookAuth.headers(Map.of("authType", "bearer"), Map.of(), new byte[0]))
                .isInstanceOf(PermanentDeliveryFailure.class)
                .hasMessageContaining("authToken");
    }

    @Test
    void thePostCallWebhookIsSignedOverTheExactBodySent() throws Exception {
        var received = new AtomicReference<String>();
        var signature = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            signature.set(exchange.getRequestHeaders().getFirst("X-Sauti-Signature"));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            var fixture = new Fixture("custom_webhook",
                    "{\"webhookUrl\":\"http://127.0.0.1:" + server.getAddress().getPort() + "/hook\",\"authType\":\"hmac\"}",
                    Map.of("hmacSecret", "s3cret"));

            fixture.service.deliverDue();

            assertThat(fixture.delivery.getStatus()).as("%s", fixture.delivery.getLastError()).isEqualTo("delivered");
            assertThat(received.get()).contains("call.analysed");
            assertThat(signature.get())
                    .isEqualTo("sha256=" + hmac("s3cret", received.get().getBytes(StandardCharsets.UTF_8)));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aWebhookThatRejectsTheTokenFailsOnceAndStops() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        try {
            var fixture = new Fixture("custom_webhook",
                    "{\"webhookUrl\":\"http://127.0.0.1:" + server.getAddress().getPort() + "/hook\",\"authType\":\"bearer\"}",
                    Map.of("authToken", "wrong"));

            fixture.service.deliverDue();

            assertThat(fixture.delivery.getStatus()).as("%s", fixture.delivery.getLastError()).isEqualTo("failed");
            assertThat(fixture.delivery.getAttempts()).isEqualTo(1);
            assertThat(fixture.delivery.getResponseCode()).isEqualTo(401);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aServerErrorIsStillRetried() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try {
            var fixture = new Fixture("custom_webhook",
                    "{\"webhookUrl\":\"http://127.0.0.1:" + server.getAddress().getPort() + "/hook\"}", Map.of());

            fixture.service.deliverDue();

            assertThat(fixture.delivery.getStatus()).as("%s", fixture.delivery.getLastError()).isEqualTo("retrying");
            assertThat(fixture.delivery.getResponseCode()).as("%s", fixture.delivery.getLastError()).isEqualTo(503);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aDisconnectedIntegrationFailsWithAPlainReason() {
        var fixture = new Fixture("slack", null, Map.of());
        when(fixture.connections.findById(any())).thenReturn(Optional.empty());

        fixture.service.deliverDue();

        assertThat(fixture.delivery.getStatus()).as("%s", fixture.delivery.getLastError()).isEqualTo("failed");
        assertThat(fixture.delivery.getAttempts()).isEqualTo(1);
        assertThat(fixture.delivery.getLastError()).contains("disconnected");
    }

    @Test
    void aDeliveryThatStopsRaisesTheFailureAlertButARetryDoesNot() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(exchange.getRequestURI().getQuery() == null ? 401 : 503, -1);
            exchange.close();
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
            var refused = new Fixture("custom_webhook", "{\"webhookUrl\":\"" + url + "\"}", Map.of());
            refused.service.deliverDue();
            verify(refused.failureAlerts).deliveryFailed(refused.delivery.getId());

            var busy = new Fixture("custom_webhook", "{\"webhookUrl\":\"" + url + "?busy\"}", Map.of());
            busy.service.deliverDue();
            verify(busy.failureAlerts, never()).deliveryFailed(any());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aTestCallIsNotWrittenToCrmsOrSheets() {
        for (var provider : List.of("hubspot", "salesforce", "google_sheets")) {
            var fixture = new Fixture(provider, "{}", Map.of());
            when(fixture.call.getDirection()).thenReturn("test");

            fixture.service.deliverDue();

            assertThat(fixture.delivery.getStatus()).as(provider).isEqualTo("skipped");
            assertThat(fixture.delivery.getLastError()).startsWith("Test call: not written to");
            verify(fixture.failureAlerts, never()).deliveryFailed(any());
        }
    }

    @Test
    void aTestCallStillNotifiesTheTeam() throws Exception {
        var received = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            var fixture = new Fixture("custom_webhook",
                    "{\"webhookUrl\":\"http://127.0.0.1:" + server.getAddress().getPort() + "/hook\"}", Map.of());
            when(fixture.call.getDirection()).thenReturn("test");

            fixture.service.deliverDue();

            assertThat(fixture.delivery.getStatus()).isEqualTo("delivered");
            assertThat(received.get()).contains("\"test\":true");
        } finally {
            server.stop(0);
        }
    }

    // --- Salesforce composite answers -----------------------------------------------------------

    @Test
    void aSalesforceCompositeWithEveryStepSavedIsDelivered() throws Exception {
        PostCallIntegrationService.requireCompositeSuccess(objectMapper.readTree("""
                {"compositeResponse":[
                  {"referenceId":"contact","httpStatusCode":201,"body":{"id":"003"}},
                  {"referenceId":"callNote","httpStatusCode":201,"body":{"id":"00T"}}]}
                """));
    }

    @Test
    void aSalesforceStepThatFailedInsideA200IsAFailedDelivery() throws Exception {
        var body = objectMapper.readTree("""
                {"compositeResponse":[
                  {"referenceId":"contact","httpStatusCode":400,
                   "body":[{"errorCode":"PROCESSING_HALTED","message":"halted"}]},
                  {"referenceId":"callNote","httpStatusCode":400,
                   "body":[{"errorCode":"FIELD_INTEGRITY_EXCEPTION","message":"Subject: bad value"}]}]}
                """);

        assertThatThrownBy(() -> PostCallIntegrationService.requireCompositeSuccess(body))
                .isInstanceOf(PermanentDeliveryFailure.class)
                .hasMessageContaining("call note")
                .hasMessageContaining("Subject: bad value");
    }

    @Test
    void aSalesforceServerErrorInsideACompositeIsRetried() throws Exception {
        var body = objectMapper.readTree("""
                {"compositeResponse":[{"referenceId":"contact","httpStatusCode":503,"body":[]}]}
                """);

        assertThatThrownBy(() -> PostCallIntegrationService.requireCompositeSuccess(body))
                .isNotInstanceOf(PermanentDeliveryFailure.class)
                .hasMessageContaining("contact");
    }

    // --- the retry endpoint's service -----------------------------------------------------------

    @Test
    void retryingIsScopedToTheWorkspaceAndOnlyForFailedDeliveries() {
        var deliveries = mock(IntegrationDeliveryRepository.class);
        var service = new IntegrationService(objectMapper, mock(CredentialEncryption.class), new IntegrationCatalog(),
                mock(IntegrationConnectionRepository.class), mock(AgentIntegrationRepository.class), deliveries,
                mock(AgentRepository.class), mock(AgentToolRepository.class),
                mock(CalendarCredentialRepository.class), mock(AgentVariableService.class),
                mock(WebhookDestinationValidator.class));
        var failed = delivery("hubspot");
        failed.failedPermanently(401, "expired");
        var delivered = delivery("hubspot");
        delivered.delivered(201);
        var otherWorkspace = UUID.randomUUID();
        when(deliveries.findByIdAndTenantId(failed.getId(), failed.getTenantId())).thenReturn(Optional.of(failed));
        when(deliveries.findByIdAndTenantId(delivered.getId(), delivered.getTenantId())).thenReturn(Optional.of(delivered));
        when(deliveries.findByIdAndTenantId(failed.getId(), otherWorkspace)).thenReturn(Optional.empty());
        when(deliveries.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> service.retryDelivery(otherWorkspace, failed.getId()))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.retryDelivery(delivered.getTenantId(), delivered.getId()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(deliveries, never()).save(delivered);

        var response = service.retryDelivery(failed.getTenantId(), failed.getId());

        assertThat(response.status()).isEqualTo("pending");
        assertThat(response.attempts()).isZero();
        assertThat(response.maxAttempts()).isEqualTo(IntegrationDelivery.MAX_ATTEMPTS);
        assertThat(response.nextAttemptAt()).isNotNull();
    }

    // --- helpers -------------------------------------------------------------------------------

    private static IntegrationDelivery delivery(String provider) {
        var tenantId = UUID.randomUUID();
        return new IntegrationDelivery(new PostCallJob(tenantId, UUID.randomUUID(), false),
                new AgentIntegration(tenantId, UUID.randomUUID(), provider));
    }

    private static String hmac(String secret, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** One due delivery for one call, with the integration's connection and decrypted credentials. */
    private final class Fixture {
        final IntegrationDelivery delivery;
        final IntegrationConnectionRepository connections = mock(IntegrationConnectionRepository.class);
        final PostCallIntegrationService service;
        final Call call = mock(Call.class, RETURNS_DEEP_STUBS);
        final IntegrationFailureAlertService failureAlerts = mock(IntegrationFailureAlertService.class);

        Fixture(String provider, String connectionConfiguration, Map<String, Object> credentials) {
            var tenantId = UUID.randomUUID();
            var binding = new AgentIntegration(tenantId, UUID.randomUUID(), provider);
            var connection = new IntegrationConnection(tenantId, provider, provider, "encrypted", connectionConfiguration);
            binding.configure(true, connection.getId(), "{}");
            delivery = new IntegrationDelivery(new PostCallJob(tenantId, UUID.randomUUID(), false), binding);

            var deliveries = mock(IntegrationDeliveryRepository.class);
            when(deliveries.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAt(any(), any()))
                    .thenReturn(List.of(delivery));
            when(deliveries.findById(delivery.getId())).thenReturn(Optional.of(delivery));
            var bindings = mock(AgentIntegrationRepository.class);
            when(bindings.findById(binding.getId())).thenReturn(Optional.of(binding));
            when(connections.findById(connection.getId())).thenReturn(Optional.of(connection));
            when(call.getId()).thenReturn(delivery.getCallId());
            when(call.getDirection()).thenReturn("inbound");
            when(call.getAgent().getId()).thenReturn(UUID.randomUUID());
            when(call.getStartedAt()).thenReturn(null);
            when(call.getEndedAt()).thenReturn(null);
            var calls = mock(CallRepository.class);
            when(calls.findById(delivery.getCallId())).thenReturn(Optional.of(call));
            var integrationService = mock(IntegrationService.class);
            when(integrationService.credentials(connection)).thenReturn(credentials);
            var transactionManager = mock(PlatformTransactionManager.class);
            when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

            service = new PostCallIntegrationService(
                    mock(PostCallJobRepository.class), deliveries, bindings, connections, calls,
                    mock(BookingRepository.class), mock(WhatsAppTemplateParameterMapper.class),
                    mock(CallIntakeNoteService.class), integrationService, mock(ProviderOAuthService.class),
                    mock(GoogleSheetsApiClient.class), mock(GoogleSheetsCustomerSyncService.class),
                    objectMapper, mock(JavaMailSender.class), mock(TemplateEngine.class),
                    mock(WebhookDestinationValidator.class), mock(WebhookDeliveryService.class),
                    mock(CommunicationUsageMeteringService.class), mock(com.sauti.billing.BillingAccessPolicy.class), failureAlerts,
                    transactionManager,
                    "noreply@example.com", "https://graph.example.com", "https://app.example.com");
        }
    }
}
