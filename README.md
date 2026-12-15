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

Quote acceptance and policy issuance are handled transactionally. Payment and claim operations enforce business rules and policy coverage constraints.

## Batch Processing

**Spring Batch** automates recurring insurance operations and maintains execution history in Oracle.

| Batch Job | Description |
| --- | --- |
| Policy Expiration | Updates expired policies and identifies upcoming expirations |
| Overdue Payments | Identifies and updates overdue installments |
| Monthly Summary | Generates monthly operational summaries by product and currency |

Batch jobs can be executed through the application interface or command line.

Monthly summaries include refresh timestamps for tracking data freshness. Repeated executions preserve data consistency and prevent duplicate summary records.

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

The workflow combines:

- Natural Language Understanding (NLU)
- Intent recognition
- Tool Calling / Function Calling
- Structured model responses
- Evidence-based analysis
- Server-controlled query filters
- Numerical and comparison validation
- Unsupported request handling

Numerical calculations and comparisons are performed using Oracle-backed evidence. The AI agents interpret validated results and generate operational recommendations.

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

The project includes automated unit, integration, regression, database, SOAP contract, and AI evaluation tests.

Testing covers:

- SOAP communication and XML schema validation
- Oracle database operations and PL/SQL calculations
- REST API and business rule validation
- Transactional policy issuance
- Payment and claim operations
- Spring Batch execution
- Excel and PDF report generation
- AI tool selection and evidence validation
- Natural-language query evaluation
- Application startup and configuration

### Test Results

| Verification | Result |
| --- | --- |
| Automated Maven Tests | 113 passed, 2 skipped, 0 failures |
| SOAP Integration Tests | 7/7 passed |
| SoapUI Contract Tests | 6/6 passed |
| Excel and PDF Export Checks | 4/4 passed |
| Scripted LLM Evaluation | 30/30 passed |
| Live AI Preset Evaluation | 5/5 passed |
| Live Natural-Language Evaluation | 30/30 passed |

### LLM Evaluation

A dedicated [30-query evaluation dataset](scripts/analysis-evaluation.json) covers Turkish natural-language questions, synonyms, spelling mistakes, informal expressions, ambiguous requests, and out-of-domain queries.

| Evaluation Criterion | Result |
| --- | ---: |
| Overall Success | **30/30** |
| Intent Recognition | 30/30 |
| Tool Selection | 25/25 |
| Numerical Accuracy | 25/25 |
| Response Relevance | 25/25 |
| Appropriate Rejection | 5/5 |

The live Gemma 4 evaluation achieved **30/30 successful cases in two recorded runs**.

A separate five-preset evaluation achieved an average response time of **3.12 seconds**.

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

The system includes:

- SQL parameter binding and input validation
- SOAP request and response validation
- Transactional business operations
- Read-only AI tools with controlled data access
- Evidence-based response validation
- Environment-based credential management
- Git-excluded local credentials and application logs
- Report resource and concurrency controls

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

Run the Maven test suite:

```powershell
mvn -B -ntp verify
```

With an AI-enabled application and a seeded Oracle database, run the live evaluations:

```powershell
.\scripts\Test-LiveAnalysis.ps1
.\scripts\Test-AnalysisEvaluation.ps1 -Live -Port 8080 -OraclePort 1524
```

Oracle integration tests should be executed against an isolated test database.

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
