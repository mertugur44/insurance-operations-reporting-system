# Insurance Operations & Reporting System

**MU Sigorta** is a local insurance operations and reporting platform for vehicle and home insurance. Built as a portfolio project, it simulates insurance workflows from customer onboarding and premium calculation to policy administration, collections, claims and management reporting.

The application combines legacy SOAP integration, a Spring Boot REST backend, Oracle-based business logic, batch processing and an optional AI-powered multi-agent analysis center. The user interface is in Turkish. All bundled customers, addresses and insurance records are synthetic.

## Key Features

| Module | Capabilities |
| --- | --- |
| Customer management | Customer registration and legacy SOAP customer import |
| Insured assets | Vehicle and home registration |
| Quotes and policies | PL/SQL premium calculation, quote acceptance, policy issuance and cancellation |
| Payments and claims | Installment scheduling, collection, overdue tracking and claim decisions |
| Batch processing | Policy expiration, upcoming renewals, overdue payments and monthly summaries |
| Reporting | Filtered summary and detailed Excel/PDF exports, currency-separated totals and snapshot refresh timestamps |
| AI analysis | Turkish natural-language queries, read-only analysis tools, validated findings, comparisons and recommendations |
| Local operations | PowerShell startup, shutdown and restart automation with optional persistent AI configuration |

## Technology Stack

| Layer | Technologies |
| --- | --- |
| Backend | Java 17, Spring Boot 4.2.0, Spring MVC, JDBC, REST API |
| Legacy integration | Spring Web Services, SOAP 1.1, WSDL, XML, XSD |
| Database | Oracle Database Free, PL/SQL, Flyway |
| Batch processing | Spring Batch |
| Reporting | Apache POI (XLSX), JasperReports (PDF) |
| Artificial intelligence | Spring AI 2.1.0, Cloudflare Workers AI, Gemma 4, tool calling, structured output |
| Frontend | HTML, CSS, JavaScript, Server-Sent Events (SSE) |
| Testing | Maven automated tests, SoapUI Open Source, Oracle integration tests, LLM evaluation |
| Build and automation | Maven, Docker Compose, PowerShell 5.1, Git, GitHub Actions |

## Project Structure

| Path | Responsibility |
| --- | --- |
| `legacy-soap-service/` | Standalone legacy customer service, WSDL and XSD contract |
| `main-application/` | REST API, business operations, Oracle integration, reporting, AI agents and web interface |
| `soapui/` | Importable SOAP contract test project |
| `scripts/` | Local application automation and reusable AI evaluation scripts |
| `.github/workflows/` | Automated Maven CI workflow |
| `Start.ps1`, `Stop.ps1`, `Restart.ps1` | Local application lifecycle commands |
| `analysis.env.example` | Optional AI configuration template (no real credentials) |

## Architecture

`legacy-soap-service` owns the WSDL and customer XSD. `main-application` packages that XSD to validate the response and exposes the same-origin workspace and REST API. Flyway applies the [versioned Oracle migrations](main-application/src/main/resources/db/migration) when the Oracle profile starts. The PowerShell launcher manages the main app and demo database. Start the legacy service separately for SOAP customer import.

```mermaid
flowchart LR
    Browser["MU Sigorta browser workspace<br/>HTML, CSS and JavaScript"]
    Launcher["Local PowerShell launcher"]
    CI["GitHub Actions<br/>Maven build and automated tests"]
    SoapUI["SoapUI project<br/>manual contract suite"]
    Legacy["legacy-soap-service · port 8081<br/>GetCustomer · WSDL and XSD"]
    Oracle["Oracle Free · Docker Compose<br/>Operations data, PL/SQL, batch metadata and monthly snapshots"]
    Cloudflare["Cloudflare Workers AI<br/>OpenAI-compatible API · Gemma 4 default"]

    subgraph Main["main-application · port 8080"]
        API["Spring MVC<br/>static assets and /api"]
        Operations["Insurance operations<br/>services and JDBC repositories"]
        Workspace["Workspace queries<br/>lists and dashboard"]
        Reports["Report service<br/>Apache POI XLSX and JasperReports PDF"]
        Batch["Spring Batch jobs<br/>expiry, overdue payments and monthly summary"]
        Flyway["Flyway migrations"]
        Analysis["Analysis orchestrator"]
        Analyst["Operations Analysis Agent<br/>allowlisted, read-only tools"]
        Evidence["AnalysisData<br/>aggregate-only adapter"]
        ReportStore["ReportRepository<br/>live data and monthly snapshots"]
        Reporter["Reporting Agent<br/>validated findings and recommendations"]

        API --> Operations
        API --> Workspace
        API --> Reports
        API --> Batch
        API -->|"Analysis requests"| Analysis
        Analysis --> Analyst
        Analyst -->|"Server-scoped tool reads"| Evidence
        Analyst -->|"Validated findings via orchestrator"| Reporter
        Reports --> ReportStore
        Evidence --> ReportStore
    end

    Browser -->|"Same-origin HTTP and analysis SSE"| API
    Operations -->|"Customer import via SOAP client"| Legacy
    Operations -->|"JDBC writes and PL/SQL premium calculation"| Oracle
    Workspace -->|"Live rows and monthly summaries"| Oracle
    ReportStore -->|"Read queries"| Oracle
    Batch -->|"State changes, snapshots and refresh timestamps"| Oracle
    Flyway -->|"Schema, premium package and batch tables"| Oracle
    Analyst -->|"Spring AI native tools and structured output"| Cloudflare
    Reporter -->|"Spring AI structured output"| Cloudflare
    Launcher -.->|"Starts local application"| API
    Launcher -.->|"Starts demo database"| Oracle
    CI -.->|"Builds and tests"| Main
    CI -.->|"SOAP integration tests"| Legacy
    CI -.->|"Starts disposable test database"| Oracle
    SoapUI -.->|"Checks live contract"| Legacy
```

