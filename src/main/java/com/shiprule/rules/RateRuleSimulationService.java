package com.shiprule.rules;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.pricing.BillableWeight;
import com.shiprule.pricing.BillableWeightCalculator;
import com.shiprule.pricing.PackageDimensions;
import com.shiprule.pricing.RateCalculator;
import com.shiprule.pricing.RateSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Side-effect-free What-If Pricing & Policy Impact Simulator for Rate Rule edits.
 * Never modifies PostgreSQL state or emits audit events.
 */
@Service
public class RateRuleSimulationService {

    private static final List<BenchmarkParcel> BENCHMARKS = List.of(
            new BenchmarkParcel("Local 1 lb Parcel (Zone 1)", 16, 1, null),
            new BenchmarkParcel("Cross-Country 2 lb Parcel (Zone 8)", 32, 8, null),
            new BenchmarkParcel("Regional 10 lb Parcel (Zone 5)", 160, 5, null),
            new BenchmarkParcel("Oversized 2 lb Box 24×18×12 in (Zone 8)", 32, 8, new PackageDimensions(24, 18, 12))
    );

    private final RateRuleRepository rateRuleRepository;
    private final BillableWeightCalculator billableWeightCalculator;
    private final RateCalculator rateCalculator;

    public RateRuleSimulationService(
            RateRuleRepository rateRuleRepository,
            BillableWeightCalculator billableWeightCalculator,
            RateCalculator rateCalculator
    ) {
        this.rateRuleRepository = rateRuleRepository;
        this.billableWeightCalculator = billableWeightCalculator;
        this.rateCalculator = rateCalculator;
    }

