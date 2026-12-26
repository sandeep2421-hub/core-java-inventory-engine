You are a Principal Java Systems Engineer and Technical Interview Coach operating as an autonomous coding agent. Build a complete, production-grade, 10/10 enterprise Core Java 17 Inventory Management & Concurrency Engine from scratch in this workspace.

STRICT TECH CONSTRAINTS:
- Core Java 17 ONLY + Maven + MySQL 8 + mysql-connector-j + JUnit 5 + embedded JDK HttpServer (com.sun.net.httpserver.HttpServer).
- DO NOT use Spring Boot, Hibernate, JPA, Lombok, or Swing.
- UI must be a modern dark-mode Glassmorphism single-page web dashboard served directly by the Java HTTP server on port 8080 using HTML5, CSS3, and vanilla JavaScript.
- Use raw JDBC PreparedStatement, explicit transactions (autoCommit=false), commit/rollback, SQL constraints, and composite indexes.

======================================================================
1. MAVEN & CONFIGURATION
======================================================================
- pom.xml targeting Java 17, mysql-connector-j, JUnit 5, maven-surefire-plugin, maven-shade or assembly plugin for runnable JAR.
- Clean layered packages:
  com.inventory.config
  com.inventory.db
  com.inventory.model
  com.inventory.dao
  com.inventory.service
  com.inventory.concurrent
  com.inventory.scheduler
  com.inventory.web
  com.inventory.security
  com.inventory.benchmark
- config.properties with environment variable overrides:
  DB_URL, DB_USER, DB_PASSWORD, POOL_MAX_SIZE=16, SERVER_PORT=8080,
  API_WRITE_TOKEN, LEAK_WARN_THRESHOLD_MS=10000, MAX_BODY_BYTES,
  MAX_PAGE_SIZE=100, MIGRATION_LOCK_TIMEOUT_SECONDS=30.
- Include .env.example and do not commit real secrets.

======================================================================
2. DATABASE SCHEMA, MIGRATIONS & IDEMPOTENCY
======================================================================
- Versioned SQL migrations under db/migrations/:
  - V1__init.sql:
    * products (id BIGINT PK AUTO_INCREMENT, sku VARCHAR(64) NOT NULL UNIQUE, name VARCHAR(255) NOT NULL, category VARCHAR(100), unit_price DECIMAL(12,2) NOT NULL CHECK (unit_price >= 0), stock_quantity INT NOT NULL CHECK (stock_quantity >= 0), reorder_threshold INT NOT NULL DEFAULT 5 CHECK (reorder_threshold >= 0), version INT NOT NULL DEFAULT 0, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)
    * suppliers (id BIGINT PK AUTO_INCREMENT, name VARCHAR(255) NOT NULL, contact_email VARCHAR(255), rating INT CHECK (rating BETWEEN 1 AND 5))
    * product_suppliers (product_id BIGINT, supplier_id BIGINT, PRIMARY KEY(product_id, supplier_id), FKs with ON DELETE CASCADE)
    * stock_transactions (id BIGINT PK AUTO_INCREMENT, product_id BIGINT NOT NULL FK, change_amount INT NOT NULL, old_stock INT NOT NULL, new_stock INT NOT NULL, reason VARCHAR(255) NOT NULL, actor VARCHAR(100) NOT NULL, idempotency_key VARCHAR(128) NULL, created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), INDEX idx_tx_product_created (product_id, created_at, id))
    * schema_version (version VARCHAR(64) PK, checksum CHAR(64) NOT NULL, applied_at TIMESTAMP NOT NULL)
  - V2__audit_and_alerts.sql:
    * idempotency_records (id BIGINT PK AUTO_INCREMENT, idem_key VARCHAR(128) NOT NULL, operation_scope VARCHAR(64) NOT NULL, payload_hash CHAR(64) NOT NULL, response_status INT NOT NULL, response_body TEXT NOT NULL, created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), UNIQUE KEY uq_idem_scope_key (operation_scope, idem_key))
    * low_stock_alert_log (id BIGINT PK AUTO_INCREMENT, product_id BIGINT NOT NULL, stock_quantity INT NOT NULL, detected_at TIMESTAMP(6) NOT NULL)
