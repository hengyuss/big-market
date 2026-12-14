# Big Market · Promotional Raffles

[简体中文](README.md) · **English**

Big Market lets users earn entries through daily check-ins, enter a raffle, and redeem prize points for more entries. Each campaign sets the entry limits. A draw strategy selects an eligible prize, and a background worker credits the winner's account.

The project uses a layered, domain-driven design built with Spring Boot 2.7, MyBatis, MySQL, Redis via Redisson, and RabbitMQ. By default, one application runs the HTTP API, message consumers, and scheduled jobs. Each can be configured independently.

[How a draw works](#how-a-draw-works) · [Technical design](#technical-design) · [Benchmarks](#benchmarks) · [Local setup](#local-setup) · [Code guide](#code-guide)

## How a draw works

When a user sees a prize on the campaign page, the application has already saved the win. A RabbitMQ consumer credits the points asynchronously. Operators can check **the draw record, broker confirmation, and points balance** separately.

```mermaid
flowchart TD
    A[Daily check-in or points redemption] --> B[Add campaign entries]
    B --> C[Request a draw]
    C --> D{Unused draw order?}
    D -->|Yes| E[Reuse the order]
    D -->|No| F[Deduct from all three quotas and create an order]
    E --> G[Apply the draw strategy and prize rules]
    F --> G
    G --> H[Save the win and outbox task and mark the order as used]
    H --> I[Attempt to publish after commit]
    I --> J[Return the draw result]
    I -->|Published| K[RabbitMQ]
    I -->|Failure or expired lease| L[Scheduled job reclaims the task and retries]
    L -->|Published| K
    K --> M[Consumer updates the prize record and credits points]
    M --> N[Acknowledge the message after commit]
```

| Stage | Business rules |
| --- | --- |
| Daily check-in | The date identifies the check-in. The service creates a reward order according to the campaign rules. A consumer grants the entries specified by the campaign SKU. |
| Entry | The service checks that the campaign is open and within its scheduled dates. It reuses any unused draw order and deducts from the overall, monthly, and daily quotas only when creating a new order. |
| Prize selection | The strategy supports a blocklist, prize pools based on cumulative participation, prizes unlocked by the day's draw count, and fallback prizes when stock runs out. |
| Points award | The consumer picks a random amount within the configured range. It updates the prize record and credits the points in one database transaction. |
| Redemption | Users can spend points on a campaign SKU. Once the debit succeeds, a consumer uses the business reference to fulfill the order and grant the corresponding entries. |

## Technical design

### Configurable prize selection

During campaign warm-up, the application builds and shuffles a lookup table weighted by prize probability. At draw time, a random index selects a candidate. Two layers of rules govern the selection.

- **A chain of responsibility selects the prize pool.** The strategy configuration determines the order of blocklist, weighted, and default draw handlers. The weighted handler chooses the highest tier the user's cumulative draw count qualifies for.
- **A decision tree checks eligibility for the selected prize.** For example, the sample `tree_lock_2` rule requires a daily draw count of at least two. Once the user qualifies, the system tries to decrement stock. If the user falls short or stock runs out, the tree selects a fallback prize. The [rule tables](docs/dev-ops/mysql/sql/big_market.sql) define the nodes and branches.

### Inventory under concurrent draws

A [Redis Lua script](big-market-infrastructure/src/main/java/com/hengyuss/infrastructure/redis/RedissonService.java) checks availability, decrements stock, and adds the prize ID to a set in one atomic operation. A popular prize appears only once in the set even if many users win it during the same sync interval.

The [inventory sync job](big-market-trigger/src/main/java/com/hengyuss/trigger/job/UpdateAwardStockJob.java) claims IDs in batches, reads the latest stock counts from Redis, and writes them to MySQL. For inventory that only decreases, the SQL expression `LEAST(stored_count, incoming_count)` prevents stale writes from increasing stock. If a worker stops midway, another can recover the work after the lease expires. In one concurrency check, **80 stock deductions required just 2 MySQL sync rounds**.

### Reliable publication and idempotent awards

The application routes each user to one of two MySQL databases by `userId`. Each database has four physical tables for draw orders and four for prize records. All writes within a transaction stay on the same database.

1. **Entry.** Creating a draw order and deducting the entry quotas commit together. If processing stops before the order is used, a later request can reuse it.
2. **Draw result.** A second transaction saves the prize record, inserts a local outbox task in the `processing` state, and marks the order as used. After commit, the application immediately attempts to publish the message. A scheduled job retries failed attempts with backoff. An ownership token prevents a worker with an expired lease from overwriting a newer claim.
3. **Publisher confirmation.** Once RabbitMQ confirms publication and the message has not been returned, the application batches task completion updates by database. If a worker stops between publication and the database update, lease recovery may publish the same message again.
4. **Idempotent consumption.** The consumer conditionally changes the prize record from `create` to `completed` for the user and order. Only the first successful transition credits points. In batch mode, messages for the same database share a transaction. The consumer acknowledges each message after commit. If batch retries run out, it retries messages individually and sends persistent failures to the dead-letter queue.

**A task with `state = 'completed'` confirms publication only.** To investigate missing points, check `task.state`, the `send_award` queue, and the `send_award_dlq` dead-letter queue. Then verify `user_award_record.award_state` and the points balance.

### Reducing deadlocks during task cleanup

Under load, the completion path updated tasks by primary key while the cleanup job updated a range of rows by state. InnoDB deadlock logs showed a circular wait involving a primary-key record and a gap in a secondary index. The [cleanup queries](big-market-app/src/main/resources/mybatis/mapper/task_mapper.xml) now select a batch of expired task IDs first, then update by primary key. Each update rechecks the state, lease, and attempt count. This limits the locks held and prevents the job from marking a reclaimed task as `dead`.

## Benchmarks

In the initial run with 20 concurrent connections, the draw endpoint handled **281.42 requests/s**. A single consumer processed about **86 messages/s**, and the queue peaked at **10,166 ready messages**. Subsequent experiments tracked HTTP latency, queue depth, drain time after traffic stopped, and consistency across the database, inventory, and queues.

| Problem | Diagnosis and change | Result within that experiment |
| --- | --- | --- |
| Finding unused orders became more expensive as order history grew | JDK Flight Recorder (JFR) stacks identified the query path. `EXPLAIN ANALYZE` helped verify a composite index on `(user_id, activity_id, order_state, id)`. | HTTP throughput rose from 233.66 to 292.81 requests/s. P99 latency fell from 276.43 to 113.67 ms. |
| Each publisher confirmation triggered a database update | MySQL Performance Schema revealed commit waits. The application now batches completion updates by database. | UPDATE statements per 1,000 completed tasks fell from 995.29 to 99.66. |
| Per-message commits held up prize delivery | Consumers received up to 5 messages at a time and grouped transactions by database. | Peak ready messages fell from 1,915 to 30. End-to-end throughput rose from 124.79 to 148.72 draws/s. |
| Physical reads surged as the dataset grew | The same application image ran against small and large datasets. The InnoDB buffer pool grew from 128 MiB to 2 GiB. A follow-up run found that 1 GiB was sufficient. | With 2 GiB, physical reads fell from 54,787 to 69. HTTP throughput rose from 148.13 to 343.96 requests/s. |

### Repeat runs from a fixed snapshot

An isolated campaign offered a single random points prize, ID `101`. Each run exercised order creation, the draw, prize delivery, and inventory updates. The snapshot contained **875,286 draw orders**.

- The application and MySQL containers each had 2 CPU cores and 4 GiB of memory. The application ran on JDK 17.
- MySQL used a 1 GiB buffer pool with `innodb_flush_log_at_trx_commit=1` and `sync_binlog=1`.
- Four prize consumers used a batch size and prefetch count of 5. Messages for the same database shared a transaction.

| Experiment | Result | Measurement |
| --- | --- | --- |
| Two independent restores of the same snapshot | **388.03 and 279.39 HTTP requests/s**, with P99 latencies of 106.05 and 217.02 ms respectively | Each group included two warm-up runs followed by three 30-second measured runs. The table reports medians. Shared-disk flush latency affected average commit times, which were 17.18 and 25.82 ms respectively. |
| Separate batch-size comparison | **319.13 completed draws/s** at a batch size of 5 | Median of four runs. For each run, the number of newly completed tasks was divided by the load duration plus queue drain time. Queue depth, dead letters, and inventory changes were checked separately. |

These figures describe the measured environment. The experiments used different baselines, so the improvements cannot be added together. See the [full benchmark log](docs/perf/performance-optimization-record.md) and [optimization case study](docs/perf/performance-optimization-case-study.md), both in Chinese.

## Local setup

### 1. Prepare the environment

Use JDK 17, Maven 3.8+, and an isolated development environment. The application starts with the [dev profile](big-market-app/src/main/resources/application-dev.yml) by default and listens on port `8091`.

| Dependency | Default address | Purpose |
| --- | --- | --- |
| MySQL 8.0 | `127.0.0.1:3306` | One campaign configuration database and two user databases |
| Redis | `127.0.0.1:16379` | Prize lookup tables, stock counts, and sets of pending inventory updates |
| RabbitMQ | `127.0.0.1:5672` | Prize delivery, check-in rewards, and successful points payment notifications |

The steps below assume you have an empty MySQL instance. The repository's [Docker Compose file](docs/dev-ops/docker-compose-environment.yml) exposes MySQL on host port `13306` and mounts the entire SQL directory, including legacy migrations, for automatic initialization. If you use it, adjust all three JDBC URLs and mount only the four scripts listed below so migrations cannot run before the tables exist. Provision RabbitMQ separately.

From the project root, use the [environment template](.env.example) to configure MySQL and RabbitMQ credentials. Keep any existing `.env` file. In Bash or Zsh, export the variables in the same terminal you will use to start the application.

```bash
cp -n .env.example .env
# On first use, edit .env with your local connection settings before continuing.
set -a
source ./.env
set +a
```

### 2. Initialize the databases and start the application

**Run these scripts only on an empty development instance.** They contain `DROP TABLE` statements that recreate tables with matching names. Start the MySQL client from the project root, connect to the instance, and run the scripts in order. The schema already includes `product_amount`, so skip the legacy migration for that column.

```sql
SOURCE docs/dev-ops/mysql/sql/big_market.sql
SOURCE docs/dev-ops/mysql/sql/big_market_01.sql
SOURCE docs/dev-ops/mysql/sql/big_market_02.sql
SOURCE docs/dev-ops/mysql/sql/mock_data.sql
```

Return to the terminal where you exported the environment variables. Build and start the application from the project root.

```bash
mvn -pl big-market-app -am clean package -DskipTests
java -jar big-market-app/target/big-market-app.jar --spring.profiles.active=dev
```

The development profile starts 2 prize consumers with batch reception and batch transactions disabled. To match the benchmark's consumer configuration, set `send-award-consumer-concurrency` to `4` under `app.config` and enable both `send-award-batch-enabled` and `send-award-transaction-batch-enabled`. The batch size and batch prefetch count both default to 5.

### 3. Try a draw

The [sample data](docs/dev-ops/mysql/sql/mock_data.sql) gives `mock_user_001` 20 entries in campaign `990001`, with limits of 10 per month and 5 per day. In another terminal, warm up the campaign, check the points balance, make a draw, and check the remaining entries and points.

```bash
base='http://127.0.0.1:8091/api/v1/raffle/activity'
request='{"userId":"mock_user_001","activityId":990001}'

curl -sS "$base/armory?activityId=990001"
curl -sS -X POST "$base/query_user_credit_account?userId=mock_user_001"
curl -sS -H 'Content-Type: application/json' -d "$request" "$base/draw"
curl -sS -H 'Content-Type: application/json' -d "$request" "$base/query_user_activity_account"
curl -sS -X POST "$base/query_user_credit_account?userId=mock_user_001"
```

The draw response should include `code = "0000"` and `data.awardId = 101`. After the first successful draw on fresh sample data, the activity account should show `data.totalCountSurplus = 19`. If the balance has not changed yet, repeat only the last query after a short wait. Calling `draw` again starts another draw.

You can also check the latest prize record in the sample user's database. For the random points prize, `award_state = 'completed'` means the transaction that credited the points has committed.

```sql
SELECT order_id, award_id, award_state, update_time
FROM big_market_01.user_award_record_001
WHERE user_id = 'mock_user_001' AND activity_id = 990001
ORDER BY id DESC
LIMIT 1;
```

## Code guide

| Module | Where to start |
| --- | --- |
| [big-market-api](big-market-api/) | Public service interfaces and request and response DTOs |
| [big-market-trigger](big-market-trigger/) | Start with the `draw` method in the [activity controller](big-market-trigger/src/main/java/com/hengyuss/trigger/http/IRaffleActivityController.java), then follow prize delivery in the [batch consumer](big-market-trigger/src/main/java/com/hengyuss/trigger/listener/SendAwardBatchCustomer.java). |
| [big-market-domain](big-market-domain/) | [Draw orders](big-market-domain/src/main/java/com/hengyuss/domain/activity/service/partake/AbstractRaffleActivityPartake.java), [draw strategies](big-market-domain/src/main/java/com/hengyuss/domain/strategy/service/AbstractRaffleStrategy.java), and [batched task completion](big-market-domain/src/main/java/com/hengyuss/domain/task/service/TaskCompletionBatcher.java) |
| [big-market-infrastructure](big-market-infrastructure/) | [Prize transactions](big-market-infrastructure/src/main/java/com/hengyuss/infrastructure/repository/AwardRepository.java), [publisher confirms](big-market-infrastructure/src/main/java/com/hengyuss/infrastructure/event/EventPublisher.java), Redis, and database access |
| [big-market-app](big-market-app/) | Spring Boot entry point, profiles, [MyBatis mappings](big-market-app/src/main/resources/mybatis/mapper/), and tests |
| [big-market-types](big-market-types/) | Response codes, exceptions, constants, and event definitions |
