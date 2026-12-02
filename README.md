# Payment Gateway

A Spring Boot payment gateway that accepts payment requests from channels, debits the account through a Core Banking API, and forwards successful debits to a Biller Aggregator. Payment transactions are stored in PostgreSQL with JPA and Flyway.

## Architecture

```mermaid
sequenceDiagram
    autonumber
    actor Channel
    participant API as Payment Gateway API
    participant JWT as OAuth2 / Keycloak
    participant Service as Payment Service
    participant DB as PostgreSQL
    participant Core as Core Banking API
    participant Biller as Biller Aggregator API
    participant Kafka as Kafka payment-results topic

    Channel->>API: POST /api/payments + Bearer JWT
    API->>JWT: Validate signature and issuer
    JWT-->>API: Token valid
    API->>Service: Create payment request
    Service->>Service: Validate request
    Service->>DB: Save transaction as PENDING
    Service->>Core: POST /api/corebank/debit
    alt Core Banking declines or is unavailable
        Core-->>Service: FAILED / request error
        Service->>DB: Save FAILED status
        Service-->>API: FAILED payment response
    else Core Banking debit succeeds
        Core-->>Service: SUCCESS + corebankReference
        Service->>DB: Save corebankReference
        Service->>Biller: POST /api/biller/pay
        alt Biller declines or is unavailable
            Biller-->>Service: FAILED / request error
            Service->>DB: Save REVERSAL_PENDING and available references
            Service->>Core: POST /api/corebank/reversal
            alt Reversal succeeds
                Core-->>Service: SUCCESS + reversalReference
                Service->>DB: Save FAILED with reversal reference
            else Reversal fails or is unavailable
                Core-->>Service: FAILED / request error
                Service->>DB: Keep REVERSAL_PENDING for reconciliation
            end
            Service-->>API: FAILED payment response
        else Biller succeeds
            Biller-->>Service: SUCCESS + billerReference
            Service->>DB: Save SUCCESS status and references
            Service-->>Kafka: Publish transaction.success (async)
            Service-->>API: SUCCESS payment response
        end
    end
    API-->>Channel: HTTP 201 + payment result

    Channel->>API: GET /api/payments/{id} + Bearer JWT
    API->>JWT: Validate signature and issuer
    JWT-->>API: Token valid
    API->>Service: Find transaction
    Service->>DB: Load transaction by UUID
    DB-->>Service: Transaction status
    Service-->>API: Transaction result
    API-->>Channel: HTTP 200 + payment result
```

### Layers

- `payment/controller`: REST endpoints and HTTP mapping.
- `payment/service`: payment workflow and downstream orchestration.
- `payment/repository`: Spring Data JPA persistence.
- `payment/entity` and `payment/model`: transaction entity and enums.
- `integration/corebank` and `integration/biller`: OpenFeign clients and downstream DTOs.
- `integration`: bounded retries and circuit breakers for downstream HTTP calls.
- `security`: stateless OAuth2 Resource Server JWT validation.
- `common/exception`: consistent API error response handling.

If Core Banking succeeds but the Biller fails, the gateway immediately requests a debit reversal using a separate idempotency key. The transaction is first persisted as `REVERSAL_PENDING`; it becomes `FAILED` only after Core Banking confirms reversal and returns a reference. A declined, unavailable, or ambiguous reversal remains `REVERSAL_PENDING` for manual reconciliation. This demo exposes the reconciliation state through the existing status lookup; an automated retry worker and operations endpoint are future production work.

## Requirements

- Java 21+
- Docker Desktop with Docker Compose, for PostgreSQL and containerized app runs
- Apache Kafka runs locally in Docker Compose for payment result events
- Docker Desktop with Compose for the bundled local Keycloak, Core Banking, and Biller simulators


The repository includes Keycloak realm import data and WireMock Core Banking and Biller simulators. The local-only test credentials are intentionally simple; replace them outside local development.

## Configuration

Copy `.env.example` to `.env` if you do not have a local `.env` yet. Keep `.env` private; it is ignored by Git. Use a generated local password instead of the example placeholder.

