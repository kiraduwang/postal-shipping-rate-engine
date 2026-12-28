package com.shiprule;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.audit.AuditEvent;
import com.shiprule.audit.AuditLog;
import com.shiprule.audit.AuditLogRepository;
import com.shiprule.audit.outbox.OutboxEvent;
import com.shiprule.audit.outbox.OutboxPublisher;
import com.shiprule.audit.outbox.OutboxRepository;
import com.shiprule.audit.outbox.OutboxStatus;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewRepository;
import com.shiprule.review.ReviewStatus;
import com.shiprule.rules.RateRule;
import com.shiprule.rules.RateRuleRepository;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ws.test.server.MockWebServiceClient;
import org.springframework.ws.test.server.RequestCreators;
import org.springframework.ws.test.server.ResponseMatchers;
import org.springframework.xml.transform.StringSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "shiprule.outbox.polling-enabled=false",
                "shiprule.ai.openai.api-key="
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Testcontainers
class ShipRuleEndToEndIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.0"));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RateRuleRepository rateRuleRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ManualReviewRepository manualReviewRepository;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private MockWebServiceClient soapClient;

    @BeforeEach
    void setUp() {
        soapClient = MockWebServiceClient.createClient(applicationContext);
    }

    @Test
    void restAndSoapReturnIdenticalBreakdownIncludingStandardizedValidationFaults() throws Exception {
        ResponseEntity<String> wsdlResponse = restTemplate.getForEntity("/ws/rates.wsdl", String.class);
        assertThat(wsdlResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(wsdlResponse.getBody()).contains("GetRateQuote").contains("RatesPort");

        String restCorrelationId = "it-parity-rest-" + UUID.randomUUID();
        MvcResult restResult = mockMvc.perform(post("/api/v1/rates/quote")
                        .header("X-Correlation-Id", restCorrelationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCode": "PRIORITY_MAIL",
                                  "weightOz": 10,
                                  "originZip": "02108",
                                  "destinationZip": "90001"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.postalZone").value(8))
                .andExpect(jsonPath("$.billableWeightOz").value(10))
                .andReturn();

        JsonNode restJson = objectMapper.readTree(restResult.getResponse().getContentAsString());

        String soapCorrelationId = "it-parity-soap-" + UUID.randomUUID();
        String soapEnvelope = """
                <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/"
                                  xmlns:rates="http://shiprule.com/ws/rates">
                    <soapenv:Header/>
                    <soapenv:Body>
                        <rates:GetRateQuoteRequest>
                            <rates:serviceCode>PRIORITY_MAIL</rates:serviceCode>
                            <rates:weightOz>10</rates:weightOz>
                            <rates:originZip>02108</rates:originZip>
                            <rates:destinationZip>90001</rates:destinationZip>
                        </rates:GetRateQuoteRequest>
                    </soapenv:Body>
                </soapenv:Envelope>
                """;
        HttpHeaders soapHeaders = new HttpHeaders();
        soapHeaders.setContentType(MediaType.TEXT_XML);
        soapHeaders.set("X-Correlation-Id", soapCorrelationId);
        ResponseEntity<String> httpSoapResponse = restTemplate.postForEntity(
                "/ws", new HttpEntity<>(soapEnvelope, soapHeaders), String.class
        );
        assertThat(httpSoapResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(httpSoapResponse.getHeaders().getFirst("X-Correlation-Id")).isEqualTo(soapCorrelationId);
        assertThat(httpSoapResponse.getBody())
                .containsPattern("<(?:[\\w-]+:)?totalCents>" + restJson.get("totalCents").asText() + "</(?:[\\w-]+:)?totalCents>");

        // XSD validation fault over real HTTP must include standardized errorCode + correlationId
        String invalidSoapEnvelope = """
                <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/"
                                  xmlns:rates="http://shiprule.com/ws/rates">
                    <soapenv:Header/>
                    <soapenv:Body>
                        <rates:GetRateQuoteRequest>
                            <rates:serviceCode>PRIORITY_MAIL</rates:serviceCode>
                            <rates:weightOz>10</rates:weightOz>
                            <rates:originZip>INVALID</rates:originZip>
                            <rates:destinationZip>90001</rates:destinationZip>
                        </rates:GetRateQuoteRequest>
                    </soapenv:Body>
                </soapenv:Envelope>
                """;
        ResponseEntity<String> faultResponse = restTemplate.postForEntity(
                "/ws", new HttpEntity<>(invalidSoapEnvelope, soapHeaders), String.class
        );
        assertThat(faultResponse.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(faultResponse.getBody())
                .contains("INVALID_REQUEST")
                .contains(soapCorrelationId);

        // Policy-aware REST /api/v1/rates/compare with dimensional weight emits ZERO quote audit events
        long outboxBeforeCompare = outboxRepository.count();
        mockMvc.perform(post("/api/v1/rates/compare")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originZip": "02108",
                                  "destinationZip": "90001",
                                  "weightOz": 32,
                                  "lengthIn": 24,
                                  "widthIn": 18,
                                  "heightIn": 12,
                                  "contentsDescription": "spare lithium-ion battery"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.screeningStatus").value("SURFACE_ONLY"))
                .andExpect(jsonPath("$.options[0].serviceCode").value("GROUND_ADVANTAGE"))
                .andExpect(jsonPath("$.options[0].billableWeightOz").value(512));
        assertThat(outboxRepository.count()).isEqualTo(outboxBeforeCompare);

        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
                            "QUOTE_ISSUED", restCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            assertThat(entries.get(0).getPayload().get("totalCents").asLong())
                    .isEqualTo(restJson.get("totalCents").asLong());
        });
    }

    @Test
    void rateSimulatorPreCommitCheckAndOptimisticLockingWithKafkaReplayDeduplication() throws Exception {
        RateRule initialRule = rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow();
        Long initialVersion = initialRule.getVersion();
        long outboxBeforeSim = outboxRepository.count();

        // 1. What-If Simulation emits zero DB writes and zero audit events
        mockMvc.perform(post("/admin/rules/{id}/simulate", initialRule.getId())
                        .with(csrf())
                        .param("baseRateCents", String.valueOf(initialRule.getBaseRateCents() + 125))
                        .param("perOunceCents", String.valueOf(initialRule.getPerOunceCents()))
                        .param("perZoneCents", String.valueOf(initialRule.getPerZoneCents()))
                        .param("maxWeightOz", String.valueOf(initialRule.getMaxWeightOz()))
                        .param("active", "true")
                        .param("requiresAirEligibility", "false")
                        .param("dimensionalEnabled", "true")
                        .param("dimensionalDivisor", "166")
                        .param("dimensionalThresholdCubicIn", "1728")
                        .param("version", String.valueOf(initialVersion)))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("simulation"));
        assertThat(rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow().getVersion())
                .isEqualTo(initialVersion);
        assertThat(outboxRepository.count()).isEqualTo(outboxBeforeSim);

        // 2. Commit update with correlation ID
        int updatedBaseRate = initialRule.getBaseRateCents() + 125;
        String updateCorrelation = "it-rule-update-" + UUID.randomUUID();
        mockMvc.perform(post("/admin/rules/{id}", initialRule.getId())
                        .header("X-Correlation-Id", updateCorrelation)
                        .with(csrf())
                        .param("baseRateCents", String.valueOf(updatedBaseRate))
                        .param("perOunceCents", String.valueOf(initialRule.getPerOunceCents()))
                        .param("perZoneCents", String.valueOf(initialRule.getPerZoneCents()))
                        .param("maxWeightOz", String.valueOf(initialRule.getMaxWeightOz()))
                        .param("active", "true")
                        .param("requiresAirEligibility", "false")
                        .param("dimensionalEnabled", "true")
                        .param("dimensionalDivisor", "166")
                        .param("dimensionalThresholdCubicIn", "1728")
                        .param("version", String.valueOf(initialVersion)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/rules"))
                .andExpect(flash().attributeExists("successMessage"));

        // 3. Stale-version update is rejected
        mockMvc.perform(post("/admin/rules/{id}", initialRule.getId())
                        .with(csrf())
                        .param("baseRateCents", "99999")
                        .param("perOunceCents", "25")
                        .param("perZoneCents", "50")
                        .param("maxWeightOz", "1120")
                        .param("active", "true")
                        .param("version", String.valueOf(initialVersion)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));

        RateRule afterConflict = rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow();
        assertThat(afterConflict.getBaseRateCents()).isEqualTo(updatedBaseRate);
        assertThat(afterConflict.getVersion()).isEqualTo(initialVersion + 1);

        // 4. Verify RULE_UPDATED audit & Kafka duplicate replay deduplication
        outboxPublisher.publishPendingBatch();
        AuditLog[] captured = new AuditLog[1];
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> updates = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
                            "RULE_UPDATED", updateCorrelation, PageRequest.of(0, 10))
                    .getContent();
            assertThat(updates).hasSize(1);
            captured[0] = updates.get(0);
        });

        AuditLog existing = captured[0];
        AuditEvent duplicateEnvelope = new AuditEvent(
                existing.getEventId(), existing.getEventType(), existing.getSchemaVersion(),
                existing.getOccurredAt(), existing.getCorrelationId(), existing.getActor(),
                existing.getAggregateId(), existing.getPayload()
        );
        UUID sentinelEventId = UUID.randomUUID();
        AuditEvent sentinelEnvelope = new AuditEvent(
                sentinelEventId, "RULE_UPDATED", 1, Instant.now(),
                "it-sentinel-" + sentinelEventId, "it-verifier",
                existing.getAggregateId(), objectMapper.valueToTree(Map.of("sentinel", true))
        );

        kafkaTemplate.send("shiprule.audit.events", existing.getAggregateId(),
                objectMapper.writeValueAsString(duplicateEnvelope)).get(10, TimeUnit.SECONDS);
        kafkaTemplate.send("shiprule.audit.events", existing.getAggregateId(),
                objectMapper.writeValueAsString(sentinelEnvelope)).get(10, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditLogRepository.countByEventId(sentinelEventId)).isEqualTo(1L)
        );
        assertThat(auditLogRepository.countByEventId(existing.getEventId())).isEqualTo(1L);
    }

    @Test
    void outboxReliabilityMonitorReplaysFailedEventAtomicallyAndEmitsReplayAudit() throws Exception {
        UUID failedEventId = UUID.randomUUID();
        String originalCorrelation = "it-outbox-orig-" + UUID.randomUUID();
        OutboxEvent failed = new OutboxEvent();
        failed.setEventId(failedEventId);
        failed.setEventType("QUOTE_ISSUED");
        failed.setSchemaVersion(1);
        failed.setTopic("shiprule.audit.events");
        failed.setPartitionKey("replay-agg");
        failed.setCorrelationId(originalCorrelation);
        failed.setActor("clerk-1");
        failed.setAggregateId("replay-agg");
        failed.setPayload(objectMapper.valueToTree(Map.of("totalCents", 2200, "replayedTest", true)));
        failed.setStatus(OutboxStatus.FAILED);
        failed.setRetryCount(5);
        // Legacy raw error message must be sanitized to LEGACY_DELIVERY_FAILURE in replay audit (M7)
        failed.setLastError("raw-internal-broker-10.0.0.42:9092 connection refused");
        failed.setOccurredAt(Instant.now().minusSeconds(60));
        failed.setCreatedAt(Instant.now().minusSeconds(60));
        outboxRepository.saveAndFlush(failed);

        // Monitor renders FAILED event
        MvcResult monitorPage = mockMvc.perform(get("/admin/outbox").param("status", "FAILED"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(monitorPage.getResponse().getContentAsString()).contains(failedEventId.toString());

        // Operator replays FAILED event with operational reason
        String replayCorrelation = "it-outbox-replay-" + UUID.randomUUID();
        mockMvc.perform(post("/admin/outbox/{eventId}/replay", failedEventId)
                        .header("X-Correlation-Id", replayCorrelation)
                        .with(csrf())
                        .param("reason", "Kafka broker recovered after maintenance"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/outbox"))
                .andExpect(flash().attributeExists("successMessage"));

        // Second replay attempt on same (no longer FAILED) event is rejected
        mockMvc.perform(post("/admin/outbox/{eventId}/replay", failedEventId)
                        .with(csrf())
                        .param("reason", "Duplicate replay click"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));

        OutboxEvent updatedOutbox = outboxRepository.findByEventId(failedEventId).orElseThrow();
        assertThat(updatedOutbox.getReplayCount()).isEqualTo(1);
        assertThat(updatedOutbox.getLastReplayedBy()).isNotBlank();

        // Publish pending batch -> BOTH original event AND OUTBOX_REPLAY_REQUESTED arrive in audit_log
        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(auditLogRepository.countByEventId(failedEventId)).isEqualTo(1L);
            List<AuditLog> replayAudits = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
                            "OUTBOX_REPLAY_REQUESTED", replayCorrelation, PageRequest.of(0, 10))
                    .getContent();
            assertThat(replayAudits).hasSize(1);
            assertThat(replayAudits.get(0).getPayload().get("replayedEventId").asText())
                    .isEqualTo(failedEventId.toString());
            assertThat(replayAudits.get(0).getPayload().get("previousFailureSummary").asText())
                    .isEqualTo("LEGACY_DELIVERY_FAILURE");
            assertThat(replayAudits.get(0).getPayload().toString()).doesNotContain("10.0.0.42");
        });
    }

    @Test
    void missingAiKeyRoutesToManualReviewEscapesHtmlAndRedactsOperatorNotesInAudit() throws Exception {
        String correlationId = "it-ai-fallback-" + UUID.randomUUID();
        String rawShipment = "Synthetic <script>alert(1)</script> Recipient, 742 Evergreen Terrace, Springfield IL 62704";

        MvcResult result = mockMvc.perform(post("/api/v1/shipments/normalize")
                        .header("X-Correlation-Id", correlationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("rawText", rawShipment))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED_FOR_MANUAL_REVIEW"))
                .andReturn();

        Long reviewId = objectMapper.readTree(result.getResponse().getContentAsString()).get("reviewId").asLong();
        ManualReview review = manualReviewRepository.findById(reviewId).orElseThrow();
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PENDING);

        MvcResult reviewsPage = mockMvc.perform(get("/admin/reviews"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(reviewsPage.getResponse().getContentAsString())
                .contains("&lt;script&gt;alert(1)&lt;/script&gt;")
                .doesNotContain("<script>alert(1)</script>");

        String approvalCorrelationId = "it-review-approve-" + UUID.randomUUID();
        mockMvc.perform(post("/admin/reviews/{id}/decision", reviewId)
                        .header("X-Correlation-Id", approvalCorrelationId)
                        .with(csrf())
                        .param("decision", "APPROVED")
                        .param("reviewNotes", "Verified phone 555-0199 at 742 Evergreen Terrace")
                        .param("version", String.valueOf(review.getVersion())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/reviews"));

        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
                            "MANUAL_REVIEW_APPROVED", approvalCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            assertThat(entries.get(0).getPayload().toString())
                    .doesNotContain("555-0199")
                    .doesNotContain("Evergreen Terrace");
        });
    }

    @Test
    void malformedAuditMessageIsRoutedToDeadLetterTopic() throws Exception {
        String poisonPayload = "{malformed-audit-json-" + UUID.randomUUID();
        kafkaTemplate.send("shiprule.audit.events", "poison-key", poisonPayload).get(10, TimeUnit.SECONDS);

        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-dlt-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (KafkaConsumer<String, String> dltConsumer = new KafkaConsumer<>(props)) {
            dltConsumer.subscribe(Collections.singletonList("shiprule.audit.events.DLT"));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                var records = dltConsumer.poll(Duration.ofMillis(500));
                boolean found = false;
                for (ConsumerRecord<String, String> record : records) {
                    if (poisonPayload.equals(record.value())) {
                        found = true;
                        break;
                    }
                }
                assertThat(found).isTrue();
            });
        }
    }

    @Test
    void staleOutboxClaimCannotOverwriteReclaimedLease() {
        OutboxEvent event = new OutboxEvent();
        event.setEventId(UUID.randomUUID());
        event.setEventType("QUOTE_ISSUED");
        event.setSchemaVersion(1);
        event.setTopic("shiprule.audit.events");
        event.setPartitionKey("lease-test");
        event.setCorrelationId("it-lease-" + UUID.randomUUID());
        event.setActor("it-verifier");
        event.setAggregateId("lease-test");
        event.setPayload(objectMapper.valueToTree(Map.of("leaseTest", true)));
        event.setStatus(OutboxStatus.PROCESSING);
        event.setClaimedAt(Instant.now());
        event.setClaimedBy("active-worker-2");
        event.setOccurredAt(Instant.now());
        event.setCreatedAt(Instant.now());
        OutboxEvent saved = outboxRepository.saveAndFlush(event);

        Integer staleUpdateCount = transactionTemplate.execute(status ->
                outboxRepository.markPublishedIfOwned(saved.getId(), "stale-worker-1")
        );
        assertThat(staleUpdateCount).isZero();
        assertThat(outboxRepository.findById(saved.getId()).orElseThrow().getStatus())
                .isEqualTo(OutboxStatus.PROCESSING);

        Integer activeUpdateCount = transactionTemplate.execute(status ->
                outboxRepository.markPublishedIfOwned(saved.getId(), "active-worker-2")
        );
        assertThat(activeUpdateCount).isEqualTo(1);
        assertThat(outboxRepository.findById(saved.getId()).orElseThrow().getStatus())
                .isEqualTo(OutboxStatus.PUBLISHED);

        // Real expired-lease reclamation: claimed 10 minutes ago -> reclaimed and published by publisher
        UUID expiredLeaseEventId = UUID.randomUUID();
        OutboxEvent expiredLease = new OutboxEvent();
        expiredLease.setEventId(expiredLeaseEventId);
        expiredLease.setEventType("QUOTE_ISSUED");
        expiredLease.setSchemaVersion(1);
        expiredLease.setTopic("shiprule.audit.events");
        expiredLease.setPartitionKey("expired-lease-key");
        expiredLease.setCorrelationId("it-expired-lease-" + UUID.randomUUID());
        expiredLease.setActor("it-verifier");
        expiredLease.setAggregateId("expired-lease-key");
        expiredLease.setPayload(objectMapper.valueToTree(Map.of("reclaimed", true)));
        expiredLease.setStatus(OutboxStatus.PROCESSING);
        expiredLease.setClaimedAt(Instant.now().minusSeconds(600));
        expiredLease.setClaimedBy("crashed-worker-9");
        expiredLease.setOccurredAt(Instant.now().minusSeconds(600));
        expiredLease.setCreatedAt(Instant.now().minusSeconds(600));
        outboxRepository.saveAndFlush(expiredLease);

        int published = outboxPublisher.publishPendingBatch();
        assertThat(published).isGreaterThanOrEqualTo(1);
        assertThat(outboxRepository.findByEventId(expiredLeaseEventId).orElseThrow().getStatus())
                .isEqualTo(OutboxStatus.PUBLISHED);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditLogRepository.countByEventId(expiredLeaseEventId)).isEqualTo(1L)
        );
    }
}
