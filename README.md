# ShipRule Engine

[![CI](https://github.com/kiraduwang/shiprule-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/kiraduwang/shiprule-engine/actions/workflows/ci.yml)

**ShipRule Engine** is a production-style Java 21 / Spring Boot 3.5 modular monolith built to demonstrate enterprise logistics backend patterns: dual **REST + legacy SOAP** interfaces over one shared pricing core, **PostgreSQL 16 + Flyway** with both **Spring Data JPA** and explicit parameterized **`JdbcTemplate`**, a **three-stage PostgreSQL transactional outbox** publishing to **Apache Kafka (KRaft mode)** with an **idempotent audit consumer + dead-letter topic**, an accessible **Thymeleaf Admin Operations Console**, **OAuth2 JWT + session/CSRF** security, and **bounded Spring AI** with deterministic syntax/completeness validation and human-in-the-loop fallback.

> **Disclaimer:** Seeded shipping rates and ZIP3 postal zone pairs are **illustrative USPS-inspired demonstration data** and do not represent official USPS postage tables or authoritative USPS address deliverability verification.

---

## Architecture Overview

```mermaid
flowchart LR
    REST["REST API<br/>POST /api/v1/rates/quote<br/>OpenAPI / RFC 9457"] --> PS["PricingService<br/>(Shared Domain Core)"]
    SOAP["Legacy SOAP API<br/>POST /ws + /ws/rates.wsdl<br/>XSD Validated"] --> PS
    AI["Bounded Spring AI<br/>POST /api/v1/shipments/normalize"] --> VAL["ShipmentValidator<br/>(Syntax & Completeness)"]
    ADMIN["Thymeleaf Ops Console<br/>/admin/rules, /reviews, /audit<br/>CSRF + Optimistic Locking"] --> JPA["Spring Data JPA<br/>(@Version CRUD)"]

    PS --> JDBC["JdbcTemplate<br/>(Read-Only Projections)"]
    VAL -- "Low confidence / invalid / AI error" --> MR["ManualReviewService<br/>(HTTP 202 After DB Commit)"]
    MR --> PG[("PostgreSQL 16<br/>Flyway Schema Owner")]
    JDBC --> PG
    JPA --> PG

    PS --> OUTBOX["audit_outbox<br/>(Same DB Transaction)"]
    JPA --> OUTBOX
    MR --> OUTBOX
    OUTBOX --> PUB["OutboxPublisher<br/>(Claim TX -> Send -> Finalize TX)"]
    PUB --> KAFKA[["Apache Kafka (KRaft)<br/>shiprule.audit.events"]]
    KAFKA --> CONS["AuditEventConsumer<br/>(Idempotent ON CONFLICT + DLT)"]
    CONS --> PG
```

---

## Why These Engineering Choices Matter (Enterprise Alignment)

| Capability | Implementation in ShipRule Engine | Real-World Enterprise Problem Solved |
|---|---|---|
| **Strangler-Fig Dual APIs** | REST (`/api/v1/rates/quote`) and SOAP (`/ws`, XSD-validated, auto-WSDL at `/ws/rates.wsdl`) delegate to the exact same `PricingService`, with `accept-float-as-int=false` preserving strict whole-ounce parity. | Supports legacy XML/SOAP consumers alongside modern JSON/OpenAPI clients without duplicating business rules or diverging on edge inputs. |
| **Dual Persistence Pattern** | Parameterized `JdbcTemplate` read-only projections for rate/zone lookup; Spring Data JPA with `@Version` for admin rate rules and manual review workflows, plus atomic lease-token `UPDATE` queries for outbox state transitions. | Keeps pricing lookups explicit and lightweight while preventing lost updates on concurrent edits and outbox lease reclaims. |
| **Explainable Zone Pricing** | Flyway-seeded ZIP3 `postal_zones` lookup table (Zones 1–8, preserving leading zeros like `021`), checked `long` arithmetic (`Math.multiplyExact`/`addExact`), and itemized breakdown. | Prevents silent integer overflow, avoids inaccurate numeric ZIP subtraction, and produces explainable customer quotes. |
| **Historical Quote Reproducibility** | Every `QUOTE_ISSUED` audit event records a pricing snapshot (`baseRateCents`, `perOunceCents`, `perZoneCents`, `ruleVersion`, `postalZone`, `totalCents`). | Operators can reconstruct why a historical quote was priced a certain way even after rate rules change later. |
| **Concurrent Edit Protection** | JPA `@Version` plus hidden form version checks on `/admin/rules` and `/admin/reviews`, rejecting stale updates cleanly while recording before/after audit diffs on committed updates. | Prevents two operators from silently overwriting each other's rate or review decisions. |
| **Durable Idempotent Auditing** | Three-stage PostgreSQL transactional outbox (short claim TX -> Kafka send outside DB lock -> finalize TX with exponential backoff) + idempotent consumer (`ON CONFLICT (event_id) DO NOTHING`) + dead-letter topic (`shiprule.audit.events.DLT`). | Eliminates dual-write audit loss without holding DB locks across network I/O, retries transient PostgreSQL outages without dropping offsets, and routes malformed payloads to DLT. |
| **Bounded AI Guardrails** | Explicit Spring AI wiring (`UnavailableShipmentNormalizer` when AI is disabled or `OPENAI_API_KEY` is blank; `maxAttempts=1` + explicit HTTP timeouts when enabled); external calls stay outside DB transactions; post-AI syntax/state/ZIP/metadata validation; PII-minimized audit events; `202 Accepted` only after DB commit (`503` if DB is down). | Prevents multi-minute AI retries or missing keys from crashing requests, catches missing/malformed AI outputs, and avoids spreading raw customer addresses or operator notes into Kafka audit logs. |
| **Defense-in-Depth Security** | Production dual `SecurityFilterChain`: stateless OAuth2 JWT with scopes on `/api/**` and `/ws/**` (no SOAP auth bypass) + session login + `ROLE_ADMIN` + CSRF on `/admin/**`; fails fast if `dev` and `prod` are combined or `SHIPRULE_ADMIN_PASSWORD` is missing in `prod`. | Matches real browser vs machine-to-machine authentication models instead of forcing bearer tokens onto HTML forms. |

---

## Quick Start (2 Commands Locally)

### Prerequisites
* **Java 21** (e.g., Eclipse Temurin 21)
* **Apache Maven 3.9+**
* **Docker Desktop / Docker Engine** with Compose v2
* *(Optional for pretty-printing walkthrough output)* `jq`

### Boot the Entire Stack
```bash
# 1. Start PostgreSQL 16 and single-node KRaft Apache Kafka (no ZooKeeper) and wait for healthchecks
docker compose up -d --wait

# 2. Boot ShipRule Engine in dev profile (Flyway migrates schema & seed data automatically)
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

Once started (bound to `127.0.0.1:8080` in `dev` profile):
* **Admin Operations Console:** `http://127.0.0.1:8080/admin/rules` (also `/admin/reviews` and `/admin/audit`)
* **Swagger / OpenAPI UI:** `http://127.0.0.1:8080/swagger-ui.html`
* **Auto-Generated SOAP WSDL:** `http://127.0.0.1:8080/ws/rates.wsdl`
* **Actuator Health:** `http://127.0.0.1:8080/actuator/health`

*(Optional)* To test live OpenAI normalization instead of the automatic manual-review fallback:
```bash
export OPENAI_API_KEY="sk-..."
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

---

## 5-Minute Walkthrough (`curl` Examples)

### 1. Modern REST Quote (Boston `02108` -> Los Angeles `90001`, Zone 8)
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

### 2. Legacy SOAP Quote (Identical Pricing Breakdown)
```bash
curl -s -X POST http://127.0.0.1:8080/ws \
  -H "Content-Type: text/xml; charset=utf-8" \
  -H "X-Correlation-Id: demo-soap-001" \
  -d '<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:rates="http://shiprule.com/ws/rates">
        <soapenv:Header/>
        <soapenv:Body>
          <rates:GetRateQuoteRequest>
            <rates:serviceCode>GROUND_ADVANTAGE</rates:serviceCode>
            <rates:weightOz>16</rates:weightOz>
            <rates:originZip>02108</rates:originZip>
            <rates:destinationZip>90001</rates:destinationZip>
          </rates:GetRateQuoteRequest>
        </soapenv:Body>
      </soapenv:Envelope>'
```

### 3. Bounded Spring AI Normalization (No API Key Required -> HTTP `202 Accepted`)
```bash
curl -i -X POST http://127.0.0.1:8080/api/v1/shipments/normalize \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: demo-ai-001" \
  -d '{
    "rawText": "Ship to Jane Doe, 123 Oak St Apt 4B, Boston MA 02108 - 2 cotton t-shirts gift"
  }'
```
Without `OPENAI_API_KEY`, `UnavailableShipmentNormalizer` triggers fallback persistence to `manual_review_queue`, emits a PII-minimized `MANUAL_REVIEW_QUEUED` audit event (`payloadSha256`, no raw address text), and returns `202 Accepted`. Open `http://127.0.0.1:8080/admin/reviews` to approve or reject it.

### 4. Error Contract Check (RFC 9457 Problem Details)
```bash
# Inactive legacy service -> HTTP 422 SERVICE_INACTIVE
curl -s -X POST http://127.0.0.1:8080/api/v1/rates/quote \
  -H "Content-Type: application/json" \
  -d '{"serviceCode":"FIRST_CLASS_PACKAGE_LEGACY","weightOz":8,"originZip":"10001","destinationZip":"90001"}' | jq .
```

---

## Testing & Verification

Two test tiers are configured via Maven Surefire (`*Test.java`) and Failsafe (`*IT.java`):

```bash
# Fast unit, MockMvc, SOAP mapping, Kafka consumer, and Spring Security tests (no Docker required)
mvn test

# Full suite including Testcontainers PostgreSQL 16 + Apache Kafka KRaft end-to-end IT
mvn verify
```

---

## Operational Failure Modes & Design Trade-offs

| Scenario | Observed System Behavior |
|---|---|
| **Kafka temporarily unavailable** | Business writes and quotes still commit cleanly; events are claimed into `PROCESSING` with a per-batch lease token (`batch-size: 10`, `lease-seconds: 180` > max batch send budget), retried via `PENDING` with exponential backoff (up to `shiprule.outbox.max-retries`, default 5), and expired leases are automatically reclaimed. Events exceeding the retry budget transition to `FAILED` (tracked via `shiprule.audit.outbox.failed`) for operator replay. |
| **PostgreSQL temporarily unavailable during Kafka consumption** | `DefaultErrorHandler` applies delayed unlimited retries (`5s`) for transient DB exceptions rather than advancing offsets and losing audit rows. |
| **Malformed/unsupported Kafka message** | `AuditEventConsumer` rejects invalid envelopes with `InvalidAuditEventException` and `DeadLetterPublishingRecoverer` routes them immediately to `shiprule.audit.events.DLT`. |
| **Duplicate Kafka redelivery** | `AuditLogJdbcRepository` executes `INSERT INTO audit_log ... ON CONFLICT (event_id) DO NOTHING`, preserving single-row cardinality per `event_id`. |
| **AI disabled, missing key, invalid key, or provider timeout** | Disabled AI or blank `OPENAI_API_KEY` selects `UnavailableShipmentNormalizer` at startup; non-blank invalid keys or timeouts fail fast (`maxAttempts=1`, 5s connect / 15s read timeout), persist to `manual_review_queue`, and return HTTP `202 Accepted` (or `503` if PostgreSQL itself is unavailable). |
| **Plausible AI hallucination** | `ShipmentValidator` enforces required fields, valid 2-letter US state/territory codes, 5-digit/ZIP+4 syntax, and explicit non-null confidence/review metadata; it does not verify physical USPS address deliverability. |
| **Two operators edit the same rate rule or review** | Hidden `version` + JPA `@Version` rejects the stale submission with a reload message and preserves the first committed change. |
| **Unsupported ZIP3 corridor** | Returns HTTP `422 Unprocessable Entity` (`UNSUPPORTED_ROUTE`) on REST and a SOAP Client Fault with `<errorCode>UNSUPPORTED_ROUTE</errorCode>` on `/ws`. |

---

## Production Security Configuration

When running with `--spring.profiles.active=prod`:
* Set `OAUTH2_ISSUER_URI` (and optional `OAUTH2_AUDIENCE`, default `shiprule-engine`) for JWT validation on `/api/**` and `/ws/**`.
  * `/api/v1/rates/**` and `/ws/**` require `SCOPE_rates:read`.
  * `/api/v1/shipments/**` requires `SCOPE_shipments:write`.
* Set `SHIPRULE_ADMIN_USERNAME` and `SHIPRULE_ADMIN_PASSWORD` (startup fails fast if blank in `prod`) for session-authenticated `ROLE_ADMIN` access to `/admin/**`, `/actuator/info`, and `/actuator/metrics`.
* `/actuator/health` remains publicly reachable with details hidden (`show-details: never`) for liveness/readiness probes.
* Never activate `dev` and `prod` simultaneously (`SecurityConfig` fails startup immediately if both are active).