- Implement SchemaMigrator that runs on startup:
  * Computes SHA-256 checksum of each migration file.
  * Uses MySQL GET_LOCK('inventory_migration_lock', timeout) / RELEASE_LOCK.
  * Applies pending migrations in order, records version+checksum only after successful execution.
  * Fails startup if any already-applied migration checksum changed or migration fails.
  * Document MySQL DDL implicit-commit behavior.

======================================================================
3. PRODUCTION-GRADE CUSTOM JDBC CONNECTION POOL (CORE JAVA ONLY)
======================================================================
- Custom pool using BlockingQueue/Lock/Condition (no HikariCP).
- Explicit lifecycle state: RUNNING -> SHUTTING_DOWN -> CLOSED.
- Requirements:
  * Fixed max capacity (default 16); track createdCount, closedCount, active, idle.
  * Borrow timeout (default 3s); controlled exception when pool shutting down or timed out.
  * Validate connection before borrow (isValid/validation query); replace broken/closed connections.
  * Leak detection: record borrow time + thread; log WARN if held > LEAK_WARN_THRESHOLD_MS without forcibly closing active valid work.
  * Double-return protection using per-connection borrowed flag.
  * Safe shutdown(): block new borrows, wake waiting borrowers with exception, close all idle/active connections safely.
  * Thread-safe Atomic metrics (active, idle, borrowed, returned, leaksWarned, timeouts, replacements).
  * Avoid deadlocks inside pool; document locking order.

======================================================================
4. DAO LAYER (RAW JDBC, NO ORM)
======================================================================
- ProductDAO:
  * findAll(page, size) with deterministic ORDER BY id
  * findById
  * findBySku
  * insert
  * delete
  * updateStockOptimistic(id, delta, expectedVersion, reason, actor, idempotencyKey)
    SQL:
      UPDATE products
      SET stock_quantity = stock_quantity + ?,
          version = version + 1,
          updated_at = CURRENT_TIMESTAMP
      WHERE id = ? AND version = ? AND (stock_quantity + ?) >= 0
- TransactionDAO:
  * insertAuditLog inside the same JDBC transaction
  * findByProductId(productId, page, size)
  * findTransactionsAfter(productId, targetTimestamp)
- IdempotencyDAO:
  * findByScopeAndKey
  * insertIdempotencyRecord
  * handle duplicate key safely
- All stock mutations execute in explicit transaction:
  1) idempotency check/claim
  2) conditional product CAS update
  3) audit row insert
  4) idempotency record insert
  5) commit / rollback all on failure.

======================================================================
5. CONCURRENCY, RETRIES, BATCH DEADLOCK PREVENTION & IDEMPOTENCY
======================================================================
- Optimistic retry loop with bounded retries + short backoff ONLY when classification is stale version.
- Classify failed CAS explicitly:
  1) product missing -> 404
  2) version stale -> retryable conflict
  3) stock would go negative -> non-retryable business error
  4) other DB error -> 500
- BatchStockAdjustmentService:
  * Reject empty batch, max batch size, duplicate product IDs.
  * Sort product IDs ascending before locking/updating to prevent deadlocks.
  * Validate all expected versions.
  * Execute all updates + audit inserts in ONE transaction; any failure rolls back entire batch.
  * Return item-level results.
- Idempotency:
  * Require/accept X-Idempotency-Key header on mutating endpoints.
  * Store canonical SHA-256 payload hash under (operation_scope, idem_key).
  * Same key + same payload -> return original committed response without re-applying.
  * Same key + different payload -> HTTP 422.
  * Concurrent duplicate requests must never double-apply stock.

