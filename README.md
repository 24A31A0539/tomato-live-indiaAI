Tomato Live: Order Dispatch & Live Tracking Backend
Food delivery backend: order API, async dispatch workers, rider GPS ingestion, realtime tracking (SSE), signed payment webhooks and a grounded AI support assistant. A React frontend is included, but the API is the product.
Stack: Java 17, Spring Boot 3.3.6, PostgreSQL, Redis (GEO, Streams, Pub/Sub, Lua), Flyway, Spring Security + JWT, Springdoc OpenAPI, React 19 + TypeScript + Vite, Docker Compose, NGINX.
Deployment: Railway (managed PostgreSQL and Redis). Local Docker Compose pins its own versions in docker-compose.yml.


Live app
https://imaginative-optimism-production-401d6ecf.up.railway.app


Repository 
https://github.com/24A31A0539/tomato-live-indiaAI 


API docs (OpenAPI)
https://imaginative-optimism-production-401d6ecf.up.railway.app/docs


Health
https://imaginative-optimism-production-401d6ecf.up.railway.app/actuator/health

1. Evaluator Quick Start
All requests go to the public gateway URL above.
PProtected endpoints need the actor's JWT: Authorization: Bearer
The deployment runs with EVAL_MODE_ENABLED=true and PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test.
1. Create test actors
BASE=https://imaginative-optimism-production-401d6ecf.up.railway.app

curl -X POST "$BASE/api/eval/actors" \
  -H "Content-Type: application/json" \
  -d '{"riders":3,"restaurants":1,"customers":1,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}'
Response shape:
{
  "riders":      [{ "id": "...", "token": "<jwt>", "capacity": 2 }],
  "restaurants": [{ "id": "...", "token": "<jwt>" }],
  "customers":   [{ "id": "...", "token": "<jwt>" }]
}
2. Order lifecycle
Customer: POST /api/orders with an Idempotency-Key header. Returns 201; a replay returns 200 with Idempotent-Replay: true.
Payment: send a signed webhook (below). Orders cannot be accepted before payment succeeds.
Restaurant: POST /api/orders/{id}/status to ACCEPTED, then READY.
Rider: POST /api/riders/{id}/location every ~5s.
Rider: GET /api/riders/{id}/offers, then POST /api/riders/{id}/offers/{offerId}/accept.
Customer: GET /api/orders/{id}/track (SSE).
Rider: POST /api/orders/{id}/status to PICKED_UP, then DELIVERED.
3. Signing a payment webhook
# Replace the placeholders with the actual order ID and total.
# Use a unique event ID for every new webhook test.
# Replace placeholders with the actual order ID and total.
# Use a unique event ID for every new webhook test.
# Replace placeholders with the actual order ID and total.
# Use a unique event ID for every new webhook test.
BODY='{"id":"evt_unique_001","type":"payment.succeeded","data":{"order_id":"<ORDER_ID>","amount":<ORDER_TOTAL>}}'

T=$(date +%s)
SIG=$(printf '%s.%s' "$T" "$BODY" | openssl dgst -sha256 -hmac 'whsec_aiopen_r2_test' | sed 's/^.* //')

curl -X POST "$BASE/api/payments/webhook" \
  -H "Content-Type: application/json" \
  -H "X-Signature: t=$T,v1=$SIG" \
  -d "$BODY"
