package com.insuranceops.legacy;

import javax.xml.transform.Source;

import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import org.springframework.ws.soap.server.endpoint.annotation.FaultCode;
import org.springframework.ws.soap.server.endpoint.annotation.SoapFault;
import org.springframework.xml.transform.StringSource;
import org.w3c.dom.Element;

@Endpoint
class CustomerEndpoint {
    private static final String NAMESPACE = "urn:insuranceops:legacy:customers:v1";

    @PayloadRoot(namespace = NAMESPACE, localPart = "GetCustomerRequest")
    @ResponsePayload
    public Source getCustomer(@RequestPayload Element request) {
        String customerId = request.getElementsByTagNameNS(NAMESPACE, "customerId").item(0).getTextContent();
        if (Long.parseLong(customerId.strip()) != 1001) {
            throw new CustomerNotFoundException();
        }

        return new StringSource("""
                <GetCustomerResponse xmlns="urn:insuranceops:legacy:customers:v1">
                    <customerId>1001</customerId>
                    <fullName>Deniz Kaya</fullName>
                </GetCustomerResponse>
                """);
    }

    @SoapFault(faultCode = FaultCode.CLIENT, faultStringOrReason = "Customer not found")
    static class CustomerNotFoundException extends RuntimeException {
    }
}