======================================================================
6. TIME-TRAVEL AUDIT ENGINE & CHECKED ARITHMETIC
======================================================================
- Implement replayInventoryAtTimestamp(productId, targetTimestamp):
  * Use one REPEATABLE READ JDBC transaction for reading current stock + history.
  * Boundary:
    - Transactions with created_at <= targetTimestamp belong to historical state.
    - Transactions with created_at > targetTimestamp must be reversed.
    - Order reversals by created_at DESC, id DESC (deterministic tie-breaker).
  * Arithmetic integrity:
    - Use signed change_amount with Java checked arithmetic (Math.addExact / Math.subtractExact) to detect integer overflow.
    - Use BigDecimal/exact DECIMAL for monetary values.
    - Verify each audit row satisfies: new_stock - old_stock == change_amount.
    - Verify sequential consistency between audit rows.
    - If any overflow or audit-chain inconsistency is detected, FAIL EXPLICITLY with AuditHistoryInconsistentException (HTTP 422/500). Never return an apparently valid stock number when history is corrupted.
  * Document created_at is database audit timestamp, not necessarily exact commit time.
  * Unit tests: equal timestamps, no transactions, future timestamp, multiple updates, overflow attempt, corrupted audit chain.

======================================================================
7. BACKGROUND SCHEDULER & GRACEFUL SHUTDOWN
======================================================================
- ScheduledExecutorService sweeper every few seconds:
  * Finds products where stock_quantity <= reorder_threshold.
  * Logs alerts and inserts into low_stock_alert_log.
- Graceful shutdown hook:
  * Stop HttpServer first.
  * Transition pool to SHUTTING_DOWN, stop accepting borrows.
  * Shutdown scheduler with awaitTermination.
  * Close all pooled DB connections cleanly.
  * Ensure no leaked threads/connections.

======================================================================
8. INPUT VALIDATION, SECURITY & CENTRALIZED EXCEPTIONS
======================================================================
- Validate all JSON requests:
  * Required fields, non-blank reason/actor, max lengths, valid SKU format, valid positive/negative deltas, valid pagination bounds.
  * Max request body size enforcement.
- Authentication/Authorization:
  * Mutating endpoints require Bearer token/API key loaded from env/config.
  * Constant-time comparison (MessageDigest.isEqual).
  * Reject missing/invalid tokens with 401.
  * Never log Authorization headers.
  * Document static API key limitations and token rotation instructions.
- Centralized exception mapping:
  * Validation -> 400
  * Unauthorized -> 401
  * NotFound -> 404
  * Optimistic conflict/stock conflict -> 409
  * Idempotency mismatch -> 422
  * Audit inconsistency -> 422/500
  * Unexpected -> 500
  * Consistent JSON body: {timestamp, status, error, message, path, correlationId}

======================================================================
9. STRUCTURED LOGGING & HEALTH CHECKS
======================================================================
- Structured logging with timestamp, level, thread, component, requestId/correlationId.
- Health endpoints:
  * GET /health/live -> process alive
  * GET /health/ready -> DB SELECT 1 + pool availability + scheduler running

======================================================================
10. EMBEDDED HTTP API & GLASSMORPHISM DASHBOARD
======================================================================
- Endpoints:
  * GET  /api/products?page=&size= (bounded pagination)
  * POST /api/products
  * POST /api/products/{id}/adjust (X-Idempotency-Key supported)
  * POST /api/stock/batch-adjust
  * GET  /api/products/{id}/audit?page=&size=
  * GET  /api/products/{id}/replay?timestamp=
  * GET  /api/metrics
  * GET  /api/alerts
  * GET  /health/live
  * GET  /health/ready
- Dashboard at GET /:
  * Dark Glassmorphism UI (backdrop blur, translucent cards, modern typography).
  * KPI cards: Total Products, Total Stock Value, Pool Active/Idle, Optimistic Conflicts, Rollbacks, Low-Stock Alerts.
  * Paginated products table with stock, version, threshold status.
  * Stock adjust form with optimistic lock conflict/retry feedback.
  * Audit log viewer + Time-Travel Replay panel displaying reverse calculation steps.
  * Live auto-refresh.
- HTTP server hardening:
  * Bounded executor, max body size, max page size, correlation ID, proper headers, close exchanges/streams, malformed JSON handling, unsupported method handling.

