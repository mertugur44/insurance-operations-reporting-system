# Insurance Operations & Reporting System

[![Maven CI](https://github.com/mertugur44/insurance-operations-reporting-system/actions/workflows/ci.yml/badge.svg)](https://github.com/mertugur44/insurance-operations-reporting-system/actions/workflows/ci.yml)

## Overview

**MU Sigorta** is an insurance operations and reporting system developed to simulate vehicle and home insurance workflows, including customer management, premium calculation, policy administration, payments, claims, and operational reporting.

The project combines legacy SOAP integration, REST APIs, Oracle database operations, PL/SQL business logic, batch processing, and an AI-powered multi-agent analysis system.

The application provides a Turkish user interface and uses entirely synthetic insurance data.

## Key Features

| Module | Features |
| --- | --- |
| Customer Management | Customer registration, search, and SOAP-based customer import |
| Asset Management | Vehicle and home records |
| Quotes and Policies | Premium calculation, quote acceptance, policy issuance and cancellation |
| Payments | Installment scheduling, collections, and overdue payment tracking |
| Claims | Claim registration, approval, and rejection |
| Batch Processing | Policy expiration, renewal tracking, overdue payments, and monthly summaries |
| Reporting | Summary and detailed Excel/PDF exports, date and product filters |
| AI Analysis | Natural-language queries, validated findings, comparisons, and recommendations |
| Local Automation | Automated startup, shutdown, restart, and environment configuration |

## Technology Stack

| Category | Technologies |
| --- | --- |
| Backend | Java 17, Spring Boot 4.2.0, Spring MVC, JDBC, REST API |
| Legacy Integration | Spring Web Services, SOAP, WSDL, XML, XSD |
| Database | Oracle Database Free, PL/SQL, Flyway |
| Batch Processing | Spring Batch |
| Reporting | Apache POI, JasperReports |
| Artificial Intelligence | Spring AI 2.1.0, Cloudflare Workers AI, Gemma 4 |
| Frontend | HTML, CSS, JavaScript, Server-Sent Events (SSE) |
| Testing | JUnit, SoapUI, Integration Testing, LLM Evaluation |
| Build and Automation | Maven, Docker Compose, PowerShell |
| Version Control and CI | Git, GitHub, GitHub Actions |

## System Architecture

The project consists of two Maven modules: a standalone legacy SOAP customer service and the main insurance application.

Oracle manages operational records, premium calculations, and batch processing data. The AI agents access aggregate insurance data through validated, read-only tools.

```mermaid
flowchart LR
    UI[Web Interface] --> API[REST API]

    subgraph Main[Spring Boot Application]
        API --> Operations[Insurance Operations]
        API --> Reports[Excel and PDF Reporting]
        API --> Batch[Spring Batch]
        API --> Orchestrator[AI Orchestrator]

        Orchestrator --> Analyst[Operations Analysis Agent]
        Analyst --> Evidence[Read-only Tools and Validation]
        Evidence --> Reporter[Reporting Agent]
    end

    Operations -->|SOAP| Legacy[Legacy Customer Service]
    Operations --> DB[(Oracle Database)]
    Reports --> DB
    Batch --> DB
    Evidence --> DB

    Analyst --> AI[Cloudflare Workers AI]
    Reporter --> AI
```

## Project Structure

```text
insurance-operations-reporting-system/
├── .github/workflows/
├── legacy-soap-service/
├── main-application/
├── scripts/
├── soapui/
├── analysis.env.example
├── compose.yaml
├── pom.xml
├── Start.ps1
├── Stop.ps1
├── Restart.ps1
└── README.md
```

## Getting Started

### Prerequisites

- Java 17 JDK
- Maven
- Docker with Docker Compose
- Windows PowerShell 5.1 or later

### Installation

Clone the repository:

```powershell
git clone https://github.com/mertugur44/insurance-operations-reporting-system.git
cd insurance-operations-reporting-system
```

Start Docker Desktop and run:

```powershell
.\Start.ps1
```

The startup script prepares the Oracle database, builds the application if necessary, and opens the web interface.

Application URL: http://127.0.0.1:8080

### Application Commands

| Command | Description |
| --- | --- |
| `.\Start.ps1` | Starts Oracle and the application |
| `.\Stop.ps1` | Stops the application while preserving database data |
| `.\Restart.ps1` | Rebuilds and restarts the application |

If PowerShell blocks local scripts:

```powershell
Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
```

### Demo Data

With Oracle running, execute:

```powershell
$env:ORACLE_PORT = '1524'
java -jar .\main-application\target\main-application-0.1.0-SNAPSHOT.jar --demo-data
```

The dataset includes:

| Entity | Records |
| --- | ---: |
| Customers | 300 |
| Vehicles | 300 |
| Homes | 200 |
| Quotes | 560 |
| Policies | 500 |
| Payments | 1,000 |
| Claims | 140 |
| Monthly reporting periods | 12 |

All records are synthetic. Repeated initialization does not duplicate the portfolio.

## SOAP Integration

The legacy customer service exposes a SOAP endpoint using a WSDL contract and XSD validation.

Start the service separately:

```powershell
mvn -B -ntp -pl legacy-soap-service -am package -DskipTests
java -jar .\legacy-soap-service\target\legacy-soap-service-0.1.0-SNAPSHOT-exec.jar
```

| Resource | Address |
| --- | --- |
| SOAP Endpoint | http://127.0.0.1:8081/ws |
| WSDL | http://127.0.0.1:8081/ws/customers.wsdl |
| Operation | GetCustomer |

The main application validates SOAP responses and imports customer records into Oracle.

An importable [SoapUI project](soapui/legacy-customers-soapui-project.xml) is included for positive, negative, schema validation, and SOAP fault tests.

## Business Logic and Batch Processing

Insurance premiums are calculated through the Oracle `insurance_premium` PL/SQL package using product-specific rules and risk factors.

Quote acceptance and policy issuance are handled transactionally. Payment and claim operations enforce business rules and coverage constraints.

Spring Batch provides the following jobs:

| Batch Job | Purpose |
| --- | --- |
| Policy Expiration | Updates expired policies and identifies upcoming renewals |
| Overdue Payments | Identifies and updates overdue installments |
| Monthly Summary | Generates monthly operational summaries by product and currency |

Batch execution history and snapshot refresh timestamps are stored in Oracle.

## Operational Reporting

Reports can be generated in Excel and PDF using Apache POI and JasperReports.

The reporting module supports:

- Date range and insurance product filters.
- Summary and detailed report formats.
- Premium, payment, policy, and claim statistics.
- Currency-separated financial totals.
- Monthly performance comparisons.
- Snapshot refresh timestamps.
- Export resource limits and concurrent request controls.

Summary reports aggregate directly in Oracle, while detailed exports include customer-level records.

## AI-Powered Multi-Agent System

The AI Analysis Center supports preset questions and free-form Turkish natural-language queries across five insurance domains.

| Analysis Domain | Scope |
| --- | --- |
| Portfolio | Policy distribution, premiums, and active coverage |
| Payments | Due amounts, collections, and overdue payments |
| Claims | Reported claims and open claim counts |
| Renewals | Upcoming policy expirations |
| Monthly Performance | Operational trends and period comparisons |

### Agent Responsibilities

| Agent | Responsibility |
| --- | --- |
| Operations Analysis Agent | Tool selection, evidence retrieval, and operational analysis |
| Reporting Agent | Finding prioritization and operational recommendations |

The orchestrator coordinates both agents. Numerical comparisons are calculated from Oracle-backed evidence rather than generated by the language model.

The system uses server-controlled filters, read-only tools, structured responses, and strict evidence validation to prevent unsupported numerical claims.

### AI Configuration

AI analysis is optional and disabled by default.

Copy `analysis.env.example` to `analysis.env` and configure:

| Variable | Description |
| --- | --- |
| `INSURANCE_AI_ENABLED` | Enables AI analysis |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account identifier |
| `CLOUDFLARE_API_TOKEN` | Workers AI access token |
| `CLOUDFLARE_AI_MODEL` | Optional model override |

The default model is `@cf/google/gemma-4-26b-a4b-it`.

Restart the application after configuration. The local credential file is excluded from Git.

## Testing and Quality Assurance

| Verification | Result |
| --- | --- |
| Automated Maven Tests | 113 passed, 2 skipped, 0 failures |
| SOAP Integration Tests | 7/7 passed |
| SoapUI Contract Tests | 6/6 passed |
| Excel and PDF Export Checks | 4/4 passed |
| Scripted LLM Evaluation | 30/30 passed |
| Live AI Preset Evaluation | 5/5 passed |
| Live Natural-Language Evaluation | 30/30 passed |

The recorded five-preset live AI evaluation achieved an average response time of 3.12 seconds.

### LLM Evaluation

A dedicated [30-query evaluation dataset](scripts/analysis-evaluation.json) tests Turkish natural-language understanding, synonyms, spelling mistakes, informal expressions, tool selection, numerical accuracy, and unsupported requests.

| Evaluation Criterion | Result |
| --- | ---: |
| Overall Success | 30/30 |
| Intent Recognition | 30/30 |
| Tool Selection | 25/25 |
| Numerical Accuracy | 25/25 |
| Response Relevance | 25/25 |
| Appropriate Rejection | 5/5 |

The live evaluation achieved 30/30 success in two recorded runs. These results apply to the tested dataset and configuration, not arbitrary user queries.

## Continuous Integration

GitHub Actions automatically builds both Maven modules and executes automated tests on pushes to `main` and pull requests targeting `main`.

The CI workflow includes Java 17, Maven dependency caching, isolated Oracle integration tests, test report artifacts, and automatic test environment cleanup.

Live Cloudflare tests are excluded from CI.

## Security and Project Scope

- Local credentials and application logs are excluded from Git.
- SQL queries use parameter binding and input validation.
- AI tools have read-only access to aggregate insurance data.
- Customer records and raw user questions are not sent to the AI provider.
- Services bind to loopback by default.

This project is intended for local demonstration and portfolio purposes. It does not implement production authentication or authorization, and its insurance calculation rules are simplified.

## Developer

**Mert Uğur**

Software Engineer

[GitHub](https://github.com/mertugur44)