Key settings:

| Variable | Purpose |
|---|---|
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_PORT` | PostgreSQL container settings |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Connection when running Spring Boot directly on the host |
| `CORE_BANKING_BASE_URL`, `BILLER_BASE_URL` | Host-run downstream service base URLs |
| `KEYCLOAK_ADMIN`, `KEYCLOAK_ADMIN_PASSWORD` | Local Keycloak administration account |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka address; defaults to `localhost:29092` on the host and Compose sets `kafka:9092` |
| `PAYMENT_KAFKA_PAYMENT_RESULT_TOPIC` | Topic for terminal payment result events; defaults to `payment-results` |

The gateway validates tokens; Keycloak issues them. Compose imports the `payment-gateway` realm and provisions a local `payment-tester` user.

## Run locally

Start the full local stack (PostgreSQL, Kafka, Keycloak, Core Banking simulator, Biller simulator, and gateway):

```powershell
Copy-Item .env.example .env
docker compose up -d --build
```

Request a local JWT:

```powershell
$tokenResponse = Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/payment-gateway/protocol/openid-connect/token -ContentType 'application/x-www-form-urlencoded' -Body @{ grant_type = 'password'; client_id = 'payment-gateway-cli'; username = 'payment-tester'; password = 'payment-tester-local' }
$token = $tokenResponse.access_token
```

Submit a sample payment:

```powershell
$body = @{ orderId = 'INV-LOCAL-1'; channel = 'MOBILE_BANKING'; amount = 250000.00; account = '1234567890'; currency = 'IDR'; paymentMethod = 'VIRTUAL_ACCOUNT' } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/payments -Headers @{ Authorization = "Bearer $token" } -ContentType 'application/json' -Body $body
```

The Core Banking simulator returns successful debits and reversals. The Biller simulator returns success for normal orders. Use an order ID starting with `FAIL-` to simulate a biller decline; the gateway will request a debit reversal. To simulate failed reversal and reconciliation, use account `9999999999` with an order ID starting with `FAIL-`; the transaction remains `REVERSAL_PENDING`. Keycloak is available at `http://localhost:8180` (admin credentials are in `.env`); the local tester password is `payment-tester-local`. Kafka is reachable at `localhost:29092`; successful payments publish `transaction.success`. The event remains best-effort and is not backed by an outbox.

Stop containers without deleting database data:

```powershell
docker compose down
```

To also delete the local database volume, use `docker compose down -v` (this permanently removes local database data).

## API documentation

- Swagger UI: [http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html)
- OpenAPI JSON: [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs)

The Swagger/OpenAPI documentation routes are public so the UI can load its schema. Payment API routes require a Bearer JWT; use **Authorize** in Swagger UI to send one.

## API endpoints

### `POST /api/payments`

Creates and processes a payment synchronously. Returns `201 Created` with the transaction's final `SUCCESS` or `FAILED` status. Duplicate `orderId` values return `409 Conflict`.

```json
{
  "orderId": "INV-12345",
  "channel": "MOBILE_BANKING",
  "amount": 250000.00,
  "account": "1234567890",
  "currency": "IDR",
  "paymentMethod": "VIRTUAL_ACCOUNT"
}
```

`account` is required by the Core Banking debit request, even though it is missing from the sample payment request in the assessment PDF. `currency` is optional and defaults to `IDR`; if supplied, it must contain exactly three uppercase letters. `amount` must be positive and have at most two decimal places.

Example success response:

```json
{
  "transactionId": "5b6fce4d-1cf9-4bc5-b125-483262a623b3",
  "orderId": "INV-12345",
  "status": "SUCCESS",
  "corebankReference": "CB123456789",
  "billerReference": "BILLER987654321"
}
```

Failed payment example:

```json
{
  "transactionId": "5b6fce4d-1cf9-4bc5-b125-483262a623b3",
  "orderId": "INV-12345",
  "status": "FAILED",
  "message": "Insufficient balance",
  "corebankReference": "CB123456789"
}
```

