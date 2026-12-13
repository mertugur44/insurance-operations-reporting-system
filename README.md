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

## Local Oracle database

Start Oracle Database Free from the repository root with Docker running.

```sh
docker compose up -d --wait
```

The local database listens on `127.0.0.1:1521` with the service name `FREEPDB1`. The application schema is `insurance`. Compose and Spring Boot share the local defaults for `ORACLE_PORT` and `ORACLE_APP_PASSWORD` (port `1521`, development password `InsuranceLocal1`). Set either variable in the environment of both commands to override it. Compose initializes the password when it creates the database volume.

With the legacy SOAP service running, activate the `oracle` profile to connect and apply the versioned schema migrations before the customer lookup.

```sh
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --spring.profiles.active=oracle --customer-id=1001
```

The schema links each quote to one vehicle or home, each policy to its originating quote, and each payment or claim to its policy. Use the [migration directory](main-application/src/main/resources/db/migration) for future schema and PL/SQL changes. The SOAP demo can also run independently of Oracle.

Run the Oracle integration tests while Compose is healthy.

```sh
mvn -pl main-application -am "-Dtest=OracleSchemaTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Doracle.tests=true" test
```

Use `docker compose stop` to stop the database and keep its data.
