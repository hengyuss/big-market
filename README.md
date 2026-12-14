# Big Market · 抽奖营销系统

**简体中文** · [English](README.en.md)

Big Market 实现了从**签到赚次数、参与抽奖、异步发奖到积分兑换抽奖次数**的业务流程。活动决定用户能抽几次，策略决定哪些奖品可以抽，发奖服务负责把中奖结果兑现到用户账户。

项目采用 DDD 分层设计，基于 Spring Boot 2.7、MyBatis、MySQL、Redis / Redisson 和 RabbitMQ 实现。默认以单个应用运行，HTTP 接口、消息消费者和定时任务可以独立配置。

[业务流程](#业务流程) · [技术设计](#技术设计) · [压测结果](#压测结果) · [本地运行](#本地运行) · [源码导航](#源码导航)

## 业务流程

以一次积分抽奖为例，用户在活动页看见中奖结果时，系统已经保存了中奖记录。积分由后台消费者异步入账，因此**抽奖成功、消息投递成功、积分到账**是三个不同的业务节点。

```mermaid
flowchart TD
    A[签到返利或积分兑换] --> B[增加活动可用次数]
    B --> C[发起抽奖]
    C --> D{有未使用的抽奖单吗}
    D -->|有| E[复用订单]
    D -->|无| F[扣减总、月、日额度并创建订单]
    E --> G[执行抽奖策略和奖品规则]
    F --> G
    G --> H[保存中奖记录和消息任务并核销订单]
    H --> I[提交后尝试发布发奖消息]
    I --> J[向用户返回抽奖结果]
    I -->|投递成功| K[RabbitMQ]
    I -->|失败或租约过期| L[定时任务重新认领并重试]
    L -->|重新投递成功| K
    K --> M[消费者更新中奖状态并增加积分]
    M --> N[事务提交后确认消费]
```

| 业务环节 | 关键规则 |
| --- | --- |
| 签到返利 | 用当天日期作为签到业务号，按返利配置生成订单。消费者根据活动 SKU 为用户增加抽奖额度。 |
| 活动参与 | 校验活动状态和起止时间。优先复用未使用的抽奖单，只有新建订单时才扣减总、月、日三个维度的额度。 |
| 策略抽奖 | 支持黑名单、按累计参与次数切换奖池、按当日抽奖次数解锁奖品，以及库存不足时发放兜底奖品。 |
| 积分发奖 | 依据奖品配置计算随机积分。中奖记录状态变更与积分入账在同一数据库事务内完成。 |
| 积分兑换 | 用户用积分购买活动 SKU。积分扣减成功后，消费者根据业务单号完成订单交付，增加对应的抽奖额度。 |

## 技术设计

### 规则如何配置

活动预热时，系统按中奖概率生成并打乱奖品查找表，抽奖时通过随机下标取得候选奖品。规则分两层执行。

- **责任链选择奖池。** 按策略配置装配黑名单、权重和默认抽奖节点。权重规则选择用户累计参与次数已达到的最高档位。
- **规则树判断候选奖品能否发放。** 例如初始化数据中的 `tree_lock_2` 要求当日抽奖次数达到 2 次。达到门槛后尝试扣减库存，未达门槛或库存不足时转到兜底节点。节点和分支由 [规则表](docs/dev-ops/mysql/sql/big_market.sql) 配置。

### 热门奖品如何扣库存

[Redis Lua 脚本](big-market-infrastructure/src/main/java/com/hengyuss/infrastructure/redis/RedissonService.java) 在一次原子操作中检查余量、扣减库存，再把奖品标识加入待同步集合。同一奖品在一个同步周期内被多次抽中，集合中只保留一份标识。

[库存同步任务](big-market-trigger/src/main/java/com/hengyuss/trigger/job/UpdateAwardStockJob.java) 批量认领标识，读取 Redis 最新余量并写回 MySQL。对于只扣减的库存，SQL 使用 `LEAST(数据库余量, 本次同步余量)`，防止较早的同步结果把库存调高。任务中断后可通过租约过期恢复。一次并发验证中，**80 次奖品库存扣减只触发了 2 轮 MySQL 同步**。

### 消息失败和重复投递如何处理

用户数据按 `userId` 路由到两个业务库，抽奖订单和中奖记录在每个库内各分 4 张表。系统在分库内组织本地事务，分别处理参与和中奖两个阶段。

1. **参与事务**将额度扣减和抽奖单创建一起提交。抽奖单未核销时，后续请求可以继续使用它。
2. **中奖事务**将中奖记录、初始状态为 `processing` 的本地消息任务和订单核销一起提交。事务提交后立即尝试发布消息，发布失败由后台任务退避重试。认领令牌用于阻止过期执行者覆盖新任务状态。
3. **发布确认**收到 RabbitMQ Publisher Confirm 且消息未被退回后，按分库批量更新任务状态。若消息已送达而状态尚未写回，租约恢复可能导致重复投递。
4. **消费幂等**按用户和订单将中奖记录从 `create` 条件更新为 `completed`。只有首次更新成功才增加积分。批事务模式下，同库消息共享事务，提交后逐条 ACK。整批重试耗尽后降级为逐条处理，仍失败的消息进入死信队列。

排查“抽中了但积分还没到”时，先看 `task.state` 判断发布进度，再看 `send_award` 队列和 `send_award_dlq` 死信，最后核对 `user_award_record.award_state` 和积分账户。**`task.state = 'completed'` 仅表示消息发布已确认。**

### 为什么要调整过期任务的清理方式

压测中，任务完成操作按主键更新，过期清理却按状态范围更新。InnoDB 死锁日志显示，两条路径在主键记录和二级索引间隙上互相等待。[清理逻辑](big-market-app/src/main/resources/mybatis/mapper/task_mapper.xml) 改为先查出一批过期任务 ID，再按主键更新，每次重新校验状态、租约和重试次数。这样既缩小了加锁范围，也避免把已被其他线程接管的任务误标为 `dead`。

## 压测结果

最初使用 20 个并发连接压测时，抽奖接口达到 **281.42 QPS**，单个消费者每秒只能处理约 **86 条**消息，待消费消息峰值达到 **10,166 条**。因此后续实验同时观察 HTTP 延迟、队列积压、停压后的排空时间和业务数据一致性。

| 观察到的问题 | 定位与改动 | 同一阶段的对照结果 |
| --- | --- | --- |
| 历史订单越多，查询未使用订单的成本越高 | 用 JFR 调用栈找到查询路径，经 `EXPLAIN ANALYZE` 验证后增加 `(user_id, activity_id, order_state, id)` 联合索引 | HTTP QPS 从 233.66 升至 292.81，P99 从 276.43 ms 降至 113.67 ms |
| 每次消息确认都触发一次数据库更新 | 用 Performance Schema 分析提交等待，改为按分库批量回写任务完成状态 | 每完成 1,000 条任务，UPDATE 从 995.29 次降至 99.66 次 |
| 逐条发奖频繁提交，队列持续积压 | 每批最多接收 5 条消息，按分库合并事务 | 待消费峰值从 1,915 条降至 30 条，端到端吞吐从 124.79 升至 148.72 次/秒 |
| 数据增长后物理读激增 | 对比相同镜像下的大小数据集，将 Buffer Pool 从 128 MiB 调至 2 GiB，再验证 1 GiB 已足够 | 2 GiB 组物理读从 54,787 降至 69，HTTP QPS 从 148.13 升至 343.96 |

### 固定快照复测

压测使用只配置随机积分奖品 `101` 的隔离活动，覆盖下单、抽奖、发奖和库存回写。快照包含 **875,286 条抽奖订单**。应用和 MySQL 容器各分配 2 核 CPU、4 GiB 内存，应用使用 JDK 17，MySQL Buffer Pool 为 1 GiB，`innodb_flush_log_at_trx_commit` 和 `sync_binlog` 均为 1。发奖使用 4 个消费者，批大小和 prefetch 均为 5，开启同库批事务。

| 实验 | 结果 | 统计口径 |
| --- | --- | --- |
| 两次独立恢复同一快照 | HTTP 吞吐分别为 **388.03 和 279.39 QPS**，P99 分别为 106.05 和 217.02 ms | 每组预热 2 轮，再取 3 轮 30 秒正式测试的中位数。两组平均提交延迟分别为 17.18 和 25.82 ms，受共享磁盘刷盘延迟影响 |
| 另一次批大小对照实验 | 批大小为 5 时，端到端吞吐中位数为 **319.13 次/秒** | 取 4 轮中位数。每轮用新增已完成任务数除以加压时间与停压后排空时间之和，并核对队列、死信及库存变化 |

这些数据描述特定实验环境。各阶段的对照组不同，提升比例不能累加。详见[完整压测记录](docs/perf/performance-optimization-record.md)和[优化过程与结论](docs/perf/performance-optimization-case-study.md)。

## 本地运行

### 1. 准备环境

建议使用 JDK 17、Maven 3.8+ 和独立的本地开发环境。应用默认启用 [dev 配置](big-market-app/src/main/resources/application-dev.yml)，监听 `8091` 端口。

| 依赖 | 应用默认连接地址 | 用途 |
| --- | --- | --- |
| MySQL 8.0 | `127.0.0.1:3306` | 活动配置库和两个用户业务库 |
| Redis | `127.0.0.1:16379` | 奖池查找表、库存和待同步集合 |
| RabbitMQ | `127.0.0.1:5672` | 发奖、签到返利、积分支付成功通知 |

下面的步骤以自行准备的空白 MySQL 实例为例。仓库里的 [环境 Compose](docs/dev-ops/docker-compose-environment.yml) 将 MySQL 映射到宿主机的 `13306`，且会把包含旧库迁移脚本的整个 SQL 目录挂载到自动初始化目录。若使用该文件，请先调整三个 JDBC URL 的端口，并仅挂载下文列出的四份初始化脚本，避免旧库迁移先于建表执行。RabbitMQ 需要单独准备。

在项目根目录参考 [环境变量模板](.env.example) 配置 MySQL 和 RabbitMQ 凭据。已有 `.env` 时保留原文件。以 Bash 或 Zsh 为例，填写好本地配置后将变量导出到启动应用的终端。

```bash
cp -n .env.example .env
# 首次使用时先编辑 .env，填写本地连接信息
set -a
source ./.env
set +a
```

### 2. 初始化数据库并启动

**仅在空白开发实例执行。** 基础脚本包含 `DROP TABLE`，会重建同名表。用 MySQL 客户端从项目根目录连接实例，按以下顺序执行。新库已包含 `product_amount` 字段，无需额外执行旧库迁移脚本。

```sql
SOURCE docs/dev-ops/mysql/sql/big_market.sql
SOURCE docs/dev-ops/mysql/sql/big_market_01.sql
SOURCE docs/dev-ops/mysql/sql/big_market_02.sql
SOURCE docs/dev-ops/mysql/sql/mock_data.sql
```

回到已导出环境变量的终端，从项目根目录打包并启动应用。

```bash
mvn -pl big-market-app -am clean package -DskipTests
java -jar big-market-app/target/big-market-app.jar --spring.profiles.active=dev
```

开发环境默认使用 2 个发奖消费者，关闭批接收和同库批事务。复现压测配置时，需将 `app.config` 下的 `send-award-consumer-concurrency` 设为 `4`，同时开启 `send-award-batch-enabled` 和 `send-award-transaction-batch-enabled`。批大小和批接收 prefetch 的默认值均为 5。

### 3. 体验一次抽奖

[联调数据](docs/dev-ops/mysql/sql/mock_data.sql) 为 `mock_user_001` 准备了活动 `990001` 的参与额度，初始总额度 20 次、每月 10 次、每日 5 次。另开终端，先预热活动，再查询余额、抽奖并核对余额变化。

```bash
base='http://127.0.0.1:8091/api/v1/raffle/activity'
request='{"userId":"mock_user_001","activityId":990001}'

curl -sS "$base/armory?activityId=990001"
curl -sS -X POST "$base/query_user_credit_account?userId=mock_user_001"
curl -sS -H 'Content-Type: application/json' -d "$request" "$base/draw"
curl -sS -H 'Content-Type: application/json' -d "$request" "$base/query_user_activity_account"
curl -sS -X POST "$base/query_user_credit_account?userId=mock_user_001"
```

抽奖响应应包含 `code = "0000"` 和 `data.awardId = 101`。全新联调数据首次成功抽奖后，账户查询应返回 `data.totalCountSurplus = 19`。若积分暂未变化，稍后重复最后一条查询即可，重复调用 `draw` 会发起新一次抽奖。

也可以在示例用户所在的分库中检查最新一笔中奖记录。对于随机积分奖品，`award_state` 变为 `completed` 表示发奖事务已提交。

```sql
SELECT order_id, award_id, award_state, update_time
FROM big_market_01.user_award_record_001
WHERE user_id = 'mock_user_001' AND activity_id = 990001
ORDER BY id DESC
LIMIT 1;
```

## 源码导航

| 模块 | 职责与阅读入口 |
| --- | --- |
| [big-market-api](big-market-api/) | 对外服务接口和请求、响应 DTO |
| [big-market-trigger](big-market-trigger/) | 从 [抽奖入口](big-market-trigger/src/main/java/com/hengyuss/trigger/http/IRaffleActivityController.java) 的 `draw` 方法开始，沿调用顺序阅读，再看 [批量发奖消费者](big-market-trigger/src/main/java/com/hengyuss/trigger/listener/SendAwardBatchCustomer.java) |
| [big-market-domain](big-market-domain/) | [参与订单](big-market-domain/src/main/java/com/hengyuss/domain/activity/service/partake/AbstractRaffleActivityPartake.java)、[抽奖策略](big-market-domain/src/main/java/com/hengyuss/domain/strategy/service/AbstractRaffleStrategy.java)、[任务完成批处理](big-market-domain/src/main/java/com/hengyuss/domain/task/service/TaskCompletionBatcher.java) |
| [big-market-infrastructure](big-market-infrastructure/) | [中奖与发奖事务](big-market-infrastructure/src/main/java/com/hengyuss/infrastructure/repository/AwardRepository.java)、[消息发布确认](big-market-infrastructure/src/main/java/com/hengyuss/infrastructure/event/EventPublisher.java)、Redis 与数据库访问 |
| [big-market-app](big-market-app/) | Spring Boot 启动入口、环境配置、[MyBatis 映射](big-market-app/src/main/resources/mybatis/mapper/) 和测试 |
| [big-market-types](big-market-types/) | 响应码、异常、常量与事件定义 |
