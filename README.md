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

## Calculate a premium

With Oracle running and the application built, use the `oracle` profile and supply the rating inputs.

```sh
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --spring.profiles.active=oracle --premium=vehicle --insured-value=250000 --age-years=10 --previous-claims=2
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --spring.profiles.active=oracle --premium=home --insured-value=1000000 --age-years=30 --location-risk=HIGH
```

These examples return annual premiums of `8437.50` and `5425.00` in the same currency as the insured value. Oracle applies these simplified rates.

| Product | Base rate | Surcharges on the base premium |
| --- | --- | --- |
| Vehicle | 2.5% of insured value | 15% at 10 years or older, plus 10% per previous claim up to five claims |
| Home | 0.35% of insured value | 20% at 30 years or older, plus 0%, 15%, or 35% for `LOW`, `MEDIUM`, or `HIGH` location risk |

Use an insured value from `0.01` through `9999999999.99` and nonnegative whole numbers for age and claim count. Oracle rounds the premium to two decimal places, with a minimum of `0.01`.

Run the focused integration tests with Oracle up.

```sh
mvn -pl main-application -am "-Dtest=PremiumCalculatorTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Doracle.tests=true" test
```

## Insurance operations API

With Oracle running, start the built main application in server mode.

```sh
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --serve
```

The API listens on `http://127.0.0.1:8080/api` and uses the `oracle` profile. Send JSON bodies and use the returned IDs in subsequent requests.

| POST path under `/api` | JSON fields |
| --- | --- |
| `/customers` | `fullName`, optional `email` |
| `/customers/import/{legacyId}` | No body. Start the legacy SOAP service and use `1001` to import the demo customer. Returns HTTP 200 with the customer on both first and repeated imports. |
| `/customers/{id}/vehicles` | `vin`, `make`, `model` |
| `/customers/{id}/homes` | `addressLine`, `city`, optional `postalCode` |
| `/vehicles/{id}/quotes` | `insuredValue`, `ageYears`, `previousClaims`, `currencyCode` |
| `/homes/{id}/quotes` | `insuredValue`, `ageYears`, `locationRisk` (`LOW`, `MEDIUM`, or `HIGH`), `currencyCode` |
| `/quotes/{id}/accept` | `coverageStartOn`, `coverageEndOn`. Returns the issued policy. |
| `/policies/{id}/cancel` | No body |
| `/policies/{id}/payments` | `amount`, `dueOn` |
| `/payments/{id}/pay` | No body |
| `/policies/{id}/claims` | `incidentOn`, `reportedOn`, `claimedAmount` |
| `/claims/{id}/decision` | `status` (`APPROVED` or `REJECTED`) |

Read a record with `GET /api/{resource}/{id}`. Creation returns HTTP 201 and a `Location` header. Use dates in `YYYY-MM-DD` format and a three-letter currency code such as `TRY`.

Quotes start as `OFFERED` and store the rating inputs with the premium returned by Oracle. Accepting a quote creates an `ACTIVE` policy in the same transaction. Claims must have an incident date on or after the coverage start and before the coverage end. Scheduled payments may total up to the policy premium. Payments move from `PENDING` to `PAID`, and claims move from `OPEN` to a single decision. Policies can move to `CANCELLED`, which blocks new claims, new payments, and marking pending payments paid. Open claims already on file can still be decided.

Run the workflow tests with Oracle up.

```sh
mvn -pl main-application -am "-Dtest=InsuranceWorkflowTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Doracle.tests=true" test
```
