# Tomato Live

Production-style food delivery platform built with **React 19 + TypeScript + Vite + Tailwind CSS**, **Java 17**, **Spring Boot 3.3.6**, **PostgreSQL 16**, **Redis 7** (GEO, Streams, Pub/Sub), **Flyway 10**, **Spring Security + JWT**, **Springdoc OpenAPI**, **Docker Compose**, and **NGINX**.

## Key Capabilities

- **Frontend (Single-Origin SPA):** Customer discovery/ordering, cart & checkout, live SSE tracking, Restaurant Partner dashboard, Rider Partner dashboard (5s GPS updates), and Admin partner approval dashboard — built via `frontend/Dockerfile` and served through NGINX at `/`.
- **Identity & Auth:** Multi-role user model (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), BCrypt, DB-authoritative HS256 JWT filter, secure admin bootstrap, 6-digit email OTP verification (`V9`–`V10`, Brevo HTTP REST), and feature-flagged `POST /api/eval/actors`.
- **Catalog:** Restaurant applications, atomic admin approval, owner profile & menu CRUD, public restaurant browsing.
- **Customer Orders & Cancellation:** Server-side menu pricing, immutable `order_items` snapshots, `Idempotency-Key` replay/conflict protection, backward-compatible `total` + `totalAmount` fields, and atomic `POST /api/orders/{id}/cancel` (`V11`) releasing pending offers/assigned rider capacity without faking refunds.
- **Payments:** Payment attempt history, signed HMAC-SHA256 webhook verification (`X-Signature`), idempotent `UNIQUE(event_id)` deduplication, out-of-order protection, unpaid acceptance guard, and cancelled-order webhook ignore guard.
- **Order Status Lifecycle:** `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` plus terminal `CANCELLED` (prior to pickup), immutable `order_status_history` audit trail, atomic dispatch trigger on `READY`.
- **Dispatch & Rider GPS:** Monotonic 5s GPS ingestion + atomic Redis Lua GEO/TTL sync, 60s inactivity sweeper, Redis GEO rebuild, transactional outbox with `generation` fencing, `4` parallel Redis Stream consumers, parallel offer batches (`OFFER_BATCH_SIZE=3`), 30s offer expiry & durable retries, deadlock-free PostgreSQL row locking.
- **Live Tracking (SSE):** `GET /api/orders/{id}/track` with race-free watermark/snapshot/replay protocol, separated milestone stream and latest-only location updates, decoupled `rider_assigned`, Haversine ETA, NGINX unbuffered streaming config.
- **AI Support Chatbot:** `POST /api/support/ask` with read-only allowlisted tools, consolidated `get_rider_tracking`, DB-authoritative `ACTIVE` + `email_verified` gate, multi-active-order selection, PII redaction, bidirectional answer validation, bounded degraded rate limiting, internal `OpsDelayAssessment` logging, and `MOCK` / `OPENAI` / `FALLBACK_LOCAL` / `LOCAL` modes.

## Architecture Overview

```text
Browser / Evaluator (single public origin)
       │
       ▼
  NGINX Gateway (port ${NGINX_PORT:-8081})
   ├── /                  ──► Built React SPA (try_files SPA fallback)
   ├── /api/orders/*/track──► Unbuffered SSE proxy to backend:8080
   ├── /api/**, /docs     ──► Spring Boot 3 Backend (backend:8080)
       │
       ▼
  Spring Boot 3 Backend (modular monolith)
   ├── identity / eval   ──► PostgreSQL 16 (Flyway V1–V11, Hibernate validate)
   ├── catalog / order   ──► PostgreSQL 16 (row locking, outbox, audit history)
   ├── payment           ──► PostgreSQL 16 (HMAC-SHA256 webhook + dedup)
   ├── rider / dispatch  ──► Redis 7 (GEO, Streams, 4 competing consumers)
   ├── tracking (SSE)    ──► Redis 7 (Pub/Sub + milestone replay stream)
   └── support (AI)      ──► Read-only PG/Redis + MOCK or OpenAI /v1/responses
```