Forged signatures are rejected, and a replayed event id is acknowledged without being processed again.
2. Architecture
Browser / Evaluator (single public origin)
       |
  NGINX Gateway
   |-- /                   -> React SPA
   |-- /api/orders/*/track -> unbuffered SSE proxy
   |-- /api/**, /docs      -> Spring Boot backend
       |
  Spring Boot (modular monolith)
   |-- identity / eval     -> PostgreSQL
   |-- catalog / order    -> PostgreSQL
   |-- payment             -> PostgreSQL
   |-- rider / dispatch   -> Redis
   |-- tracking (SSE)     -> Redis
   |-- support (AI)       -> read-only PostgreSQL/Redis + LLM
Principles
PostgreSQL is the source of truth for orders, offers, payments and rider capacity. Redis holds high-rate and ephemeral data: locations, queues and event fan-out.
Dispatch never runs inside an HTTP request. The READY transition writes an outbox event in the same database transaction. A relay publishes it to a Redis Stream, and a consumer group of workers processes it.
At-least-once delivery, idempotent processing. Redis consumer groups can redeliver a message (for example after a consumer crash), so every dispatch step is safe to repeat: generation fencing, row locks and unique constraints make duplicates harmless.
Stateless app instances. Shared state lives in PostgreSQL and Redis, and SSE fan-out goes through Redis Pub/Sub, so the design allows running several instances.
3. Requirement Coverage
Req
Area
Implementation
M1
Auth & roles
JWT (HS256) with roles CUSTOMER, RESTAURANT, RIDER, ADMIN. The filter re-checks user state in the database. BCrypt passwords, Bean Validation, one consistent error format, ownership checks on every resource.
M2
State machine & idempotency
Legal transitions only: PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED, plus CANCELLED before pickup. Role-gated transitions and an immutable order_status_history. Idempotency-Key is enforced by a DB unique constraint: replay returns the original order, and reuse with a different body is a conflict.
M3
Rider locations
Monotonic 5s pings; stale or out-of-order updates are dropped. A Redis Lua script atomically updates the rider's GEO location and last-seen data. Rider availability expires after 60s without a fresh ping, and a sweeper removes offline riders from dispatch eligibility. The GEO index can be rebuilt from the database.
M4
Dispatch
Redis Streams with 4 parallel consumers. Nearest-rider search within a radius, offers in batches of 3, 30s expiry, durable retries, generation fencing, deadlock-free row locking (see §4).
M5
Live tracking
SSE at GET /api/orders/{id}/track with a watermark, snapshot and replay protocol and Last-Event-ID support. Haversine ETA recomputed as location updates arrive.
M6
Payments HMAC-SHA256 over ".", UNIQUE(event_id) dedup,t-of-order protection, and orders only accepted once paid.
M7
AI support
POST /api/support/ask answers from read-only, allowlisted tools with ownership enforcement, PII redaction and answer validation against tool data. Delay reasons are assessed for ops and logged internally, never shown to customers.
4. Design Decisions
How is double assignment prevented?
PostgreSQL is the arbiter, with several layers:
Offers are rows in delivery_offers. A dispatch job is handled by one worker at a time, but because Redis may redeliver, correctness never depends on that alone.
Accept runs in a single transaction. It locks the order row and then the rider row, always in the same order, which prevents deadlocks.
Under the locks it verifies that the offer is still pending and unexpired, the order has no rider yet and the order is still READY. Only then is the rider assigned.
Offers go out in parallel batches, but only the first accept can win. Competing offers fail cleanly when they reach the order lock.
dispatch_jobs.generation fences stale workers and stale retries after cancellation or re-dispatch.
How is rider capacity enforced?
Capacity is checked and updated while holding the rider's row lock. Concurrent accepts for different orders therefore cannot push a rider past max_capacity. Cancellation releases capacity using the same lock order.
What happens when a rider accepts after the timeout?
The accept re-validates everything under lock. An expired offer, or an order that already has a rider, is rejected with a conflict error and no state changes. Expiry processing and durable retries move the order on to other riders, so a late accept can never revive an old offer.
How do location writes scale?
Each ping uses one atomic Redis Lua call to update the GEO location and last-seen data. There is no PostgreSQL write in the GPS hot path.

Capacity estimate (not a benchmark): 10,000 riders pinging every 5 seconds generate approximately 2,000 location updates per second.

If a single Redis node becomes a bottleneck, shard the GEO index by city or zone.

Silent riders stop being eligible after 60s without any explicit event, so crashed apps are handled.

How is the realtime stream kept correct?
The SSE endpoint takes a watermark, sends a snapshot, then replays anything missed, so no milestone is lost between the snapshot and live events. Milestones (status changes, rider_assigned) are separate from location updates, which are latest-only: older positions are dropped under load instead of queueing. NGINX is configured for unbuffered streaming.
5. API Summary
Interactive docs: /docs (raw JSON at /v3/api-docs). Every error uses one consistent JSON shape.
Domain
Endpoint
Role
Auth
POST /api/auth/register, /login, /verify-email/resend, /verify-email/confirm
Public
Catalog
GET /api/restaurants, /{id}, /{id}/menu
Public
Orders
POST /api/orders (Idempotency-Key), GET /api/orders, GET /api/orders/{id}
Customer
Status
POST /api/orders/{id}/status
Restaurant / Rider
Cancel
POST /api/orders/{id}/cancel
Customer / Restaurant / Admin
Payments
POST /api/payments/initiate, POST /api/payments/webhook
Customer / HMAC
Riders
POST /api/riders/{id}/location, GET /api/riders/{id}/offers, POST .../offers/{offerId}/accept and /reject
Rider
Tracking
GET /api/orders/{id}/track (SSE)
Customer (owner)
Support
POST /api/support/ask
Customer
Eval
POST /api/eval/actors (only when EVAL_MODE_ENABLED=true)
Eval flag
Notes:
Order requests use camelCase fields: restaurantId, items[].menuItemId, items[].quantity, deliveryAddress, deliveryLatitude, deliveryLongitude. Prices are always read from the database, never from the client.
Order JSON includes id, status and total (also totalAmount).
GET /api/riders/{id}/offers returns {"offers":[{"offer_id":"...","order_id":"..."}]}.
Cancelling a paid order returns refundStatus: "MANUAL_REVIEW_REQUIRED". Refunds are not faked.
6. Configuration
Copy .env.example to .env. Required, with no fallback: JWT_SECRET (at least 32 bytes) and PAYMENT_WEBHOOK_SECRET.
Variable
Default
Notes
EVAL_MODE_ENABLED
false
true mounts POST /api/eval/actors
PAYMENT_WEBHOOK_MAX_AGE_SECONDS
0
0 disables the timestamp-age check (for synthetic eval timestamps). Use 300 in production. Replays are still blocked by event-id dedup
PAYMENT_WEBHOOK_AMOUNT_UNIT
MAJOR
MAJOR or MINOR (paise)
DISPATCH_RADIUS_KM
5.0
Rider search radius
DISPATCH_OFFER_EXPIRY_SECONDS
30
Acceptance window
DISPATCH_OFFER_BATCH_SIZE
3
Parallel offers per round
DISPATCH_CONSUMER_CONCURRENCY
4
Stream consumers
DISPATCH_RIDER_OFFLINE_SECONDS
60
GPS silence cutoff
SUPPORT_PROVIDER
MOCK
MOCK or OPENAI (needs OPENAI_API_KEY, OPENAI_MODEL)
EMAIL_PROVIDER
DISABLED
BREVO needs BREVO_API_KEY, BREVO_SENDER_EMAIL
BOOTSTRAP_ADMIN_EMAIL / _PASSWORD
blank
Creates the first admin only if none exists
RIDER_DEFAULT_MAX_CAPACITY
1
Eval actors use the requested rider_capacity
The full list is in .env.example.
7. Run Locally
cp .env.example .env
docker compose up --build -d
docker compose logs -f backend
App: http://localhost:8081, API docs: http://localhost:8081/docs. To expose PostgreSQL and Redis locally, add -f docker-compose.dev.yml.
8. Testing & Verification
cd backend
.cd backend
./mvnw -B package
# Windows
.\mvnw.cmd -B -o package
The Maven suite covers unit tests and Spring Security @WebMvcTest slices.
Concurrency checks were run as external scripts against the running Docker stack: parallel accepts on the same order, rider capacity limits, payment webhook races, a 100-rider / 300-order dispatch run, and live SSE through NGINX.
The invariants checked: no order assigned to two riders, no rider above capacity, duplicate webhooks processed once.
9. Security
Secrets come only from environment variables. JWT and webhook secrets have no fallback values.
The eval endpoint is off by default and returns 404 when disabled.
Pricing is computed server-side.
The support assistant uses read-only tools, per-customer ownership, PII redaction and rate limiting.
In the default Compose file, PostgreSQL and Redis are not exposed publicly.
10. Known Limitations
No refunds. Payments use a mock provider with a signed webhook. A real gateway such as Razorpay would plug in behind the same verification and dedup path.
ETA uses straight-line (Haversine) distance, not road routing.
Degraded-mode rate limiting (when Redis is unavailable) is per instance, not globally consistent.
Horizontal scaling is a design property (stateless instances, shared PostgreSQL/Redis) and has not been load-tested across multiple replicas.
