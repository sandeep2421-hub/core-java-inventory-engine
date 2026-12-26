# Architecture and interview guide

The application is deliberately framework-free: the embedded JDK `HttpServer` calls services, services use DAOs, and DAOs use prepared JDBC statements through the custom pool.

* Optimistic locking: the update includes the caller's version and increments it atomically. A zero-row update is classified as missing product, stale version, or insufficient stock; only stale versions are retryable.
* Batch safety: product IDs are sorted before row locks, all changes share one transaction, and one failure rolls back the batch.
* Pool safety: bounded capacity, validation before borrowing, a borrow timeout, leak warnings without killing active work, and explicit shutdown state prevent common races.
* Replay: one consistent read transaction should obtain current stock and rows; rows after the target are reversed newest-first. Invariant and chain failures throw `AuditHistoryInconsistentException`.
* Idempotency: the database unique key scopes an operation/key pair and stores the canonical payload hash and committed response. Same payload can be replayed; different payload is rejected.
* Shutdown stops HTTP acceptance, then the scheduler and pool. Static tokens require operational rotation and are never logged.

Only behavior covered by the current source and tests should be claimed; MySQL integration and measured benchmark numbers require a local MySQL instance.