## Database Migrations (Flyway `V1–V11`)

All migrations live under `backend/src/main/resources/db/migration/` and run automatically on startup. Hibernate uses `ddl-auto: validate`.

| Version | File | Purpose |
|---|---|---|
| `V1` | `V1__init_baseline.sql` | Baseline schema setup |
| `V2` | `V2__identity_schema.sql` | Users, multi-role `user_roles`, profiles, rider GPS/capacity, applications |
| `V3` | `V3__application_approval_reviewed_by.sql` | Require admin `reviewed_by` on approved partner applications |
| `V4` | `V4__catalog_schema.sql` | Restaurant profile fields & menu items |
| `V5` | `V5__orders_schema.sql` | `orders` (idempotency unique constraint) & `order_items` snapshots |
| `V6` | `V6__payments_schema.sql` | `payments` attempt history & `payment_webhook_events` deduplication |
| `V7` | `V7__order_status_history.sql` | Immutable order status transition audit trail |
| `V8` | `V8__dispatch_schema.sql` | `dispatch_jobs`, `outbox_events` (`event_generation`), `delivery_offers` |
| `V9` | `V9__email_verification_tokens.sql` | Single-use SHA-256-hashed `email_verification_tokens` |
| `V10` | `V10__email_otp_support.sql` | 6-digit email OTP verification support & attempt tracking |
| `V11` | `V11__order_cancellation.sql` | Terminal `CANCELLED` status, dispatch job cancellation state, audit columns |

## Prerequisites

- **Docker Stack (Recommended):** Docker Desktop with Docker Compose v2.
- **Local Maven Build / Tests:** Java 17 (JDK 17) with `JAVA_HOME` configured (global Maven is not required; use `mvnw.cmd`).

## Configuration & Environment Variables

1. Copy `.env.example` to `.env`:
   ```powershell
   Copy-Item .env.example .env
   ```
2. Generate a strong random `JWT_SECRET` (>= 32 UTF-8 bytes; required with **no fallback** in `docker-compose.yml`):
   ```powershell
   $b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
   ```
3. Set `PAYMENT_WEBHOOK_SECRET` in `.env` (never commit `.env` or real credentials to Git).

### Key Environment Variables

