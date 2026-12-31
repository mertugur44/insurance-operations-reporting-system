# Insurance Operations & Reporting System

**MU Sigorta** is an insurance management application for vehicle and home insurance. It brings customer management, premium calculation, policy administration, payments, claims, and operational reporting together in a single platform.

Built with Java, Spring Boot, and Oracle, the project integrates a legacy SOAP service, automated batch processing, financial reporting, and a multi-agent AI analysis system.

## Application Preview

### Dashboard

An overview of active policies, upcoming renewals, overdue payments, open claims, and recent insurance activity.

![Insurance Dashboard](docs/screenshots/dashboard.png)

### Operational Reporting

Generate Excel and PDF reports, filter insurance records by date and product, and review monthly financial and operational performance.

![Operational Reporting](docs/screenshots/reporting.png)

### AI Analysis Center

Ask questions in natural language to analyze policies, payments, claims, and renewals. The system retrieves operational data, validates findings against Oracle, and presents results with actionable recommendations.

![AI Analysis Center](docs/screenshots/ai-analysis.png)

## Key Features

| Module | Functionality |
| --- | --- |
| Customer Management | Register customers and import records from a legacy SOAP service. |
| Insurance Products | Manage vehicle and home insurance records. |
| Quotes & Policies | Calculate premiums using PL/SQL, create quotes, issue policies, and manage cancellations. |
| Payments | Track installments, collections, and overdue payments. |
| Claims | Register, review, approve, and reject insurance claims. |
| Batch Processing | Automate policy expiration, renewal tracking, overdue payments, and monthly summaries. |
| Reporting | Export financial and operational reports in Excel and PDF formats. |
| AI Analysis | Analyze insurance data through natural-language questions and validated findings. |
| Security | Manage role-based permissions, authentication, and transactional audit logs. |

## Technology Stack

| Area | Technologies |
| --- | --- |
| Backend | Java 17, Spring Boot, Spring MVC, JDBC |
| Database | Oracle Database, PL/SQL, Flyway |
| API & Integration | REST API, SOAP, Spring Web Services, WSDL, XML, XSD, Swagger |
| Security | Spring Security, BCrypt, CSRF Protection |
| Batch Processing | Spring Batch |
| Reporting | Apache POI, JasperReports |
| Artificial Intelligence | Spring AI, Cloudflare Workers AI, Gemma 4 |
| Frontend | HTML, CSS, JavaScript, Server-Sent Events |
| Testing | JUnit, SoapUI, JaCoCo |
| Build & DevOps | Maven, Docker Compose, PowerShell, GitHub Actions |

## System Architecture

The application consists of two Maven modules: a standalone legacy customer service and the main insurance application.

The main application handles insurance operations, reporting, security, and scheduled jobs, while Oracle manages persistent data and premium calculation.

```mermaid
flowchart TD
    UI[Web Interface] --> APP[Spring Boot Application]

    APP --> OPS[Insurance Operations]
    APP --> REP[Reporting Service]
    APP --> BATCH[Spring Batch]
    APP --> AI[AI Analysis Center]

    OPS -->|SOAP| LEGACY[Legacy Customer Service]
    OPS --> DB[(Oracle Database)]
    REP --> DB
    BATCH --> DB
    AI -->|Read-only tools| DB
    AI --> MODEL[Cloudflare Workers AI]
```

### Legacy System Integration

The standalone SOAP service provides customer information through a WSDL-defined contract. The main application validates XML responses against the XSD schema, handles SOAP faults, and prevents duplicate customer imports.

Integration scenarios are available in the [SoapUI test project](soapui/legacy-customers-soapui-project.xml).

### Security & Business Rules

Spring Security provides three roles: operations, claims, and administrator. Passwords are stored as BCrypt hashes, and critical business operations are recorded in transactional audit logs.

Database locking and validation prevent overlapping active policies and claims exceeding the insured amount. Claim rejections require a documented reason.

### Multi-Agent AI Analysis

The AI Analysis Center coordinates two agents with distinct responsibilities:

| Agent | Responsibility |
| --- | --- |
| Operations Analysis Agent | Interprets questions, selects read-only tools, and retrieves operational evidence. |
| Reporting Agent | Prioritizes validated findings and presents relevant recommendations. |

```mermaid
flowchart TD
    Q[User Question] --> A[Operations Analysis Agent]
    A --> T[Read-Only Tools]
    T --> D[(Oracle Database)]
    D --> V[Evidence Validation]
    V --> R[Reporting Agent]
    R --> O[Analysis Report]
```

