# Insurance Operations & Reporting System

Phase 1 runs a customer lookup between two Java 17 Spring Boot applications. The legacy SOAP service serves seeded fake customer data. The main application calls it over HTTP and validates the response against the shared XSD.

## Run locally

From the repository root, build both applications with Java 17 and Maven.

```sh
mvn verify
```

Start the legacy service in one terminal.

```sh
java -jar legacy-soap-service/target/legacy-soap-service-0.1.0-SNAPSHOT-exec.jar
```

The SOAP endpoint is `http://127.0.0.1:8081/ws`. Import [customers.wsdl](http://127.0.0.1:8081/ws/customers.wsdl) into SoapUI to call `GetCustomer` with customer ID `1001`.

In a second terminal, run the main application.

```sh
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --customer-id=1001
```

It prints `Customer 1001: Deniz Kaya`. Use `--legacy.soap.uri=<url>` to point the client at a different SOAP endpoint.
