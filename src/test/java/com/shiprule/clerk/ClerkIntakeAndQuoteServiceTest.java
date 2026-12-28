package com.shiprule.clerk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.policy.ScreeningStatus;
import com.shiprule.pricing.PackageDimensions;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.pricing.RateComparisonResult;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewService;
import com.shiprule.shipment.AiUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClerkIntakeAndQuoteServiceTest {

    @Mock
    private ClerkIntakeExtractor clerkIntakeExtractor;

    @Mock
    private PricingService pricingService;

    @Mock
    private ManualReviewService manualReviewService;

    private PolicyScreener policyScreener;
    private ClerkIntakeService intakeService;
    private ClerkQuoteService quoteService;

    @BeforeEach
    void setUp() {
        policyScreener = new PolicyScreener();
        intakeService = new ClerkIntakeService(
                clerkIntakeExtractor,
                new DeterministicIntakeParser(),
                policyScreener,
                pricingService,
                0.85
        );
        quoteService = new ClerkQuoteService(
                policyScreener,
                pricingService,
                manualReviewService,
                new ObjectMapper(),
                Clock.systemUTC()
        );
    }

    @Test
    void offlineFallbackPreservesVerificationAcrossRepeatedAnalyzeAndCompareCalls() {
        when(clerkIntakeExtractor.extract(anyString()))
                .thenThrow(new AiUnavailableException("AI provider credentials are not configured."));
        when(pricingService.compareRates(eq("02108"), eq("90001"), eq(32), eq(null), any()))
                .thenReturn(new RateComparisonResult("02108", "90001", 32, null, 8, "USD", ScreeningStatus.SURFACE_ONLY, List.of()));

        ClerkIntakeForm form = new ClerkIntakeForm();
        form.setRawIntakeText("2 lb box from Boston 02108 to Los Angeles CA 90001 - spare lithium-ion battery");

        ClerkIntakeService.ClerkAnalysisResult first = intakeService.analyze(form);
        assertThat(first.requiresClerkVerification()).isTrue();
        assertThat(first.form().isPendingVerification()).isTrue();

        // Repeated Analyze on already-populated form must NOT clear verification requirement (H2)
        ClerkIntakeService.ClerkAnalysisResult secondAnalyze = intakeService.analyze(first.form());
        assertThat(secondAnalyze.requiresClerkVerification()).isTrue();

        // Compare Rates Only must also preserve verification requirement
        ClerkIntakeService.ClerkAnalysisResult refreshed = intakeService.compareOnly(first.form());
        assertThat(refreshed.requiresClerkVerification()).isTrue();
        verify(manualReviewService, never()).queueForReview(any(), any(), any(), any());
    }

    @Test
    void aiSuccessStillExtractsDimensionsDeterministically() {
        when(clerkIntakeExtractor.extract(anyString())).thenReturn(new ClerkExtraction(
                "02108", "90001", 32, "Foam pillows", 0.96, false
        ));
        when(pricingService.compareRates(eq("02108"), eq("90001"), eq(32), eq(new PackageDimensions(24, 18, 12)), any()))
                .thenReturn(new RateComparisonResult("02108", "90001", 32, new PackageDimensions(24, 18, 12), 8, "USD", ScreeningStatus.CLEAR, List.of()));

        ClerkIntakeForm form = new ClerkIntakeForm();
        form.setRawIntakeText("2 lb box 24x18x12 in from 02108 to 90001 - foam pillows");

        ClerkIntakeService.ClerkAnalysisResult result = intakeService.analyze(form);
        assertThat(result.aiStatus()).isEqualTo(ClerkIntakeService.AiStatus.AI_EXTRACTED);
        assertThat(result.form().getLengthIn()).isEqualTo(24);
        assertThat(result.form().getWidthIn()).isEqualTo(18);
        assertThat(result.form().getHeightIn()).isEqualTo(12);
        assertThat(result.requiresClerkVerification()).isTrue();
    }

    @Test
    void blocksIssuanceWhenContentsDescriptionIsMissingEvenIfRawRoutingTextIsPresent() {
        // B2 regression: rawIntakeText has routing+weight only, contentsDescription is blank -> MUST block issuance
        ClerkPreviewSnapshot noContents = sampleSnapshot(
                "tok-no-contents",
                "from 02108 to 90001 2 lb",
                "",
                false,
                null,
                ClerkIntakeService.AiStatus.SKIPPED,
                Map.of("GROUND_ADVANTAGE", new ClerkPreviewSnapshot.PreviewedRate(0L, 32, null, false, 1650L)),
                Instant.now().plusSeconds(300)
        );
        assertThatThrownBy(() -> quoteService.issueQuote(noContents, "GROUND_ADVANTAGE", false, true))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CONFIRMATION_REQUIRED);
        verify(pricingService, never()).issuePolicyCheckedQuote(any(), any(), any(), any());
    }

    @Test
    void previewStoreEnforcesAtomicReservationAndNeverEvictsReservedEntries() {
        ClerkSessionPreviewStore store = new ClerkSessionPreviewStore(Clock.systemUTC());
        MockHttpSession session = new MockHttpSession();

        ClerkIntakeForm form = ClerkSample.STANDARD.toForm();
        ClerkIntakeService.ClerkAnalysisResult analysis = new ClerkIntakeService.ClerkAnalysisResult(
                form, ClerkIntakeService.AiStatus.SKIPPED, "ok", null,
                PolicyScreeningResult.clear(), null, List.of(), null, List.of(), false, false
        );

        ClerkPreviewSnapshot first = store.store(
                session, analysis, null, 8,
                Map.of("GROUND_ADVANTAGE", new ClerkPreviewSnapshot.PreviewedRate(0L, 32, null, false, 1650L)),
                null
        );
        Optional<ClerkSessionPreviewStore.PreviewReservation> reserved = store.reserve(session, first.token());
        assertThat(reserved).isPresent();
        // Concurrent second reserve fails
        assertThat(store.reserve(session, first.token())).isEmpty();

        // Store 15 additional previews -> reserved entry must NEVER be evicted (M1)
        for (int i = 0; i < 15; i++) {
            store.store(session, analysis, null, 8,
                    Map.of("GROUND_ADVANTAGE", new ClerkPreviewSnapshot.PreviewedRate(0L, 32, null, false, 1650L)),
                    null);
        }
        // Release reserved entry -> must still be present and re-reservable!
        store.release(session, reserved.get());
        Optional<ClerkSessionPreviewStore.PreviewReservation> reReserved = store.reserve(session, first.token());
        assertThat(reReserved).isPresent();

        store.complete(session, reReserved.get());
        assertThat(store.reserve(session, first.token())).isEmpty();
    }

    @Test
    void delegatesIssuanceWithAuthoritativeScreeningAndVerifiesSerializableSessionObjects() throws Exception {
        PackageDimensions dims = new PackageDimensions(24, 18, 12);
        ClerkPreviewSnapshot preview = new ClerkPreviewSnapshot(
                "tok-2",
                "2 lb box with spare lithium battery",
                "02108",
                "90001",
                32,
                dims,
                8,
                "Cotton shirts",
                false,
                null,
                ClerkIntakeService.AiStatus.SKIPPED,
                "ok",
                policyScreener.screen("spare lithium battery", "Cotton shirts"),
                null,
                List.of(),
                null,
                List.of(),
                false,
                Map.of("GROUND_ADVANTAGE", new ClerkPreviewSnapshot.PreviewedRate(2L, 512, 512, true, 13650L)),
                null,
                Instant.now().plusSeconds(300)
        );
        QuoteResponse quote = new QuoteResponse(
                UUID.randomUUID(), "GROUND_ADVANTAGE", 32, 512, 512, true, 8, 500L, 12800L, 350L, 13650L, "USD", 2L
        );
        when(pricingService.issuePolicyCheckedQuote(
                eq(new QuoteRequest("GROUND_ADVANTAGE", 32, "02108", "90001", 24, 18, 12)),
                eq(new PricingService.PreviewGuard(2L, 8, 512, 13650L)),
                any(PolicyScreeningResult.class),
                eq(new PricingService.ClerkConfirmation(true, true))
        )).thenReturn(quote);

        ClerkQuoteService.IssuedQuoteReceipt receipt = quoteService.issueQuote(preview, "GROUND_ADVANTAGE", true, true);
        assertThat(receipt.quote()).isEqualTo(quote);

        assertThat(roundTripSerialize(preview)).isEqualTo(preview);
        assertThat(roundTripSerialize(receipt)).isEqualTo(receipt);
    }

    @Test
    void explicitReviewSubmissionPreservesBothRawAndConflictingHazardousContents() {
        ClerkPreviewSnapshot snapshot = sampleSnapshot(
                "tok-rev",
                "Two cotton shirts",
                "Gasoline",
                false,
                0.50,
                ClerkIntakeService.AiStatus.LOW_CONFIDENCE,
                Map.of(),
                Instant.now().plusSeconds(300)
        );
        ManualReview review = new ManualReview();
        review.setId(99L);
        when(manualReviewService.queueForReview(anyString(), anyString(), eq(0.50), eq("CLERK_PROHIBITED_HAZMAT")))
                .thenReturn(review);

        ManualReview saved = quoteService.submitManualReview(snapshot);
        assertThat(saved.getId()).isEqualTo(99L);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(manualReviewService).queueForReview(
                payloadCaptor.capture(), anyString(), eq(0.50), eq("CLERK_PROHIBITED_HAZMAT")
        );
        assertThat(payloadCaptor.getValue())
                .contains("Two cotton shirts")
                .contains("Gasoline")
                .contains("POLICY_PROHIBITED_HAZMAT");
    }

    private ClerkPreviewSnapshot sampleSnapshot(
            String token, String raw, String contents, boolean verifyReq, Double conf,
            ClerkIntakeService.AiStatus status, Map<String, ClerkPreviewSnapshot.PreviewedRate> rates, Instant exp
    ) {
        return new ClerkPreviewSnapshot(
                token, raw, "02108", "90001", 32, null, 8, contents, verifyReq, conf, status,
                "banner", PolicyScreeningResult.clear(), null, List.of(), null, List.of(), false, rates, null, exp
        );
    }

    @SuppressWarnings("unchecked")
    private <T> T roundTripSerialize(T obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(bos)) {
            oos.writeObject(obj);
        }
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(bos.toByteArray()))) {
            return (T) ois.readObject();
        }
    }
}
