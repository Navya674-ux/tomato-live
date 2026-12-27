# Tomato Live – Order Dispatch and Live Tracking Backend

Production-style modular backend built with **Java 21**, **Spring Boot 3**, **Spring Security 6**, **Spring Data JPA**, **MySQL 8**, **Redis 7** (GEO + TTL + Pub/Sub), **JWT**, **Server-Sent Events (SSE)**, **Flyway**, and **Maven**.

---

## Mandatory API Endpoints

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/eval/actors` | `EVAL_ENDPOINTS_ENABLED` (+ optional `X-Eval-Key`) | Provision evaluation actors (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) and return JWT + IDs |
| `POST` | `/api/auth/register` | Public | Register `CUSTOMER`, `RESTAURANT`, or `RIDER` |
| `POST` | `/api/auth/login` | Public | Authenticate and obtain JWT access token |
| `POST` | `/api/orders` | `CUSTOMER` / `ADMIN` + `Idempotency-Key` | Place order idempotently with server-side pricing |
| `GET` | `/api/orders/{id}` | Owner / Restaurant / Assigned Rider / Admin | Retrieve order (`id`, `status`, `total`, items, history) |
| `POST` | `/api/orders/{id}/status` | Role & ownership enforced | Transition order status or cancel |
| `POST` | `/api/orders/{id}/track-ticket` | Authorized order viewer | Issue short-lived (60s), single-use SSE tracking ticket |
| `GET` | `/api/orders/{id}/track` | `Authorization: Bearer` header (or `?ticket=...`) | Live SSE tracking stream via Redis Pub/Sub |
| `POST` | `/api/riders/{id}/location` | Matching `RIDER` / `ADMIN` | Update GPS location (marks `ONLINE`, 60s Redis TTL) |
| `GET` | `/api/riders/{id}/offers` | Matching `RIDER` / `ADMIN` | List dispatch offers for rider |
| `POST` | `/api/riders/{id}/offers/{offerId}/accept` | Matching `RIDER` / `ADMIN` | Accept offer within 30s (concurrency & capacity safe) |
| `POST` | `/api/riders/{id}/offers/{offerId}/reject` | Matching `RIDER` / `ADMIN` | Reject offer and requeue dispatch immediately |
| `POST` | `/api/payments/webhook` | `X-Webhook-Signature` (HMAC-SHA256) | Idempotent payment webhook with total verification |
| `POST` | `/api/support/ask` | Authenticated | Support Q&A grounded in real order/dispatch/payment state |
| `GET` | `/api/restaurants`, `/{id}`, `/{id}/menu` | Public | Minimal restaurant & menu catalog lookup |

**Swagger UI:** `http://localhost:8080/docs`  
**OpenAPI JSON:** `http://localhost:8080/v3/api-docs`  
**Health Check:** `http://localhost:8080/actuator/health`

---

## Order Lifecycle & Cancellation Rules

```text
PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED
```

- **PLACED → ACCEPTED**: `RESTAURANT` (owner) or `ADMIN`
- **ACCEPTED → READY**: `RESTAURANT` (owner) or `ADMIN` — atomically enqueues a `DispatchJob` in MySQL and triggers async Redis GEO offer matching after commit
- **READY → PICKED_UP**: assigned `RIDER` or `ADMIN`
- **PICKED_UP → DELIVERED**: assigned `RIDER` or `ADMIN` — releases rider capacity and restores rider to Redis GEO if online
- **Cancellation (`CANCELLED`)**:
  - `CUSTOMER`: own order while `PLACED` or `ACCEPTED`
  - `RESTAURANT` / `ADMIN`: while `PLACED`, `ACCEPTED`, or `READY` (before pickup)
  - Never allowed from `PICKED_UP`, `DELIVERED`, or `CANCELLED`

Every order JSON response always includes `id`, `status`, and `total`.

---

## Error Response Contract

All REST errors (validation, auth, forbidden, not found, conflict, malformed JSON, unexpected errors) return:

```json
{
  "timestamp": "2026-12-26T12:30:00Z",
  "status": 400,
  "error": "Bad Request",
  "message": "...",
  "path": "/api/orders"
}
```

---

## Offer-Based Dispatch & Concurrency Guarantees

- **Redis GEO Ranking**: When an order becomes `READY`, `RiderGeoIndex` runs `GEOSEARCH`/`GEORADIUS` ascending by distance.
- **30-Second Offer Window**: Only the nearest eligible rider receives a `PENDING` offer expiring in `30s`.
- **Automatic Retry**: Expired or rejected offers automatically requeue the job and offer to the next closest unoffered rider.
- **60-Second Offline Rule**: Each rider's Redis location hash expires after `60s`; stale riders are marked `OFFLINE` and removed from the GEO index.
- **Double-Assignment & Capacity Safety**:
  1. Deterministic pessimistic write lock order: `Order → DispatchJob → Rider → DispatchOffer`
  2. Unique constraint `dispatch_offers.accepted_order_id` (populated only when `ACCEPTED`)
  3. Unique constraint `order_assignments.order_id`
  4. MySQL `CHECK (active_order_count >= 0 AND active_order_count <= max_capacity)`
  5. Strict clock-verified expiration check that commits `EXPIRED` + requeues before returning `409 Conflict`

---

## SSE Authentication

`GET /api/orders/{id}/track` prefers standard `Authorization: Bearer <jwt>` headers. For native browser `EventSource` clients that cannot set headers:
1. Call `POST /api/orders/{id}/track-ticket` with `Authorization: Bearer <jwt>`.
2. Connect `new EventSource('/api/orders/{id}/track?ticket=' + ticket)`.
Tickets expire in **60 seconds** and are atomically consumed via Redis `GETDEL` (single-use).

---

## Running with Docker Compose

```bash
docker compose up --build
```

## Running Locally

Requirements: Java 21, Maven 3.9+, MySQL 8, Redis 7.

```bash
mvn spring-boot:run
```

Environment variables (all have dev defaults in `src/main/resources/application.yml`):
- `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`
- `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`
- `JWT_SECRET`, `JWT_EXPIRATION_SECONDS`
- `PAYMENT_WEBHOOK_SECRET`, `PAYMENT_SIGNATURE_REQUIRED`
- `EVAL_ENDPOINTS_ENABLED`, `EVAL_API_KEY`

## Running Tests

```bash
mvn test
```

Includes:
- Unit tests (`OrderStateMachineTest`, `JwtServiceTest`, `PaymentWebhookServiceTest`)
- Web slice tests (`GlobalExceptionHandlerAndValidationTest`)
- Concurrency, idempotency, 30s expiry, 60s offline, capacity & full lifecycle integration tests (`OrderAndDispatchIntegrationTest`, running against real JPA/Flyway-equivalent MySQL-mode database with real locking and transaction semantics)
- Optional Docker Testcontainers integration test (`TomatoLiveMySqlContainerTest`, auto-enabled when Docker is running)