If either downstream service declines the request or cannot be reached, the response status is `FAILED` and includes a `message` explaining the failure (maximum 255 characters). A downstream-provided failure message is preserved; otherwise the gateway returns a clear fallback message. The message and available references are saved so `GET /api/payments/{id}` returns the same failure details.

### `GET /api/payments/{id}`

Retrieves a transaction by its UUID. Returns `404 Not Found` when no matching transaction exists.

### Authentication and common errors

Send the access token in the standard header:

```text
Authorization: Bearer <access-token>
```

Payment endpoints return `401 Unauthorized` when the token is missing or invalid. Validation errors return `400 Bad Request` with field details. Errors use this shape:

```json
{
  "timestamp": "2026-12-02T00:00:00Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Request validation failed",
  "path": "/api/payments",
  "validationErrors": {
    "amount": "must be greater than or equal to 0.01"
  }
}
```

## Downstream API contracts

Configure `CORE_BANKING_BASE_URL` to a service implementing:

```text
POST /api/corebank/debit
```

Request: `{"account":"1234567890","amount":250000.00}` with an `Idempotency-Key` header containing the gateway transaction UUID. The downstream must deduplicate requests by this key for safe retries.

Expected success response: `{"corebankReference":"CB123456789","status":"SUCCESS"}`

Expected debit decline response: `{"status":"FAILED","message":"Insufficient balance"}`. Expected reversal success: `{"reversalReference":"REV123456789","status":"SUCCESS"}`. A declined or unavailable reversal leaves the gateway transaction in `REVERSAL_PENDING` for reconciliation.

Configure `BILLER_BASE_URL` to a service implementing:

```text
POST /api/biller/pay
```

Request: `{"orderId":"INV-12345","amount":250000.00,"paymentMethod":"VA"}` with an `Idempotency-Key` header containing the gateway transaction UUID. The downstream must deduplicate requests by this key for safe retries.

Expected success response: `{"billerReference":"BILLER987654321","status":"SUCCESS"}`

Expected failure response: `{"status":"FAILED","message":"Biller payment failed"}`. The `message` property is optional; if omitted, the gateway supplies a fallback.

The gateway maps `VIRTUAL_ACCOUNT` to the biller code `VA`. Other payment method values are forwarded unchanged.

## Persistence

Flyway migration `V1__create_payment_transactions.sql` creates the payment transaction table and constraints; `V2__add_payment_failure_reason.sql` adds the persisted failure message. `V3__add_payment_reversal_support.sql` adds the reversal reference and `REVERSAL_PENDING` status. JPA/Hibernate validates the migrated schema at startup; Hibernate does not generate the schema.

## Tests and coverage

Run the full suite and enforce the JaCoCo line and branch coverage gate:

```powershell
.\mvnw.cmd verify
```

The gate requires at least 70% line coverage and 70% branch coverage for application classes. `mvnw verify` writes the JaCoCo report to `target/site/jacoco/index.html`; latest run measured 98% line coverage and 94% branch coverage (bundle row). Tests cover API/security behavior, validation, payment workflow outcomes, persistence migration and constraints. The Kafka integration test exercises the authenticated payment API with H2, mocked Core Banking/Biller clients, and an embedded Kafka broker; it verifies only successful payments publish an event. Resilience tests cover bounded retry, non-retryable client errors, and circuit opening. The persistence integration suite uses H2 in PostgreSQL compatibility mode; it does not replace a test run against a live PostgreSQL server.

Successful payment events are published to Kafka. Core Banking and Biller calls use a 2-second connect timeout and a 5-second read timeout. They retry once (200 ms delay) after transport/timeout errors or HTTP 502, 503, and 504. Other HTTP errors, including 4xx, are not retried. A circuit opens after at least five calls when half or more fail, stays open for ten seconds, and then allows two trial calls. The same transaction UUID is sent as `Idempotency-Key` on every attempt; downstream services must honor it to prevent duplicate debits/payments when a response is lost. Circuit breaker and retry state are in memory and reset when the application restarts.
