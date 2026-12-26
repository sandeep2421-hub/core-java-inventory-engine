# Core Java Inventory Engine

This Java 17 raw-JDBC service provides concurrency-safe inventory updates, audit history, idempotent operations, and low-stock alerts backed by MySQL.

## Architecture

```text
HTTP/JSON requests
        |
        v
Validation and authentication
        |
        v
Inventory services and SQL compare-and-set
        |
        +------> Audit and idempotency records
        |
        v
Bounded JDBC connection pool
        |
        v
      MySQL <------ Migration checksum verification
        ^
        |
Low-stock alert scheduler
```

## Guarantees & Engineering Decisions

- Inventory updates use SQL compare-and-set on `version` and reject stock below zero.
- Batch updates process products in ascending order, and service operations use explicit transactions.
- Idempotency records use a SHA-256 payload hash; replay reverses audit rows in descending `(created_at,id)` order with checked integer arithmetic.
- The JDBC pool validates connections, warns about leaks, guards double returns, and shuts down through `RUNNING -> SHUTTING_DOWN -> CLOSED`.
- Startup verifies migration checksums; migration versions are recorded after statements succeed because MySQL DDL can implicitly commit.

## Measured Results / Tests

The local Docker MySQL benchmark used product ID `4`, 64 worker threads, and 1,000 attempts per thread. Exact stdout from that local run:

```text
attempts=188221 successes=2996 optimisticConflicts=185225 retries=124221 rollbacks=0 elapsedMs=71624 throughput=41.83
```

The repository's most recent standard Maven test run reported 12 tests, 0 failures, 0 errors, and 0 skipped, with `BUILD SUCCESS`. The MySQL integration run reported 5 tests, 0 failures, 0 errors, and 0 skipped, with `BUILD SUCCESS`.

## How to Run

Run these commands from PowerShell in the repository root.

Start Docker MySQL:

```powershell
docker compose up -d mysql
```

Run standard tests and build the executable jar:

```powershell
mvn -s .mvn/settings.xml clean test
mvn -s .mvn/settings.xml clean package
```

Run the MySQL integration tests:

```powershell
$env:MYSQL_IT_RUN="1"; mvn -s .mvn/settings.xml -Pmysql-it test
```

Start the server and open the dashboard at http://localhost:8080:

```powershell
java -jar target/inventory-engine-1.0.0.jar
```

Seed the local benchmark product. This command returned product ID `4` during the measured run:

```powershell
docker compose exec -T mysql mysql -uinventory -pinventory inventory -e "INSERT IGNORE INTO products(sku,name,category,unit_price,stock_quantity,reorder_threshold,version) VALUES('BENCH-1','Benchmark Product','TEST',10.00,100000,5,0); SELECT id, sku, stock_quantity, version FROM products WHERE sku='BENCH-1';"
```

Run the benchmark against local Docker MySQL:

```powershell
java -cp "target/classes;.m2\repository\com\mysql\mysql-connector-j\8.4.0\mysql-connector-j-8.4.0.jar" com.inventory.benchmark.BenchmarkRunner "jdbc:mysql://localhost:3306/inventory?serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true" inventory inventory 4 1000
```

Set `API_WRITE_TOKEN` and send `Authorization: Bearer <token>` for mutating routes.
