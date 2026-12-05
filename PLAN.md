# Wallet Service Implementation Plan

This plan records the implementation sequence for the current wallet service. Tasks are listed in dependency order: project setup first, then the model and storage, business rules, HTTP interface, and finally verification and run documentation.

## Task 1 — Set up the Java and Gradle application

**Purpose:** Establish the build and application entry point before adding wallet behavior.

**Implemented:**

- `settings.gradle`: names the project `wallet-service`.
- `build.gradle`: configures Java 17, Spring Boot, dependency management, web and validation dependencies, and JUnit 5 test execution.
- `WalletApplication.main(String[] args)`: starts the Spring Boot application.
- `application.properties`: configures port 8080 by default and reads optional `WALLET_DATA_FILE` configuration.

**Depends on:** Nothing; this is the project foundation.

## Task 2 — Define the account model and repository contract

**Purpose:** Represent money precisely and isolate account storage behind a small interface.

**Implemented:**

- `Account(String id, long balancePaise)`: immutable account model; balance is an integer count of paise.
- `WalletRepository` methods:
  - `create()` creates and returns a zero-balance account.
  - `find(String id)` looks up an account.
  - `save(Account account)` stores an updated account.
  - `snapshot()` returns the account map for persistence.
  - `restore(Map<String, Account> accounts)` loads a stored account map.

**Depends on:** Task 1.

## Task 3 — Implement in-memory account storage

**Purpose:** Provide the requested runtime in-memory database implementation.

**Implemented:** `InMemoryWalletRepository` implements `WalletRepository` using a `ConcurrentHashMap`. Account IDs are generated with UUIDs. The repository implements `create`, `find`, `save`, `snapshot`, and `restore`.

**Depends on:** Task 2.

## Task 4 — Define wallet errors and service behavior

**Purpose:** Centralize wallet rules so HTTP handlers do not implement money movement themselves.

**Implemented:**

- `WalletException(HttpStatus status, String message)` carries an HTTP status with a domain error.
- `WalletService` methods:
  - `createAccount()` creates an account and persists a snapshot if configured.
  - `balance(String accountId)` reads an account or reports not found.
  - `deposit(String accountId, long amountPaise)` accepts only positive amounts and checks overflow.
  - `transfer(String fromId, String toId, long amountPaise, String idempotencyKey)` validates both accounts, rejects self-transfer and insufficient funds, checks overflow, updates both balances, and records successful idempotency results.
  - The transfer keeps the original account values and restores them if a repository write or configured snapshot write throws a runtime exception. The service monitor remains held during the write and rollback, so other calls through this service cannot observe the intermediate debit/credit state.
  - Internal `requireAccount` and `requirePositive` methods apply common validation.
- Public service operations are synchronized within one process so transfers and account reads/deposits do not interleave halfway through an operation.

**Depends on:** Tasks 2 and 3.

## Task 5 — Add optional idempotency and restart persistence

**Purpose:** Implement the secondary requirements without requiring an external database.

**Implemented in `WalletService`:**

- `TransferResult` records transfer details and the resulting source and destination accounts.
- Successful transfers with a nonblank key are stored in the idempotency map. A repeated key returns the prior result without applying the transfer again.
- `PersistedState` holds account state and successful idempotency results.
- `load()` restores the configured snapshot during service construction.
- `persist()` writes a JSON snapshot to a temporary sibling file and replaces the configured file, using an atomic move where supported. This protects snapshot replacement from partial file contents when the filesystem supports atomic moves; it does not provide database transaction or crash durability guarantees.
- Persistence is disabled when `WALLET_DATA_FILE` is blank.

**Depends on:** Task 4 and the repository snapshot methods from Tasks 2–3.

## Task 6 — Expose the REST API

**Purpose:** Make account operations available over HTTP.

**Implemented in `WalletController`**, under `/api/accounts`:

| Method | Path | Purpose | Service method |
|---|---|---|---|
| `POST` | `/api/accounts` | Create a zero-balance account | `createAccount()` |
| `GET` | `/api/accounts/{id}` | Read an account balance | `balance(id)` |
| `POST` | `/api/accounts/{id}/deposits` | Deposit positive paise | `deposit(id, amountPaise)` |
| `POST` | `/api/accounts/transfers` | Transfer positive paise | `transfer(fromId, toId, amountPaise, key)` |

`AmountRequest` and `TransferRequest` define request bodies and bean validation constraints. The transfer endpoint accepts an optional `Idempotency-Key` header.

**Depends on:** Tasks 4 and 5.

## Task 7 — Map service and request failures to HTTP responses

**Purpose:** Return useful, consistent errors from the API.

**Implemented:** `ApiExceptionHandler` maps `WalletException` to its configured status and an `ErrorResponse`. It also handles unexpected exceptions as HTTP 400 responses.

