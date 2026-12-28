<p align="center">
  <img src="docs/assets/shiprule-banner.svg" alt="ShipRule Engine v2.0.0 — Postal Shipping Rate, Dimensional Weight, HAZMAT Policy and Kafka Audit Engine" width="100%">
</p>

<p align="center">
  <a href="https://github.com/kiraduwang/postal-shipping-rate-engine/actions/workflows/ci.yml">
    <img src="https://github.com/kiraduwang/postal-shipping-rate-engine/actions/workflows/ci.yml/badge.svg" alt="CI Status">
  </a>
  <img src="https://img.shields.io/badge/Java-21-0B57D0?style=flat-square" alt="Java 21">
  <img src="https://img.shields.io/badge/SQL-PostgreSQL_16-102A43?style=flat-square" alt="SQL / PostgreSQL 16">
  <img src="https://img.shields.io/badge/XML_%2F_SOAP-Spring--WS-1E3A5F?style=flat-square" alt="XML / SOAP">
  <img src="https://img.shields.io/badge/HTML5_%7C_CSS3_%7C_JS-Material_3-0B57D0?style=flat-square" alt="HTML5 CSS3 JS">
  <img src="https://img.shields.io/badge/Spring_Boot-3.5-065F46?style=flat-square" alt="Spring Boot 3.5">
  <img src="https://img.shields.io/badge/Apache_Kafka-KRaft-1E3A5F?style=flat-square" alt="Apache Kafka KRaft">
  <img src="https://img.shields.io/badge/Security-OAuth2_JWT_%2B_CSP-065F46?style=flat-square" alt="OAuth2 JWT + Strict CSP">
  <img src="https://img.shields.io/badge/Docker-Testcontainers-0B57D0?style=flat-square" alt="Docker & Testcontainers">
  <img src="https://img.shields.io/badge/Version-v2.0.0-065F46?style=flat-square" alt="v2.0.0">
</p>

> **Tech Stack at a Glance**
> - **Languages:** Java 21 · SQL (PostgreSQL) · XML / XSD · HTML5 · CSS3 · Vanilla JavaScript
> - **Backend & APIs:** Spring Boot 3.5 · Spring MVC REST (OpenAPI / RFC 9457) · Legacy SOAP (`Spring-WS` + WSDL/JAXB) · Spring Security (RS256 OAuth2 JWT + CSRF + Strict CSP) · Optional Spring AI
> - **Data, Messaging & DevOps:** PostgreSQL 16 · Flyway · Spring Data JPA + Parameterized `JdbcTemplate` · Apache Kafka (KRaft) · Docker Compose · Maven · JUnit 5 + Testcontainers · GitHub Actions CI

---

## What Is This? (Explained Simply)

Imagine working at a post office counter. Instead of clicking through separate legacy screens for every package detail and memorizing hazardous-material rules, a clerk can type one plain sentence:

> "2 lb box, 24x18x12 inches, from Boston 02108 to Los Angeles 90001, with two shirts and a spare lithium battery."

**ShipRule Engine fills in the form, compares every shipping price, and blocks the battery from air travel.**

Here is why this bounded AI setup works in the real world:

- **AI reads. The clerk verifies.** Optional AI pulls structured shipment details out of everyday language (and deterministic Java extracts box dimensions). The clerk must verify automatically filled pricing fields before issuing a quote.
- **Java calculates and enforces the rules.** Pure Java calculates exact prices using weight, box size (dimensional weight), and shipping zones based on the first three ZIP digits, and locks restricted items out of air shipping. **AI never sets prices or approves hazardous items.**
- **Works even when AI is offline.** If AI is disabled, unconfigured, or times out, local Java parsing extracts what it can and routes uncertain shipments to a human supervisor for review.

Beyond the front counter:

