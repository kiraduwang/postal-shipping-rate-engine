package com.shiprule.pricing.soap;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.soap.generated.GetRateQuoteRequest;
import com.shiprule.soap.generated.GetRateQuoteResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ws.soap.server.endpoint.SoapFaultDefinition;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateQuoteSoapEndpointTest {

    @Mock
    private PricingService pricingService;

    @Test
    void delegatesDirectlyToSharedPricingServiceWithExactFieldParity() {
        RateQuoteSoapMapper mapper = new RateQuoteSoapMapper();
        RateQuoteEndpoint endpoint = new RateQuoteEndpoint(pricingService, mapper);

        GetRateQuoteRequest soapRequest = new GetRateQuoteRequest();
        soapRequest.setServiceCode("PRIORITY_MAIL");
        soapRequest.setWeightOz(12);
        soapRequest.setOriginZip("10001");
        soapRequest.setDestinationZip("60601");

        UUID quoteId = UUID.randomUUID();
        QuoteRequest expectedDomainRequest = new QuoteRequest("PRIORITY_MAIL", 12, "10001", "60601");
        when(pricingService.calculateQuote(expectedDomainRequest)).thenReturn(new QuoteResponse(
                quoteId, "PRIORITY_MAIL", 12, 5, 950L, 540L, 440L, 1930L, "USD", 4L
        ));

        GetRateQuoteResponse soapResponse = endpoint.getRateQuote(soapRequest);

        verify(pricingService).calculateQuote(expectedDomainRequest);
        assertThat(soapResponse.getQuoteId()).isEqualTo(quoteId.toString());
        assertThat(soapResponse.getServiceCode()).isEqualTo("PRIORITY_MAIL");
        assertThat(soapResponse.getWeightOz()).isEqualTo(12);
        assertThat(soapResponse.getPostalZone()).isEqualTo(5);
        assertThat(soapResponse.getBaseRateCents()).isEqualTo(950L);
        assertThat(soapResponse.getWeightChargeCents()).isEqualTo(540L);
        assertThat(soapResponse.getZoneSurchargeCents()).isEqualTo(440L);
        assertThat(soapResponse.getTotalCents()).isEqualTo(1930L);
        assertThat(soapResponse.getCurrency()).isEqualTo("USD");
        assertThat(soapResponse.getRuleVersion()).isEqualTo(4L);
    }

    @Test
    void mapsDomainClientAndServerErrorsToAppropriateSoapFaultCodes() {
        SoapFaultResolver resolver = new SoapFaultResolver();

        SoapFaultDefinition clientFault = resolver.getFaultDefinition(
                null, new DomainException(ErrorCode.UNSUPPORTED_ROUTE, "Route unsupported")
        );
        assertThat(clientFault.getFaultCode()).isEqualTo(SoapFaultDefinition.CLIENT);
        assertThat(clientFault.getFaultStringOrReason()).isEqualTo("Route unsupported");

        SoapFaultDefinition serverFault = resolver.getFaultDefinition(
                null, new DomainException(ErrorCode.SERVICE_UNAVAILABLE, "DB unavailable")
        );
        assertThat(serverFault.getFaultCode()).isEqualTo(SoapFaultDefinition.SERVER);
    }
}
