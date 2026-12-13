package com.insuranceops.main;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import javax.xml.XMLConstants;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.transport.http.HttpUrlConnectionMessageSender;
import org.springframework.xml.transform.StringSource;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

@Component
public class CustomerSoapClient {
    private static final String NAMESPACE = "urn:insuranceops:legacy:customers:v1";
    private static final String INVALID_RESPONSE = "Invalid GetCustomer SOAP response";

    private final WebServiceTemplate webService;
    private final Schema customerSchema;

    CustomerSoapClient(@Value("${legacy.soap.uri:http://127.0.0.1:8081/ws}") String serviceUri)
            throws IOException, SAXException {
        var sender = new HttpUrlConnectionMessageSender();
        sender.setConnectionTimeout(Duration.ofSeconds(5));
        sender.setReadTimeout(Duration.ofSeconds(5));
        webService = new WebServiceTemplate();
        webService.setMessageSender(sender);
        webService.setDefaultUri(serviceUri);

        var schemaFactory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        schemaFactory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        schemaFactory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        try (var schema = new ClassPathResource("soap/customers.xsd").getInputStream()) {
            customerSchema = schemaFactory.newSchema(new StreamSource(schema));
        }
    }

    public Customer getCustomer(long customerId) {
        if (customerId < 1) {
            throw new IllegalArgumentException("Customer ID must be positive");
        }

        var request = new StringSource(String.format(Locale.ROOT, """
                <GetCustomerRequest xmlns="%s">
                    <customerId>%d</customerId>
                </GetCustomerRequest>
                """, NAMESPACE, customerId));
        var result = new DOMResult();
        if (!webService.sendSourceAndReceiveToResult(request, result) || result.getNode() == null) {
            throw new IllegalStateException(INVALID_RESPONSE + ": missing payload");
        }

        var response = ((Document) result.getNode()).getDocumentElement();
        if (response == null || !NAMESPACE.equals(response.getNamespaceURI())
                || !"GetCustomerResponse".equals(response.getLocalName())) {
            throw new IllegalStateException(INVALID_RESPONSE + ": expected GetCustomerResponse");
        }

        try {
            customerSchema.newValidator().validate(new DOMSource(response));
        } catch (SAXException | IOException exception) {
            throw new IllegalStateException(INVALID_RESPONSE + ": payload violates customers.xsd", exception);
        }

        String responseId = response.getElementsByTagNameNS(NAMESPACE, "customerId").item(0).getTextContent();
        long returnedId = Long.parseLong(responseId.strip());
        if (returnedId != customerId) {
            throw new IllegalStateException(INVALID_RESPONSE + ": customer ID does not match the request");
        }
        String fullName = response.getElementsByTagNameNS(NAMESPACE, "fullName").item(0).getTextContent();
        return new Customer(returnedId, fullName.strip());
    }

    public record Customer(long id, String fullName) {
    }
}
