package com.shiprule.config;

import com.shiprule.error.ErrorCode;
import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.pricing.soap.RateQuoteEndpoint;
import com.shiprule.pricing.soap.SoapFaultResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.ws.WebServiceMessage;
import org.springframework.ws.config.annotation.WsConfigurer;
import org.springframework.ws.context.MessageContext;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.soap.SoapBody;
import org.springframework.ws.soap.SoapFault;
import org.springframework.ws.soap.SoapFaultDetail;
import org.springframework.ws.soap.SoapMessage;
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor;
import org.springframework.ws.wsdl.wsdl11.DefaultWsdl11Definition;
import org.springframework.xml.xsd.SimpleXsdSchema;
import org.springframework.xml.xsd.XsdSchema;
import org.xml.sax.SAXParseException;

import java.util.List;
import java.util.Locale;

/**
 * Intentionally omits @EnableWs so Spring Boot's WebServicesAutoConfiguration stays active
 * and registers MessageDispatcherServlet at spring.webservices.path (/ws).
 */
@Configuration
public class SoapConfig implements WsConfigurer {

    @Bean
    public XsdSchema ratesSchema() {
        return new SimpleXsdSchema(new ClassPathResource("xsd/rates.xsd"));
    }

    @Bean(name = "rates")
    public DefaultWsdl11Definition defaultWsdl11Definition(XsdSchema ratesSchema) {
        DefaultWsdl11Definition wsdl11Definition = new DefaultWsdl11Definition();
        wsdl11Definition.setPortTypeName("RatesPort");
        wsdl11Definition.setLocationUri("/ws");
        wsdl11Definition.setTargetNamespace(RateQuoteEndpoint.NAMESPACE_URI);
        wsdl11Definition.setSchema(ratesSchema);
        return wsdl11Definition;
    }

    @Bean
    public PayloadValidatingInterceptor payloadValidatingInterceptor(XsdSchema ratesSchema) {
        PayloadValidatingInterceptor interceptor = new PayloadValidatingInterceptor() {
            @Override
            protected boolean handleRequestValidationErrors(
                    MessageContext messageContext,
                    SAXParseException[] errors
            ) {
                WebServiceMessage response = messageContext.getResponse();
                if (response instanceof SoapMessage soapResponse) {
                    SoapBody body = soapResponse.getSoapBody();
                    SoapFault fault = body.addClientOrSenderFault("SOAP request failed XSD schema validation.", Locale.ENGLISH);
                    SoapFaultDetail detail = fault.addFaultDetail();
                    detail.addFaultDetailElement(SoapFaultResolver.ERROR_CODE_QNAME)
                            .addText(ErrorCode.INVALID_REQUEST.name());
                    detail.addFaultDetailElement(SoapFaultResolver.CORRELATION_ID_QNAME)
                            .addText(CorrelationIdContext.currentOrGenerate());
                    if (errors != null && errors.length > 0 && errors[0].getMessage() != null) {
                        detail.addFaultDetailElement(getDetailElementName())
                                .addText(errors[0].getMessage());
                    }
                }
                return false;
            }
        };
        interceptor.setXsdSchema(ratesSchema);
        interceptor.setValidateRequest(true);
        interceptor.setValidateResponse(false);
        return interceptor;
    }

    @Bean
    public SoapFaultResolver soapFaultResolver() {
        SoapFaultResolver resolver = new SoapFaultResolver();
        resolver.setOrder(1);
        return resolver;
    }

    @Override
    public void addInterceptors(List<EndpointInterceptor> interceptors) {
        interceptors.add(payloadValidatingInterceptor(ratesSchema()));
    }
}
