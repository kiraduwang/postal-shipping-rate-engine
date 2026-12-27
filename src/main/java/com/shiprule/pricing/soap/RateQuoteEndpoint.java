package com.shiprule.pricing.soap;

import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.soap.generated.GetRateQuoteRequest;
import com.shiprule.soap.generated.GetRateQuoteResponse;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;

@Endpoint
public class RateQuoteEndpoint {

    public static final String NAMESPACE_URI = "http://shiprule.com/ws/rates";

    private final PricingService pricingService;
    private final RateQuoteSoapMapper mapper;

    public RateQuoteEndpoint(PricingService pricingService, RateQuoteSoapMapper mapper) {
        this.pricingService = pricingService;
        this.mapper = mapper;
    }

    @PayloadRoot(namespace = NAMESPACE_URI, localPart = "GetRateQuoteRequest")
    @ResponsePayload
    public GetRateQuoteResponse getRateQuote(@RequestPayload GetRateQuoteRequest request) {
        QuoteRequest domainRequest = mapper.toDomainRequest(request);
        QuoteResponse domainResponse = pricingService.calculateQuote(domainRequest);
        return mapper.toSoapResponse(domainResponse);
    }
}
