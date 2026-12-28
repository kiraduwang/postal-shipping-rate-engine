package com.shiprule.config;

import com.shiprule.admin.AdminModelAdvice;
import com.shiprule.admin.AdminRuleController;
import com.shiprule.clerk.ClerkController;
import com.shiprule.clerk.ClerkIntakeService;
import com.shiprule.clerk.ClerkQuoteService;
import com.shiprule.clerk.ClerkSessionPreviewStore;
import com.shiprule.error.GlobalExceptionHandler;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.pricing.rest.RateQuoteController;
import com.shiprule.review.ManualReviewService;
import com.shiprule.rules.RateRule;
import com.shiprule.rules.RateRuleService;
import com.shiprule.shipment.ShipmentController;
import com.shiprule.shipment.ShipmentNormalizationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                RateQuoteController.class,
                ShipmentController.class,
                AdminRuleController.class,
                ClerkController.class
        },
        properties = {
                "shiprule.admin.password=test-only-admin-secret",
                "shiprule.clerk.username=clerk",
                "shiprule.clerk.password=test-only-clerk-secret"
        }
)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, BrowserModelAdvice.class, AdminModelAdvice.class})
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
    private ManualReviewService manualReviewService;

    @MockitoBean
    private ClerkIntakeService clerkIntakeService;

    @MockitoBean
    private ClerkQuoteService clerkQuoteService;

    @MockitoBean
    private ClerkSessionPreviewStore clerkSessionPreviewStore;

    @Test
    void rejectsUnauthenticatedRateQuoteAndSoapRequests() throws Exception {
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":8,\"originZip\":\"10001\",\"destinationZip\":\"90001\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/ws")
                        .contentType(MediaType.TEXT_XML)
                        .content("<Envelope/>"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesJwtScopesOnRateQuotes() throws Exception {
        when(pricingService.calculateQuote(any())).thenReturn(new QuoteResponse(
                UUID.randomUUID(), "GROUND_ADVANTAGE", 8, 8, 500L, 200L, 350L, 1050L, "USD", 0L
        ));

        String payload = "{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":8,\"originZip\":\"10001\",\"destinationZip\":\"90001\"}";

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
    }

    @Test
    void enforcesRoleAdminAndCsrfOnAdminRuleUpdates() throws Exception {
        RateRule saved = new RateRule();
        saved.setId(1L);
        saved.setServiceCode("GROUND_ADVANTAGE");
        saved.setVersion(1L);
        when(rateRuleService.updateRule(eq(1L), any())).thenReturn(saved);

        mockMvc.perform(get("/admin/rules").with(user("clerk").roles("CLERK")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/clerk").with(user("clerk").roles("CLERK")))
                .andExpect(status().isOk());

        mockMvc.perform(post("/clerk/analyze").with(user("clerk").roles("CLERK")))
                .andExpect(status().isForbidden());

        // Missing CSRF token must be rejected even for ROLE_ADMIN
        mockMvc.perform(post("/admin/rules/1")
                        .with(user("admin").roles("ADMIN"))
                        .param("baseRateCents", "600")
                        .param("perOunceCents", "25")
                        .param("perZoneCents", "50")
                        .param("maxWeightOz", "1120")
                        .param("active", "true")
                        .param("version", "0"))
                .andExpect(status().isForbidden());

        // Valid ROLE_ADMIN + CSRF token succeeds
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
