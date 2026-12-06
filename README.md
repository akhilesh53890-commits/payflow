# PayFlow — Payment Orchestration & Financial Infrastructure Platform

> **Disclaimer:** PayFlow is a **simulated payment orchestration and financial infrastructure platform** built for engineering demonstration and architectural rigor. It does **not** process real money, store raw card numbers (PANs), or claim PCI-DSS, banking, or regulatory certification.

PayFlow models the core building blocks of modern payment infrastructure in a cleanly separated **modular monolith** (`com.payflow`): durable PostgreSQL-backed idempotency, double-entry ledger accounting, ambiguity-safe multi-provider orchestration, an explainable rules-based risk engine, transactional outbox + Kafka eventing, automated reconciliation, and SSRF-protected HMAC-signed webhooks.

---

## Visual Architecture & Dashboard Walkthrough

Explore the 10-slide visual walkthrough (architecture, guarantees, and dashboard previews stored in [`docs/images/`](docs/images/)):

| # | Topic | Visual Guide |
|---|---|---|
| **01** | **Platform Overview & Dashboard** | ![Slide 01 - Platform Overview](docs/images/payflow_explain_01_hero_overview.png) |
| **02** | **Modular Monolith Boundaries** | ![Slide 02 - Modular Monolith Architecture](docs/images/payflow_explain_02_modular_monolith.png) |
| **03** | **Payment State Machine & Idempotency** | ![Slide 03 - Payment State Machine and Idempotency](docs/images/payflow_explain_03_payment_lifecycle_idempotency.png) |
| **04** | **Provider Routing & Ambiguity Guard** | ![Slide 04 - Provider Routing and Ambiguity](docs/images/payflow_explain_04_provider_routing_ambiguity.png) |
| **05** | **Immutable Double-Entry Ledger** | ![Slide 05 - Double-Entry Ledger](docs/images/payflow_explain_05_double_entry_ledger.png) |
| **06** | **Partial/Full Refunds & Reversals** | ![Slide 06 - Refunds and Reversals](docs/images/payflow_explain_06_refunds_reversals.png) |
| **07** | **Explainable Rules-Based Risk Engine** | ![Slide 07 - Risk Engine](docs/images/payflow_explain_07_risk_engine.png) |
| **08** | **Transactional Outbox & Kafka** | ![Slide 08 - Outbox and Kafka](docs/images/payflow_explain_08_outbox_kafka.png) |
| **09** | **Reconciliation & Signed Webhooks** | ![Slide 09 - Reconciliation and Webhooks](docs/images/payflow_explain_09_reconciliation_webhooks.png) |
| **10** | **Security, Observability & DevOps** | ![Slide 10 - Security, Observability and DevOps](docs/images/payflow_explain_10_security_observability_devops.png) |

<details>
<summary>Standalone UI Concept Previews</summary>

- **Overview Dashboard**: [`docs/images/ui-overview-preview.jpg`](docs/images/ui-overview-preview.jpg)
- **Payment Detail & Double-Entry Ledger**: [`docs/images/ui-ledger-detail-preview.jpg`](docs/images/ui-ledger-detail-preview.jpg)
- **Reconciliation & Webhook Deliveries**: [`docs/images/ui-reconciliation-webhooks-preview.jpg`](docs/images/ui-reconciliation-webhooks-preview.jpg)

</details>

---

## Key Architectural Principles

1. **Modular Monolith (`com.payflow.*`)**: Single Spring Boot deployment divided into 13 bounded feature packages (`identity`, `merchant`, `payment`, `idempotency`, `provider`, `ledger`, `refund`, `risk`, `reconciliation`, `webhook`, `audit`, `eventing`, `common`). Modules communicate through explicit service interfaces and domain events—no cross-module repository access.
2. **PostgreSQL as Source of Truth**: Financial state, double-entry journals, idempotency records, audit logs, and outbox events commit in PostgreSQL ACID transactions across 20 Flyway-migrated tables ([`V1__initial_schema.sql`](backend/src/main/resources/db/migration/V1__initial_schema.sql)). Redis is strictly an optimization/rate-limit layer and never authoritative for money.
3. **Strict Financial Invariants**:
   - **Double-Entry Balance**: $\sum \text{Debits} = \sum \text{Credits}$ per currency for every posted `LedgerTransaction`, enforced with `BigDecimal` (`MoneyUtils`) and `NUMERIC(19,4)`.
   - **Immutability**: Posted ledger entries cannot be mutated or deleted; refunds and adjustments post inverse reversal journals.
   - **Refund Ceiling**: $\sum \text{RefundAmount} \le \text{CapturedAmount}$ under concurrent refund protection.
   - **Idempotency**: Scoped by `(merchant_id, idempotency_key)` with canonical SHA-256 request hashing. Identical payloads return the stored result; differing payloads return `HTTP 409 Conflict`.
