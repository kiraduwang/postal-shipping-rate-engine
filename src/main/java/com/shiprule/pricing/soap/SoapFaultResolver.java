package com.shiprule.pricing.soap;

import com.shiprule.error.DomainException;
import com.shiprule.observability.CorrelationIdContext;
import org.springframework.ws.soap.SoapFault;
import org.springframework.ws.soap.SoapFaultDetail;
import org.springframework.ws.soap.server.endpoint.SoapFaultDefinition;
import org.springframework.ws.soap.server.endpoint.SoapFaultMappingExceptionResolver;

import javax.xml.namespace.QName;

public class SoapFaultResolver extends SoapFaultMappingExceptionResolver {

    private static final QName ERROR_CODE_QNAME = new QName(RateQuoteEndpoint.NAMESPACE_URI, "errorCode");
    private static final QName CORRELATION_ID_QNAME = new QName(RateQuoteEndpoint.NAMESPACE_URI, "correlationId");

    @Override
    protected SoapFaultDefinition getFaultDefinition(Object endpoint, Exception ex) {
        SoapFaultDefinition definition = new SoapFaultDefinition();
        if (ex instanceof DomainException domainEx) {
            boolean serverSide = domainEx.getErrorCode().httpStatus().is5xxServerError();
            definition.setFaultCode(serverSide ? SoapFaultDefinition.SERVER : SoapFaultDefinition.CLIENT);
            definition.setFaultStringOrReason(domainEx.getMessage());
            return definition;
        }
        definition.setFaultCode(SoapFaultDefinition.SERVER);
        definition.setFaultStringOrReason("Internal server error while processing SOAP request.");
        return definition;
    }

    @Override
    protected void customizeFault(Object endpoint, Exception ex, SoapFault fault) {
        SoapFaultDetail detail = fault.addFaultDetail();
        String errorCode = ex instanceof DomainException domainEx
                ? domainEx.getErrorCode().name()
                : "INTERNAL_ERROR";
        detail.addFaultDetailElement(ERROR_CODE_QNAME).addText(errorCode);
        detail.addFaultDetailElement(CORRELATION_ID_QNAME).addText(CorrelationIdContext.currentOrGenerate());
    }
}
