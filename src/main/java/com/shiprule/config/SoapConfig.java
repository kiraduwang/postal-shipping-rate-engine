package com.shiprule.config;

import com.shiprule.pricing.soap.RateQuoteEndpoint;
import com.shiprule.pricing.soap.SoapFaultResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.ws.config.annotation.WsConfigurer;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor;
import org.springframework.ws.wsdl.wsdl11.DefaultWsdl11Definition;
import org.springframework.xml.xsd.SimpleXsdSchema;
import org.springframework.xml.xsd.XsdSchema;

import java.util.List;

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
        PayloadValidatingInterceptor interceptor = new PayloadValidatingInterceptor();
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