| Variable | Default / Example | Notes |
|---|---|---|
| `NGINX_PORT` | `8081` (`.env.example` / Compose) | Set `80` in production if desired |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | `localhost`, `5432`, `tomato_live`, `tomato`, *(change me)* | Compose overrides `DB_HOST=postgres` |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, blank | Compose overrides `REDIS_HOST=redis` |
| `JWT_SECRET` | **Required (no fallback)** | Strong random secret >= 32 UTF-8 bytes |
| `JWT_EXPIRATION_SECONDS` | `86400` | JWT token TTL |
| `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD` | blank | Creates initial `ADMIN` only if zero admins exist |
| `EVAL_MODE_ENABLED` | `false` | **Local default `false`.** Set `EVAL_MODE_ENABLED=true` in automated evaluator deployments so `POST /api/eval/actors` is mounted |
| `PAYMENT_WEBHOOK_SECRET` | **Required (no fallback)** | Exact HMAC-SHA256 webhook secret |
| `PAYMENT_WEBHOOK_AMOUNT_UNIT` | `MAJOR` | `MAJOR` (e.g., `499.00`) or `MINOR` (e.g., `49900` paise) |
| `PAYMENT_WEBHOOK_MAX_AGE_SECONDS` | `0` | `0` disables clock-skew check for synthetic eval timestamps; set e.g. `300` in production |
| `DISPATCH_OFFER_BATCH_SIZE` | `3` | Parallel offers per dispatch round |
| `DISPATCH_RADIUS_KM` | `5.0` | Rider search radius |
| `DISPATCH_OFFER_EXPIRY_SECONDS` | `30` | Acceptance window |
| `DISPATCH_RIDER_OFFLINE_SECONDS` | `60` | GPS inactivity cutoff |
| `DISPATCH_CONSUMER_CONCURRENCY` | `4` | Parallel Redis Stream workers |
| `SUPPORT_PROVIDER` | `MOCK` | `MOCK` (zero external cost) or `OPENAI` |
| `OPENAI_API_KEY`, `OPENAI_MODEL` | blank | Required **only** when `SUPPORT_PROVIDER=OPENAI` (no default model, no assumption of free credits) |
| `SUPPORT_OPENAI_TEMPERATURE` | blank | Omitted by default and auto-omitted for `o1`/`o3`/`o4`/`gpt-5` reasoning models |
| `SUPPORT_RATE_LIMIT_MAX_REQUESTS` | `20` | Global per-customer Redis limit per window |
| `SUPPORT_RATE_LIMIT_DEGRADED_MAX_PER_INSTANCE` | `5` | Bounded per-JVM fallback when Redis is unavailable (not globally consistent across replicas) |
| `EMAIL_PROVIDER` | `DISABLED` | `DISABLED` (default, no outbound mail) or `BREVO` |
| `BREVO_API_KEY`, `BREVO_SENDER_EMAIL` | blank | Required **only** when `EMAIL_PROVIDER=BREVO` (never commit keys) |
| `BREVO_SENDER_NAME` | `Tomato Live` | Display name for verification emails |
| `APP_PUBLIC_BASE_URL` | `http://localhost:8081` | Set to your deployed HTTPS origin (e.g., `https://your-domain.example`) so email verification links never point to `localhost` |
| `EMAIL_VERIFICATION_TOKEN_TTL_SECONDS` | `1800` | Single-use verification token TTL (30 min) |
| `EMAIL_OTP_TTL_SECONDS`, `EMAIL_OTP_MAX_ATTEMPTS` | `300`, `5` | 6-digit email OTP expiration and max verification attempts |
| `EMAIL_RESEND_MAX_PER_IP`, `EMAIL_RESEND_MAX_PER_EMAIL`, `EMAIL_RESEND_WINDOW_SECONDS` | `10`, `3`, `900` | IP limit returns `429`; per-email limit silently returns generic `202` |
| `RIDER_DEFAULT_MAX_CAPACITY` | `1` | Default `max_capacity` assigned on rider application approval |

## Running with Docker Compose (Windows PowerShell)

**Production-safe startup (PostgreSQL and Redis remain internal to the Docker network):**
```powershell
docker compose up --build -d
docker compose ps
docker compose logs -f backend
```

**Local development startup (exposes `5432` and `6379` on `localhost` via override file):**
```powershell
docker compose -f docker-compose.yml -f docker-compose.dev.yml up --build -d
```

**Stopping containers:**
```powershell
docker compose down          # keeps volumes
docker compose down -v       # deletes PostgreSQL/Redis volumes
```

## API Endpoints Overview

Interactive OpenAPI documentation is served at **`http://localhost:8081/docs`** (raw JSON: `/v3/api-docs`).

| Domain | Endpoints | Auth / Role |
|---|---|---|
| **Health & Docs** | `GET /actuator/health`, `GET /docs`, `GET /v3/api-docs` | Public |
| **Auth** | `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/verify-email/resend`, `POST /api/auth/verify-email/confirm` | Public |
| **Catalog** | `GET /api/restaurants`, `GET /api/restaurants/{id}`, `GET /api/restaurants/{id}/menu` | Public |
| **Partner Apps** | `POST /api/applications/restaurant`, `GET /api/applications/restaurant/me`, `POST /api/applications/rider`, `GET /api/applications/rider/me`, admin approval under `/api/admin/applications/**` | Authenticated (`ACTIVE` + verified) / `ADMIN` |
| **Restaurant Mgmt** | `/api/restaurant/**`, `GET /api/restaurant/orders`, `GET /api/restaurant/orders/{id}` | `RESTAURANT` |
| **Orders** | `POST /api/orders` (`Idempotency-Key`, `camelCase` body), `GET /api/orders`, `GET /api/orders/{id}` | `CUSTOMER` |
| **Order Status** | `POST /api/orders/{id}/status` (`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`) | `RESTAURANT` / `RIDER` |
| **Order Cancel** | `POST /api/orders/{id}/cancel` (`{ reason? }`, pre-pickup only, releases offers/rider capacity, never fakes refunds) | `CUSTOMER` / `RESTAURANT` / `ADMIN` |
| **Payments** | `POST /api/payments/initiate`, `GET /api/payments/orders/{orderId}` | `CUSTOMER` |
| **Payment Webhook** | `POST /api/payments/webhook` (`X-Signature: t=<unix>,v1=<hex>`) | HMAC-SHA256 |
| **Riders & Offers** | `POST /api/riders/{id}/location`, `GET /api/riders/{id}/offers`, `POST /api/riders/{id}/offers/{offerId}/accept`, `.../reject` | `RIDER` / `ADMIN` |
| **Live Tracking (SSE)** | `GET /api/orders/{id}/track` (`Last-Event-ID` supported) | `CUSTOMER` (owner) |
| **AI Support** | `POST /api/support/ask` (`{ question, order_id? }`) | `CUSTOMER` (`ACTIVE` + verified email) |
| **Evaluation Hook** | `POST /api/eval/actors` (only mounted when `EVAL_MODE_ENABLED=true`) | Eval flag |

