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

## Optional insurance analysis

The application uses Java 17, Spring Boot 4.2.0, and Spring AI 2.1.0. The Cloudflare Workers AI default is `@cf/google/gemma-4-26b-a4b-it`. Cloudflare documents its four billion active parameters, native tool calling, and structured output, and Google lists Turkish support. The application uses OpenAI-compatible Chat Completions. [Cloudflare model](https://developers.cloudflare.com/workers-ai/models/gemma-4-26b-a4b-it/), [Cloudflare announcement](https://developers.cloudflare.com/changelog/post/2026-04-04-gemma-4-26b-a4b-workers-ai/), [Google language support](https://docs.cloud.google.com/gemini/platform/models/google-models).

1. The orchestrator validates the date and product filters. It converts the question to a fixed set of Turkish insurance concepts locally. The original question and customer records stay in the application.
2. The Operations Analysis Agent selects from five Spring AI tools using native Chat Completions tool calls. Each preset advertises one tool and requests it by its exact function name. A mismatched preset response can use the shared retry for one correction before any tool runs. Free-form questions can select up to three distinct tools. Portfolio reads policy issuance, written premiums and currently in-force coverage. Payments reads due installments, receipts and current collectible arrears. Claims reads reported amounts and open counts. Renewals reads active policies approaching coverage end. Monthly performance reads the existing Spring Batch snapshots. All five accept optional exact echoes of `from`, `to`, `product`, and `asOf`. The server validates the echoes and queries Oracle with its original scope.
3. The analysis agent selects evidence and comparison IDs in a dedicated JSON-mode call. Java offers product comparisons within the same source, period, metric and currency. Monthly series also offer adjacent periods and the first-to-last comparison for the same product, metric and currency. The server validates the selected IDs and computes differences from the Oracle evidence before passing findings to the reporting agent.
4. The Reporting Agent uses a separate JSON-mode call to rank findings and pick numbered recommendations. The server offers each recommendation only for findings that satisfy its eligibility rule. It validates returned IDs and includes the associated findings in the Turkish report. The browser displays actual step events and the result.

AI is disabled by default. The rest of the workspace works without credentials. Start Oracle and seed the demo as shown above. Configure these server-side environment variables in the terminal that starts the app. [Example environment file](analysis.env.example).

| Variable | Purpose |
| --- | --- |
| `INSURANCE_AI_ENABLED` | Set to `true` to enable analysis. |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account ID. |
| `CLOUDFLARE_API_TOKEN` | Server-side Cloudflare token with Workers AI access for the account. |
| `CLOUDFLARE_AI_MODEL` | Optional model override. Use a Workers AI Chat Completions model that supports native tool calls, Turkish, and JSON output. Set it explicitly to `@cf/google/gemma-4-26b-a4b-it` if your shell already exports a different model. |

```powershell
$env:ORACLE_PORT = '1524'
docker compose -p mu-sigorta-demo up -d --wait
mvn -B -ntp -pl main-application -am package -DskipTests
$env:INSURANCE_AI_ENABLED = 'true'
# Run in the PowerShell session that already has CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_API_TOKEN.
java -jar main-application/target/main-application-0.1.0-SNAPSHOT.jar --serve
```

Open [Akıllı Analiz Merkezi](http://127.0.0.1:8080/#analysis). Run the app on a free port if another instance is already using 8080. Choose a preset or enter an aggregate question, then set the date and product filters. Completed reports show validated KPIs, comparisons, priorities and linked findings. Execution details are available in a collapsed disclosure. Questions are interpreted as insurance concepts. Specify exact dates in the filters. Date ranges are inclusive and limited to 366 days. Issuance and receipt timestamps use UTC days. Current arrears and renewal eligibility are evaluated at execution time in Istanbul. Monthly comparisons require full months and existing batch summaries.

Portfolio KPIs use all issued policies in the selected window and product filter, regardless of which findings the agents highlight. In-force counts are the subset active on the analysis date. Counts and written premiums are grouped by currency, and the policy and premium comparisons use the same scoped Oracle values.

Tool selection, findings, and reporting have attempt limits of 20, 28, and 25 seconds respectively, within an 85-second analysis budget. Both agents share one retry for eligible transient failures such as HTTP 429 or 5xx. Inference timeouts end the request without sending the same prompt again. The Gemma configuration requests no thinking and caps completions at 512 tokens. Qwen3.8-27B and GPT-OSS overrides use low reasoning effort and the 1,400-token cap.

Presets with data normally need three provider calls, including one native tool selection and two structured agent responses. Compact evidence rows keep the original values, currencies and periods. The application rejects evidence sets over 240 rows or 24 KiB of compact JSON and suggests a narrower date range through its data-error state.

The tests use Oracle fixtures, mocked model responses and a loopback OpenAI-compatible HTTP server. To opt into the separate live provider smoke test with your own credentials:

```powershell
$env:INSURANCE_AI_LIVE_TEST = 'true'
mvn -pl main-application -am "-Dtest=AnalysisProviderTest#liveCloudflareCompletesBothAgentTurnsWithASyntheticAggregate" "-Dsurefire.failIfNoSpecifiedTests=false" test
Remove-Item Env:INSURANCE_AI_LIVE_TEST
```

The live smoke test can incur provider usage and sends a synthetic aggregate. Production analysis sends aggregate insurance indicators and normalized question concepts to the configured Cloudflare account. Keep the token in the server environment.

The live Qwen3.8-27B smoke test passed on 14 December 2026 with one test, zero failures, zero errors, and zero skips in 38.55 seconds. It exercised both agents and native tool calling with a synthetic aggregate. To verify all five presets through the running application, start it against the demo database with AI enabled and run the following in another PowerShell session. Each preset needs data in its default window, including complete monthly batch summaries and active policies due for renewal within 30 days. The script reports the status and elapsed time per preset and can incur provider usage.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\Test-LiveAnalysis.ps1
```

Add `-PortfolioOnly` to send just the portfolio preset and require a same-period comparison across vehicle and home. Use a demo period that contains both products.

The observed Gemma run before the named-tool fix passed four of five presets. Payments passed in 4.49 s, claims in 3.63 s, renewals in 4.11 s, and monthly performance in 5.94 s. Portfolio returned `INVALID_RESPONSE` in 1.57 s after a `TOOL_NOT_ALLOWED` rejection on the first selection call with HTTP 200. That diagnostic did not record the returned tool name or type. These figures describe the earlier live run.

The latest reported live Gemma 4 verification passed all five presets after the portfolio comparison fix. Portfolio took 2.65 s, payments 3.43 s, claims 2.59 s, renewals 4.60 s, and monthly performance 2.32 s. The average was 3.12 s. These timings were measured before the presentation refinement.

Provider failure warnings report the phase, attempt number, HTTP status if received, exception and cause types, request body size in bytes if known, call duration and timeout. Enable `--logging.level.com.insuranceops.main.analysis.AnalysisModel=DEBUG` to see the same transport timings for successful calls. Compare tool selection, findings and reporting durations before adjusting limits. These diagnostics omit payloads, headers and exception messages.

If a provider reply is rejected, look for an `Analysis rejected` warning with the phase, attempt number, validation reason, finish category, native tool-call count, and content length. An `Analysis tool arguments rejected` warning adds the argument shape, recognized field names, and JSON types. Other field names are redacted because they may contain personal data. Neither warning prints argument values, model text, credentials, or reasoning. The live test assertion also lists the execution stages reached.

### Natural-language evaluation

The [30-query Turkish evaluation set](scripts/analysis-evaluation.json) is separate from the application prompts. It contains five cases each for portfolio, payments, claims, renewals, and monthly performance. These cover natural phrasing, synonyms, common spelling mistakes, and short or informal questions. Five additional cases test rejection of ambiguous, out-of-domain, and restricted requests.

```powershell
# Automated routing, validation and Oracle checks with a scripted model
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\Test-AnalysisEvaluation.ps1 -OraclePort 1524
# Actual LLM evaluation against the running AI-enabled application
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\Test-AnalysisEvaluation.ps1 -Live -Port 8080 -OraclePort 1524
```

Pass `-Maven 'C:\path\to\mvn.cmd'` if Maven is not on PATH or in the local wrapper cache. The application and evaluator must use the same seeded Oracle demo database with recent monthly summaries and renewal data. The script reports each case by ID and exits unsuccessfully if any case misses its checks.

The final live evaluation used Cloudflare Workers AI with `@cf/google/gemma-4-26b-a4b-it` and completed with `BUILD SUCCESS`. The single evaluation test executed all 30 cases with zero test failures, errors, or skips. The separate automated evaluation used scripted model replies and real Oracle data to verify routing, validation, and numerical grounding.

| Check | Final live Gemma 4 | Automated with scripted model replies |
| --- | ---: | ---: |
| Overall | 30/30 | 30/30 |
| Intent gate | 30/30 | 30/30 |
| Tool selection | 25/25 | 25/25 |
| Numerical accuracy | 25/25 | 25/25 |
| Relevance | 25/25 | 25/25 |
| Appropriate rejection | 5/5 | 5/5 |

The earlier live baseline passed 9/30 cases before the language fixes. The final score applies to this fixed dataset, model, and demo database. It does not estimate performance on arbitrary questions or guarantee repeatability across provider runs. Each case supplies its own date and product filters. Relevance checks the requested metric, comparison, and links to supporting findings. It does not grade prose quality. Numerical checks reconcile returned evidence and differences against Oracle. An incomplete result receives no numerical or relevance credit.
