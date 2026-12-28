package com.shiprule.config;

import com.shiprule.admin.AdminModelAdvice;
import com.shiprule.admin.AdminOutboxController;
import com.shiprule.admin.AdminRuleController;
import com.shiprule.audit.outbox.OutboxEvent;
import com.shiprule.audit.outbox.OutboxOperationsService;
import com.shiprule.audit.outbox.OutboxSummary;
import com.shiprule.clerk.ClerkController;
import com.shiprule.clerk.ClerkIntakeService;
import com.shiprule.clerk.ClerkQuoteService;
import com.shiprule.clerk.ClerkSessionPreviewStore;
import com.shiprule.error.GlobalExceptionHandler;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.ScreeningStatus;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.pricing.RateComparisonResult;
import com.shiprule.pricing.rest.RateComparisonController;
import com.shiprule.pricing.rest.RateQuoteController;
import com.shiprule.review.ManualReviewService;
import com.shiprule.rules.RateRule;
import com.shiprule.rules.RateRuleService;
import com.shiprule.rules.RateRuleSimulationService;
import com.shiprule.shipment.ShipmentController;
import com.shiprule.shipment.ShipmentNormalizationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                RateQuoteController.class,
                RateComparisonController.class,
                ShipmentController.class,
                AdminRuleController.class,
                AdminOutboxController.class,
                ClerkController.class,
                LoginController.class
        },
        properties = {
                "shiprule.admin.password=test-only-admin-secret",
                "shiprule.clerk.username=clerk",
                "shiprule.clerk.password=test-only-clerk-secret"
        }
)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, BrowserModelAdvice.class, AdminModelAdvice.class, MoneyFormatter.class, PolicyScreener.class})
@ActiveProfiles("test")
class SecurityConfigTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private PricingService pricingService;

    @MockitoBean
    private ShipmentNormalizationService shipmentNormalizationService;

    @MockitoBean
    private RateRuleService rateRuleService;

    @MockitoBean
    private RateRuleSimulationService rateRuleSimulationService;

    @MockitoBean
    private ManualReviewService manualReviewService;

    @MockitoBean
    private OutboxOperationsService outboxOperationsService;

    @MockitoBean
    private ClerkIntakeService clerkIntakeService;

    @MockitoBean
    private ClerkQuoteService clerkQuoteService;

    @MockitoBean
    private ClerkSessionPreviewStore clerkSessionPreviewStore;

    @Test
    void rejectsUnauthenticatedRateQuoteCompareAndSoapRequests() throws Exception {
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":8,\"originZip\":\"10001\",\"destinationZip\":\"90001\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/rates/compare")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"weightOz\":8,\"originZip\":\"10001\",\"destinationZip\":\"90001\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/ws")
                        .contentType(MediaType.TEXT_XML)
                        .content("<Envelope/>"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesJwtScopesOnRateQuotesAndComparison() throws Exception {
        when(pricingService.calculateQuote(any())).thenReturn(new QuoteResponse(
                UUID.randomUUID(), "GROUND_ADVANTAGE", 8, 8, null, false, 8, 500L, 200L, 350L, 1050L, "USD", 0L
        ));
        when(pricingService.compareRates(any(), any(), any(), any(), any()))
                .thenReturn(new RateComparisonResult("10001", "90001", 8, null, 8, "USD", ScreeningStatus.NOT_SCREENED, List.of()));

        String payload = "{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":8,\"originZip\":\"10001\",\"destinationZip\":\"90001\"}";
        String comparePayload = "{\"weightOz\":8,\"originZip\":\"10001\",\"destinationZip\":\"90001\"}";

        mockMvc.perform(post("/api/v1/rates/quote")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_shipments:write")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/rates/quote")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_rates:read")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/rates/compare")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_shipments:write")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(comparePayload))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/rates/compare")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_rates:read")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(comparePayload))
                .andExpect(status().isOk());
    }

    @Test
    void enforcesRoleAdminCsrfAndStrictCspAcrossAdminRulesOutboxAndClerk() throws Exception {
        RateRule saved = new RateRule();
        saved.setId(1L);
        saved.setServiceCode("GROUND_ADVANTAGE");
        saved.setVersion(1L);
        when(rateRuleService.updateRuleWithChangeStatus(eq(1L), any()))
                .thenReturn(new RateRuleService.RuleUpdateResult(saved, true));
        when(outboxOperationsService.getSummary()).thenReturn(new OutboxSummary(0, 0, 1, 0, null, null));
        when(outboxOperationsService.listEvents(any(), any())).thenReturn(Page.empty());

        UUID replayId = UUID.randomUUID();
        OutboxEvent replayed = new OutboxEvent();
        replayed.setEventId(replayId);
        replayed.setReplayCount(1);
        when(outboxOperationsService.replayFailedEvent(eq(replayId), eq("Broker restored"))).thenReturn(replayed);

        // Clerk blocked from /admin/rules and /admin/outbox
        mockMvc.perform(get("/admin/rules").with(user("clerk").roles("CLERK")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/outbox").with(user("clerk").roles("CLERK")))
                .andExpect(status().isForbidden());

        // Clerk allowed on /clerk with strict zero-unsafe-inline CSP + Referrer-Policy + Permissions-Policy
        mockMvc.perform(get("/clerk").with(user("clerk").roles("CLERK")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("style-src-attr 'none'")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-inline"))))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Permissions-Policy", containsString("camera=()")));

        // Admin allowed on /admin/outbox; replay without CSRF is forbidden; replay with CSRF succeeds
        mockMvc.perform(get("/admin/outbox").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
        mockMvc.perform(post("/admin/outbox/" + replayId + "/replay")
                        .with(user("admin").roles("ADMIN"))
                        .param("reason", "Broker restored"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/outbox/" + replayId + "/replay")
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .param("reason", "Broker restored"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/outbox"));

        // Missing CSRF token rejected for ROLE_ADMIN on rule update
        mockMvc.perform(post("/admin/rules/1")
                        .with(user("admin").roles("ADMIN"))
                        .param("baseRateCents", "600")
                        .param("perOunceCents", "25")
                        .param("perZoneCents", "50")
                        .param("maxWeightOz", "1120")
                        .param("active", "true")
                        .param("version", "0"))
                .andExpect(status().isForbidden());

        // Valid ROLE_ADMIN + CSRF succeeds
        mockMvc.perform(post("/admin/rules/1")
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .param("baseRateCents", "600")
                        .param("perOunceCents", "25")
                        .param("perZoneCents", "50")
                        .param("maxWeightOz", "1120")
                        .param("active", "true")
                        .param("version", "0"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/rules"));
    }

    @Test
    void rejectsConflictingProfilesMissingAdminPasswordAndPartialClerkCredentials() {
        org.springframework.mock.env.MockEnvironment conflictingEnv = new org.springframework.mock.env.MockEnvironment();
        conflictingEnv.setActiveProfiles("dev", "prod");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new SecurityConfig(conflictingEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not be active simultaneously");

        org.springframework.mock.env.MockEnvironment prodEnv = new org.springframework.mock.env.MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        SecurityConfig prodConfig = new SecurityConfig(prodEnv);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        prodConfig.adminUserDetailsService(prodConfig.passwordEncoder(), "admin", "", "", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SHIPRULE_ADMIN_PASSWORD");

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        prodConfig.adminUserDetailsService(prodConfig.passwordEncoder(), "admin", "secret", "clerk", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SHIPRULE_CLERK_USERNAME");
    }
}
