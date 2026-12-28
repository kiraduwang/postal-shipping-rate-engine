package com.shiprule;

import com.shiprule.audit.AuditLog;
import com.shiprule.audit.AuditLogRepository;
import com.shiprule.audit.outbox.OutboxPublisher;
import com.shiprule.audit.outbox.OutboxRepository;
import com.shiprule.clerk.ClerkQuoteService;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewRepository;
import com.shiprule.review.ReviewStatus;
import com.shiprule.rules.RateRuleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "shiprule.outbox.poll-delay-ms=250",
        "shiprule.ai.openai.api-key="
})
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Testcontainers
class ClerkWorkbenchIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.0"));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RateRuleRepository rateRuleRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ManualReviewRepository manualReviewRepository;

    @Test
    void smartCounterComparesGoldenRatesEnforcesAirRestrictionsRequiresConfirmationAndAuditsWithoutPii() throws Exception {
        // Verify Flyway V4 transport eligibility metadata directly
        assertThat(rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow().isRequiresAirEligibility()).isFalse();
        assertThat(rateRuleRepository.findByServiceCode("PRIORITY_MAIL").orElseThrow().isRequiresAirEligibility()).isTrue();
        assertThat(rateRuleRepository.findByServiceCode("PRIORITY_MAIL_EXPRESS").orElseThrow().isRequiresAirEligibility()).isTrue();

        long outboxCountBefore = outboxRepository.count();
        long reviewCountBefore = manualReviewRepository.count();

        // 1. Standard preset compares all 3 active services ($16.50, $31.60, $74.65), excludes legacy inactive, zero DB writes
        MockHttpSession session = new MockHttpSession();
        MvcResult standardResult = mockMvc.perform(get("/clerk").param("sample", "standard").session(session))
                .andExpect(status().isOk())
                .andReturn();
        String standardHtml = standardResult.getResponse().getContentAsString();
        assertThat(standardHtml)
                .contains("$16.50")
                .contains("$31.60")
                .contains("$74.65")
                .contains("Postal Zone 8")
                .contains("name=\"_csrf\"")
                .doesNotContain("FIRST_CLASS_PACKAGE_LEGACY");
        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);
        assertThat(manualReviewRepository.count()).isEqualTo(reviewCountBefore);

        // 2. Analyze lithium scenario offline: restricts BOTH Priority Mail & Priority Express, creates zero reviews/quotes
        MvcResult lithiumAnalyze = mockMvc.perform(post("/clerk/analyze")
                        .session(session)
                        .with(csrf())
                        .param("rawIntakeText",
                                "Priority 2 lb box from Boston 02108 to Jane Doe, 123 Oak St, Los Angeles CA 90001 - 2 cotton t-shirts and a spare lithium-ion battery"))
                .andExpect(status().isOk())
                .andReturn();
        String lithiumHtml = lithiumAnalyze.getResponse().getContentAsString();
        assertThat(lithiumHtml)
                .contains("LITHIUM_BATTERY")
                .contains("CONFIRMATION_REQUIRED")
                .contains("RESTRICTED")
                .contains("$16.50");
        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);
        assertThat(manualReviewRepository.count()).isEqualTo(reviewCountBefore);

        String previewToken = (String) lithiumAnalyze.getModelAndView().getModel().get("previewToken");
        assertThat(previewToken).isNotBlank();

        // 3. Forged POST attempting to issue restricted PRIORITY_MAIL fails server-side with zero quote audit writes
        mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .with(csrf())
                        .param("previewToken", previewToken)
                        .param("serviceCode", "PRIORITY_MAIL")
                        .param("surfaceHandlingConfirmed", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/clerk"))
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);

        // 4. Re-preview lithium, verify unconfirmed fails, then confirm surface handling and issue official $16.50 quote
        MvcResult freshAnalyze = mockMvc.perform(post("/clerk/analyze")
                        .session(session)
                        .with(csrf())
                        .param("rawIntakeText",
                                "Priority 2 lb box from Boston 02108 to Jane Doe, 123 Oak St, Los Angeles CA 90001 - 2 cotton t-shirts and a spare lithium-ion battery"))
                .andExpect(status().isOk())
                .andReturn();
        String freshToken = (String) freshAnalyze.getModelAndView().getModel().get("previewToken");

        mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .with(csrf())
                        .param("previewToken", freshToken)
                        .param("serviceCode", "GROUND_ADVANTAGE"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);

        MvcResult issueReady = mockMvc.perform(post("/clerk/compare")
                        .session(session)
                        .with(csrf())
                        .param("rawIntakeText",
                                "Priority 2 lb box from Boston 02108 to Jane Doe, 123 Oak St, Los Angeles CA 90001 - spare lithium-ion battery")
                        .param("originZip", "02108")
                        .param("destinationZip", "90001")
                        .param("weightOz", "32")
                        .param("contentsDescription", "spare lithium-ion battery"))
                .andExpect(status().isOk())
                .andReturn();
        String issueToken = (String) issueReady.getModelAndView().getModel().get("previewToken");

        String issuanceCorrelationId = "it-clerk-issue-" + UUID.randomUUID();
        MvcResult issued = mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .header("X-Correlation-Id", issuanceCorrelationId)
                        .with(csrf())
                        .param("previewToken", issueToken)
                        .param("serviceCode", "GROUND_ADVANTAGE")
                        .param("surfaceHandlingConfirmed", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/clerk"))
                .andExpect(flash().attributeExists("issuedReceipt"))
                .andReturn();

        ClerkQuoteService.IssuedQuoteReceipt receipt =
                (ClerkQuoteService.IssuedQuoteReceipt) issued.getFlashMap().get("issuedReceipt");
        assertThat(receipt.quote().totalCents()).isEqualTo(1650L);
        assertThat(receipt.correlationId()).isEqualTo(issuanceCorrelationId);

        // Verify /clerk renders the flash receipt cleanly via Thymeleaf
        mockMvc.perform(get("/clerk").flashAttr("issuedReceipt", receipt))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("issuedReceipt"))
                .andExpect(content().string(containsString("Issued ShipRule Quote Receipt")))
                .andExpect(content().string(containsString(receipt.quote().quoteId().toString())))
                .andExpect(content().string(containsString("$16.50")));

        // Replaying the consumed preview token is rejected
        mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .with(csrf())
                        .param("previewToken", issueToken)
                        .param("serviceCode", "GROUND_ADVANTAGE")
                        .param("surfaceHandlingConfirmed", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));

        // Verify exactly 1 QUOTE_ISSUED landed in Kafka -> PostgreSQL audit_log with matching correlation ID & no PII
        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDesc(
                            "QUOTE_ISSUED", issuanceCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            String payload = entries.get(0).getPayload().toString();
            assertThat(payload).contains("\"totalCents\":1650").doesNotContain("Jane Doe").doesNotContain("123 Oak St");
        });

        // 5. Explicit manual review submission uses server-owned analysisToken and preserves both inputs
        MvcResult ambiguousAnalyze = mockMvc.perform(post("/clerk/analyze")
                        .session(session)
                        .with(csrf())
                        .param("rawIntakeText", "Alex Rivera 99 Secret Lane - two cotton shirts")
                        .param("contentsDescription", "gasoline"))
                .andExpect(status().isOk())
                .andReturn();
        String analysisToken = (String) ambiguousAnalyze.getModelAndView().getModel().get("analysisToken");
        assertThat(analysisToken).isNotBlank();

        String reviewCorrelationId = "it-clerk-review-" + UUID.randomUUID();
        MvcResult reviewSubmitted = mockMvc.perform(post("/clerk/review")
                        .session(session)
                        .header("X-Correlation-Id", reviewCorrelationId)
                        .with(csrf())
                        .param("analysisToken", analysisToken))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/clerk"))
                .andExpect(flash().attributeExists("submittedReviewId"))
                .andReturn();

        Long reviewId = (Long) reviewSubmitted.getFlashMap().get("submittedReviewId");
        ManualReview persisted = manualReviewRepository.findById(reviewId).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(ReviewStatus.PENDING);
        assertThat(persisted.getRawPayload()).contains("two cotton shirts").contains("gasoline");

        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDesc(
                            "MANUAL_REVIEW_QUEUED", reviewCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            assertThat(entries.get(0).getPayload().toString())
                    .contains("payloadSha256")
                    .doesNotContain("99 Secret Lane");
        });
    }

    @Test
    void devProfileRequiresCsrfOnClerkPostRequests() throws Exception {
        mockMvc.perform(post("/clerk/analyze")
                        .param("rawIntakeText", "test"))
                .andExpect(status().isForbidden());
    }
}