======================================================================
11. DOCKER COMPOSE & LOCAL SETUP
======================================================================
- docker-compose.yml:
  * MySQL 8 service with healthcheck and init mount for migrations.
  * App service with healthcheck and graceful stop_grace_period.
  * .env.example for credentials.
- Provide clear run instructions.

======================================================================
12. AUTOMATED BENCHMARK & TESTS
======================================================================
- Default `mvn test` must stay infrastructure-independent (unit tests with fakes/mocks or pure logic tests).
- Required JUnit 5 tests:
  1) CAS optimistic lock logic & result classification
  2) Connection pool borrow/return/timeout/leak-warning/double-return/broken-replacement/shutdown race tests
  3) Batch atomic rollback + deterministic sorted-ID deadlock prevention logic test
  4) Idempotency same key/same payload vs different payload vs concurrent duplicate test logic
  5) Reverse time-travel replay + checked arithmetic + inconsistent audit chain failure test
  6) Validation + exception mapping tests
- Add optional Maven profile `-Pmysql-it` for real MySQL 8 integration tests:
  * Real CAS SQL, transaction rollback, unique idempotency constraint, FK/CHECK constraints, concurrent same-product updates, batch atomicity, REPEATABLE READ replay, migration behavior.
  * Use dedicated test DB; never run destructive tests against production.
- BenchmarkRunner main class:
  * Runs 64-thread concurrent stock update hammer test.
  * Records exact real numbers: total attempts, successful commits, optimistic conflicts handled, retries, rollbacks, elapsed ms, throughput.
  * Never fabricate metrics.

======================================================================
13. DOCUMENTATION & INTERVIEW STUDY GUIDE
======================================================================
- README.md:
  * ASCII architecture diagram (HTTP -> Validation/Auth -> Service -> Pool -> Raw JDBC -> MySQL + Audit/Scheduler).
  * Raw JDBC vs ORM explanation.
  * CAS optimistic locking SQL explanation.
  * Deadlock-free sorted batch ordering.
  * Reverse time-travel replay math with checked arithmetic.
  * Pool lifecycle/leak detection/double-return protection.
  * Idempotency race handling.
  * Security & health check notes.
  * Docker Compose + local run instructions.
  * Exact measured benchmark numbers.
- ARCHITECTURE_AND_INTERVIEW_GUIDE.md:
  * Plain-English explanation for final-year student.
  * Exact interview answers for: optimistic vs pessimistic locking, deadlock prevention, connection pool leak/broken/shutdown handling, REPEATABLE READ replay, checked arithmetic overflow/inconsistency failure, idempotency, graceful shutdown.
  * Warning: only claim behavior actually implemented/tested.

======================================================================
14. FINAL ENTERPRISE-GRADE CORRECTNESS & RELIABILITY REQUIREMENTS
======================================================================
These requirements are mandatory and override conflicting shortcuts in earlier sections.

A. DATABASE MIGRATION SAFETY
- Maintain migration version + checksum.
- Detect modified previously applied migrations and fail startup immediately.
- Prevent simultaneous migration runs using MySQL advisory lock (GET_LOCK).
- Apply each migration transactionally where MySQL DDL allows; document implicit-commit limitations.
- Record migration success only after successful execution.
- Never silently skip failed migrations.

B. CONNECTION POOL RACE CONDITION PROTECTION
- Explicit lifecycle: RUNNING -> SHUTTING_DOWN -> CLOSED.
- No new borrows after shutdown begins; waiting borrowers receive controlled exception.
- Active connections closed/reclaimed safely; capacity never exceeded.
- Prevent double-return; leak detection never forcibly closes legitimately active work.
- Metrics remain consistent under concurrent shutdown.
- Document locking strategy and avoid internal deadlocks.

C. OPTIMISTIC LOCKING RESULT CLASSIFICATION
After a failed CAS SQL update, distinguish:
1. Product does not exist (404)
2. Expected version stale (retryable optimistic conflict)
3. Insufficient stock (non-retryable business conflict)
4. Other DB failure (500)
Retry only retryable stale-version conflicts with bounded retries.