4. **Ambiguity-Safe Provider Orchestration**: Ambiguous timeouts (`UNKNOWN`) are persisted with provider correlation references for verification/reconciliation rather than blindly failing over to another PSP (preventing double-charging).
5. **At-Least-Once Eventing**: `OutboxService` writes `PENDING` events in the same transaction as business state changes; `OutboxPublisher` ships them to Kafka with retries and dead-letter handling; `ConsumerInbox` deduplicates repeated deliveries.

---

## Technology Stack

| Layer | Technology |
|---|---|
| **Backend** | Java 21 (Temurin), Spring Boot 3.3.4, Spring Security, Spring Data JPA, SpringDoc OpenAPI `2.6.0`, JJWT `0.12.6` |
| **Database & Migrations** | PostgreSQL 16 (`NUMERIC(19,4)` money), Flyway, HikariCP, H2 (test profile) |
| **Caching & Messaging** | Redis 7, Apache Kafka (`confluentinc/cp-kafka:7.6.0` in KRaft mode) |
| **Frontend Workspace** | React 18, TypeScript 5.6, Vite 5.4, Tailwind CSS 3.4 |
| **Observability** | Spring Boot Actuator, Prometheus, Grafana (pre-provisioned [`payflow-metrics.json`](infrastructure/grafana/provisioning/dashboards/payflow-metrics.json)), OpenTelemetry tracing, structured JSON logging |
| **Testing & DevOps** | JUnit 5, Mockito, Testcontainers `1.20.1`, k6 load tests, Docker Compose, GitHub Actions CI |

---

## Repository Structure

```text
payflow/
├── backend/
│   ├── pom.xml
│   ├── Dockerfile
│   └── src/
│       ├── main/java/com/payflow/
│       │   ├── identity/         # JWT auth, refresh token rotation, RBAC roles
│       │   ├── merchant/         # Merchant profiles, scoped API keys (SHA-256)
│       │   ├── payment/          # Payment lifecycle state machine & attempts
│       │   ├── idempotency/      # Durable PG idempotency & request hash guard
│       │   ├── provider/         # PaymentProvider SPI, Router, Stripe & Adyen simulators
│       │   ├── ledger/           # Double-entry accounts, transactions, entries & reversals
│       │   ├── refund/           # Full/partial refunds & refundable limit guard
│       │   ├── risk/             # Explainable rules engine (APPROVE/REVIEW/REJECT)
│       │   ├── reconciliation/   # Payment vs ledger discrepancy runs & reports
│       │   ├── webhook/          # HMAC-SHA256 signing, backoff retries & SSRF validator
│       │   ├── eventing/         # Transactional outbox, Kafka publisher & consumer inbox
│       │   ├── audit/            # Append-only financial & security audit logs
│       │   └── common/           # MoneyUtils, exceptions, pagination, DataSeeder
│       ├── main/resources/db/migration/
│       │   └── V1__initial_schema.sql
│       └── test/java/com/payflow/
├── frontend/                     # Vite + React + TypeScript + Tailwind config
├── infrastructure/
│   ├── prometheus/prometheus.yml
│   ├── grafana/provisioning/
│   └── k6/load-test.js
├── docs/
│   ├── adr/                      # ADR-001 through ADR-007
│   ├── architecture/overview.md
│   ├── threat-model/threat-model.md
│   └── images/                   # Explainer slides & UI previews
├── .github/workflows/ci.yml
├── docker-compose.yml
├── .env.example
└── mvnw.bat / mvnw.ps1
```

---

## Documentation & ADRs

- **System Architecture**: [`docs/architecture/overview.md`](docs/architecture/overview.md)
- **Threat Model (STRIDE, SSRF, Replay Controls)**: [`docs/threat-model/threat-model.md`](docs/threat-model/threat-model.md)
- **Architecture Decision Records**:
  - [`ADR-001`](docs/adr/ADR-001-modular-monolith.md) — Modular Monolith First
  - [`ADR-002`](docs/adr/ADR-002-database-source-of-truth.md) — PostgreSQL as Financial Source of Truth
  - [`ADR-003`](docs/adr/ADR-003-idempotency.md) — Durable Idempotency & Request Hashing
  - [`ADR-004`](docs/adr/ADR-004-double-entry-ledger.md) — Immutable Double-Entry Ledger
  - [`ADR-005`](docs/adr/ADR-005-transactional-outbox.md) — Transactional Outbox & At-Least-Once Eventing
  - [`ADR-006`](docs/adr/ADR-006-provider-orchestration-and-ambiguity.md) — Provider Orchestration & Timeout Ambiguity
  - [`ADR-007`](docs/adr/ADR-007-security-and-threat-model.md) — Security Controls & Threat Model

---

## API Surface (`/api/v1`)

