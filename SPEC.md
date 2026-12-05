# Wallet Service Specification

## 1. Scope

### Core requirements

- Create an account.
- Deposit money into an account.
- Transfer money between two accounts.
- Read an account balance.
- Reject transfers that would take a balance below zero.
- Include one test for a successful transfer and one test for a refused transfer.

### Stretch requirements

- Support idempotency keys so repeating a request has the effect of one request.
- Test simultaneous transfers and verify that no money appears or disappears.
- Support data surviving an application restart.

## 2. Functional requirements

1. Create an account with a unique opaque ID and a zero paise balance.
2. Deposit a positive integer number of paise into an existing account.
3. Transfer a positive integer number of paise between two distinct existing accounts.
4. Read an account's current balance.
5. Never allow a transfer to make the source balance negative. A refused transfer changes neither balance.
6. Support an optional `Idempotency-Key` header on transfers. Repeated requests with a previously successful key return the original result and do not apply the transfer again.
7. Optionally persist state when `WALLET_DATA_FILE` is configured so accounts and successful idempotency results survive process restart.

## 3. HTTP interface

Base path: `/api/accounts`.

| Method | Path | Request | Success |
|---|---|---|---|
| POST | `/api/accounts` | none | 200 and new account JSON |
| GET | `/api/accounts/{id}` | none | 200 and account JSON |
| POST | `/api/accounts/{id}/deposits` | `{"amountPaise": 125}` | 200 and updated account JSON |
| POST | `/api/accounts/transfers` | `{"fromAccountId":"…","toAccountId":"…","amountPaise":25}` | 200 and transfer JSON |

Account JSON: `id`, `balancePaise`. Transfer request can include `Idempotency-Key` header. Paise amounts are positive signed 64-bit integers; fractional values are not supported.

## 4. Validation and errors

- Unknown account: HTTP 404.
- Invalid/non-positive amount or same source and destination: HTTP 400.
- Insufficient funds: HTTP 409.
- Arithmetic overflow: HTTP 400.
- Failed transfers are atomic with respect to balances.

## 5. Technical design

- Java 17, Spring Boot REST API, Gradle build.
- `ConcurrentHashMap` repository is the runtime in-memory database.
- Service operations are serialized within one process to preserve transfer atomicity and balance invariants under concurrent requests.
- Optional restart persistence uses an atomic JSON snapshot file configured with `WALLET_DATA_FILE`; persistence is disabled by default.
- JUnit 5 tests use Mockito for service unit tests and cover successful/refused transfers, concurrent transfers, idempotency, and restart recovery.

## 6. Non-functional requirements

- Balances use integer paise only; floating-point currency arithmetic is prohibited.
- No transfer may create or destroy value; total balances are conserved for successful transfers.
- API is intentionally unauthenticated and intended for local/demo use.
- Single-process consistency only; file snapshots and in-memory state are not a multi-instance database or production-grade financial ledger.
- No external database or paid service is required.

## 7. Out of scope

Authentication/authorization, multi-currency support, fees, transfer history, reversals, external payment integration, distributed locking, database migrations, rate limiting, deployment, monitoring, and production secrets management.

## 8. Acceptance criteria

- Account creation returns a zero-balance account.
- Deposit and balance endpoints update/report exact paise.
- A funded transfer updates both accounts by equal and opposite amounts.
- An overdrawn transfer is rejected with balances unchanged.
- Optional idempotency prevents duplicate application.
- Concurrent transfer tests maintain non-negative balances and conserved total.
- Configured snapshot state restores after a new service instance starts.