- **Test prices before changing them.** Managers preview What-If rates across benchmark parcels without going live or overwriting another manager's edits.
- **Keep a durable audit trail.** PostgreSQL records quotes and rate changes, Kafka delivers audit events without duplicates, and the Outbox Recovery Monitor lets operators replay failed deliveries.
- **Connect old and new systems.** Modern REST APIs and legacy XML/SOAP share the exact same Java pricing engine.
- **Light and Dark Mode without frontend bloat.** Pure HTML, Material Design 3 CSS, and one tiny vanilla JavaScript file under a strict Content Security Policy.

> **Disclaimer:** Seeded shipping rates, ZIP3 postal zone pairs, dimensional divisor (`166`), and keyword hazard rules are **illustrative USPS-inspired demonstration data** and do not represent official USPS postage tables, Publication 52 mailability certification, or CASS/DPV address verification.

---

## Live Proof Run Screenshots (Light & Dark Mode)

Captured directly from a real local 2-command boot (`docker compose up -d --wait` + `mvn spring-boot:run -Dspring-boot.run.profiles=dev`) against live PostgreSQL 16 and Apache Kafka (KRaft) with **zero console errors** and **zero CSP violations**:

### 1. Dark Mode Smart Counter — Issued Quote Receipt with Dimensional Weight (`/clerk`)
*An oversized `24×18×12 in` (`5,184 cu in`) box weighing 2 lb (`32 oz`) automatically bills at **512 oz dimensional weight** (`$136.50 USD`), rendered in Material Design 3 Dark Mode with a traceable `X-Correlation-Id` and one-click Audit Log jump.*

![Dark Mode Issued Dimensional Weight Receipt](docs/screenshots/v2-clerk-dark-receipt.png)

### 2. Light Mode Smart Counter — Side-by-Side Dimensional Weight Matrix (`/clerk`)
*Previewing all active domestic services side by side with zero database or audit writes until a clerk explicitly issues the quote.*

![Light Mode Dimensional Weight Rate Matrix](docs/screenshots/v2-clerk-dimweight-light.png)

### 3. Dark Mode HAZMAT Screening — Air-Eligible Services Locked (`/clerk`)
*Declaring a spare lithium-ion battery automatically triggers deterministic `LITHIUM_BATTERY / SURFACE_ONLY` policy flags, locks air-eligible Priority services (`RESTRICTED`), and requires explicit clerk surface-handling confirmation on Ground Advantage (`$16.50`).*

![Dark Mode Lithium Battery Policy Screening](docs/screenshots/v2-clerk-lithium-dark.png)

### 4. Admin What-If Rate Simulator (`/admin/rules`) & Audit Outbox Reliability Monitor (`/admin/outbox`)
*Zero-write pre-commit rate simulation across 4 benchmark parcels (including oversized dimensional weight) alongside live PostgreSQL -> Kafka outbox delivery telemetry and atomic replay controls.*

| What-If Rate Simulator (Zero DB Writes) | Audit Outbox Reliability Monitor |
|---|---|
| ![What-If Rate Simulator](docs/screenshots/v2-admin-rules-simulator.png) | ![Audit Outbox Reliability Monitor](docs/screenshots/v2-admin-outbox.png) |

### 5. Kafka-Consumed PostgreSQL JSONB Audit Log (`/admin/audit`)
*Every quote records an immutable historical pricing and policy snapshot (`actualWeightOz`, `billableWeightOz`, `cubicInches`, `ruleVersion`, `policyRuleCodes`) while keeping customer PII out of Kafka topics.*

![Kafka Audit Log JSONB Viewer](docs/screenshots/v2-admin-audit.png)

---

## 30-Second Code Map

Quick guide to where each core capability lives in the codebase:

