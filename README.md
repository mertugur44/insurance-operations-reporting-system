# Insurance Operations & Reporting System

**MU Sigorta** is an insurance operations and reporting system that brings together customer management, vehicle and home insurance, premium calculation, policy administration, payments, claims, and operational reporting within a single platform.

The system combines **legacy SOAP integration, REST APIs, Oracle database management, PL/SQL, batch processing, and AI-powered multi-agent analysis**.

Through its Turkish user interface, users can manage insurance operations, generate financial reports, and analyze operational data using natural-language queries.

## Key Features

- Customer management and SOAP-based customer import
- Vehicle and home insurance asset management
- PL/SQL-based premium calculation
- Quote creation and acceptance
- Policy issuance and cancellation
- Installment management and payment tracking
- Insurance claim registration and decision management
- Policy expiration and renewal tracking
- Automated overdue payment processing
- Monthly operational summaries
- Excel and PDF report generation
- AI-powered natural-language analysis
- Multi-Agent System and structured tool calling
- Automated testing and continuous integration
- Automated application startup, shutdown, and restart

## SOAP Integration

The system integrates a standalone customer service developed using **Spring Web Services, SOAP, WSDL, XML, and XSD**.

The main application communicates with the legacy service through a SOAP client, validates responses against the service contract, and imports customer records into Oracle.

| Component | Description |
| --- | --- |
| SOAP Service | Legacy customer information service |
| Operation | `GetCustomer` |
| WSDL | Service contract definition |
| XSD | Request and response schema validation |
| SOAP Client | Customer retrieval and database integration |
| SoapUI | Service contract and response testing |

The integration includes duplicate import prevention, input validation, and SOAP fault handling.

A reusable [SoapUI test project](soapui/legacy-customers-soapui-project.xml) covers positive and negative scenarios, schema validation, and service responses.

## Insurance Operations

The application manages the insurance lifecycle from customer registration to policy administration, payment collection, and claim processing.

| Module | Description |
| --- | --- |
| Customers | Customer registration, search, and legacy system integration |
| Assets | Vehicle and home records |
| Quotes | Product-specific premium calculation and quote management |
| Policies | Policy issuance, coverage tracking, and cancellation |
| Payments | Installment scheduling, collection, and overdue payment tracking |
| Claims | Claim registration, approval, and rejection |

Insurance premiums are calculated through the Oracle `insurance_premium` **PL/SQL package**, using insured values, product-specific rates, and risk factors.

Quote acceptance and policy issuance share a transaction. An offer remains valid through the 45th calendar day after creation in Istanbul. The acceptance query checks the deadline even if the nightly job has yet to run.

Each asset can have only one active policy for a given day. Coverage includes the start date and excludes the end date. Oracle locks the asset before checking for overlaps. Claim intake locks the policy and checks the combined value of open and approved claims against the insured amount. A rejection requires a reason and releases the amount.

## Batch Processing

Spring Batch runs three jobs in server mode. Times use `Europe/Istanbul`.

| Job | Default schedule | Environment variable |
| --- | --- | --- |
| Policy and offer expiration | Daily at 01:00 | `INSURANCE_POLICY_TIME` |
| Overdue installments | Daily at 02:00 | `INSURANCE_PAYMENTS_TIME` |
| Previous month's summary | First day of each month at 03:00 | `INSURANCE_MONTHLY_TIME` |

Set the times in `HH:mm` format before starting the server. Set `INSURANCE_SCHEDULE_ENABLED=false` to disable automatic runs. On first activation each job starts with its most recent due period. Oracle stores the next period so the server can process missed periods on restart.

Scheduled runs use a stable job identity for each period. The Reports page shows the last start time, status and number of rows written. Operators can rerun a period from the page or the command line. The expiration job also records policies ending within 30 days.

## Operational Reporting

The reporting module uses **Apache POI** and **JasperReports** to generate Excel and PDF reports from Oracle data.

Reporting features include:

- Summary and detailed report formats
- Date range and insurance product filters
- Policy and premium statistics
- Payment and collection statistics
- Insurance claim statistics
- Currency-separated financial totals
- Monthly operational performance comparisons
- Snapshot refresh timestamps

