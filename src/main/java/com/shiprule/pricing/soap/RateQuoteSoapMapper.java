package com.shiprule.pricing.soap;

import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.soap.generated.GetRateQuoteRequest;
import com.shiprule.soap.generated.GetRateQuoteResponse;
import org.springframework.stereotype.Component;

@Component
public class RateQuoteSoapMapper {

    public QuoteRequest toDomainRequest(GetRateQuoteRequest soapRequest) {
        return new QuoteRequest(
                soapRequest.getServiceCode(),
                soapRequest.getWeightOz(),
                soapRequest.getOriginZip(),
                soapRequest.getDestinationZip(),
                soapRequest.getLengthIn(),
                soapRequest.getWidthIn(),
                soapRequest.getHeightIn()
        );
    }

    public GetRateQuoteResponse toSoapResponse(QuoteResponse quoteResponse) {
        GetRateQuoteResponse soapResponse = new GetRateQuoteResponse();
        soapResponse.setQuoteId(quoteResponse.quoteId().toString());
        soapResponse.setServiceCode(quoteResponse.serviceCode());
        soapResponse.setWeightOz(quoteResponse.weightOz());
        soapResponse.setPostalZone(quoteResponse.postalZone());
        soapResponse.setBaseRateCents(quoteResponse.baseRateCents());
        soapResponse.setWeightChargeCents(quoteResponse.weightChargeCents());
        soapResponse.setZoneSurchargeCents(quoteResponse.zoneSurchargeCents());
        soapResponse.setTotalCents(quoteResponse.totalCents());
        soapResponse.setCurrency(quoteResponse.currency());
        soapResponse.setRuleVersion(quoteResponse.ruleVersion());
        soapResponse.setBillableWeightOz(quoteResponse.billableWeightOz());
        soapResponse.setDimensionalWeightOz(quoteResponse.dimensionalWeightOz());
        soapResponse.setDimensionalPricingApplied(quoteResponse.dimensionalPricingApplied());
        return soapResponse;
    }
}
