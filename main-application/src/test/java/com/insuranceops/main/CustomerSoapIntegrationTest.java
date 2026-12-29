package com.insuranceops.main;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

import com.insuranceops.legacy.LegacySoapServiceApplication;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.ws.soap.client.SoapFaultClientException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomerSoapIntegrationTest {
    private static ConfigurableApplicationContext legacy;
    private static String endpoint;

    @BeforeAll
    static void startLegacyService() {
        legacy = new SpringApplicationBuilder(LegacySoapServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.address=127.0.0.1", "--server.port=0",
                        "--spring.autoconfigure.exclude=org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration,"
                                + "org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration,"
                                + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration");
        int port = ((WebServerApplicationContext) legacy).getWebServer().getPort();
        endpoint = "http://127.0.0.1:" + port + "/ws";
    }

    @AfterAll
    static void stopLegacyService() {
        if (legacy != null) {
            legacy.close();
        }
    }

    @Test
    void retrievesSeededCustomerOverHttp() {
        try (var main = startMainApplication(endpoint)) {
            var customer = main.getBean(CustomerSoapClient.class).getCustomer(1001);
            assertThat(customer.id()).isEqualTo(1001);
            assertThat(customer.fullName()).isEqualTo("Deniz Kaya");
        }
    }

    @Test
    @ResourceLock(Resources.LOCALE)
    void retrievesCustomerWithAnArabicFormattingLocale() {
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        try (var main = startMainApplication(endpoint)) {
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG"));
            assertThat(main.getBean(CustomerSoapClient.class).getCustomer(1001).id()).isEqualTo(1001);
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }

    @Test
    void receivesSoapFaultForUnknownCustomer() {
        try (var main = startMainApplication(endpoint)) {
            var client = main.getBean(CustomerSoapClient.class);
            assertThatThrownBy(() -> client.getCustomer(9999))
                    .isInstanceOf(SoapFaultClientException.class)
                    .hasMessage("Customer not found");
        }
    }

    @Test
    void publishesWsdlWithTheHttpEndpoint() throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(endpoint + "/customers.wsdl"))
                .timeout(Duration.ofSeconds(5))
                .build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("operation name=\"GetCustomer\"", "location=\"" + endpoint + "\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<GetCustomerResponse><customerId>1001</customerId></GetCustomerResponse>",
            "<GetCustomerRequest><customerId>1001</customerId></GetCustomerRequest>",
            "<GetCustomerResponse><customerId>9999</customerId><fullName>Deniz Kaya</fullName></GetCustomerResponse>"
    })
    void rejectsInvalidSoapResponseOverHttp(String payload) throws IOException {
        var invalidService = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        invalidService.createContext("/ws", exchange -> {
            try (exchange) {
                var response = """
                        <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
                            <soap:Body xmlns="urn:insuranceops:legacy:customers:v1">%s</soap:Body>
                        </soap:Envelope>
                        """.formatted(payload).getBytes(StandardCharsets.UTF_8);
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "text/xml; charset=UTF-8");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        invalidService.start();

        try (var main = startMainApplication("http://127.0.0.1:" + invalidService.getAddress().getPort() + "/ws")) {
            var client = main.getBean(CustomerSoapClient.class);
            assertThatThrownBy(() -> client.getCustomer(1001))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Invalid GetCustomer SOAP response");
        } finally {
            invalidService.stop(0);
        }
    }

    private ConfigurableApplicationContext startMainApplication(String serviceUri) {
        return new SpringApplicationBuilder(MainApplication.class)
                .web(WebApplicationType.NONE)
                .run("--legacy.soap.uri=" + serviceUri);
    }
}