Summary reports perform aggregation directly in Oracle, while detailed reports include individual operational records.

Report generation includes row limits, concurrent request controls, and query timeouts.

## AI-Powered Multi-Agent System

The **AI Analysis Center (Akıllı Analiz Merkezi)** enables users to analyze insurance operations through predefined questions and free-form Turkish natural-language queries.

The system integrates **Spring AI, Cloudflare Workers AI, and Gemma 4** to interpret user requests, retrieve relevant operational data, and generate validated findings and recommendations.

### Analysis Domains

| Domain | Description |
| --- | --- |
| Portfolio | Policy distribution, written premiums, and active coverage |
| Payments | Due amounts, collections, and overdue payments |
| Claims | Reported claims and open claim counts |
| Renewals | Upcoming policy expirations |
| Monthly Performance | Operational trends and period comparisons |

### Multi-Agent Architecture

The system consists of two coordinated AI agents:

| Agent | Responsibility |
| --- | --- |
| Operations Analysis Agent | Intent-based tool selection, evidence retrieval, and operational analysis |
| Reporting Agent | Finding prioritization and operational recommendations |

The analysis workflow follows:

```text
User Question
      ↓
Analysis Orchestrator
      ↓
Operations Analysis Agent
      ↓
Read-Only Tools / Oracle Evidence
      ↓
Evidence Validation
      ↓
Reporting Agent
      ↓
Validated Analysis Report
```

The five presets specify a tool. For a free-form question, the model reads the filtered Turkish text and can choose up to three read-only tools. The server checks tool names and arguments, applies the selected dates and product, and verifies every finding against Oracle data. The reporting agent ranks findings and selects recommendations from server-defined options.

The application rejects requests for personal records and masks recognized identifiers such as email addresses, phone numbers, Turkish ID numbers, IBANs and policy references before sending text to the provider. Avoid entering personal details in free text.

Analysis progress and results are delivered to the user interface through **Server-Sent Events (SSE)**.

## System Architecture

The project consists of two Maven modules: the legacy SOAP customer service and the main Spring Boot insurance application.

```mermaid
flowchart LR
    UI[Web Interface] --> API[Spring MVC / REST API]

    subgraph Main[Main Application]
        API --> Operations[Insurance Operations]
        API --> Reports[Reporting Service]
        API --> Batch[Spring Batch]
        API --> Orchestrator[Analysis Orchestrator]

        Orchestrator --> Analyst[Operations Analysis Agent]
        Analyst --> Tools[Read-Only Analysis Tools]
        Tools --> Validation[Evidence Validation]
        Validation --> Reporter[Reporting Agent]
    end

    Operations -->|SOAP| Legacy[Legacy Customer Service]
    Operations -->|JDBC / PL-SQL| DB[(Oracle Database)]
    Reports --> DB
    Batch --> DB
    Tools --> DB

    Analyst --> AI[Cloudflare Workers AI]
    Reporter --> AI
```

Database migrations are managed through **Flyway**, and the local Oracle environment is managed through Docker Compose.

## Technology Stack

| Area | Technologies |
| --- | --- |
| Backend | Java 17, Spring Boot 4.2.0, Spring MVC, JDBC |
| Access control | Spring Security, BCrypt, CSRF protection |
| API Integration | REST API, SOAP, Spring Web Services |
| Service Contracts | WSDL, XML, XSD |
| Database | Oracle Database Free, PL/SQL |
| Database Migrations | Flyway |
| Batch Processing | Spring Batch |
| Reporting | Apache POI, JasperReports |
| AI Integration | Spring AI 2.1.0, Cloudflare Workers AI, Gemma 4 |
| AI Methods | Multi-Agent System, NLU, Tool Calling, LLM Evaluation |
| Frontend | HTML, CSS, JavaScript |
| Event Streaming | Server-Sent Events (SSE) |
| Testing | JUnit, SoapUI, Integration Testing |
| Build Management | Maven |
| Containerization | Docker, Docker Compose |
| Automation | PowerShell |
| Version Control and CI | Git, GitHub, GitHub Actions |

## Dataset

