# Insurance Operations & Reporting System

MU Sigorta is a fictional insurance operations application for this learning and portfolio project. It does not represent a real insurer, and all seeded people, addresses and insurance records are synthetic.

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

Quotes start as `OFFERED` and store the rating inputs with the premium returned by Oracle. Accepting a quote creates an `ACTIVE` policy in the same transaction. Claims must have an incident date on or after the coverage start and before the coverage end. Scheduled payments may total up to the policy premium. Payments can be marked `PAID` from `PENDING` or `OVERDUE`. Policies can move to `CANCELLED`, which blocks new claims, new payments, and paying existing installments. An `EXPIRED` policy still accepts payment of existing installments and claims for covered incidents. Open claims can be decided once.

Run the workflow tests with Oracle up.

```sh
mvn -pl main-application -am "-Dtest=InsuranceWorkflowTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Doracle.tests=true" test
```

## Insurance batch jobs

With Oracle running, use the built main application to launch one job at a time.

```sh
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --batch-job=policy-expiration --as-of=2026-12-14
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --batch-job=overdue-payments --as-of=2026-12-14
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --batch-job=monthly-summary --month=2026-11
```

| Job | Oracle result |
| --- | --- |
| Policy expiration | Marks active policies `EXPIRED` when their coverage end date is on or before the supplied date. Records active policies ending in the following 30 days in `POLICY_EXPIRATION_CANDIDATE`, once per policy and end date. |
| Overdue payments | Marks unpaid pending payments `OVERDUE` when due before the supplied date. Cancelled policies are skipped. |
| Monthly summary | Rebuilds the selected month in `MONTHLY_INSURANCE_SUMMARY` by product and currency. Measures issued policies and their premiums, scheduled and received payments, and reported claims. |

Expiration candidate rows are detection history. For a current list, join to `POLICY` and filter to `ACTIVE` policies whose current coverage end date matches the recorded date and falls in the requested window. Monthly totals follow policy issue time, payment due date or receipt time, and claim report date. Timestamp boundaries use UTC. Each invocation records a Spring Batch execution in Oracle. Reruns leave already-applied status transitions alone and replace the selected month's summary.

Run the batch integration tests on a separate Oracle instance because the aging jobs update existing records. In PowerShell, run the following from the repository root.

```powershell
$env:ORACLE_PORT = '1522'
docker compose -p insurance-operations-phase5-tests up -d --wait
mvn -pl main-application -am "-Dtest=InsuranceBatchTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dbatch.tests=true" test
docker compose -p insurance-operations-phase5-tests stop
Remove-Item Env:ORACLE_PORT
```

## Excel and PDF reports

Run Oracle and start the main application with `--serve`. Download an operations report with inclusive `from` and `to` dates in `YYYY-MM-DD` format. Omit `product` to include both products, or use `VEHICLE` or `HOME`. Use `detail=SUMMARY` for currency totals and monthly summaries. The default `detail=DETAILED` also includes individual policies, payments and claims with customer names.

```powershell
curl.exe --fail "http://127.0.0.1:8080/api/reports/operations.xlsx?from=2026-11-01&to=2026-11-30" --output operations.xlsx
curl.exe --fail "http://127.0.0.1:8080/api/reports/operations.pdf?from=2026-11-01&to=2026-11-30&product=VEHICLE&detail=SUMMARY" --output operations.pdf
```

- Policies use the issue date in UTC and include their quoted premiums. Claims use the report date.
- A payment is included if its due date or its receipt date in UTC falls in the range. Due and received totals use their respective dates, and all totals are grouped by currency.
- The monthly section reads Spring Batch summaries for complete months in the range. Run `monthly-summary` for those months to create or refresh the snapshots.
- A range with no data returns a valid download. Invalid filters return HTTP 400. Narrow the range or filter by product if a section exceeds 10,000 rows.
- Excel uses native date and number cells. Dates before 1900 and values beyond Excel's 15-digit numeric precision are shown as text to preserve their value.

Run the content tests with an isolated Oracle database.

```powershell
mvn -pl main-application -am "-Dtest=InsuranceReportTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Doracle.tests=true" test
```

## Generate demo data

Use a separate Compose project for demonstrations. From the repository root in PowerShell, with the application built:

```powershell
$env:ORACLE_PORT = '1524'
docker compose -p mu-sigorta-demo up -d --wait
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --demo-data --as-of=2026-12-14
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --serve
```

The command inserts 300 fictional customers, 300 vehicles, 200 homes, 560 quotes, 500 policies, 1,000 payments, and 140 claims, all in TRY where applicable. It generates fictional Turkish names and addresses, name-based `example.com` emails, and synthetic 17-character VINs. Demo policy numbers retain the reserved `DEMO-V1` storage prefix and display as `ARC` for vehicles and `KNT` for homes, followed by the UTC issue year and the original sequence. Quotes, payments, and claims display `TKL`, `ODM`, and `HSR` references. Policy issue dates cover the 12 complete months before the as-of date. Omit `--as-of` to use today's date in Istanbul.

The v2 demo uses the separate Compose project above and refuses to seed a database marked with the original demo dataset. The original database and any operational rows can remain in place. Demo premiums use the existing simplified PL/SQL rules. The seed calibrates vehicle values and home rebuilding and contents limits against public [Turkish kasko examples](https://www.sigortam.net/sifir-arac-kasko-fiyatlari) and [home insurance examples](https://www.aksigorta.com.tr/urunler/bireysel-urunler/evim/konut-sigortasi).

Use the printed date range in the Excel and PDF download URLs. The command runs Spring Batch's monthly summary job for each month in the range. Reruns use the original dataset date and refresh the derived summaries without reinserting customers or policies. The insert transaction is all-or-nothing. If the batch refresh is interrupted, rerun the same command to complete it.

Run `InsuranceDemoDataTest` against an unseeded isolated Oracle database with `-Ddemo.tests=true`. Stop the demo database with `docker compose -p mu-sigorta-demo stop` when finished.

## Open the operations workspace

From the repository root in PowerShell, build with Java 17 and Maven.

```powershell
mvn verify
$env:ORACLE_PORT = '1524'
docker compose -p mu-sigorta-demo up -d --wait
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --demo-data
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --serve
```

Open [MU Sigorta](http://127.0.0.1:8080). The dashboard reads the connected Oracle portfolio. Use Customers to add or import people, Vehicles and homes to start quotes from assets, and Policies to schedule payments or file claims. Reports contains the Excel and PDF downloads and the manual batch controls. Run the legacy SOAP service in a separate terminal if you plan to import a customer.

The workspace uses HTML, CSS, and JavaScript served by Spring Boot. The interface and export labels are in Turkish. The API continues to use the same English field names and enum values. Tables use server-side search, filters, sorting, and pagination. The main server binds to loopback by default. Use `--server.port=8082` if port 8080 is already in use.

The layout draws on [Apple's sidebar and table guidance](https://developer.apple.com/design/human-interface-guidelines/sidebars), [Republic Bank's activity filters and export workflows](https://business.republicbank.com/guide/), and [Guidewire ClaimCenter's operations workspace](https://success.guidewire.com/rs/guidewire/images/brochure-guidewire-claimcenter.pdf#page=3).