| Enterprise Capability | Exact Code Location | Why It Matters |
|---|---|---|
| **Shared REST + Legacy SOAP Core** | `PricingService`, `BillableWeightCalculator`, `RateQuoteController`, `RateComparisonController`, `RateQuoteEndpoint`, `xsd/rates.xsd` | Legacy XML/SOAP (`/ws`) and modern JSON REST (`/api/v1/rates/quote` & `/compare`) share one exact pricing + dimensional-weight core with strict Jackson scalar typing and standardized SOAP validation faults. |
| **Smart Counter + Deterministic HAZMAT Policy** | `PolicyScreener`, `ServiceEligibilityEvaluator`, `ClerkController`, `ClerkSessionPreviewStore`, `DeterministicIntakeParser` | Bounded AI is strictly optional; pure Java enforces air-eligibility rules, atomic preview reservations (`AVAILABLE → RESERVED → CONSUMED/AVAILABLE`), and double-negation-safe hazard screening. |
| **Dual Persistence (`JdbcTemplate` + JPA `@Version`)** | `RateLookupJdbcRepository` (`FOR SHARE`), `PostalZoneJdbcRepository`, `RateRuleService`, `RateRuleSimulationService`, `db/migration/V1..V7` | Explicit parameterized SQL for pricing lookups, JPA `@Version` optimistic locking + no-op detection + zero-write What-If Simulator for rate edits, and Flyway as sole schema owner (`ddl-auto: validate`). |
| **Transactional Outbox + Kafka + Operator Replay** | `OutboxPublisher`, `OutboxRepository`, `OutboxOperationsService`, `AdminOutboxController`, `AuditEventConsumer`, `KafkaConfig` | Three-stage PostgreSQL outbox with PostgreSQL-clock leases (`FOR UPDATE SKIP LOCKED`), idempotent `ON CONFLICT (event_id) DO NOTHING` consumer, Dead-Letter Topic (`*.DLT`), and audited `FAILED` event replay. |
| **Defense-in-Depth Security & Strict CSP** | `SecurityConfig`, `DevSecurityConfig`, `SecurityHeaders`, `ProductionSecurityIT`, `TemplateStrictCspGuardTest` | Stateless RS256 OAuth2 JWT + scopes on `/api/**` and `/ws/**` (fail-closed), session login + `ROLE_CLERK`/`ROLE_ADMIN` separation + CSRF, and strict zero-`unsafe-inline` CSP verified at build time. |
| **Zero-Framework Material 3 Light/Dark UI** | `static/css/shiprule.css`, `static/js/theme.js`, `templates/clerk/index.html`, `templates/admin/*.html` | Accessible, offline-capable Material Design 3 Light & Dark Mode with WCAG AA+ contrast, zero external CDNs, zero JS frameworks, and automatic `th:text` XSS escaping. |

---

## Architecture Overview

```mermaid
flowchart LR
    REST["REST API<br/>POST /api/v1/rates/quote & /compare<br/>OpenAPI / RFC 9457"] --> PS["PricingService + BillableWeightCalculator<br/>(Shared Domain Core)"]
    SOAP["Legacy SOAP API<br/>POST /ws + /ws/rates.wsdl<br/>XSD Validated"] --> PS
    CLERK["Smart Counter UI (/clerk)<br/>Atomic Preview Lock + PolicyScreener"] --> PS
    ADMIN["Admin Ops Console<br/>/admin/rules (Simulator), /reviews, /outbox, /audit<br/>CSRF + @Version + Strict CSP"] --> JPA["Spring Data JPA<br/>(@Version CRUD)"]

    PS --> JDBC["JdbcTemplate<br/>(Read Projections & FOR SHARE)"]
    CLERK -- "Escalation / Ambiguous HAZMAT" --> MR["ManualReviewService<br/>(HTTP 202 / Queue)"]
    MR --> PG[("PostgreSQL 16<br/>Flyway V1–V7")]
    JDBC --> PG
    JPA --> PG

    PS --> OUTBOX["audit_outbox<br/>(Same DB Transaction)"]
    JPA --> OUTBOX
    MR --> OUTBOX
    OUTBOX --> PUB["OutboxPublisher<br/>(Claim TX -> Send -> Finalize TX)"]
    ADMIN -- "Atomic Replay (FAILED -> PENDING)" --> OUTBOX
    PUB --> KAFKA[["Apache Kafka (KRaft)<br/>shiprule.audit.events"]]
    KAFKA --> CONS["AuditEventConsumer<br/>(Idempotent ON CONFLICT + DLT)"]
    CONS --> PG
```

---