**Depends on:** Tasks 4 and 6.

## Task 8 — Add unit and behavior tests

**Purpose:** Verify the core transfer requirements and the selected stretch requirements.

**Implemented in `WalletServiceTest`:**

- `successfulTransferMovesMoney()` verifies equal and opposite balance changes.
- `refusesTransferThatWouldOverdraw()` verifies insufficient funds are refused without saving either balance.
- `simultaneousTransfersPreserveTotalBalance()` starts competing transfers and verifies total paise remains conserved and the source does not go negative.
- `rollsBackDebitWhenCreditWriteFails()` simulates a destination write failure and verifies the source and destination are restored.
- `idempotencyKeyAppliesTransferOnce()` verifies a repeated key moves money once.
- `snapshotRestoresStateAfterServiceRestart()` verifies state can be loaded by a new service instance.

The service unit tests use JUnit 5 and Mockito; other behavior tests use the in-memory repository.

**Depends on:** Tasks 1–7.

## Task 9 — Document operation and acceptance scope

**Purpose:** Make the assignment easy to run, review, and assess.

**Implemented:**

- `README.md` documents prerequisites, Gradle commands, local HTTP URL, example requests, optional persistence, tests, and current deployment status.
- `SPEC.md` documents scope, functional and non-functional requirements, HTTP contract, technical design, exclusions, and acceptance criteria.

**Depends on:** Tasks 1–8 so the documentation describes the implemented behavior.

## API summary

Base URL for local execution: `http://localhost:8080`.

| Method | Path | Expected success |
|---|---|---|
| `POST` | `/api/accounts` | HTTP 200 with account ID and zero balance |
| `GET` | `/api/accounts/{id}` | HTTP 200 with current balance |
| `POST` | `/api/accounts/{id}/deposits` | HTTP 200 with updated account |
| `POST` | `/api/accounts/transfers` | HTTP 200 with transfer result |

Insufficient funds return HTTP 409. Unknown accounts return HTTP 404. Invalid amounts, same-account transfers, and arithmetic overflow return HTTP 400.

## Current implementation boundary

Runtime storage is in memory. Restart persistence is an optional local JSON snapshot controlled by `WALLET_DATA_FILE`. Consistency is scoped to one running process; the implementation does not provide distributed coordination or a production financial ledger. No public deployment has been configured.

## Transfer atomicity: current in-memory service

The current transfer method provides **request-level isolation within one application process**: public service methods are synchronized, so two service calls cannot interleave and a balance read through this service cannot observe only the debit or only the credit. The transfer also attempts to restore both old account values if either repository write or snapshot persistence throws a runtime exception. A regression test simulates a failed credit write and checks the rollback writes.

This is the strongest practical guarantee in this implementation, not full ACID behavior. The repository stores each account separately in a `ConcurrentHashMap`; it has no native multi-row transaction. Rollback itself can fail, and a process crash or forced termination between writes cannot be rolled back by a Java monitor. Optional JSON snapshots are written after the in-memory changes and are not a transactional database or a substitute for durable commit semantics. The Java `synchronized` monitor also coordinates only threads sharing this one service instance; it does not coordinate multiple application instances.

## Stronger guarantee with a transactional database (future design)

To provide database-backed all-or-nothing transfers, replace the in-memory repository and JSON snapshot with a transactional database repository (for example PostgreSQL) and execute the transfer in one Spring-managed database transaction:

1. Start a transaction at the public service boundary with Spring `@Transactional`.
2. Lock both account rows in a deterministic order (for example, sorted account IDs) using `SELECT ... FOR UPDATE`. Database row locks coordinate competing requests across application instances and are held until commit or rollback.
3. Check source funds and destination overflow while holding those locks.
4. Update the debit and credit, insert the transfer ledger entry, and insert/update the idempotency record in the same transaction.
5. Commit once. If validation, a constraint, or a runtime failure aborts the transaction, the database rolls back all of those writes together.

Under the database's ACID transaction and configured durability guarantees, a committed transfer has both balance updates and its ledger/idempotency writes; an aborted transaction has none. This is materially stronger than the in-memory implementation because the database coordinates concurrent writers across processes and provides transactional rollback and commit semantics. It is not an unconditional guarantee against every hardware, configuration, or disaster scenario: durability across failover depends on database commit and replication settings, and external effects must not be performed inside the transaction as if they could roll back.

The current project does **not** implement this database design. A Java `synchronized` modifier may be retained as an optional single-process serialization choice, but the database locks and transaction—not the Java monitor—must enforce correctness across instances. Add database-backed integration tests for competing transfers, rollback after a simulated failure, and idempotent retries when this future task is undertaken.