    @Transactional(readOnly = true)
    public SimulationResult simulate(Long ruleId, RateRuleForm proposedForm) {
        if (proposedForm.getActive() == null) {
            throw new DomainException(ErrorCode.INVALID_REQUEST, "Service active state is required.");
        }

        RateRule existing = rateRuleRepository.findById(ruleId)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.SERVICE_NOT_FOUND,
                        "Rate rule with id " + ruleId + " was not found."
                ));

        if (!Objects.equals(existing.getVersion(), proposedForm.getVersion())) {
            throw new DomainException(
                    ErrorCode.STALE_VERSION,
                    "Rate rule '" + existing.getServiceCode()
                            + "' changed concurrently (expected v" + proposedForm.getVersion()
                            + ", current v" + existing.getVersion() + "). Reload before simulating."
            );
        }

        RateSnapshot currentSnapshot = existing.toSnapshot();
        RateSnapshot proposedSnapshot = new RateSnapshot(
                existing.getId(),
                existing.getServiceCode(),
                existing.getDisplayName(),
                proposedForm.getBaseRateCents(),
                proposedForm.getPerOunceCents(),
                proposedForm.getPerZoneCents(),
                proposedForm.getMaxWeightOz(),
                proposedForm.getActive(),
                proposedForm.getRequiresAirEligibility() != null
                        ? proposedForm.getRequiresAirEligibility()
                        : existing.isRequiresAirEligibility(),
                proposedForm.getDimensionalEnabled() != null
                        ? proposedForm.getDimensionalEnabled()
                        : existing.isDimensionalEnabled(),
                proposedForm.getDimensionalDivisor() != null
                        ? proposedForm.getDimensionalDivisor()
                        : existing.getDimensionalDivisor(),
                proposedForm.getDimensionalThresholdCubicIn() != null
                        ? proposedForm.getDimensionalThresholdCubicIn()
                        : existing.getDimensionalThresholdCubicIn(),
                existing.getVersion()
        );

        List<ScenarioDelta> scenarios = new ArrayList<>();
        for (BenchmarkParcel parcel : BENCHMARKS) {
            BillableWeight currentBw = billableWeightCalculator.calculate(parcel.actualWeightOz(), parcel.dimensions(), currentSnapshot);
            BillableWeight proposedBw = billableWeightCalculator.calculate(parcel.actualWeightOz(), parcel.dimensions(), proposedSnapshot);

            Long currentTotal = currentSnapshot.active() && currentBw.billableWeightOz() <= currentSnapshot.maxWeightOz()
                    ? rateCalculator.calculate(currentSnapshot, currentBw.billableWeightOz(), parcel.zone()).totalCents()
                    : null;
            Long proposedTotal = proposedSnapshot.active() && proposedBw.billableWeightOz() <= proposedSnapshot.maxWeightOz()
                    ? rateCalculator.calculate(proposedSnapshot, proposedBw.billableWeightOz(), parcel.zone()).totalCents()
                    : null;

            Long deltaCents = (currentTotal != null && proposedTotal != null)
                    ? proposedTotal - currentTotal
                    : null;
            String availabilityLabel;
            if (currentTotal == null && proposedTotal == null) {
                availabilityLabel = "Unchanged (Ineligible)";
            } else if (currentTotal == null) {
                availabilityLabel = "Newly Eligible";
            } else if (proposedTotal == null) {
                availabilityLabel = "Newly Ineligible";
            } else {
                availabilityLabel = null;
            }

            scenarios.add(new ScenarioDelta(
                    parcel.label(),
                    currentBw.billableWeightOz(),
                    proposedBw.billableWeightOz(),
                    currentTotal,
                    proposedTotal,
                    deltaCents,
                    availabilityLabel
            ));
        }

        boolean hasAnyChange = !currentSnapshot.equals(proposedSnapshot);
        String policyImpact = describePolicyImpact(currentSnapshot, proposedSnapshot, hasAnyChange);

        return new SimulationResult(
                existing.getId(),
                existing.getServiceCode(),
                existing.getDisplayName(),
                existing.getVersion(),
                hasAnyChange,
                policyImpact,
                scenarios
        );
    }

    private String describePolicyImpact(RateSnapshot current, RateSnapshot proposed, boolean hasAnyChange) {
        if (!hasAnyChange) {
            return "No pricing or policy changes proposed (saving will be skipped as a no-op).";
        }
        List<String> notes = new ArrayList<>();
        if (current.active() != proposed.active()) {
            notes.add(proposed.active()
                    ? "Service will become ACTIVE and quoteable across REST, SOAP, and Smart Counter."
                    : "Service will become INACTIVE and rejected with 422 SERVICE_INACTIVE.");
        }
        if (current.requiresAirEligibility() != proposed.requiresAirEligibility()) {
            notes.add(proposed.requiresAirEligibility()
                    ? "Transport policy tightening: surface-only items (lithium batteries, aerosols) will be RESTRICTED on this service."
                    : "Transport policy widening: surface-only items will become eligible with clerk surface-handling confirmation.");
        }
        if (current.dimensionalEnabled() != proposed.dimensionalEnabled()
                || current.dimensionalDivisor() != proposed.dimensionalDivisor()
                || current.dimensionalThresholdCubicIn() != proposed.dimensionalThresholdCubicIn()) {
            notes.add(proposed.dimensionalEnabled()
                    ? "Dimensional weight active above " + proposed.dimensionalThresholdCubicIn()
                      + " cu in (divisor " + proposed.dimensionalDivisor() + ")."
                    : "Dimensional weight disabled; oversized boxes will bill by actual weight only.");
        }
        return notes.isEmpty()
                ? "Pricing parameters adjusted; transport and eligibility policy unchanged."
                : String.join(" ", notes);
    }

    private record BenchmarkParcel(String label, int actualWeightOz, int zone, PackageDimensions dimensions) {
    }

    public record ScenarioDelta(
            String label,
            int currentBillableOz,
            int proposedBillableOz,
            Long currentTotalCents,
            Long proposedTotalCents,
            Long deltaCents,
            String availabilityLabel
    ) {
    }

    public record SimulationResult(
            Long ruleId,
            String serviceCode,
            String displayName,
            long version,
            boolean hasAnyChange,
            String policyImpact,
            List<ScenarioDelta> scenarios
    ) {
    }
}