### Key API Notes
- **`POST /api/eval/actors`** returns `404` when `EVAL_MODE_ENABLED=false` (default). Set `EVAL_MODE_ENABLED=true` only during automated evaluation runs and restore `false` afterwards.
- **`GET /api/riders/{id}/offers`** returns exact contract `{"offers":[{"offer_id":"...","order_id":"..."}]}`.
- **`POST /api/orders` & `GET /api/orders/{id}`** use `camelCase` request fields (`restaurantId`, `items[].menuItemId`, `items[].quantity`, `deliveryAddress`, `deliveryLatitude`, `deliveryLongitude`), fetch prices exclusively from PostgreSQL, return `201 Created` (initial) or `200 OK` with `Idempotent-Replay: true` (replay), and expose both `total` and `totalAmount` matching the authoritative server-calculated order total.
- **`POST /api/orders/{id}/cancel`** atomically cancels eligible orders prior to pickup (`CUSTOMER`: `PLACED`/`ACCEPTED`; `RESTAURANT`/`ADMIN`: `PLACED`/`ACCEPTED`/`READY`), cancels pending/accepted offers and releases rider capacity in deadlock-free lock order, bumps `dispatch_jobs.generation`, and returns `refundStatus: "MANUAL_REVIEW_REQUIRED"` for `PAID` orders (never claims an unimplemented refund).
- **`POST /api/support/ask`** separates PostgreSQL (`REPEATABLE_READ`) reads from Redis rider location reads; `evidence_as_of` is the PostgreSQL snapshot timestamp. `provider` reports the source actually used (`OPENAI`, `MOCK`, `FALLBACK_LOCAL`, or `LOCAL`). Internal operational diagnostics (`retry_count`, `offer_round`, `last_error`, `needs_attention`, `recommended_action_ops`) are logged only to `com.tomatolive.support.ops` and never returned to customers.

## Testing & Verification

```powershell
cd backend
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

# Run full unit & security slice test suite + package JAR
.\mvnw.cmd -B -o package
```

- Current automated suite: **151/151 passing** across 37 Surefire reports (unit tests + Spring Security `@WebMvcTest` slices).
- Note: Multi-threaded concurrency, 100-rider/300-order dispatch benchmarks, payment webhook races, and live SSE/NGINX E2E checks were verified using external scripts against the running Docker stack rather than inside `mvn test`.

Quick health & docs verification (PowerShell):
```powershell
Invoke-RestMethod http://localhost:8081/actuator/health | ConvertTo-Json -Depth 5
Invoke-WebRequest -UseBasicParsing http://localhost:8081/docs -MaximumRedirection 5 | Select-Object StatusCode
```

> **Windows TLS Note:** If Maven fails on first download with `PKIX path building failed`, run `$env:MAVEN_OPTS = "-Djavax.net.ssl.trustStoreType=Windows-ROOT"` in the same PowerShell session.
