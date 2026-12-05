# Wallet Service

A small Java HTTP wallet service with paise-denominated balances. It supports account creation, deposits, transfers, balance reads, transfer idempotency, in-process concurrent request safety, and optional restart persistence through a JSON snapshot.

## Prerequisites

- Java JDK 17 or later
- Gradle 8 or later installed and available as `gradle`
- Git
- Postman (for the API acceptance collection)
- Internet access on the first build so Gradle can download dependencies from Maven Central

This repository currently does not include the Gradle Wrapper, so use an installed Gradle version.

## Get the project and start the service

Clone the GitHub repository and move into the cloned project directory (the directory containing `build.gradle`):

```sh
git clone <GITHUB_REPOSITORY_URL>
cd <CLONED_PROJECT_DIRECTORY>
```

Run the automated tests:

```sh
gradle test
```

Start the service:

```sh
gradle bootRun
```

Leave this terminal running. The local API base URL is `http://localhost:8080`. The default runtime database is in memory; no database server or environment variables are needed for the Postman collection below.

## Import and run the Postman collection

Import [`postman/Wallet-Service.postman_collection.json`](postman/Wallet-Service.postman_collection.json) into Postman and run the requests in the collection.

The collection checks:

- Account creation and a 1,000-paise deposit.
- A successful 300-paise transfer and resulting balances of 700 and 300 paise.
- Rejection of an overdrawn transfer with HTTP 409 and no source balance change.
- Repeating an idempotent transfer without applying it twice.

Review the collection run summary in Postman. Each request has a test that checks its expected HTTP status and, where relevant, resulting balance.

## Concurrency and restart persistence checks

The Postman collection checks sequential API behavior. It does not create truly simultaneous requests or restart the service; use the automated tests for those checks:

```sh
gradle test
```

The test suite covers competing transfers and balance conservation, rollback when a repository credit write fails, idempotency, and restoring a snapshot in a new service instance.

Restart persistence in the running application is optional and disabled by default. To enable it, stop the server and restart it with a writable snapshot path.

PowerShell:

```powershell
$env:WALLET_DATA_FILE = "$PWD\wallet-data.json"
gradle bootRun
```

macOS/Linux:

```sh
export WALLET_DATA_FILE="$PWD/wallet-data.json"
gradle bootRun
```

Create an account and deposit through Postman, stop the server with `Ctrl+C`, then restart it using the same snapshot path. Read the account balance again in Postman; it should be restored from the snapshot.

## API summary

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/accounts` | Create a zero-balance account |
| `GET` | `/api/accounts/{id}` | Read an account and its balance |
| `POST` | `/api/accounts/{id}/deposits` | Deposit positive integer paise |
| `POST` | `/api/accounts/transfers` | Transfer positive integer paise; optional `Idempotency-Key` header |

Balances are integer paise, never floating-point values. Insufficient funds return HTTP 409; an unknown account returns HTTP 404; invalid amounts and same-account transfers return HTTP 400.

## Implementation boundary

Runtime account storage is in memory. The optional local JSON snapshot helps demonstrate restart recovery, but it is not a transactional database. Synchronization is limited to one running process. See [SPEC.md](SPEC.md) for requirements and [PLAN.md](PLAN.md) for implementation details and the distinction between the current in-memory atomicity behavior and database transactions.

## Live URL

No public deployment is configured. After starting locally, use `http://localhost:8080`.
