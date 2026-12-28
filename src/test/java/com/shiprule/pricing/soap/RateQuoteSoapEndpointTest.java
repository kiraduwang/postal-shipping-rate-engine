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
import org.springframework.dao.DataAccessResourceFailureException;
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
    void delegatesDirectlyToSharedPricingServiceWithExactFieldAndDimensionalParity() {
        RateQuoteSoapMapper mapper = new RateQuoteSoapMapper();
        RateQuoteEndpoint endpoint = new RateQuoteEndpoint(pricingService, mapper);

        GetRateQuoteRequest soapRequest = new GetRateQuoteRequest();
        soapRequest.setServiceCode("PRIORITY_MAIL");
        soapRequest.setWeightOz(12);
        soapRequest.setOriginZip("10001");
        soapRequest.setDestinationZip("60601");
        soapRequest.setLengthIn(24);
        soapRequest.setWidthIn(18);
        soapRequest.setHeightIn(12);

        UUID quoteId = UUID.randomUUID();
        QuoteRequest expectedDomainRequest = new QuoteRequest("PRIORITY_MAIL", 12, "10001", "60601", 24, 18, 12);
        when(pricingService.calculateQuote(expectedDomainRequest)).thenReturn(new QuoteResponse(
                quoteId, "PRIORITY_MAIL", 12, 512, 512, true, 5, 950L, 23040L, 440L, 24430L, "USD", 4L
        ));

        GetRateQuoteResponse soapResponse = endpoint.getRateQuote(soapRequest);

        verify(pricingService).calculateQuote(expectedDomainRequest);
        assertThat(soapResponse.getQuoteId()).isEqualTo(quoteId.toString());
        assertThat(soapResponse.getServiceCode()).isEqualTo("PRIORITY_MAIL");
        assertThat(soapResponse.getWeightOz()).isEqualTo(12);
        assertThat(soapResponse.getBillableWeightOz()).isEqualTo(512);
        assertThat(soapResponse.getDimensionalWeightOz()).isEqualTo(512);
        assertThat(soapResponse.isDimensionalPricingApplied()).isTrue();
        assertThat(soapResponse.getPostalZone()).isEqualTo(5);
        assertThat(soapResponse.getBaseRateCents()).isEqualTo(950L);
        assertThat(soapResponse.getWeightChargeCents()).isEqualTo(23040L);
        assertThat(soapResponse.getZoneSurchargeCents()).isEqualTo(440L);
        assertThat(soapResponse.getTotalCents()).isEqualTo(24430L);
        assertThat(soapResponse.getCurrency()).isEqualTo("USD");
        assertThat(soapResponse.getRuleVersion()).isEqualTo(4L);
    }

    @Test
    void mapsDomainAndTransientDatabaseErrorsConsistentlyToSoapFaultCodes() {
        SoapFaultResolver resolver = new SoapFaultResolver();

        SoapFaultDefinition clientFault = resolver.getFaultDefinition(
                null, new DomainException(ErrorCode.UNSUPPORTED_ROUTE, "Route unsupported")
        );
        assertThat(clientFault.getFaultCode()).isEqualTo(SoapFaultDefinition.CLIENT);
        assertThat(clientFault.getFaultStringOrReason()).isEqualTo("Route unsupported");

        SoapFaultDefinition dbFault = resolver.getFaultDefinition(
                null, new DataAccessResourceFailureException("PostgreSQL connection refused")
        );
        assertThat(dbFault.getFaultCode()).isEqualTo(SoapFaultDefinition.SERVER);
        assertThat(dbFault.getFaultStringOrReason()).contains("temporarily unavailable");
    }
}