The application validates findings against database records before presenting them to the user. Unsupported and personal-data requests are rejected, and analysis progress is streamed through Server-Sent Events.

## Testing & Performance

The project includes automated unit and integration tests covering insurance workflows, SOAP integration, database operations, batch processing, security, and AI response validation.

| Metric | Result |
| --- | --- |
| Automated tests | 137 passed, 0 failures |
| Main application line coverage | 91.05% |
| Live AI evaluation | 37.5% → 95% |
| Median payment report query time | 49.4% reduction |
| Payment report logical reads | 48.5% reduction |

The live AI evaluation improved from 15 to 38 successful responses on the same 40-question dataset. Two remaining multi-topic responses were rejected by the evidence validator.

Oracle performance improvements were measured on a separate benchmark database containing 100,000 policies and one million payment records. Index optimization improved payment report queries at the cost of additional insert overhead.

Detailed measurements and execution plans are available in the [Oracle benchmark report](benchmarks/README.md).

[GitHub Actions](.github/workflows/ci.yml) runs automated builds and tests on pushes and pull requests targeting `main`. Live AI evaluations are performed separately.

## Getting Started

The application uses synthetic insurance data and runs locally. Git and Docker with Docker Compose are required.

### 1. Clone and Start

```bash
git clone https://github.com/mertugur44/insurance-operations-reporting-system.git
cd insurance-operations-reporting-system
docker compose up -d
```

Docker Compose builds and starts the main application, legacy SOAP service, and Oracle database.

Check service health:

```bash
docker compose ps
```

### 2. Create Demo Accounts

Run the following commands in PowerShell to create the operations, claims, and administrator accounts.

Use three distinct passwords containing at least 12 characters and no more than 72 UTF-8 bytes.

```powershell
foreach ($role in 'OPERATIONS', 'CLAIMS', 'ADMIN') {
    $password = Read-Host "Password for $role" -AsSecureString
    [Environment]::SetEnvironmentVariable(
        "INSURANCE_${role}_PASSWORD",
        [Net.NetworkCredential]::new('', $password).Password,
        'Process'
    )
}

try {
    docker compose run --rm -e INSURANCE_OPERATIONS_PASSWORD -e INSURANCE_CLAIMS_PASSWORD -e INSURANCE_ADMIN_PASSWORD app --demo-users
} finally {
    foreach ($role in 'OPERATIONS', 'CLAIMS', 'ADMIN') {
        [Environment]::SetEnvironmentVariable(
            "INSURANCE_${role}_PASSWORD", $null, 'Process'
        )
    }
}
```

Existing accounts retain their passwords.

### 3. Load Demo Data

```bash
docker compose run --rm app --demo-data
```

### 4. Open the Application

| Service | Address |
| --- | --- |
| MU Sigorta | [localhost:8080](http://127.0.0.1:8080) |
| Swagger UI | [API Documentation](http://127.0.0.1:8080/swagger-ui/index.html) |
| SOAP WSDL | [Service Contract](http://127.0.0.1:8081/ws/customers.wsdl) |

Sign in as an administrator to access Swagger UI.

### Optional: Enable AI Analysis

AI analysis requires a Cloudflare Workers AI account and valid API credentials.

Copy `analysis.env.example` to `analysis.env` and configure the following environment variables:

| Variable | Description |
| --- | --- |
| `INSURANCE_AI_ENABLED` | Set to `true` to enable AI analysis. |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account identifier. |
| `CLOUDFLARE_API_TOKEN` | Workers AI access token. |
| `CLOUDFLARE_AI_MODEL` | AI model configuration. |

#### Docker Compose

Docker Compose does not automatically load `analysis.env` into the application container. Create a local `compose.ai.yaml` override file:

```yaml
services:
  app:
    env_file:
      - analysis.env
```

Recreate the application container with the override:

```bash
docker compose -f compose.yaml -f compose.ai.yaml up -d --force-recreate app
```

#### Windows Startup Scripts

When using the Windows startup scripts, `analysis.env` is loaded automatically. Restart the application after updating the configuration:

```powershell
.\Restart.ps1
```

Keep API credentials in the local environment file. Do not commit `analysis.env` or local configuration overrides to Git.

### Windows Startup

For local development with Java 17, Maven, and Docker, PowerShell scripts are also available:

```powershell
.\Start.ps1
.\Stop.ps1
.\Restart.ps1
```

The Windows startup script runs Oracle on port 1524. For customer imports, the legacy SOAP service must be started separately.

To stop the Docker Compose environment:

```bash
docker compose down
```

---

## Author

Mert Uğur