## Getting Started

### Prerequisites

| Requirement | Purpose |
| --- | --- |
| Java 17 JDK | Build and run the applications |
| Maven | Build modules and execute tests |
| Docker with Docker Compose | Run Oracle Database Free locally |
| Windows PowerShell 5.1 or later | Run the local automation scripts |

Run the following commands from the repository root. Start Docker Desktop first.

### Start the Application

```powershell
.\Start.ps1
```

The launcher starts the `mu-sigorta-demo` Oracle Compose project, checks database readiness, builds the application if necessary and opens [MU Sigorta](http://127.0.0.1:8080). It discovers Java through `JAVA_HOME` or PATH, and Maven through `MAVEN_HOME`, `M2_HOME`, PATH or the local Maven Wrapper cache.

If PowerShell blocks local scripts, use:

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\Start.ps1
```

### Load the Demo Portfolio

With Oracle running, execute the following from the repository root. Java must be available on PATH for manual commands.

```powershell
$env:ORACLE_PORT = '1524'
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --demo-data
```

Refresh the workspace when the command finishes.

| Demo data | Scope |
| --- | --- |
| Customers | 300 |
| Policies | 500 across vehicle and home insurance |
| Reporting history | 12 complete months |
| Related records | Assets, quotes, payments and claims |

The seeder prints the reporting date range and generates monthly summaries. An optional `--as-of=YYYY-MM-DD` sets the seed date on a fresh database. Reruns preserve the recorded seed date and rebuild summaries without duplicating the portfolio.

### Daily Usage

| Command | Action |
| --- | --- |
| `.\Start.ps1` | Start the application, building it if necessary |
| `.\Restart.ps1` | Rebuild and restart after code changes |
| `.\Stop.ps1` | Stop the application launched from this checkout |
| `docker compose -p mu-sigorta-demo stop` | Stop the demo Oracle container separately |

Start and restart accept `-NoBrowser`. Application logs are stored in `.local-run/`. Stopping the application preserves the database and its volume.

| Local service | Address |
| --- | --- |
| Main application | `http://127.0.0.1:8080` |
| Legacy SOAP service (started separately) | `http://127.0.0.1:8081/ws` |
| Demo Oracle | `127.0.0.1:1524` / `FREEPDB1` |

### Manual Launch (Alternative)

Use this path to run the app in the foreground. Set `ORACLE_PORT` before both Compose and Java so the app connects to the same database.

```powershell
mvn -B -ntp package -DskipTests
$env:ORACLE_PORT = '1524'
docker compose -p mu-sigorta-demo up -d --wait oracle
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --serve
```

The default Compose port is 1521 when `ORACLE_PORT` is unset. Oracle uses the `FREEPDB1` service and `insurance` schema. Compose and Spring Boot share the development password `InsuranceLocal1` and accept `ORACLE_APP_PASSWORD` as an override. Set it consistently before creating a new database volume. Use `--server.port=8082` on the manual Java command if port 8080 is occupied.

## SOAP Customer Lookup and Import

Start the legacy service in a separate terminal. It needs neither Oracle nor Cloudflare credentials.

```powershell
mvn -B -ntp -pl legacy-soap-service -am package -DskipTests
java -jar .\legacy-soap-service\target\legacy-soap-service-0.1.0-SNAPSHOT-exec.jar
```

The [live WSDL](http://127.0.0.1:8081/ws/customers.wsdl) describes `GetCustomer` at `http://127.0.0.1:8081/ws`. Customer `1001` returns the fictional Deniz Kaya. An unknown customer returns a SOAP `Client` fault with `Customer not found`. Invalid or missing IDs return a validation fault.

Use **Müşteriler → Müşteri kaydı aktar** in the workspace or send `POST /api/customers/import/1001` to validate and persist the customer in Oracle. Repeat imports return the existing record. For a lookup without persistence, run the built main JAR with `--customer-id=1001`. Override the SOAP client’s endpoint with `--legacy.soap.uri=<url>`.

### SoapUI Contract Testing

Import the [SoapUI Open Source project](soapui/legacy-customers-soapui-project.xml), set its `Endpoint` property if needed, then run **Customer SOAP contract**. The six cases cover the WSDL/XSD, the seeded response, unknown customer, two invalid IDs, and a missing ID. Set `SOAPUI_HOME` to the directory containing `bin` for command-line execution.

```powershell
& "$env:SOAPUI_HOME\bin\testrunner.bat" -r -j -f .\.local-run\soapui-results '-PEndpoint=http://127.0.0.1:8081/ws' .\soapui\legacy-customers-soapui-project.xml
```

## Insurance Operations

The workspace supports searching, sorting, and filtering records. For REST clients, use the following POST paths under `/api` and reuse the returned IDs. Read a single record with `GET /api/{resource}/{id}`. Creation returns HTTP 201 with a `Location` header. Dates use `YYYY-MM-DD`, and currencies use codes such as `TRY`.

| POST path | JSON fields |
| --- | --- |
| `/customers` | `fullName`, optional `email` |
| `/customers/import/{legacyId}` | None |
| `/customers/{id}/vehicles` | `vin`, `make`, `model` |
| `/customers/{id}/homes` | `addressLine`, `city`, optional `postalCode` |
| `/vehicles/{id}/quotes` | `insuredValue`, `ageYears`, `previousClaims`, `currencyCode` |
| `/homes/{id}/quotes` | `insuredValue`, `ageYears`, `locationRisk` (`LOW`, `MEDIUM`, or `HIGH`), `currencyCode` |
| `/quotes/{id}/accept` | `coverageStartOn`, `coverageEndOn` |
| `/policies/{id}/cancel` | None |
| `/policies/{id}/payments` | `amount`, `dueOn` |
| `/payments/{id}/pay` | None |
| `/policies/{id}/claims` | `incidentOn`, `reportedOn`, `claimedAmount` |
| `/claims/{id}/decision` | `status` (`APPROVED` or `REJECTED`) |

Quotes store their inputs and premium, and acceptance issues the policy in the same transaction. Scheduled payments cannot exceed the policy premium. Claim incidents must fall within coverage, with an exclusive coverage end date. Cancelled policies block new claims and payments and prevent collection of existing installments.

### Oracle Premium Calculation

The Java service calls the Flyway-managed `insurance_premium` PL/SQL package. The simplified annual vehicle rate is 2.5% of insured value, with age and claim surcharges. The home rate is 0.35%, with age and location-risk surcharges. Both round to two decimals. Run these examples with Oracle available and `ORACLE_PORT` set to the published port.

```powershell
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --spring.profiles.active=oracle --premium=vehicle --insured-value=250000 --age-years=10 --previous-claims=2
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --spring.profiles.active=oracle --premium=home --insured-value=1000000 --age-years=30 --location-risk=HIGH
```

The examples return `8437.50` and `5425.00` in the insured value’s currency.

### Spring Batch

Run jobs from **Raporlar** in the workspace or use the CLI with Oracle available. Each run records Spring Batch execution history in Oracle.

| CLI options | Effect |
| --- | --- |
| `--batch-job=policy-expiration --as-of=2026-12-14` | Expires eligible policies and records upcoming expirations within 30 days. |
| `--batch-job=overdue-payments --as-of=2026-12-14` | Marks unpaid pending installments overdue for eligible policies. |
| `--batch-job=monthly-summary --month=2026-11` | Rebuilds the selected month by product and currency and records the refresh time. |

Append the options to `java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar`. Adjust the example dates to the data you want to process. Run batch and seed integration tests on a disposable database.

### Excel and PDF Reports

Use **Raporlar** in the workspace, or request `GET /api/reports/operations.xlsx` or `GET /api/reports/operations.pdf`. Pass inclusive `from` and `to` dates, optional `product=VEHICLE` or `product=HOME`, and `detail=SUMMARY` or `detail=DETAILED` (the default). For example, [download a November 2026 PDF summary](http://127.0.0.1:8080/api/reports/operations.pdf?from=2026-11-01&to=2026-11-30&detail=SUMMARY) from the running demo. Use the range printed by your seed for matching data.

Live totals group currencies separately. Policies and premiums use issuance dates, claims use report dates, and payments use due and receipt dates separately. Timestamp-based totals use UTC days. The monthly section shows stored snapshots for whole months in the requested range, with their last successful refresh in Istanbul time. Older snapshots show `Bilinmiyor` until rebuilt.

Summary exports aggregate in Oracle without fetching customer-level rows. Detailed exports include customer names. Each export section is capped at 10,000 rows, with HTTP 400 on overflow. The app allows two concurrent exports and returns HTTP 503 when both slots are occupied. Report queries have a 30-second transaction timeout. Excel uses typed cells where exact representation is possible.

## AI-Powered Multi-Agent Analysis

Open [Akıllı Analiz Merkezi](http://127.0.0.1:8080/#analysis) for portfolio, payments, claims, renewals, and monthly-performance analysis. Choose a preset or enter a Turkish question and select a date range of up to 366 days. The orchestrator converts questions to controlled concepts locally. The Operations Analysis Agent uses allowlisted read-only tools with server-controlled filters. The Reporting Agent ranks validated findings and recommendations. Java computes comparison values using Oracle evidence and returns progress and results through SSE.

Monthly results identify the stored snapshot’s refresh time separately from the analysis date. Refresh summaries for the selected months if live records have changed. Portfolio in-force counts use the analysis date and the selected issuance window. Outcomes depend on the scope, data, and provider response.

### Analysis Domains

| Domain | Analysis scope |
| --- | --- |
| Portfolio | Issued policies, written premiums and in-force coverage |
| Payments | Due installments, receipts and collectible arrears |
| Claims | Reported claim amounts and open claims |
| Renewals | Active policies approaching coverage end |
| Monthly performance | Stored batch summaries and comparable periods |

### AI Configuration

Analysis is off by default. For the Windows launcher, copy [analysis.env.example](analysis.env.example) to `analysis.env`, use one unquoted `KEY=value` per line, and restart the app. The file supplies the complete AI configuration when present. Without it, the launcher uses environment variables from the current session. Manual Java launches read the process environment.

| Variable | Purpose |
| --- | --- |
| `INSURANCE_AI_ENABLED` | Set to `true` to enable analysis. |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account ID. |
| `CLOUDFLARE_API_TOKEN` | Server-side token with Workers AI access. |
| `CLOUDFLARE_AI_MODEL` | Optional model override. Default `@cf/google/gemma-4-26b-a4b-it`. |

<details>
<summary>Save credentials from an existing PowerShell session without displaying them</summary>

Run from the repository root. This creates a new ignored file and preserves an existing configuration.

```powershell
git check-ignore -q -- analysis.env
if ($LASTEXITCODE -ne 0) { throw 'analysis.env must be ignored by Git.' }
if ($env:CLOUDFLARE_ACCOUNT_ID -notmatch '\A[0-9a-fA-F]{32}\z' -or
    [string]::IsNullOrWhiteSpace($env:CLOUDFLARE_API_TOKEN) -or
    $env:CLOUDFLARE_API_TOKEN -match '\s') { throw 'Set the Cloudflare credentials in this session first.' }
$file = Join-Path (Get-Location).Path 'analysis.env'
$stream = [IO.File]::Open($file, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
try {
    $writer = [IO.StreamWriter]::new($stream)
    try {
        $writer.WriteLine('INSURANCE_AI_ENABLED=true')
        $writer.WriteLine('CLOUDFLARE_ACCOUNT_ID=' + $env:CLOUDFLARE_ACCOUNT_ID)
        $writer.WriteLine('CLOUDFLARE_API_TOKEN=' + $env:CLOUDFLARE_API_TOKEN)
        $writer.WriteLine('CLOUDFLARE_AI_MODEL=@cf/google/gemma-4-26b-a4b-it')
    } finally { $writer.Dispose() }
} finally { $stream.Dispose() }
```

</details>

## Local Security and Limitations

This project is a local portfolio demonstration, not a production deployment. Both HTTP services and the Compose Oracle port bind to IPv4 loopback by default. The demo has no authentication or per-user permissions. Any process with local access can administer records, trigger jobs, and download detailed exports. Keep it on loopback and use synthetic data. The premium model is for demonstration.

`analysis.env` stores plaintext credentials. Git ignores that file, its suffixed backups, and local logs and build outputs. Verify the rule with `git check-ignore -v -- analysis.env .local-run/application.out.log`. Cloudflare receives controlled concepts, scope, and aggregate evidence. Raw questions and customer records stay in the application. Provider diagnostics log timing, status, and response shape.

## Testing and Continuous Integration

### Automated Tests

Run `mvn -B -ntp verify` from the root for the default Maven suite. For the complete Oracle, batch, and demo-data suite, use an unseeded disposable Oracle database. Run each command below only after the preceding one succeeds.

```powershell
$testProject = 'insurance-test-' + [Guid]::NewGuid().ToString('N').Substring(0, 8)
$env:ORACLE_PORT = '1525'
$env:INSURANCE_AI_LIVE_TEST = 'false'
docker compose -p $testProject up -d --wait oracle
mvn -B -ntp verify '-Doracle.tests=true' '-Dbatch.tests=true' '-Ddemo.tests=true'
```

For the mocked evaluation, seed that disposable database with the built JAR and run the separate test. Clean up the temporary Compose project afterward, including when verification fails.

```powershell
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --demo-data
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\Test-AnalysisEvaluation.ps1 -OraclePort 1525
docker compose -p $testProject down --volumes
```

The evaluation script needs `mvn.cmd` on PATH or an explicit `-Maven 'C:\path\to\mvn.cmd'` argument. Set `JAVA_HOME` to the Java 17 JDK if Maven cannot find it.

### GitHub Actions

[Maven CI](.github/workflows/ci.yml) runs on pushes to `main` and pull requests targeting `main`. It uses Java 17 on Ubuntu with Maven caching, runs both builds and tests against a fresh Oracle Compose project, and removes the test volume at the end. It runs the mocked evaluation separately and leaves live Cloudflare checks disabled. Test failures fail the job. Available Surefire reports are uploaded as `maven-test-reports`, including after a failure.

### Recorded Verification

| Check | Recorded result |
| --- | --- |
| Local Maven suite with Oracle, batch and demo flags | 113 passed, 2 skipped, 0 failures or errors (115 tests) |
| SoapUI Open Source 5.10.1 | 6/6 passed on default and overridden endpoints |
| SOAP integration tests | 7/7 passed |
| Local HTTP smoke tests | SOAP customer import, Oracle dashboard and monthly refresh timestamps verified |
| Report exports | Summary and detailed Excel/PDF downloads: all four returned HTTP 200 |
| Local startup automation | Startup, shutdown, restart and configuration persistence verified |
| Scripted-model evaluation with Oracle | 30/30 passed |
| Live Gemma 4 preset evaluation | 5/5 passed; mean response time 3.12 seconds in the recorded preset run |
| Live Gemma 4 natural-language evaluation | 30/30 passed in two recorded runs, including the final Phase 10 verification on 2026-12-15 |
| GitHub Actions | [Hosted Maven CI](https://github.com/mertugur44/insurance-operations-reporting-system/actions) reported successful after merge |

### LLM Evaluation

The [Turkish evaluation dataset](scripts/analysis-evaluation.json) contains 25 supported insurance queries across five domains and five ambiguous, out-of-domain or restricted requests. It covers natural phrasing, synonyms, spelling mistakes, short questions and informal language.

| Evaluation criterion | Final live result |
| --- | ---: |
| Overall | 30/30 (100%) |
| Intent recognition | 30/30 (100%) |
| Tool selection | 25/25 (100%) |
| Numerical accuracy | 25/25 (100%) |
| Metric and evidence relevance | 25/25 (100%) |
| Appropriate rejection | 5/5 (100%) |

The scripted-model evaluation checks routing and grounding against Oracle without calling the live model. The live evaluation exercises the actual Gemma provider and application. Relevance checks the requested metric and supporting evidence. These results apply to the recorded dataset and configuration, not arbitrary user questions. Provider availability and response time can vary.

### Repeat Live Evaluation

To repeat live checks, start an AI-enabled app with a seeded database and current monthly and renewal data. The two commands can incur provider usage.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\Test-LiveAnalysis.ps1
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\Test-AnalysisEvaluation.ps1 -Live -Port 8080 -OraclePort 1524
```

Use `-PortfolioOnly` on the preset script to check the vehicle-versus-home comparison on its own.