## Quick Start (2 Commands Locally)

### Prerequisites
* **Java 21** (e.g., Eclipse Temurin 21)
* **Apache Maven 3.9+**
* **Docker Desktop / Docker Engine** with Compose v2

### Boot the Entire Stack
```bash
# 1. Start PostgreSQL 16 and single-node KRaft Apache Kafka (no ZooKeeper) and wait for healthchecks
docker compose up -d --wait

# 2. Boot ShipRule Engine in dev profile (Flyway migrates V1–V7 schema & seed data automatically)
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

Once started (bound strictly to `127.0.0.1:8080` in `dev` profile):
* **Smart Counter Workbench (Light & Dark Mode):** `http://127.0.0.1:8080/clerk`
* **Admin Rate Rules & What-If Simulator:** `http://127.0.0.1:8080/admin/rules`
* **Manual Review Queue:** `http://127.0.0.1:8080/admin/reviews`
* **Audit Outbox Reliability Monitor:** `http://127.0.0.1:8080/admin/outbox`
* **Kafka Audit Log:** `http://127.0.0.1:8080/admin/audit`
* **Swagger / OpenAPI UI:** `http://127.0.0.1:8080/swagger-ui.html`
* **Legacy SOAP WSDL:** `http://127.0.0.1:8080/ws/rates.wsdl`

*(Optional)* AI extraction is disabled by default so ambient API keys are never used accidentally. To opt in explicitly:
```bash
export SHIPRULE_AI_ENABLED="true"
export OPENAI_API_KEY="sk-..."
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

---

## 5-Minute API Walkthrough (`curl` Examples)

### 1. Side-by-Side Rate Comparison with Dimensional Weight & Policy Screening (Zero DB Writes)
```bash
curl -s -X POST http://127.0.0.1:8080/api/v1/rates/compare \
  -H "Content-Type: application/json" \
  -d '{
    "originZip": "02108",
    "destinationZip": "90001",
    "weightOz": 32,
    "lengthIn": 24,
    "widthIn": 18,
    "heightIn": 12,
    "contentsDescription": "Foam pillows and a spare lithium-ion battery"
  }' | jq .
```

### 2. Modern REST Quote (Boston `02108` -> Los Angeles `90001`, Zone 8)
```bash
curl -s -X POST http://127.0.0.1:8080/api/v1/rates/quote \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: demo-001" \
  -d '{
    "serviceCode": "GROUND_ADVANTAGE",
    "weightOz": 16,
    "originZip": "02108",
    "destinationZip": "90001"
  }' | jq .
```

### 3. Legacy SOAP Quote (Identical Pricing Breakdown & Optional Dimensions)
```bash
curl -s -X POST http://127.0.0.1:8080/ws \
  -H "Content-Type: text/xml; charset=utf-8" \
  -H "X-Correlation-Id: demo-soap-001" \
  -d '<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:rates="http://shiprule.com/ws/rates">
        <soapenv:Header/>
        <soapenv:Body>
          <rates:GetRateQuoteRequest>
            <rates:serviceCode>GROUND_ADVANTAGE</rates:serviceCode>
            <rates:weightOz>32</rates:weightOz>
            <rates:originZip>02108</rates:originZip>
            <rates:destinationZip>90001</rates:destinationZip>
            <rates:lengthIn>24</rates:lengthIn>
            <rates:widthIn>18</rates:widthIn>
            <rates:heightIn>12</rates:heightIn>
          </rates:GetRateQuoteRequest>
        </soapenv:Body>
      </soapenv:Envelope>'
```

### 4. Bounded AI Normalization (Offline Safe Fallback -> HTTP `202 Accepted`)
```bash
curl -i -X POST http://127.0.0.1:8080/api/v1/shipments/normalize \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: demo-ai-001" \
  -d '{
    "rawText": "Ship to Jane Doe, 123 Oak St Apt 4B, Boston MA 02108 - 2 cotton t-shirts gift"
  }'