The system includes a reproducible synthetic insurance dataset covering vehicle and home insurance operations.

| Entity | Records |
| --- | ---: |
| Customers | 300 |
| Vehicles | 300 |
| Homes | 200 |
| Quotes | 560 |
| Policies | 500 |
| Payments | 1,000 |
| Claims | 140 |
| Monthly Reporting Periods | 12 |

The dataset supports insurance operations, financial reporting, batch processing, integration testing, and AI evaluation.

Repeated initialization preserves existing records without duplicating the portfolio.

## Testing and Quality Assurance

The local test suite covers the SOAP contract, PL/SQL premiums, policy issuance, batch jobs, report exports and AI response validation. The summary report uses two Oracle queries for currency totals and monthly snapshots.

| Check | Result |
| --- | --- |
| Maven verification | 136 passed, 3 opt-in checks skipped, 0 failures |
| SOAP integration | 7/7 |
| Batch, workflow and workspace checks | 24/24 |
| Access and audit checks | 7/7 |
| Browser login, permissions and logout | 3/3 roles |
| Scripted assistant evaluation | 30/30 |
| Live regression | 27/30 in the earlier development run |
| Live presets | 5/5 on 30 December 2026 |

### Assistant evaluation

The [30-question regression set](scripts/analysis-evaluation.json) is used during development. Its scripted model returns the expected tool and selects evidence from Oracle, exercising the integration and validation paths. Earlier live runs recorded 30/30 and 5/5 presets.

The 30-question live regression missed policy counts (truncated response), collected amounts (invalid JSON) and renewals (provider timeout). The preset run improved from 1/5 to 5/5 after limiting the evidence selection to one ID and allowing a single correction. An intermediate run scored 4/5 after a provider timeout.

The separate 40-question evaluation uses a fixed synthetic Oracle dataset and Gemma 4. A pass requires all expected tools and metrics, verified numbers and a relevant response. Ambiguous, unrelated and personal-data requests must be rejected without a tool call.

| Question type | Original assistant | Updated assistant |
| --- | ---: | ---: |
| Everyday language | 2/12 | 12/12 |
| Spelling errors | 2/8 | 8/8 |
| Multiple topics | 0/8 | 6/8 |
| Ambiguous | 6/6 | 6/6 |
| Out of scope | 4/4 | 4/4 |
| Personal data requests | 1/2 | 2/2 |
| Total | 15/40 | 38/40 |

The updated assistant passed 23 more cases, rising from 37.5% to 95%. Both runs used the same Oracle demo data, date ranges and Gemma 4 model. The original two misses involving renewals passed after the analyst began selecting a metric per tool and the reporter retained every validated topic.

The full regression still scored 38/40. The model returned invalid finding selections for two different questions combining payments with claims, one of which also requested policy counts. The validator rejected both responses. Other development runs scored 36, 36, 37 and 36 out of 40. Results vary across live calls.

The five-preset run used 15 calls. The selected 40-question regression used 125 calls, all HTTP 200, with 72,996 input and 1,937 output tokens. A session allows one retry, including a two-second delay for HTTP 429.

## Continuous Integration

[GitHub Actions](.github/workflows/ci.yml) automatically validates application changes on pushes to `main` and pull requests targeting `main`.

The CI workflow includes:

- Java 17 and Maven build execution
- Maven dependency caching
- Automated unit and integration tests
- Isolated Oracle test environments
- Scripted AI evaluation
- Automated test report artifacts
- Test environment cleanup

Live AI provider tests are executed separately from the CI workflow.

## Security and Data Validation

Spring Security uses Oracle accounts, BCrypt password hashes and session-based login. POST requests require a CSRF token. The API returns 401 for unauthenticated reads and 403 for forbidden actions.

| Demo account | Permissions |
| --- | --- |
| `operations` | Manage customers, assets, quotes, policies, payments and claim intake. View reports and analysis. |
| `claims` | Review policies and claims, approve or reject open claims. |
| `admin` | All operations, manual batch runs and the latest 100 audit entries. |

Quote acceptance, cancellation, payment collection and claim decisions write an audit entry in the same transaction. Each batch step records its execution ID in its own transaction. Entries include the actor, timestamp, record and status transition. Oracle rejects updates and deletes. Scheduled and command-line runs use the system actor.

