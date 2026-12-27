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
import org.springframework.transaction.support.TransactionTemplate;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "shiprule.outbox.poll-delay-ms=250",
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
    void restAndSoapReturnIdenticalBreakdownOverRealHttpAndExposeWsdl() throws Exception {
        // 1. Verify WSDL endpoint is dynamically served by Spring-WS MessageDispatcherServlet over real HTTP
        ResponseEntity<String> wsdlResponse = restTemplate.getForEntity("/ws/rates.wsdl", String.class);
        assertThat(wsdlResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(wsdlResponse.getBody())
                .contains("GetRateQuote")
                .contains("RatesPort");

        String restCorrelationId = "it-parity-rest-" + UUID.randomUUID();

        // 2. REST quote for Boston (02108, leading zero) -> Los Angeles (90001), Zone 8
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
                .andExpect(jsonPath("$.currency").value("USD"))
                .andReturn();

        JsonNode restJson = objectMapper.readTree(restResult.getResponse().getContentAsString());

        // 3. Real HTTP SOAP POST to /ws verifying servlet wiring, correlation header, and identical total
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
                .containsPattern("<(?:[\\w-]+:)?totalCents>" + restJson.get("totalCents").asText() + "</(?:[\\w-]+:)?totalCents>")
                .containsPattern("<(?:[\\w-]+:)?postalZone>8</(?:[\\w-]+:)?postalZone>");

        // 4. Verify SOAP XML field-by-field parity and XSD validation fault via MockWebServiceClient
        StringSource soapPayload = new StringSource("""
                <rates:GetRateQuoteRequest xmlns:rates="http://shiprule.com/ws/rates">
                    <rates:serviceCode>PRIORITY_MAIL</rates:serviceCode>
                    <rates:weightOz>10</rates:weightOz>
                    <rates:originZip>02108</rates:originZip>
                    <rates:destinationZip>90001</rates:destinationZip>
                </rates:GetRateQuoteRequest>
                """);
        Map<String, String> namespaces = Map.of("rates", "http://shiprule.com/ws/rates");
        soapClient.sendRequest(RequestCreators.withPayload(soapPayload))
                .andExpect(ResponseMatchers.noFault())
                .andExpect(ResponseMatchers.xpath("//rates:serviceCode", namespaces)
                        .evaluatesTo(restJson.get("serviceCode").asText()))
                .andExpect(ResponseMatchers.xpath("//rates:postalZone", namespaces)
                        .evaluatesTo(restJson.get("postalZone").asText()))
                .andExpect(ResponseMatchers.xpath("//rates:baseRateCents", namespaces)
                        .evaluatesTo(restJson.get("baseRateCents").asText()))
                .andExpect(ResponseMatchers.xpath("//rates:weightChargeCents", namespaces)
                        .evaluatesTo(restJson.get("weightChargeCents").asText()))
                .andExpect(ResponseMatchers.xpath("//rates:zoneSurchargeCents", namespaces)
                        .evaluatesTo(restJson.get("zoneSurchargeCents").asText()))
                .andExpect(ResponseMatchers.xpath("//rates:totalCents", namespaces)
                        .evaluatesTo(restJson.get("totalCents").asText()))
                .andExpect(ResponseMatchers.xpath("//rates:ruleVersion", namespaces)
                        .evaluatesTo(restJson.get("ruleVersion").asText()));

        StringSource invalidSoapRequest = new StringSource("""
                <rates:GetRateQuoteRequest xmlns:rates="http://shiprule.com/ws/rates">
                    <rates:serviceCode>PRIORITY_MAIL</rates:serviceCode>
                    <rates:weightOz>10</rates:weightOz>
                    <rates:originZip>INVALID</rates:originZip>
                    <rates:destinationZip>90001</rates:destinationZip>
                </rates:GetRateQuoteRequest>
                """);
        soapClient.sendRequest(RequestCreators.withPayload(invalidSoapRequest))
                .andExpect(ResponseMatchers.clientOrSenderFault());

        // 5. Verify QUOTE_ISSUED outbox event flowed through Kafka into PostgreSQL audit_log
        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDesc(
                            "QUOTE_ISSUED", restCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            AuditLog logEntry = entries.get(0);
            assertThat(logEntry.getPayload().get("totalCents").asLong())
                    .isEqualTo(restJson.get("totalCents").asLong());
            assertThat(logEntry.getPayload().get("perOunceCents").asInt()).isPositive();
            assertThat(logEntry.getPayload().get("originZip3").asText()).isEqualTo("021");
        });
    }

    @Test
    void adminRuleUpdateImmediatelyChangesQuotesEnforcesOptimisticLockAndDeduplicatesKafkaReplay() throws Exception {
        // Verify rendered admin HTML includes CSRF hidden input
        MvcResult rulesPage = mockMvc.perform(get("/admin/rules"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(rulesPage.getResponse().getContentAsString()).contains("name=\"_csrf\"");

        RateRule initialRule = rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow();
        Long initialVersion = initialRule.getVersion();
        int updatedBaseRate = initialRule.getBaseRateCents() + 125;

        // 1. Admin updates GROUND_ADVANTAGE with valid CSRF and current version
        mockMvc.perform(post("/admin/rules/{id}", initialRule.getId())
                        .with(csrf())
                        .param("baseRateCents", String.valueOf(updatedBaseRate))
                        .param("perOunceCents", String.valueOf(initialRule.getPerOunceCents()))
                        .param("perZoneCents", String.valueOf(initialRule.getPerZoneCents()))
                        .param("maxWeightOz", String.valueOf(initialRule.getMaxWeightOz()))
                        .param("active", "true")
                        .param("version", String.valueOf(initialVersion)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/rules"))
                .andExpect(flash().attributeExists("successMessage"));

        // 2. Stale-version submission is rejected and does NOT overwrite the database
        mockMvc.perform(post("/admin/rules/{id}", initialRule.getId())
                        .with(csrf())
                        .param("baseRateCents", "99999")
                        .param("perOunceCents", "25")
                        .param("perZoneCents", "50")
                        .param("maxWeightOz", "1120")
                        .param("active", "true")
                        .param("version", String.valueOf(initialVersion)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/rules"))
                .andExpect(flash().attributeExists("errorMessage"));

        RateRule afterConflict = rateRuleRepository.findByServiceCode("GROUND_ADVANTAGE").orElseThrow();
        assertThat(afterConflict.getBaseRateCents()).isEqualTo(updatedBaseRate);
        assertThat(afterConflict.getVersion()).isEqualTo(initialVersion + 1);

        // 3. Subsequent JDBC quote immediately uses the updated rate and new version
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCode": "GROUND_ADVANTAGE",
                                  "weightOz": 4,
                                  "originZip": "10001",
                                  "destinationZip": "10019"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.baseRateCents").value(updatedBaseRate))
                .andExpect(jsonPath("$.postalZone").value(1))
                .andExpect(jsonPath("$.zoneSurchargeCents").value(0))
                .andExpect(jsonPath("$.ruleVersion").value(initialVersion + 1));

        // 4. Verify RULE_UPDATED landed in audit_log, replay exact duplicate, then send sentinel event on same partition
        outboxPublisher.publishPendingBatch();
        AuditLog[] captured = new AuditLog[1];
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> updates = auditLogRepository
                    .findByEventTypeOrderByCreatedAtDesc("RULE_UPDATED", PageRequest.of(0, 10))
                    .getContent();
            assertThat(updates).isNotEmpty();
            captured[0] = updates.get(0);
        });

        AuditLog existing = captured[0];
        AuditEvent duplicateEnvelope = new AuditEvent(
                existing.getEventId(),
                existing.getEventType(),
                existing.getSchemaVersion(),
                existing.getOccurredAt(),
                existing.getCorrelationId(),
                existing.getActor(),
                existing.getAggregateId(),
                existing.getPayload()
        );
        UUID sentinelEventId = UUID.randomUUID();
        AuditEvent sentinelEnvelope = new AuditEvent(
                sentinelEventId,
                "RULE_UPDATED",
                1,
                Instant.now(),
                "it-sentinel-" + sentinelEventId,
                "it-verifier",
                existing.getAggregateId(),
                objectMapper.valueToTree(Map.of("sentinel", true))
        );

        kafkaTemplate.send("shiprule.audit.events", existing.getAggregateId(),
                objectMapper.writeValueAsString(duplicateEnvelope)).get();
        kafkaTemplate.send("shiprule.audit.events", existing.getAggregateId(),
                objectMapper.writeValueAsString(sentinelEnvelope)).get();

        // Wait until the sentinel (ordered after the duplicate on single-partition topic) is persisted
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditLogRepository.countByEventId(sentinelEventId)).isEqualTo(1L)
        );
        assertThat(auditLogRepository.countByEventId(existing.getEventId())).isEqualTo(1L);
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
                .andExpect(jsonPath("$.reviewId").isNumber())
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andReturn();

        Long reviewId = objectMapper.readTree(result.getResponse().getContentAsString()).get("reviewId").asLong();
        ManualReview review = manualReviewRepository.findById(reviewId).orElseThrow();
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PENDING);

        // Verify Thymeleaf escapes raw shipment markup cleanly and renders CSRF hidden input
        MvcResult reviewsPage = mockMvc.perform(get("/admin/reviews"))
                .andExpect(status().isOk())
                .andReturn();
        String html = reviewsPage.getResponse().getContentAsString();
        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html).doesNotContain("<script>alert(1)</script>");
        assertThat(html).contains("name=\"_csrf\"");

        // Verify MANUAL_REVIEW_QUEUED audit event does NOT leak raw PII address text
        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDesc(
                            "MANUAL_REVIEW_QUEUED", correlationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            String payloadString = entries.get(0).getPayload().toString();
            assertThat(payloadString).contains("payloadSha256");
            assertThat(payloadString).doesNotContain("Evergreen Terrace");
        });

        // Operator approves with PII-like note; verify audit event records metadata only, never raw note text
        String approvalCorrelationId = "it-review-approve-" + UUID.randomUUID();
        mockMvc.perform(post("/admin/reviews/{id}/decision", reviewId)
                        .header("X-Correlation-Id", approvalCorrelationId)
                        .with(csrf())
                        .param("decision", "APPROVED")
                        .param("reviewNotes", "Verified phone 555-0199 at 742 Evergreen Terrace")
                        .param("version", String.valueOf(review.getVersion())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/reviews"))
                .andExpect(flash().attributeExists("successMessage"));

        ManualReview approved = manualReviewRepository.findById(reviewId).orElseThrow();
        assertThat(approved.getStatus()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(approved.getReviewedBy()).isNotBlank();

        outboxPublisher.publishPendingBatch();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<AuditLog> entries = auditLogRepository
                    .findByEventTypeAndCorrelationIdOrderByCreatedAtDesc(
                            "MANUAL_REVIEW_APPROVED", approvalCorrelationId, PageRequest.of(0, 10))
                    .getContent();
            assertThat(entries).hasSize(1);
            JsonNode payload = entries.get(0).getPayload();
            assertThat(payload.get("hasReviewNotes").asBoolean()).isTrue();
            assertThat(payload.toString()).doesNotContain("555-0199").doesNotContain("Evergreen Terrace");
        });
    }

    @Test
    void malformedAuditMessageIsRoutedToDeadLetterTopic() throws Exception {
        String poisonPayload = "{malformed-audit-json-" + UUID.randomUUID();
        kafkaTemplate.send("shiprule.audit.events", "poison-key", poisonPayload).get();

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
                outboxRepository.markPublishedIfOwned(saved.getId(), "stale-worker-1", Instant.now())
        );
        assertThat(staleUpdateCount).isZero();
        assertThat(outboxRepository.findById(saved.getId()).orElseThrow().getStatus())
                .isEqualTo(OutboxStatus.PROCESSING);

        Integer activeUpdateCount = transactionTemplate.execute(status ->
                outboxRepository.markPublishedIfOwned(saved.getId(), "active-worker-2", Instant.now())
        );
        assertThat(activeUpdateCount).isEqualTo(1);
        assertThat(outboxRepository.findById(saved.getId()).orElseThrow().getStatus())
                .isEqualTo(OutboxStatus.PUBLISHED);
    }
}
