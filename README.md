# Core Java Inventory Engine

This is a Java 17 raw-JDBC inventory service. The architecture is:

```
HTTP/JSON -> validation/auth -> service/CAS -> bounded JDBC pool -> MySQL
                                      |-> audit/idempotency
                         scheduler -> low-stock alerts
```

The service uses SQL compare-and-set (`version=?` and non-negative stock predicate), explicit transactions, a deterministic ascending order for batch work, and a SHA-256 idempotency payload hash. Replay starts with the current stock and reverses audit rows in descending `(created_at,id)` order using checked integer arithmetic. Audit `created_at` is the database audit timestamp, not necessarily commit time.

The pool lifecycle is `RUNNING -> SHUTTING_DOWN -> CLOSED`; it has bounded capacity, validation, leak warnings, double-return protection, and shutdown-aware borrows. MySQL migration checksums are verified before startup proceeds. MySQL DDL can implicitly commit, so migration execution documents that limitation and records a version only after its statements succeed.

For the MySQL integration test, Compose defaults to database/user/password `inventory` and publishes MySQL on host port `3306`. If the MySQL data volume was initialized with different credentials, reset it with `docker compose down -v` followed by `docker compose up -d mysql`. Run the test with `$env:MYSQL_IT_RUN="1"; mvn -s .mvn/settings.xml -Pmysql-it test` in PowerShell.

Run locally from PowerShell:

```
docker compose up -d mysql
mvn -s .mvn/settings.xml clean test
mvn -s .mvn/settings.xml clean package
java -jar target/inventory-engine-1.0.0.jar
```

Open the dashboard at http://localhost:8080 after starting the server.

Run the MySQL integration tests with:

```powershell
$env:MYSQL_IT_RUN="1"; mvn -s .mvn/settings.xml -Pmysql-it test
```

Set `API_WRITE_TOKEN` and send `Authorization: Bearer <token>` for mutating routes. Static API keys should be rotated by changing the environment and restarting; they are not a substitute for an identity provider. `mvn -Pmysql-it test-compile` compiles the optional integration profile; real integration tests require a dedicated non-production MySQL database.

### Local MySQL benchmark

These measured numbers came from a local Docker MySQL run. The benchmark product was seeded with this command, which returned product ID `4`:

```powershell
docker compose exec -T mysql mysql -uinventory -pinventory inventory -e "INSERT IGNORE INTO products(sku,name,category,unit_price,stock_quantity,reorder_threshold,version) VALUES('BENCH-1','Benchmark Product','TEST',10.00,100000,5,0); SELECT id, sku, stock_quantity, version FROM products WHERE sku='BENCH-1';"
```

Exact benchmark command:

```powershell
java -cp "target/classes;.m2\repository\com\mysql\mysql-connector-j\8.4.0\mysql-connector-j-8.4.0.jar" com.inventory.benchmark.BenchmarkRunner "jdbc:mysql://localhost:3306/inventory?serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true" inventory inventory 4 1000
```

Exact stdout from that local run:

```text
attempts=188221 successes=2996 optimisticConflicts=185225 retries=124221 rollbacks=0 elapsedMs=71624 throughput=41.83
```