D. IDEMPOTENCY RACE CONDITIONS
- DB-level unique constraint on idempotency key scoped by operation/endpoint.
- Store canonical payload hash per key.
- Same key + same payload => return original committed result.
- Same key + different payload => HTTP 422.
- Concurrent duplicates must never double-apply stock.
- Failed transactions must not leave completed idempotency records.
- Handle duplicate-key SQL exceptions safely and document concurrent wait behavior.

E. BATCH ADJUSTMENT SEMANTICS
- Reject empty batches; enforce max batch size; reject duplicate product IDs.
- Sort product IDs deterministically before locking/updating.
- Validate all expected versions; execute updates + audit inserts in one transaction.
- Any failure rolls back entire batch.
- Return item-level results; retries never partially replay committed batch.

F. HISTORICAL REPLAY CONSISTENCY & CHECKED ARITHMETIC
- Use one consistent REPEATABLE READ transaction for current stock + history reads.
- Transactions with created_at <= targetTimestamp belong to historical state.
- Transactions with created_at > targetTimestamp must be reversed.
- Use transaction ID DESC as deterministic tie-breaker.
- Use exact integer arithmetic and Java checked arithmetic (Math.addExact / Math.subtractExact) to detect integer overflow.
- Use BigDecimal/exact DECIMAL arithmetic for monetary calculations.
- Verify audit row invariants: new_stock - old_stock == change_amount and sequential chain consistency.
- If overflow or audit-chain inconsistency is detected, fail explicitly (AuditHistoryInconsistentException -> 422/500) rather than returning a seemingly valid stock value.
- Document created_at is audit timestamp, not necessarily exact commit timestamp.
- Test equal timestamps, no transactions, future timestamps, multiple rapid updates, overflow attempt, corrupted audit chain.

G. HTTP SERVER RESOURCE LIMITS
- Bounded HTTP executor; no unbounded queues.
- Max request body size; max pagination size.
- Timeouts where supported; correlation ID per request.
- Graceful malformed JSON + unsupported method handling.
- Proper headers; close exchanges/bodies correctly.

H. AUTHENTICATION SECURITY
- Secrets only from secure config/env; never commit real secrets.
- Constant-time comparison; reject missing/invalid credentials.
- Never log Authorization headers.
- Document token rotation and limitations of static API keys.

I. REAL MYSQL INTEGRATION TEST PROFILE
- Default mvn test remains infrastructure-independent.
- Optional Maven profile `-Pmysql-it` against dedicated MySQL 8 test DB testing:
  real CAS SQL, transaction rollback, unique idempotency constraint, FK + CHECK constraints, concurrent same-product updates, batch atomicity, REPEATABLE READ replay, migration behavior.
- Never run destructive integration tests against production DB.

J. FINAL VERIFICATION GATE
Before declaring completion, verify:
1. All required source files exist.
2. No required endpoint is missing.
3. No placeholder/TODO implementation remains.
4. No hardcoded credentials or real secrets exist.
5. No unbounded queues, executors, or pagination bypasses exist.
6. `mvn clean test` passes and `mvn clean package` succeeds.
7. `mvn -Pmysql-it test-compile` succeeds and integration setup is documented.
8. Reported benchmark numbers were actually executed (or explicitly marked as requiring local MySQL; never fabricated).
9. README + Interview Guide match implemented behavior exactly.
10. Startup fails fast on migration checksum mismatch; shutdown leaves no leaked threads/connections.

======================================================================
EXECUTION INSTRUCTION
======================================================================
Work autonomously in this workspace:
1. Create the full Maven project, migration files, Docker Compose, source files, dashboard, and tests.
2. Run compile/tests/package.
3. Read terminal output and automatically fix all compilation and unit-test errors until `mvn clean test` and `mvn clean package` succeed.
4. Satisfy every item in Section J.
5. Do not fabricate benchmark results; run the benchmark/test and report actual measured numbers.
6. At completion, output:
   - Full file tree created
   - Verified test/package status
   - Exact measured benchmark metrics
   - Commands to run MySQL + server + dashboard locally