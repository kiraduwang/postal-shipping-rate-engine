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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
        "shiprule.outbox.polling-enabled=false",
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
    void standardAndOversizedPresetsCalculateGoldenAndDimWeightRatesWithZeroWrites() throws Exception {
        assertThat(rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow().isRequiresAirEligibility()).isFalse();
        assertThat(rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow().isDimensionalEnabled()).isTrue();

        long outboxCountBefore = outboxRepository.count();
        long reviewCountBefore = manualReviewRepository.count();

        MockHttpSession session = new MockHttpSession();
        MvcResult standardResult = mockMvc.perform(get("/clerk").param("sample", "standard").session(session))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(standardResult.getResponse().getContentAsString())
                .contains("$16.50")
                .contains("$31.60")
                .contains("$74.65")
                .contains("Postal Zone 8")
                .contains("name=\"_csrf\"")
                .doesNotContain("FIRST_CLASS_PACKAGE_LEGACY");

        // Oversized 24x18x12 box (5184 cu in -> 512 oz dim weight) -> Ground Advantage = $136.50
        MvcResult oversizedResult = mockMvc.perform(get("/clerk").param("sample", "oversized").session(session))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(oversizedResult.getResponse().getContentAsString())
                .contains("Dim Weight: 512 oz")
                .contains("$136.50");

        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);
        assertThat(manualReviewRepository.count()).isEqualTo(reviewCountBefore);
    }

    @Test
    void recoverableCheckboxFailurePreservesPreviewTokenAndConsumedTokenCannotBeReplayed() throws Exception {
        long outboxCountBefore = outboxRepository.count();
        MockHttpSession session = new MockHttpSession();

        // Analyze lithium shipment offline (triggers deterministic auto-fill -> requires BOTH verification + surface confirmation)
        MvcResult lithiumAnalyze = mockMvc.perform(post("/clerk/analyze")
                        .session(session)
                        .with(csrf())
                        .param("rawIntakeText",
                                "Priority 2 lb box from Boston 02108 to Jane Doe, 123 Oak St, Los Angeles CA 90001 - 2 cotton t-shirts and a spare lithium-ion battery"))
                .andExpect(status().isOk())
                .andReturn();
        String previewToken = (String) lithiumAnalyze.getModelAndView().getModel().get("previewToken");
        assertThat(previewToken).isNotBlank();

        // 1. Forged POST attempting restricted PRIORITY_MAIL returns 200 with error banner AND preserves previewToken!
        mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .with(csrf())
                        .param("previewToken", previewToken)
                        .param("serviceCode", "PRIORITY_MAIL")
                        .param("shipmentDetailsConfirmed", "true")
                        .param("surfaceHandlingConfirmed", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("errorMessage"))
                .andExpect(model().attribute("previewToken", previewToken));
        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);

        // 2. Missing surfaceHandlingConfirmed returns 200 preserving the SAME previewToken!
        mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .with(csrf())
                        .param("previewToken", previewToken)
                        .param("serviceCode", "GROUND_ADVANTAGE")
                        .param("shipmentDetailsConfirmed", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("errorMessage"))
                .andExpect(model().attribute("previewToken", previewToken));
        assertThat(outboxRepository.count()).isEqualTo(outboxCountBefore);

        // 3. Re-submitting the EXACT SAME preserved previewToken with both checkboxes succeeds!
        String issuanceCorrelationId = "it-clerk-preserved-" + UUID.randomUUID();
        MvcResult issued = mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .header("X-Correlation-Id", issuanceCorrelationId)
                        .with(csrf())
                        .param("previewToken", previewToken)
                        .param("serviceCode", "GROUND_ADVANTAGE")
                        .param("shipmentDetailsConfirmed", "true")
                        .param("surfaceHandlingConfirmed", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/clerk"))
                .andExpect(flash().attributeExists("issuedReceipt"))
                .andReturn();

        ClerkQuoteService.IssuedQuoteReceipt receipt =
                (ClerkQuoteService.IssuedQuoteReceipt) issued.getFlashMap().get("issuedReceipt");
        assertThat(receipt.quote().totalCents()).isEqualTo(1650L);

        mockMvc.perform(get("/clerk").flashAttr("issuedReceipt", receipt))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Issued ShipRule Quote Receipt")))
                .andExpect(content().string(containsString("$16.50")));

        // 4. Replaying the consumed token is rejected
        mockMvc.perform(post("/clerk/quote")
                        .session(session)
                        .with(csrf())
                        .param("previewToken", previewToken)
                        .param("serviceCode", "GROUND_ADVANTAGE")
                        .param("shipmentDetailsConfirmed", "true")
                        .param("surfaceHandlingConfirmed", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));

        // 5. Verify QUOTE_ISSUED landed in Kafka -> PostgreSQL with rich policy evidence and zero PII
        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
                            "QUOTE_ISSUED", issuanceCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            String payload = entries.get(0).getPayload().toString();
            assertThat(payload)
                    .contains("\"totalCents\":1650")
                    .contains("\"weightOz\":32")
                    .contains("\"actualWeightOz\":32")
                    .contains("\"policyFlagCount\":1")
                    .contains("\"policyScreened\":true")
                    .contains("\"POLICY_LITHIUM_SURFACE_ONLY\"")
                    .doesNotContain("Jane Doe")
                    .doesNotContain("123 Oak St");
        });
    }

    @Test
    void concurrentDoubleClickIssuanceProducesExactlyOneQuote() throws Exception {
        long outboxBefore = outboxRepository.count();
        MockHttpSession session = new MockHttpSession();
        MvcResult preview = mockMvc.perform(get("/clerk").param("sample", "standard").session(session))
                .andExpect(status().isOk())
                .andReturn();
        String token = (String) preview.getModelAndView().getModel().get("previewToken");

        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<MvcResult> first = pool.submit(() -> {
                startGate.await();
                return mockMvc.perform(post("/clerk/quote")
                                .session(session)
                                .with(csrf())
                                .param("previewToken", token)
                                .param("serviceCode", "GROUND_ADVANTAGE"))
                        .andReturn();
            });
            Future<MvcResult> second = pool.submit(() -> {
                startGate.await();
                return mockMvc.perform(post("/clerk/quote")
                                .session(session)
                                .with(csrf())
                                .param("previewToken", token)
                                .param("serviceCode", "GROUND_ADVANTAGE"))
                        .andReturn();
            });
            startGate.countDown();

            MvcResult r1 = first.get();
            MvcResult r2 = second.get();
            long successCount = List.of(r1, r2).stream()
                    .filter(r -> r.getFlashMap().containsKey("issuedReceipt"))
                    .count();
            long errorCount = List.of(r1, r2).stream()
                    .filter(r -> r.getFlashMap().containsKey("errorMessage"))
                    .count();
            assertThat(successCount).isEqualTo(1L);
            assertThat(errorCount).isEqualTo(1L);
            // Assert exactly ONE committed outbox QUOTE_ISSUED event in PostgreSQL!
            assertThat(outboxRepository.count()).isEqualTo(outboxBefore + 1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void manualReviewPreservesBothInputSourcesAndRedactsPiiInAudit() throws Exception {
        MockHttpSession session = new MockHttpSession();
        MvcResult ambiguousAnalyze = mockMvc.perform(post("/clerk/analyze")
                        .session(session)
                        .with(csrf())
                        .param("rawIntakeText", "Alex Rivera 99 Secret Lane - two cotton shirts")
                        .param("contentsDescription", "gasoline"))
                .andExpect(status().isOk())
                .andReturn();
        String analysisToken = (String) ambiguousAnalyze.getModelAndView().getModel().get("analysisToken");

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
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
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
        mockMvc.perform(post("/clerk/analyze").param("rawIntakeText", "test"))
                .andExpect(status().isForbidden());
    }
}