```

---

## Testing & Verification

Two automated test tiers are configured via Maven Surefire (`*Test.java`) and Failsafe (`*IT.java`) — **91 automated tests** covering domain math, policy screening, strict JSON/CSP rules, concurrency, expired-lease reclamation, outbox replay, and real RS256 OIDC/JWKS security:

```bash
# Fast unit, MockMvc, SOAP mapping, strict CSP, and Spring Security tests (no Docker required)
mvn -B -ntp test

# Full suite including Testcontainers PostgreSQL 16 + Apache Kafka KRaft end-to-end ITs
mvn -B -ntp verify
```

---

## Operational Failure Modes & Honest Design Trade-offs

| Scenario | Observed System Behavior |
|---|---|
| **Kafka temporarily unavailable** | Business writes still commit cleanly in PostgreSQL; outbox rows are claimed via `FOR UPDATE SKIP LOCKED` using PostgreSQL `CURRENT_TIMESTAMP` leases (`batch-size: 10`, `lease-seconds: 240`), retried with database-clock exponential backoff (up to 5 attempts), and expired leases are reclaimed automatically. Events exhausting retries transition to `FAILED` and can be atomically replayed by an administrator on `/admin/outbox` with a mandatory operational reason and separate `OUTBOX_REPLAY_REQUESTED` audit event. |
| **PostgreSQL temporarily unavailable during Kafka consumption** | `DefaultErrorHandler` applies delayed unlimited retries (`5s`) for transient DB exceptions rather than advancing consumer offsets and losing audit rows. |
| **Malformed/oversized Kafka message** | `AuditEventConsumer` enforces envelope & DB length invariants before JDBC insert and routes permanently invalid payloads immediately to `shiprule.audit.events.DLT`. |
| **Duplicate Kafka redelivery or operator replay** | `AuditLogJdbcRepository` executes `INSERT INTO audit_log ... ON CONFLICT (event_id) DO NOTHING`, guaranteeing single-row cardinality per `event_id` (at-least-once delivery with idempotent persistence). |
| **Two operators edit the same rate rule or review** | Hidden `version` + JPA `@Version` rejects stale submissions cleanly; identical saves are detected as no-ops without bumping version or invalidating active clerk previews. |
| **Clerk clicks Issue Quote twice or forgets a checkbox** | `ClerkSessionPreviewStore` uses atomic session-mutex reservations (`AVAILABLE → RESERVED → CONSUMED`): concurrent double-clicks issue at most one quote, while recoverable checkbox errors release the lock and preserve the exact immutable preview. |
| **AI disabled, unconfigured, or timed out** | Fails fast (`maxAttempts=1`, 5s connect / 15s read timeout), falls back to deterministic parsing or `manual_review_queue` (`202 Accepted` after DB commit), and keeps customer addresses/notes out of Kafka audit events. |

---

## Production Security Configuration

When running with `--spring.profiles.active=prod`:
* Explicitly configure `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` (no local dev credential defaults are inherited in `prod`).
* Set `OAUTH2_ISSUER_URI` (and optional `OAUTH2_AUDIENCE`, default `shiprule-engine`) for stateless RS256 JWT validation on `/api/**` and `/ws/**` (`SCOPE_rates:read` for quote/compare/SOAP; `SCOPE_shipments:write` for normalize; unknown API routes fail closed with `denyAll()`).
* Set `SHIPRULE_ADMIN_USERNAME` and `SHIPRULE_ADMIN_PASSWORD` (startup fails fast if blank in `prod`) for session-authenticated `ROLE_ADMIN` access to `/clerk`, `/admin/**`, `/actuator/info`, and `/actuator/metrics`.
* *(Optional)* Set both `SHIPRULE_CLERK_USERNAME` and `SHIPRULE_CLERK_PASSWORD` to provision a `ROLE_CLERK` account scoped exclusively to `/clerk` (blocked from `/admin/**`).
* Browser routes enforce CSRF protection, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy`, and a strict zero-`unsafe-inline` `Content-Security-Policy`.
* `/actuator/health` remains publicly reachable with details hidden (`show-details: never`) for liveness/readiness probes.