| Domain | Endpoints |
|---|---|
| **Identity & Auth** | `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, `GET /api/v1/auth/me` |
| **Merchants & Keys** | `GET /api/v1/merchants/me`, `PATCH /api/v1/merchants/me/webhook`, `POST /api/v1/merchants/me/toggle-sandbox`, `GET/POST /api/v1/merchants/api-keys`, `DELETE /api/v1/merchants/api-keys/{id}` |
| **Payments** | `POST /api/v1/payments` (`Idempotency-Key`), `GET /api/v1/payments`, `GET /api/v1/payments/{id}`, `POST /api/v1/payments/{id}/cancel`, `POST /api/v1/payments/{id}/resolve` |
| **Refunds** | `POST /api/v1/refunds` (`Idempotency-Key`), `GET /api/v1/refunds`, `GET /api/v1/refunds/payment/{paymentId}` |
| **Ledger** | `GET /api/v1/ledger/accounts`, `GET /api/v1/ledger/accounts/{accountNumber}/balance`, `GET /api/v1/ledger/transactions`, `POST /api/v1/ledger/journals` |
| **Risk & Recon** | `GET /api/v1/risk/assessments`, `POST /api/v1/reconciliation/run`, `GET /api/v1/reconciliation/runs`, `GET /api/v1/reconciliation/runs/{id}` |
| **Webhooks & Audit** | `GET /api/v1/webhooks/deliveries`, `POST /api/v1/webhooks/deliveries/{id}/redeliver`, `GET /api/v1/audit/logs` |
| **Observability** | `/actuator/health`, `/actuator/metrics`, `/actuator/prometheus`, OpenAPI Swagger UI (`/swagger-ui.html`) |

---

## Deterministic Simulator Scenarios

`StripeSimulator` and `AdyenSimulator` deterministically simulate real-world gateway conditions based on the payment amount's fractional cents:

- `.00` → `SUCCEEDED` (authorized & captured + balanced ledger journal posted)
- `.99` (Stripe) / `.88` (Adyen) → `FAILED` (card declined / fraud refused)
- `.54` (Stripe) / `.55` (Adyen) → `UNKNOWN` (ambiguous network timeout—flagged for verification instead of blind retry)
- `.53` (Stripe) → `UNAVAILABLE` (HTTP 503)

---

## Getting Started

### 1. Environment Configuration

```bash
cp .env.example .env
```

Adjust `JWT_SECRET`, `API_KEY_PEPPER`, and database credentials in `.env` before non-local deployment. Never commit `.env`.

### 2. Run Full Stack with Docker Compose

```bash
docker compose up -d --build
```

Exposed service ports from [`docker-compose.yml`](docker-compose.yml):
- **Backend API**: `http://localhost:8080`
- **Frontend**: `http://localhost:3000`
- **Prometheus**: `http://localhost:9090`
- **Grafana**: `http://localhost:3001` (default admin password in compose: `admin`)
- **PostgreSQL**: `localhost:5432` | **Redis**: `localhost:6379` | **Kafka**: `localhost:9092`

### 3. Seeded Demo Accounts & Sandbox Keys

When `payflow.seed.enabled=true`, [`DataSeeder.java`](backend/src/main/java/com/payflow/common/seed/DataSeeder.java) initializes sandbox accounts and 5 pre-seeded payment scenarios (success, decline, ambiguous timeout, partial refund, and elevated-amount risk review):

- **Admin**: `admin@payflow.local` / `AdminPass123!`
- **Merchant**: `merchant@acme.local` / `MerchantPass123!`
- **Customer**: `customer@buyer.local` / `CustomerPass123!`
- **Merchant API Public Key**: `pk_test_acme_live_public_key`
- **Merchant API Secret Key**: `sk_test_acme_live_secret_key_12345`

### 4. Running Backend Tests

On Windows (using the included JDK 21 & Maven wrapper):

```powershell
.\mvnw.bat test -f backend\pom.xml
```

Or with Maven directly on Linux/macOS:

```bash
cd backend && mvn test
```

Test coverage includes:
- `LedgerServiceTest`: journal balance enforcement, currency mismatch rejection, reversal entries
- `IdempotencyAndConcurrencyTest`: 20-thread concurrent idempotency safety & HTTP 409 payload mismatch checks
- `RefundConcurrencyAndLimitsTest`: partial refunds & over-refund prevention
- `ProviderAmbiguityAndTimeoutTest`: timeout handling to `UNKNOWN` & declines
- `SecurityAndWebhookTest`: revoked API keys, HMAC-SHA256 signatures & SSRF protections
- `ReconciliationTest`: orphan payment discrepancy detection
- `OutboxAndDeduplicationTest`: transactional outbox persistence & consumer inbox deduplication

### 5. Load Testing (k6)

```bash
k6 run infrastructure/k6/load-test.js
```

Runs staged virtual user ramps (`20 → 50 → 0 VUs`) exercising payment creation and immediate idempotent retries against `http://localhost:8080/api/v1`.

