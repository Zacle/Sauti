package com.sauti.api;

import com.sauti.auth.AuthenticatedUser;
import com.sauti.integration.IntegrationCatalog;
import com.sauti.integration.IntegrationService;
import com.sauti.integration.IntegrationDisconnectionService;
import com.sauti.integration.IntegrationService.BindingRequest;
import com.sauti.integration.IntegrationService.BindingResponse;
import com.sauti.integration.IntegrationService.ConnectionRequest;
import com.sauti.integration.IntegrationService.ConnectionResponse;
import com.sauti.integration.IntegrationService.DeliveryResponse;
import com.sauti.integration.ProviderOAuthService;
import com.sauti.integration.GoogleSheetsApiClient;
import com.sauti.integration.WhatsAppEmbeddedSignupService;
import com.sauti.calendar.GoogleCalendarIntegrationService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class IntegrationController {
    private final IntegrationCatalog catalog;
    private final IntegrationService service;
    private final ProviderOAuthService oauth;
    private final WhatsAppEmbeddedSignupService whatsappSignup;
    private final String dashboardBaseUrl;
    private final GoogleCalendarIntegrationService googleCalendar;
    private final GoogleSheetsApiClient googleSheets;
    private final IntegrationDisconnectionService disconnections;

    public IntegrationController(IntegrationCatalog catalog, IntegrationService service,
                                 ProviderOAuthService oauth,
                                 WhatsAppEmbeddedSignupService whatsappSignup,
                                 GoogleCalendarIntegrationService googleCalendar,
                                 GoogleSheetsApiClient googleSheets,
                                 IntegrationDisconnectionService disconnections,
                                 @Value("${sauti.dashboard.base-url}") String dashboardBaseUrl) {
        this.catalog = catalog;
        this.service = service;
        this.oauth = oauth;
        this.whatsappSignup = whatsappSignup;
        this.googleCalendar = googleCalendar;
        this.googleSheets = googleSheets;
        this.disconnections = disconnections;
        this.dashboardBaseUrl = dashboardBaseUrl;
    }

    @GetMapping("/integrations/catalog")
    List<CatalogEntryResponse> catalog() {
        return catalog.all().stream().map(entry -> new CatalogEntryResponse(
                entry.provider(), entry.name(), entry.category(), entry.description(),
                entry.duringCall(), entry.postCall(), entry.requiresConnection(),
                entry.configurationFields(), entry.credentialFields(),
                !java.util.Set.of("google_sheets", "hubspot", "salesforce", "calendly").contains(entry.provider())
                        || oauth.configured(entry.provider())
        )).toList();
    }

    @GetMapping("/integrations/connections")
    List<ConnectionResponse> connections(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listConnections(user.tenantId());
    }

    @PostMapping("/integrations/connections")
    @ResponseStatus(HttpStatus.CREATED)
    ConnectionResponse connect(@AuthenticationPrincipal AuthenticatedUser user,
                               @RequestBody ConnectionRequest request) {
        return service.create(user.tenantId(), request);
    }

    @PatchMapping("/integrations/connections/{id}")
    ConnectionResponse update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                              @RequestBody ConnectionRequest request) {
        return service.update(user.tenantId(), id, request);
    }

    @DeleteMapping("/integrations/connections/{id}")
    IntegrationDisconnectionService.DisconnectResult disconnect(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        return disconnections.disconnect(user.tenantId(), id);
    }

    @PostMapping("/integrations/connections/{id}/test")
    ConnectionResponse test(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                            @RequestParam(required = false) UUID agentId) {
        var provider = service.connectionProvider(user.tenantId(), id);
        if ("google_sheets".equals(provider)) {
            if (agentId == null) throw new IllegalArgumentException("agentId is required to test Google Sheets");
            return service.test(user.tenantId(), id, () -> {
                var runtime = service.runtime(user.tenantId(), agentId, "google_sheets");
                googleSheets.test(
                        user.tenantId(),
                        agentId,
                        String.valueOf(runtime.configuration().getOrDefault("spreadsheetId", "")),
                        String.valueOf(runtime.configuration().getOrDefault("range", ""))
                );
            });
        }
        if ("google_calendar".equals(provider)) {
            if (agentId == null) throw new IllegalArgumentException("agentId is required to test Google Calendar");
            return service.test(user.tenantId(), id, () -> googleCalendar.test(user.tenantId(), agentId));
        }
        return service.test(user.tenantId(), id);
    }

    @PostMapping("/agents/{agentId}/integrations/google-sheets/initialize")
    GoogleSheetsApiClient.InitializationResult initializeGoogleSheets(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID agentId
    ) {
        try {
            var runtime = service.runtime(user.tenantId(), agentId, "google_sheets");
            return googleSheets.initialize(
                    user.tenantId(),
                    agentId,
                    String.valueOf(runtime.configuration().getOrDefault("spreadsheetId", ""))
            );
        } catch (IllegalStateException exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage());
        }
    }

    @GetMapping("/agents/{agentId}/integrations")
    List<BindingResponse> bindings(@AuthenticationPrincipal AuthenticatedUser user,
                                   @PathVariable UUID agentId) {
        return service.listBindings(user.tenantId(), agentId);
    }

    @PutMapping("/agents/{agentId}/integrations")
    BindingResponse configure(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID agentId,
                              @RequestBody BindingRequest request) {
        return service.configure(user.tenantId(), agentId, request);
    }

    @GetMapping("/integration-deliveries")
    List<DeliveryResponse> deliveries(@AuthenticationPrincipal AuthenticatedUser user,
                                      @RequestParam(required = false) UUID callId) {
        return callId == null
                ? service.listDeliveries(user.tenantId())
                : service.listDeliveriesForCall(user.tenantId(), callId);
    }

    @PostMapping("/integration-deliveries/{id}/retry")
    DeliveryResponse retryDelivery(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return service.retryDelivery(user.tenantId(), id);
    }

    @GetMapping("/integrations/whatsapp/embedded-signup/config")
    WhatsAppEmbeddedSignupService.SignupConfiguration whatsappSignupConfiguration() {
        return whatsappSignup.configuration();
    }

    @PostMapping("/integrations/whatsapp/embedded-signup/complete")
    WhatsAppEmbeddedSignupService.ConnectionResult completeWhatsAppSignup(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody WhatsAppEmbeddedSignupService.CompleteRequest request
    ) {
        return whatsappSignup.complete(user.tenantId(), request);
    }

    @GetMapping("/integrations/connections/{id}/whatsapp/templates")
    List<WhatsAppEmbeddedSignupService.TemplateOption> whatsappTemplates(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        return whatsappSignup.templates(user.tenantId(), id);
    }

    @GetMapping("/integrations/{provider}/authorize")
    java.util.Map<String, Object> authorize(@AuthenticationPrincipal AuthenticatedUser user,
                                            @PathVariable String provider,
                                            @RequestParam UUID agentId) {
        return java.util.Map.of("authorizationUrl", oauth.authorizationUrl(user.tenantId(), agentId, provider));
    }

    @GetMapping("/integrations/{provider}/callback")
    RedirectView callback(@PathVariable String provider,
                          @RequestParam(required = false) String code,
                          @RequestParam(required = false) String state,
                          @RequestParam(required = false) String error) {
        if (error != null || code == null || state == null) {
            return new RedirectView(dashboardBaseUrl + "/dashboard/integrations?oauth=cancelled&provider=" + provider);
        }
        try {
            var agentId = oauth.complete(provider, code, state);
            return new RedirectView(dashboardBaseUrl + "/dashboard/integrations?agentId=" + agentId
                    + "&oauth=connected&provider=" + provider);
        } catch (RuntimeException exception) {
            return new RedirectView(dashboardBaseUrl + "/dashboard/integrations?oauth=failed&provider=" + provider);
        }
    }

    record CatalogEntryResponse(
            String provider,
            String name,
            String category,
            String description,
            boolean duringCall,
            boolean postCall,
            boolean requiresConnection,
            List<String> configurationFields,
            List<String> credentialFields,
            boolean authorizationConfigured
    ) {}
}