Services bind to the local interface by default. All insurance records used in the application are synthetic.

## Running the Application

### Requirements

- Java 17 JDK
- Maven
- Docker with Docker Compose
- Windows PowerShell 5.1 or later
- Git

Clone the repository:

```powershell
git clone https://github.com/mertugur44/insurance-operations-reporting-system.git
cd insurance-operations-reporting-system
```

Start Docker Desktop and run:

```powershell
.\Start.ps1
```

The startup script prepares Oracle, builds the application when necessary, and opens the web interface.

### Creating demo accounts

After the first startup, supply three distinct passwords through process environment variables. Each must be at least 12 characters and at most 72 UTF-8 bytes. Run the command below, then sign in at the application URL. Existing accounts keep their passwords.

```powershell
$env:ORACLE_PORT = '1524'
foreach ($role in 'OPERATIONS', 'CLAIMS', 'ADMIN') {
    $password = Read-Host "Password for $role" -AsSecureString
    [Environment]::SetEnvironmentVariable("INSURANCE_${role}_PASSWORD",
        [Net.NetworkCredential]::new('', $password).Password, 'Process')
}
try {
    java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --demo-users
} finally {
    foreach ($role in 'OPERATIONS', 'CLAIMS', 'ADMIN') {
        [Environment]::SetEnvironmentVariable("INSURANCE_${role}_PASSWORD", $null, 'Process')
    }
}
```

### Local Services

| Service | Address |
| --- | --- |
| MU Sigorta | `http://127.0.0.1:8080` |
| Legacy SOAP Service | `http://127.0.0.1:8081/ws` |
| SOAP WSDL | `http://127.0.0.1:8081/ws/customers.wsdl` |
| Oracle Database | `127.0.0.1:1524` |

### Application Management

| Command | Description |
| --- | --- |
| `.\Start.ps1` | Starts Oracle and the application |
| `.\Stop.ps1` | Stops the application |
| `.\Restart.ps1` | Rebuilds and restarts the application |

If PowerShell blocks local scripts, the application can be started using:

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\Start.ps1
```

### Loading Demo Data

With Oracle running:

```powershell
$env:ORACLE_PORT = '1524'
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --demo-data
```

### Running the Legacy SOAP Service

The legacy service runs independently from the main application.

```powershell
mvn -B -ntp -pl legacy-soap-service -am package -DskipTests
java -jar .\legacy-soap-service\target\legacy-soap-service-0.1.0-SNAPSHOT-exec.jar
```

### AI Configuration

AI analysis can be enabled through the local environment configuration.

```powershell
Copy-Item analysis.env.example analysis.env
```

Configure the following variables:

| Variable | Description |
| --- | --- |
| `INSURANCE_AI_ENABLED` | Enables AI analysis when set to `true` |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account identifier |
| `CLOUDFLARE_API_TOKEN` | Workers AI access token |
| `CLOUDFLARE_AI_MODEL` | Model configuration |

The default model is `@cf/google/gemma-4-26b-a4b-it`.

Restart the application after configuration.

## Running Tests

Run the Maven test suite against an isolated Oracle instance:

```powershell
mvn -B -ntp verify "-Doracle.tests=true" "-Dbatch.tests=true" "-Ddemo.tests=true"
```

With an AI-enabled application and a seeded Oracle database, run the live evaluations. Each script prompts for an operations or administrator account.

```powershell
.\scripts\Test-LiveAnalysis.ps1
.\scripts\Test-AnalysisEvaluation.ps1 -Live -Port 8080 -OraclePort 1524
```

Use the same seeded Oracle database for the application and the evaluation. Live calls consume the provider quota.

## Repository Structure

```text
.
├── legacy-soap-service/
├── main-application/
│   └── src/
│       ├── main/
│       │   ├── java/
│       │   └── resources/
│       └── test/
├── scripts/
├── soapui/
├── .github/workflows/
├── analysis.env.example
├── compose.yaml
├── pom.xml
├── Start.ps1
├── Stop.ps1
├── Restart.ps1
└── README.md
```
