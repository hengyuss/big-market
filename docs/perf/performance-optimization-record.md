# Big Market 抽奖链路性能优化与压测记录

> 本文用于持续记录 Big Market 项目在固定资源条件下，如何定位瓶颈、修改业务模型、验证数据一致性，并通过阶梯压测逐步提高 QPS。

> 面向复盘和求职面试的结项版本见：[Big Market 性能优化项目结项与面试案例](./performance-optimization-case-study.md)。本文保留完整实验过程、原始数字和反证，结项版本负责说明主线与边界。

## 1. 实验目标

本轮工作的目标不是单纯得到一个更高的 QPS 数字，而是在提高吞吐量的同时保证：

1. 用户抽奖次数只扣减一次；
2. Redis 奖品库存与成功抽奖次数一致；
3. MySQL 奖品库存最终追平 Redis；
4. 本地消息任务能够可靠投递到 RabbitMQ；
5. 发奖消费者能够完成消费，不能出现无法恢复的静默丢单；
6. 应用、MySQL、Redis 和 RabbitMQ 不出现不可控积压。

本次观测的完整链路为：

```text
HTTP 抽奖请求
  -> 活动账户次数扣减
  -> 抽奖策略执行
  -> Redis 奖品库存扣减
  -> 抽奖订单和中奖记录落库
  -> task 本地消息表
  -> RabbitMQ
  -> 发奖消费者
  -> 奖品库存异步回写 MySQL
```

因此，“接口返回成功”只是其中一个观测点，不能单独代表整个业务链路健康。

## 2. 固定实验环境

### 2.1 应用容器

应用使用 `docs/dev-ops/docker-compose-perf.yml` 启动，主要限制如下：

| 项目 | 配置 |
| --- | --- |
| 容器 | `big-market-perf` |
| CPU 配额 | 2 核 |
| 内存限制 | 4 GiB |
| Swap | 禁止使用 |
| JVM 堆 | `-Xms2g -Xmx2g` |
| GC | G1 |
| JVM 可见 CPU | `-XX:ActiveProcessorCount=2` |
| 最大元空间 | 384 MiB |
| 最大直接内存 | 512 MiB |
| 服务端口 | 8091 |

容器的 cpuset 包含 4 个逻辑 CPU，但通过 CPU quota 将总 CPU 时间限制为 2 核。

需要注意：`docker stats` 通常将一个核心记为 `100%`，所以该容器的理论上限约为 `200%`。看到应用 CPU 为 `90%`，表示大约使用了 0.9 个核心，而不是已经使用了两核配额的 90%。

### 2.2 基础设施

MySQL、Redis、RabbitMQ、应用和压测工具运行在同一台宿主机上。因此本实验适合学习瓶颈传播、比较代码优化前后的变化，但结果不能直接等价为生产机器容量。

### 2.3 隔离压测数据

压测数据由 `docs/perf/prepare-isolated-raffle.sql` 创建：

| 项目 | 值 |
| --- | --- |
| activityId | 980001 |
| strategyId | 980001 |
| sku | 98001 |
| 用户 | `perf980-000000` ～ `perf980-000999` |
| 每个用户次数 | 1000 |
| 奖品 | 只包含 awardId=101 |
| 中奖概率 | 100% |
| 初始奖品库存 | 200000 |

使用隔离活动的原因是排除随机奖品、未实现发奖器、首次开户等额外变量，让每一次成功请求都应该稳定地产生一次库存扣减、一次订单和一次发奖任务。

## 3. 已完成的核心优化：奖品库存回写模型二

### 3.1 原模型的问题

原模型中，每次抽奖成功都会向 Redis 队列追加一个只包含 `strategyId + awardId` 的元素，定时任务每次取出一个元素并执行一次 MySQL 库存更新。

```text
一次抽奖成功 -> 一个队列元素 -> 一次 MySQL UPDATE
```

如果同一个热门奖品短时间成功扣减 10000 次，就可能产生 10000 个重复队列元素和大量针对同一行的数据库更新。这会造成：

- Redis 队列积压；
- MySQL 热行频繁更新；
- 数据库连接长时间被占用；
- 后续 MQ、连接池和 Tomcat 线程发生级联拥塞。

### 3.2 新模型

新模型不再记录“发生了多少次扣减事件”，而是记录“哪个奖品库存已经变脏”。同一个 `strategyId + awardId` 在 Redis Set 中只保留一个成员。

```text
多次抽奖成功
  -> Redis 原子扣减库存
  -> SADD 同一个 dirty member
  -> 定时任务认领 dirty member
  -> 读取 Redis 最新绝对库存
  -> 一次性回写 MySQL
```

实现包含以下状态：

- `ready/dirty set`：等待同步的奖品；
- `processing owner hash`：记录任务当前由哪个实例认领；
- `processing deadline zset`：记录认领租约到期时间；
- `retry count hash`：记录连续失败次数；
- `dead set`：保存超过最大重试次数的毒任务；
- 人工重放：修复根因后将死信成员重新送回 ready。

同步成功后执行 ACK，清理 owner、deadline、retry 等协议状态。实例宕机或 ACK 失败时，任务可以在租约过期后重新被认领。

### 3.3 重复执行为什么安全

回写的不是“再减 1”，而是 Redis 中的最新绝对库存值。MySQL 更新使用单调收敛语义：

```sql
award_count_surplus = LEAST(award_count_surplus, target_stock)
```

因此：

- 同一个任务重复执行不会重复扣减；
- 较旧任务不能把 MySQL 库存覆盖为更大的值；
- MySQL 库存只会向 Redis 最新库存方向单调收敛。

## 4. 优化后的功能验证

在正式压测前，先执行了 80 次并发抽奖，验证两阶段协议能否闭环。

### 4.1 验证结果

| 指标 | 结果 |
| --- | ---: |
| 发起请求 | 80 |
| HTTP 200 | 80 |
| 业务码 `0000` | 80 |
| awardId=101 | 80 |
| Redis 库存 | 199918 -> 199838 |
| MySQL 最终库存 | 199838 |
| 用户总/日/月次数减少 | 80 |
| 库存同步成功轮数 | 2 |
| ready/owner/deadline/retry/dead 最终数量 | 全部为 0 |

80 次库存扣减只触发了 2 轮 MySQL 同步。这证明同一个奖品的脏标记能够合并，数据库写入次数不再与抽奖次数线性增长。

这里证明的是“回写模型减少数据库写放大”，还不能直接证明端到端 QPS 提升了多少。QPS 收益需要通过相同环境、相同数据和相同流量模型的对照压测继续验证。

## 5. 压测工具与流量模型

使用：

```text
wrk + docs/perf/wrk-draw.lua
```

Lua 脚本负责：

- 在 1000 个隔离用户之间轮转；
- 固定请求活动 980001；
- 校验 HTTP 状态；
- 校验业务码是否为 `0000`；
- 校验奖品是否为 101。

`wrk` 是闭环压测模型：一个连接收到上一次响应后，才继续发送下一次请求。在单连接、无人工延迟时：

```text
QPS ≈ 1 / 平均响应时间
```

之前带 `200ms` 人工延迟得到的约 `4 QPS` 是限速后的冒烟结果，不能与无延迟压测结果直接比较。

## 6. 阶梯压测第一档：c1 单连接基准

### 6.1 压测条件

| 项目 | 值 |
| --- | --- |
| 日期 | 2026-11-30 |
| wrk 线程 | 1 |
| 并发连接 | 1 |
| 持续时间 | 30 秒 |
| 请求超时 | 3 秒 |
| 人工延迟 | 0ms |
| 应用资源 | 2C4G |

执行命令：

```bash
wrk \
  -t1 \
  -c1 \
  -d30s \
  --timeout 3s \
  --latency \
  -s docs/perf/wrk-draw.lua \
  http://127.0.0.1:8091 \
  -- 1 0
```

压测期间使用以下命令观察各组件资源：

```bash
docker stats \
  big-market-perf \
  big-market-redis \
  lab_mysql \
  rabbitmq
```

压测结束后继续检查：

1. Redis 和 MySQL 奖品库存是否一致；
2. 用户总、日、月次数的减少量；
3. 两个分库 task 状态及数量；
4. RabbitMQ `send_award` 是否排空；
5. 应用是否出现连接池超时、OOM、线程拒绝等错误。

### 6.2 wrk 结果

```text
Latency Avg       34.76ms
Latency P50       33.91ms
Latency P75       35.75ms
Latency P90       38.16ms
Latency P99       56.81ms
Latency Max       91.86ms
Requests/sec      28.72
完成响应           862
HTTP状态异常       0
业务码异常         0
非101奖品          0
```

应用容器 CPU 峰值约为 `90%`，即大约 0.9 个核心。日志没有发现：

- `Connection is not available`；
- `RejectedExecution`；
- `OutOfMemory`；
- 奖品库存同步失败；
- 其他业务异常。

平均延迟与吞吐量可以相互验证：

```text
1 / 0.03476 ≈ 28.77 QPS
```

与 wrk 测得的 `28.72 QPS` 基本一致。

### 6.3 业务一致性结果

| 指标 | 压测前 | 压测后 | 变化 |
| --- | ---: | ---: | ---: |
| Redis 奖品库存 | 199838 | 198975 | -863 |
| MySQL 奖品库存 | 199838 | 198975 | -863 |
| 用户总次数汇总 | 999838 | 998975 | -863 |
| 用户日次数汇总 | 999838 | 998975 | -863 |
| 用户月次数汇总 | 999838 | 998975 | -863 |

本轮产生的 task：

| 分片 | 状态 | 数量 |
| --- | --- | ---: |
| db01 | completed | 434 |
| db02 | completed | 429 |
| 合计 | completed | 863 |

RabbitMQ `send_award` 最终状态：

```text
messages_ready=0
messages_unacknowledged=0
consumers=1
```

因此本轮服务端实际提交数为：

```text
434 + 429 = 863
```

它与 Redis 库存、MySQL 库存和用户次数的变化量完全一致。

### 6.4 为什么发出、响应和提交数量不同

wrk 的统计为：

```text
发出请求：864
收到响应：862
服务端实际提交：863
```

压测到达 30 秒时，仍有请求处于在途状态。wrk 停止统计不等于服务端撤销请求，其中一个未被 wrk 记录响应的请求已经在服务端提交，另一个没有完成业务提交。

因此满足：

```text
已确认成功数 862 <= 实际提交数 863 <= 发出请求数 864
```

这不是重复扣减，而是客户端统计窗口与服务端事务提交窗口不完全重合。企业压测中不能只使用压测工具的响应数核对数据，必须同时查询服务端业务状态。

### 6.5 第一档结论

在 2C4G 应用限制下，`c1` 无人工延迟的稳定基准约为：

```text
28.72 QPS，P99=56.81ms，业务错误=0
```

同时满足：

- 活动账户扣减正确；
- Redis 奖品库存扣减正确；
- MySQL 奖品库存最终一致；
- task 数量与实际提交数一致；
- RabbitMQ 发奖队列最终排空；
- 没有遗留库存同步协议状态。

这只能称为“单连接基准”，不能称为系统最大 QPS。下一步需要逐级增加并发，观察吞吐扩展效率和资源饱和点。

## 7. 后续阶梯压测计划

计划依次测试：

```text
c1 -> c5 -> c10 -> c20 -> c40 -> c80
```

每一级只改变并发数，保持活动、用户、应用资源和脚本逻辑不变。达到停止条件后不再盲目加压，而是先定位瓶颈。

### 7.1 结果汇总表

| 并发 | 时长 | QPS | Avg | P99 | HTTP错误 | 业务错误 | 应用CPU峰值 | MySQL CPU峰值 | MQ峰值积压 | 排空时间 | 结论 |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 1 | 30s | 28.72 | 34.76ms | 56.81ms | 0 | 0 | 90% | 待补充 | 0（最终） | 已排空 | 健康基准 |
| 5 | 45s | 84.42 | 47.38ms | 76.20ms | 0 | 0 | 未记录 | 65% | 未采到峰值，最终为0 | 已排空 | 正确闭环，扩展效率58.8% |
| 10 | 45s | 162.72 | 61.46ms | 103.44ms | 0 | 0 | 117.76% | 122.41% | 采样鉴权失败，最终为0 | 已排空 | 正确闭环，c5到c10增量扩展良好 |
| 20 | 45s | 281.42 | 71.05ms | 112.92ms | 0 | 0 | 166.94% | 160.06% | 10166 | 约2分钟，最大投递延迟139.6s | HTTP健康，但端到端不可持续 |
| 20（2个发奖消费者） | 45s | 233.04 | 105.25ms | 997.57ms | 0 | 0 | 197.39% | 172.71% | 6641 | 最大投递延迟43.8s | 发奖延迟改善，但与HTTP争抢CPU |
| 20（2消费者、关闭逐消息INFO） | 45s | 233.66 | 89.47ms | 276.43ms | 0 | 0 | 196.65% | 149.60% | 6733 | 已排空 | 吞吐未改善，长尾明显下降 |
| 40 | 待定 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 |
| 80 | 待定 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 | 待测 |

### 7.2 扩展效率

以 c1 为基准，c5 在完全线性扩展时的理论吞吐为：

```text
5 * 28.72 = 143.6 QPS
```

扩展效率计算方式：

```text
扩展效率 = 实际 QPS / (c1 QPS * 并发倍数)
```

吞吐不再随并发近似增长，或者延迟开始陡升时，说明系统已经接近某个共享资源的排队点。

### 7.3 c5 压测结果

c5 使用 2 个 wrk 线程、5 个并发连接、0ms 人工延迟，持续 45 秒：

```text
Requests/sec      84.42
Latency Avg       47.38ms
Latency P50       46.26ms
Latency P90       55.79ms
Latency P99       76.20ms
Latency Max       184.18ms
HTTP状态异常       0
业务码异常         0
非101奖品          0
```

与 c1 相比：

```text
吞吐倍数 = 84.42 / 28.72 = 2.94
线性扩展目标 = 28.72 * 5 = 143.6 QPS
扩展效率 = 84.42 / 143.6 = 58.8%
平均延迟增长 = 36.3%
P99延迟增长 = 34.1%
```

并发提高 5 倍后，吞吐只提高 2.94 倍，说明已经出现共享资源竞争或排队，但延迟尚未陡升，且没有业务错误。MySQL CPU 峰值约为 `65%`，应用 CPU 峰值本轮没有记录，因此当前证据不足以直接判定瓶颈在 MySQL 或应用。

本轮客户端和服务端统计为：

```text
wrk发出请求       3807
wrk收到响应       3802
db01 completed    1890
db02 completed    1916
服务端实际提交     3806
```

压测结束时存在在途请求，因此满足：

```text
3802 <= 3806 <= 3807
```

最终一致性检查：

| 指标 | 压测前 | 压测后 | 变化 |
| --- | ---: | ---: | ---: |
| Redis 奖品库存 | 198975 | 195169 | -3806 |
| MySQL 奖品库存 | 198975 | 195169 | -3806 |
| 用户总次数汇总 | 998975 | 995169 | -3806 |
| 用户日次数汇总 | 998975 | 995169 | -3806 |
| 用户月次数汇总 | 998975 | 995169 | -3806 |

RabbitMQ `send_award` 最终 `ready=0、unacked=0`，本轮所有 3806 个 task 均为 `completed`。`send_award_dlq` 压测前后均为 7，没有新增死信。

本轮只在压测结束后查询 RabbitMQ，因此“最终为 0”不能证明压测期间从未发生瞬时积压。进入 c10 前需要增加周期采样，记录应用 CPU、MySQL 活跃线程以及 RabbitMQ 队列峰值。

### 7.4 c10 压测结果

c10 保持 2 个 wrk 线程、45 秒持续时间和 0ms 人工延迟，只将并发连接从 5 提高到 10：

```text
Requests/sec      162.72
Latency Avg       61.46ms
Latency P50       60.49ms
Latency P90       73.50ms
Latency P99       103.44ms
Latency Max       181.65ms
HTTP状态异常       0
业务码异常         0
非101奖品          0
```

扩展情况：

```text
c5到c10吞吐倍数 = 162.72 / 84.42 = 1.93
c5到c10增量扩展效率 = 1.93 / 2 = 96.4%
相对c1的总扩展效率 = 162.72 / (28.72 * 10) = 56.7%
```

从 c5 到 c10，并发翻倍后吞吐提高 1.93 倍，增量扩展良好；但相对 c1 的总扩展仍不是线性的。平均延迟从 47.38ms 增加至 61.46ms，P99 从 76.20ms 增加至 103.44ms，尚未发生数量级恶化。

资源采样结果：

| 指标 | 观测值 |
| --- | ---: |
| 应用 CPU 峰值 | 117.76% |
| MySQL CPU 峰值 | 122.41% |
| Redis CPU 峰值 | 约 5.33% |
| RabbitMQ CPU 峰值 | 约 26.50% |
| MySQL Threads_running | 6～13，峰值13 |
| MySQL Threads_connected | 峰值69 |
| 应用内存 | 约1.72～1.76GiB，未持续失控增长 |

应用的 2 核配额上限约为 200%，因此应用 CPU 尚未耗尽。MySQL CPU 已超过一个核心，`Threads_running` 在压力期间保持较高水平，MySQL 是下一档需要重点观察的潜在瓶颈。

HTTP 流量停止后，应用 CPU 很快下降到约 15%，但 MySQL CPU 仍短暂保持约 30%～38%，`Threads_running` 保持 2～3。这说明同步 HTTP 请求结束后，task 发布、MQ 消费和库存回写等异步链路仍在继续处理尾部工作。连接数保持在约 59～65 不能单独认定为连接泄漏，因为 HikariCP 会维持最小空闲连接。

业务闭环：

```text
wrk发出请求       7339
wrk收到响应       7328
db01 completed    3636
db02 completed    3702
服务端实际提交     7338
```

最终一致性检查：

| 指标 | 压测前 | 压测后 | 变化 |
| --- | ---: | ---: | ---: |
| Redis 奖品库存 | 195169 | 187831 | -7338 |
| MySQL 奖品库存 | 195169 | 187831 | -7338 |
| 用户总次数汇总 | 995169 | 987831 | -7338 |
| 用户日次数汇总 | 995169 | 987831 | -7338 |
| 用户月次数汇总 | 995169 | 987831 | -7338 |

所有 7338 个 task 最终均为 `completed`，RabbitMQ `send_award` 最终为 `ready=0、unacked=0、consumers=1`，DLQ 仍为 7，没有新增。

本轮 RabbitMQ 周期采样错误地使用了 `admin:admin`，管理 API 返回 HTTP 401，因此日志中的 `ready=null` 不是队列为 0，而是观测失败。使用项目开发配置中的正确 RabbitMQ 凭据后，管理 API 返回 HTTP 200。下一档必须先验证监控接口有效，避免把“没有数据”误判成“没有积压”。

### 7.5 c20 压测结果：发现端到端容量拐点

c20 保持其他条件不变，只把并发连接从 10 增加到 20：

```text
Requests/sec      281.42
Latency Avg       71.05ms
Latency P50       69.45ms
Latency P90       86.87ms
Latency P99       112.92ms
Latency Max       196.29ms
HTTP状态异常       0
业务码异常         0
非101奖品          0
```

扩展情况：

```text
c10到c20吞吐倍数 = 281.42 / 162.72 = 1.73
c10到c20增量扩展效率 = 1.73 / 2 = 86.5%
相对c1的总扩展效率 = 281.42 / (28.72 * 20) = 49.0%
```

从 HTTP 视角看，c20 仍然健康：没有错误，平均延迟和 P99 只是温和增长。但 RabbitMQ 监控揭示了完全不同的业务事实：

```text
send_award ready峰值     10166
send_award unacked       1
send_award consumers     1
停止HTTP流量后仍持续排空
最终恢复到ready=0        是
```

资源峰值：

| 指标 | 观测值 |
| --- | ---: |
| 应用 CPU | 166.94% |
| MySQL CPU | 160.06% |
| MySQL Threads_running | 23 |
| MySQL Threads_connected | 77 |
| MySQL当前行锁等待 | 0 |
| Redis ops/sec | 约2895峰值 |
| Redis rejected_connections | 0 |
| Redis evicted_keys | 0 |

应用尚未持续耗尽2核CPU，Redis也没有连接拒绝或淘汰。MySQL活跃线程增加，但没有行锁等待。RabbitMQ自身CPU大部分时间约为8%～11%，因此万级积压不是Broker处理能力不足。

消费日志统计结果：

```text
单条消息平均处理耗时    11.61ms
处理耗时P50            10ms
处理耗时P95            19ms
处理耗时P99            24ms
处理耗时最大值          108ms
消息等待时间平均值      65.0s
消息等待时间P99         116.3s
消息等待时间最大值      139.6s
```

单消费者理论服务率为：

```text
1 / 0.01161 ≈ 86条/秒
```

它与 RabbitMQ 实际观测到的 `ack_rate≈86条/秒` 完全一致。与此同时，HTTP入口产生约281个成功请求/秒。因此到达速率远高于消费速率，积压必然增长：

```text
到达速率 λ ≈ 281条/秒
服务速率 μ ≈ 86条/秒
λ > μ -> 队列持续增长
```

代码层面也能解释这一结果：

1. `SendAwardCustomer` 的 `@RabbitListener` 未配置并发，默认只有一个消费者；
2. `spring.rabbitmq.listener.simple.prefetch=1`，Broker一次只交付一条未确认消息；
3. 每条消息需要解析、查询奖品类型，并在事务中更新中奖记录和积分账户；
4. 事务完成并返回后才会 ACK，所以上述流程被完全串行执行。

业务闭环：

```text
wrk发出请求       12693
wrk收到响应       12672
db01 completed    6298
db02 completed    6394
服务端实际提交     12692
```

最终一致性检查：

| 指标 | 压测前 | 压测后 | 变化 |
| --- | ---: | ---: | ---: |
| Redis 奖品库存 | 187831 | 175139 | -12692 |
| MySQL 奖品库存 | 187831 | 175139 | -12692 |
| 用户总次数汇总 | 987831 | 975139 | -12692 |
| 用户日次数汇总 | 987831 | 975139 | -12692 |
| 用户月次数汇总 | 987831 | 975139 | -12692 |

所有12692个task最终均为`completed`，库存和账户数据一致，RabbitMQ最终也成功排空。这证明可靠性没有破坏，但发奖时效已经严重下降。

因此，281.42 QPS只能称为“HTTP接单吞吐”，不能称为“端到端可持续吞吐”。在修复消费能力之前停止继续测试c40，否则只会制造更大的已知积压，不能获得新的工程信息。

### 7.6 c20 对照实验：发奖消费者从1增加到2

为了只改变一个变量，通过 `@RabbitListener(concurrency=...)` 将 `send_award` 的消费者数从1固定提高到2，继续保持 `prefetch=1`。其他压测条件与上一轮c20完全一致。

RabbitMQ验证结果：

```text
consumers=2
unacked最大值=2
```

HTTP压测结果：

```text
Requests/sec      233.04
Latency Avg       105.25ms
Latency P50       74.22ms
Latency P90       128.01ms
Latency P99       997.57ms
Latency Max       1.86s
HTTP状态异常       0
业务码异常         0
非101奖品          0
```

与单消费者c20对比：

| 指标 | 1消费者 | 2消费者 | 变化 |
| --- | ---: | ---: | ---: |
| HTTP QPS | 281.42 | 233.04 | -17.2% |
| HTTP平均延迟 | 71.05ms | 105.25ms | +48.1% |
| HTTP P99 | 112.92ms | 997.57ms | 约8.8倍 |
| send_award峰值积压 | 10166 | 6641 | -34.7% |
| 消息平均等待 | 65.0s | 26.6s | -59.1% |
| 消息P99等待 | 116.3s | 43.6s | -62.5% |
| 消息最大等待 | 139.6s | 43.8s | -68.6% |
| 单条消费平均耗时 | 11.61ms | 15.29ms | +31.7% |

资源变化：

```text
应用CPU峰值       197.39%，接近2核硬上限
MySQL CPU峰值     172.71%
Threads_running   峰值24
行锁当前等待       偶发1
Rabbit ACK速率     压测中约100/s，停压后最高约158/s
```

两个消费者显著降低了发奖积压和等待时间，说明提高消费者并发确实有效。但它不是免费吞吐：消费者与HTTP请求运行在同一个2C4G进程中，共享CPU、数据库连接池和日志系统。应用CPU接近200%后，消费者抢占了HTTP所需的计算资源，导致接口QPS下降、P99出现近1秒长尾。

单条消费耗时从11.61ms增加到15.29ms，也说明两个消费者之间存在CPU、数据库或日志资源竞争。消费者数量翻倍，不会让总消费能力严格翻倍。

业务闭环：

```text
wrk发出请求       10516
wrk收到响应       10495
db01 completed    5217
db02 completed    5298
服务端实际提交     10515
```

最终一致性检查：

| 指标 | 压测前 | 压测后 | 变化 |
| --- | ---: | ---: | ---: |
| Redis 奖品库存 | 175139 | 164624 | -10515 |
| MySQL 奖品库存 | 175139 | 164624 | -10515 |
| 用户总次数汇总 | 975139 | 964624 | -10515 |
| 用户日次数汇总 | 975139 | 964624 | -10515 |
| 用户月次数汇总 | 975139 | 964624 | -10515 |

所有10515个task最终均为`completed`，队列最终排空，可靠性和最终一致性没有被破坏。

该实验说明下一步不能继续盲目增加到3或4个消费者。当前瓶颈已经从“单消费者串行”转移为“同一应用内HTTP与MQ消费者争抢2核CPU”。应先定位消费者CPU开销，或者将HTTP入口和MQ消费工作负载进行资源隔离，再决定消费者并发。

### 7.7 关闭逐消息INFO日志的A/B实验

代码检查发现 `SendAwardCustomer` 每条消息至少打印“开始消费”和“消费结束”两条INFO日志。文件Appender虽然使用异步队列，但控制台Appender是同步输出，并由Docker继续采集。为了验证日志是否是CPU饱和根因，仅将该类日志级别改为WARN，保持2个消费者、c20和其他条件不变。

实验对比：

| 指标 | 逐消息INFO开启 | 逐消息INFO关闭 | 变化 |
| --- | ---: | ---: | ---: |
| HTTP QPS | 233.04 | 233.66 | +0.27% |
| HTTP平均延迟 | 105.25ms | 89.47ms | -15.0% |
| HTTP P99 | 997.57ms | 276.43ms | -72.3% |
| HTTP最大延迟 | 1.86s | 861.99ms | -53.7% |
| 应用CPU峰值 | 197.39% | 196.65% | 基本不变 |
| MySQL CPU峰值 | 172.71% | 149.60% | 本轮较低，但需多轮确认 |
| send_award峰值积压 | 6641 | 6733 | 基本不变 |
| 停压后ACK速率 | 约158/s | 约153/s | 基本不变 |

结果说明：

1. QPS、应用CPU、队列峰值和ACK速率基本不变，逐消息INFO日志不是吞吐瓶颈；
2. P99和最大延迟显著下降，说明同步控制台日志会放大请求长尾和调度抖动；
3. 单次实验的长尾可能受系统噪声影响，若要形成严格性能结论还应重复多轮并比较中位数；
4. 生产环境不应依赖每条成功消息的INFO日志做监控，应使用指标、采样日志或链路追踪；异常日志仍应完整保留。

业务闭环：

```text
wrk发出请求       10545
wrk收到响应       10524
db01 completed    5234
db02 completed    5310
服务端实际提交     10544
```

最终一致性：

| 指标 | 压测前 | 压测后 | 变化 |
| --- | ---: | ---: | ---: |
| Redis 奖品库存 | 164624 | 154080 | -10544 |
| MySQL 奖品库存 | 164624 | 154080 | -10544 |
| 用户总次数汇总 | 964624 | 954080 | -10544 |
| 用户日次数汇总 | 964624 | 954080 | -10544 |
| 用户月次数汇总 | 964624 | 954080 | -10544 |

所有task最终为`completed`，RabbitMQ最终排空。本轮证明日志治理可以改善长尾，但不能解决HTTP与MQ消费者在2核进程内的资源竞争。

### 7.8 JFR分析：CPU主要消耗在HTTP抽奖路径的重复查询和对象组装

在2消费者、关闭逐消息INFO日志的c20场景下，通过Java Flight Recorder录制120秒。JFR包含1559条执行采样、16943条对象分配采样、31731条SocketRead事件和25次垃圾回收。

`GCPhaseParallel`数量较多不等于发生了30059次GC，它统计的是GC内部并行阶段事件。实际垃圾回收只有25次，GC不是本轮首先需要优化的根因。

高负载窗口约为`15:10:20～15:11:05`。按线程类型汇总执行采样：

| 线程类型 | 样本数 | 占比 |
| --- | ---: | ---: |
| Tomcat HTTP请求线程 | 1085 | 约81.0% |
| Redisson线程 | 114 | 约8.5% |
| RabbitMQ消费者 | 84 | 约6.3% |
| 其他 | 56 | 约4.2% |

这说明消费者增加到2是触发CPU饱和的最后一部分，但主要CPU仍然消耗在HTTP抽奖请求路径，而不是RabbitMQ消费者本身。

项目代码热点栈包括：

```text
StrategyRepository.queryRuleTreeVOByTreeId             131
ActivityRepository.saveCreatePartakeOrderAggregate     123
AwardRepository.saveUserAwardRecord事务                106
StrategyRepository.queryStrategyEntityByStrategyId      55
ActivityRepository.queryActivityAccountDayByUserId      48
ActivityRepository.queryRaffleActivityAccountByUserId   46
TaskRepository.claimTask                                 44
ActivityRepository.queryNoUsedRaffleOrder               41
ActivityRepository.queryActivityAccountMonthByUserId    39
TaskRepository.completeClaimedTask                       36
StrategyRepository.queryStrategyStrategyRuleModelVo      29
AwardRepository.saveGiveOutPrizesAggregate事务           27
```

其中规则配置查询尤其值得关注。当前每次抽奖都会：

1. 查询策略本身，获取责任链规则；
2. 查询中奖奖品对应的规则树标识；
3. 根据treeId分别查询规则树、树节点和节点连线；
4. 使用Stream、HashMap和VO重新组装整棵规则树；
5. 再创建决策树执行引擎处理规则。

这些数据属于低频变化的策略配置，但当前被当作请求级动态数据重复加载。

JFR栈顶热点包括`HashMap.getNode/putVal`、字符串hash和构建、MyBatis反射、MySQL PreparedStatement等。对象分配采样的主要对象包括字节数组、`java.lang.reflect.Method`、String、Class数组、HashMap节点和StringBuilder，与重复SQL映射、反射和规则树组装相吻合。

容器限流事件也证明2核配额已真正耗尽。在高负载30秒区间内，容器累计获得约59.6 CPU秒，接近`30秒 * 2核`的理论上限，同时累计CPU throttled time增加约38.1秒。大量可运行线程拿不到CPU时间，是HTTP P99出现长尾的重要原因。

JFR结论：

1. 暂时不继续增加消费者；
2. 暂时不优先调整GC；
3. 优先缓存策略、奖品规则模型和规则树等静态配置；
4. 缓存后用相同c20场景重新录制JFR并比较CPU、分配、QPS、P99和MQ积压；
5. 活动账户、订单和发奖事务属于正确性关键动态数据，不能像静态规则配置一样直接缓存替代。

### 7.9 用户未使用抽奖单查询增加联合索引

JFR热点和火焰图显示，HTTP抽奖路径会频繁执行“按用户、活动和订单状态查询最近一条未使用订单”的SQL。原索引只能使用`(user_id, activity_id)`定位候选集合，随后还需要检查`order_state`并按`id desc`取第一条。在压测数据中，代表性查询实际扫描约50行：

```text
旧索引：(user_id, activity_id)
实际扫描行数：约50
EXPLAIN ANALYZE实际耗时：约0.138ms
```

在8张`user_raffle_order_xxx`分表增加覆盖查询条件和排序方向的联合索引：

```sql
create index idx_user_activity_state_id
    on user_raffle_order_xxx(user_id, activity_id, order_state, id);
```

增加索引后的代表性执行计划：

```text
Index lookup using idx_user_activity_state_id
(user_id='perf980-000000', activity_id=980001, order_state='create')
(reverse)
actual time=0.0201ms
rows=0
```

这使MySQL能够直接定位`user_id + activity_id + order_state`对应的索引区间，并从索引尾部反向读取第一条记录，不再读取同一用户活动下的历史已使用订单。

### 7.10 联合索引后的三轮c20重复实验

为了避免用单轮最好成绩形成结论，固定以下条件连续执行三轮：

```text
wrk线程             2
并发连接            20
持续时间            45s
超时                3s
send_award消费者    2
prefetch            1
逐消息INFO日志      关闭
应用容器限制         2C4G
```

每轮开始前要求`send_award ready=0、unacked=0、consumers=2`；压测完成后等待主队列完全排空，再核对Redis库存、MySQL库存、用户账户汇总、task状态和DLQ增量。

三轮结果：

| 指标 | 索引前基线 | 第1轮 | 第2轮 | 第3轮 | 索引后三轮中位数 | 中位数变化 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| QPS | 233.66 | 309.10 | 292.81 | 292.41 | 292.81 | +25.3% |
| 平均延迟 | 89.47ms | 64.66ms | 68.23ms | 68.35ms | 68.23ms | -23.7% |
| P50 | 74.52ms | 61.92ms | 63.35ms | 63.31ms | 63.31ms | -15.0% |
| P90 | 126.96ms | 80.17ms | 95.20ms | 95.87ms | 95.20ms | -25.0% |
| P99 | 276.43ms | 112.10ms | 117.21ms | 113.67ms | 113.67ms | -58.9% |
| 最大延迟 | 861.99ms | 164.30ms | 173.27ms | 157.94ms | 164.30ms | -80.9% |

第2轮和第3轮QPS仅相差0.14%，结果具有较好的可重复性。资源中位数对比：

| 指标 | 索引前基线 | 索引后三轮中位数 | 变化 |
| --- | ---: | ---: | ---: |
| 应用CPU峰值 | 196.65% | 114.05% | -42.0% |
| MySQL CPU峰值 | 149.60% | 127.81% | -14.6% |
| MySQL Threads_running峰值 | 24 | 24 | 不变 |
| send_award峰值积压 | 6733 | 8759 | +30.1% |

HTTP吞吐提高后，两个消费者的服务能力没有同步提升，因此队列峰值反而增加。它不否定索引对HTTP路径的优化效果，但说明瓶颈已经进一步转移到异步消费链路；HTTP QPS仍然不能直接当作端到端可持续吞吐。

业务闭环：

```text
三轮Redis库存总变化       -40329
三轮MySQL账户汇总总变化   -40329
三轮completed task总数     40329
HTTP状态异常               0
业务码异常                 0
非101奖品                  0
最终send_award ready        0
最终send_award unacked      0
```

因此，联合索引带来的HTTP性能收益可以确认；但异步正确性验收发现了1条新增死信，不能仅凭接口错误为0就宣告整条链路完全健康。

### 7.11 task完成死锁、重复投递和分表路由缺陷

实验前`send_award_dlq=8`，实验后为9。新增死信对应：

```text
userId     perf980-000111
orderId    228274309386
messageId  91870919417
taskId     38431
```

时间线：

| 时间 | 事件 |
| --- | --- |
| 18:11:09.990 | 抽奖成功，创建订单、中奖记录和MQ task |
| 18:11:10.020 | task第一次认领，attempt=1，消息发布并收到Confirm |
| 18:11:10.146 | task从processing更新为completed时发生MySQL死锁 |
| 18:11:45.010 | 30秒租约过期后再次认领，attempt=2 |
| 18:11:45.012 | 相同messageId再次发布 |
| 18:11:45.021 | task成功更新为completed |
| 18:11:57 | 第一份消息完成发奖，中奖记录状态为completed |
| 18:12:20～18:12:22 | 重复消息连续三次查询`user_award_record_null`失败 |
| 18:12:22.706 | 重试耗尽，消息进入`send_award_dlq` |

InnoDB保存的最近一次死锁报告确认，参与者是：

```text
事务1：按task主键和owner_token把task 38431更新为completed
事务2：批量把租约过期且attempt_count>=3的processing任务更新为dead
冲突索引：idx_task_lease(state, lease_until, id)
MySQL回滚：事务1
```

事务1修改`state`和`lease_until`，需要删除旧的`idx_task_lease`二级索引项并插入新索引项；事务2使用同一索引执行范围扫描和批量更新。在默认REPEATABLE READ隔离级别下，范围更新会取得记录锁和next-key/gap lock。死锁报告显示，事务1持有索引记录A并等待B之前的插入意向锁，事务2持有B并等待A，形成循环等待：

```text
事务1：持有A -> 等待B
事务2：持有B -> 等待A
```

死锁报告中的锁标记可以进一步还原间隙锁的形成过程。`idx_task_lease`中的两条实际记录为：

```text
B：heap no 594，id十六进制0x961e，即task 38430
A：heap no 597，id十六进制0x961f，即task 38431
```

设B前一条索引记录为P，则B前面的间隙为`G=(P,B)`：

```text
P -------- 间隙G -------- B(task 38430) -------- A(task 38431)
```

事务2持有B上的`lock_mode X`，报告没有出现`locks rec but not gap`，因此它是覆盖`(P,B]`的X next-key lock，即同时锁住间隙G和记录B。这个锁由`state='processing' and lease_until<now()`范围UPDATE在REPEATABLE READ下自动产生，用来阻止其他事务向已扫描范围插入幻影记录。

事务1持有A上的`lock_mode X locks rec but not gap`，这是只覆盖记录A的X记录锁。由于事务1把`state`从processing改为completed并把`lease_until`置空，`idx_task_lease`索引键发生变化，InnoDB需要向新位置插入二级索引项。死锁报告显示新索引项需要插入B前面的间隙G，因此事务1申请`locks gap before rec insert intention`；插入意向锁与事务2覆盖G的next-key lock冲突，事务1等待事务2。

事务2继续扫描并确定范围边界时又申请A上的X锁，但A已经被事务1以`rec but not gap`方式锁住，因此事务2等待事务1。锁等待图为：

```text
事务1持有：REC_X(A)
事务1等待：INSERT_INTENTION(G)

事务2持有：NEXT_KEY_X(B) = GAP_X(G) + REC_X(B)
事务2等待：REC_X(A)

事务1等待事务2释放G，事务2等待事务1释放A，形成死锁。
```

这里真正冲突的不是两个普通gap lock。InnoDB的纯gap lock主要用于禁止插入，不同事务的纯gap lock甚至可能共存；本次第一条冲突边是“事务2的next-key lock所包含的gap部分”与“事务1的insert intention”，第二条冲突边是双方对记录A的X锁。

`attempt_count`不在`idx_task_lease`中，因此事务2需要沿`state + lease_until`范围扫描并回表判断，锁范围大于最终真正更新的行。即使事务2逻辑上不准备把task 38431改成dead，它的索引范围锁和事务1的二级索引维护仍可能冲突。

消息已经得到RabbitMQ Confirm，但task完成更新被回滚。`TaskService`此时不能把任务写成fail，因为Broker中已经有一份消息，所以保持processing等待租约恢复。租约过期后再次发布，形成符合at-least-once语义的重复消息。

重复消息本应由发奖幂等逻辑拦截：

```text
update award_state create -> completed影响1行：首次发奖，增加积分
update影响0行：查询已有记录；若为completed则幂等返回
```

但`AwardRepository`外层先手工`doRouter(userId)`，内部`updateAwardRecordCompletedState()`又带`@DBRouter`。路由切面在方法返回时无条件`clear()`，将外层ThreadLocal路由一起清除；紧接着调用的`queryByOrderId()`没有`@DBRouter`。分表插件把基础表名与空的表后缀拼接，最终生成：

```sql
select ...
from user_award_record_null
where user_id = ? and order_id = ?;
```

消息中的`userId`并不为null；为null的是路由ThreadLocal中的表后缀。事务已经绑定到`big_market_02`连接，所以最终错误表名为`big_market_02.user_award_record_null`。

本次订单最终为`used`、中奖记录为`completed`、task为`completed/attempt_count=2`，没有少发或重复增加积分。新增DLQ属于“首次业务已经成功，但重复消息没有被正确幂等确认”。不过该问题仍必须修复，因为MQ至少一次投递天然允许重复，不能依赖“不要发生死锁”来保证消费者只执行一次。

后续修复优先级：

1. 统一发奖事务的路由边界，禁止混用外层手工路由、内层`@DBRouter`和无注解DAO；路由切面需要支持嵌套恢复，或让所有分表DAO调用自行正确路由。
2. `completeClaimedTask()`按主键和owner_token执行，遇到死锁时先进行有限、短间隔重试，减少不必要的租约恢复和重复发布。
3. 将`markExpiredExhaustedTasksDead()`改为小批量选主键后更新，必要时使用`SKIP LOCKED`，避免大范围UPDATE与实时task完成更新争抢同一二级索引范围。
4. 压测验收必须增加“DLQ增量为0”，并读取应用实际文件日志。此前脚本仅检查`docker logs`而得到`errors=0`，但应用ERROR写入挂载的`log_error.log`，这是一次监控口径假阴性。

本轮已完成两个最小修复，当前状态为“JDK 17编译通过，待重复压测验证”：

1. 给`IUserAwardRecordDao.queryByOrderId()`增加`@DBRouter(key = "userId")`，使重复消息的幂等查询不再依赖外层已被清除的ThreadLocal路由，避免生成`user_award_record_null`。
2. `TaskService.completePublishedTask()`只对`completeClaimedTask()`的瞬时锁异常进行最多3次、间隔10ms的本地重试。RabbitMQ发布不在重试范围内，因此不会因该机制重复发送消息；返回行数为0或非锁异常也不会被盲目重试。

若3次锁重试仍全部失败，任务仍保持`processing`并交给既有租约恢复机制，因此本次修复没有改变原有at-least-once保障。后续验收需同时确认：锁冲突日志可见、重试后`completeAttempt>1`能成功、无`user_award_record_null`、DLQ增量为0。

### 7.12 最小修复后的三轮c20验证

2026-12-01使用JDK 17重新打包，覆盖`big-market-app:perf-2c4g`镜像并仅重建应用容器。压测前`send_award ready=0、unacked=0、consumers=2`，`send_award_dlq=9`。

固定使用`-t2 -c20 -d45s --timeout 3s`连续执行三轮：

| 指标 | 第1轮（冷启动） | 第2轮（稳态） | 第3轮（稳态） |
| --- | ---: | ---: | ---: |
| QPS | 205.23 | 285.77 | 281.44 |
| 平均延迟 | 105.90ms | 69.94ms | 70.99ms |
| P50 | 89.75ms | 67.39ms | 69.68ms |
| P90 | 150.78ms | 86.72ms | 85.74ms |
| P99 | 503.02ms | 122.36ms | 111.87ms |
| 最大延迟 | 1.29s | 172.22ms | 192.49ms |
| HTTP状态异常 | 0 | 0 | 0 |
| 业务码异常 | 0 | 0 | 0 |
| 非101奖品 | 0 | 0 | 0 |
| Redis库存变化 | -9261 | -12889 | -12693 |
| completed task变化 | +9261 | +12889 | +12693 |
| DLQ增量 | 0 | 0 | 0 |

第1轮紧跟容器重启，同时存在JIT预热和启动时JFR录制，因此不用它与历史稳态性能直接比较。第2轮与第3轮QPS相差1.5%，分别为历史联合索引后中位数292.81 QPS的97.6%和96.1%；P99仍处于相同数量级。

三轮合计：

```text
Redis库存总变化       -34843
completed task总变化 +34843
最终send_award ready          0
最终send_award unacked        0
send_award_dlq               9 -> 9
user_award_record_null错误   0
锁重试耗尽                    0
```

本轮没有自然触发新的InnoDB死锁，因此`completeAttempt=2/3`分支没有在真实死锁中被观察到；这不能单独证明死锁根因已消失，只能证明新增重试没有破坏正常路径。

为验证原死信的幂等分支，使用`ack_requeue_true`读取并保留DLQ原消息，然后只把`messageId=91870919417、userId=perf980-000111、orderId=228274309386`的副本投递到`send_award`。验证结果：

```text
消费日志        重复发奖消息已幂等拦截
奖品记录状态    completed，update_time未改变
积分余额          6000.99 -> 6000.99
send_award        ready=0、unacked=0
send_award_dlq    9 -> 9
```

这证明`queryByOrderId()`能够根据`userId`重新建立分库分表路由，原来的`user_award_record_null`问题已被复现验证覆盖，且重复消息没有重复增加积分。

### 7.13 下一个性能优化点的定位过程

本次不是从代码中猜测索引，而是按“资源时间线 -> SQL摘要 -> 扫描与修改行数 -> 表结构 -> 优化优先级”逐层缩小范围。

#### 7.13.1 先判断瓶颈属于哪个组件

稳态c20期间的代表性资源数据为：

```text
应用CPU       约105%～117%
MySQL CPU      约125%～146%
Redis CPU      约3%
RabbitMQ CPU   约8%～10%
```

应用2核配额的CPU上限约为200%，而MySQL CPU高于应用；Redis和RabbitMQ Broker没有接近资源上限。同时压测中`send_award`峰值积压约8300条，HTTP停止后MySQL仍继续工作。因此下一步优先检查MySQL，而不是先调整Redis、RabbitMQ或HTTP线程数。

#### 7.13.2 使用performance_schema查找高频和高总成本SQL

读取两个分库的语句摘要：

```sql
select
    schema_name,
    digest_text,
    count_star,
    sum_timer_wait / 1000000000000 as total_seconds,
    avg_timer_wait / 1000000000 as avg_ms,
    sum_rows_examined,
    sum_rows_affected
from performance_schema.events_statements_summary_by_digest
where schema_name in ('big_market_01', 'big_market_02')
  and digest_text is not null
order by sum_timer_wait desc
limit 25;
```

`events_statements_summary_by_digest`是MySQL启动以来的累计摘要，不能直接当作单轮压测的精确数据；但它适合发现长期重复的放大效应。后续A/B对照应使用每轮前后快照差值，或在隔离环境清空摘要后重新采集。

发现积分更新SQL的摘要数据为：

| 分库 | 执行次数 | 累计检查行数 | 实际修改行数 | 平均耗时 |
| --- | ---: | ---: | ---: | ---: |
| db01 | 63583 | 31791500 | 63583 | 2.258ms |
| db02 | 64597 | 32815276 | 64597 | 2.319ms |

其SQL形式为：

```sql
update user_credit_account
set total_amount = total_amount + ?,
    available_amount = available_amount + ?,
    update_time = now()
where user_id = ?;
```

用累计检查行数除以执行次数：

```text
db01：31791500 / 63583 ≈ 500行/次
db02：32815276 / 64597 ≈ 508行/次
```

每次最终只修改1行，却平均检查约500行。“高频 + `rows_examined`远大于`rows_affected`”是一个典型信号：MySQL为了找到少量目标行，扫描了过多记录。

#### 7.13.3 用表结构验证假设

继续检查：

```sql
show create table big_market_01.user_credit_account;
show index from big_market_01.user_credit_account;
select count(*) from big_market_01.user_credit_account;

show create table big_market_02.user_credit_account;
show index from big_market_02.user_credit_account;
select count(*) from big_market_02.user_credit_account;
```

实际结果：

```text
db01：500行，仅有PRIMARY KEY(id)
db02：508行，仅有PRIMARY KEY(id)
user_id没有索引
```

表行数与每次平均检查行数几乎完全一致，证明`where user_id=?`的积分更新实际上基本是全表扫描。

业务语义要求一个用户只有一个积分账户，所以在选择唯一索引前先检查历史重复数据。两库的检查结果都为0个重复`user_id`，且分别是500行/500个不同用户、508行/508个不同用户。因此下一个候选优化是：

```sql
alter table big_market_01.user_credit_account
    add unique key uq_user_id (user_id);

alter table big_market_02.user_credit_account
    add unique key uq_user_id (user_id);
```

唯一索引既能把预期定位范围从约500行降为1行，也能从数据库层保证“一个用户一个积分账户”。

#### 7.13.4 为什么没有直接改耗时排名第一的COMMIT

SQL摘要中`COMMIT`累计耗时最高，平均约11ms；task的认领和完成UPDATE也平均约12ms。它们是真实的后续瓶颈，但降低这部分成本通常需要批处理、合并事务或改变消息确认边界，会牵涉宕机恢复、重复投递和数据可靠性。

性能优化不应机械地“先改排名第一”，而应综合评估证据、收益、改动范围、正确性风险和可验证性。`user_id`索引的证据明确、改动小、风险低，所以优先级高于事务批处理。

#### 7.13.5 下一轮A/B验收标准

增加索引后仍使用同样的三轮c20条件，对比：

1. `UPDATE user_credit_account`的每次检查行数是否从约500降为1；
2. MySQL CPU和`Threads_running`峰值是否降低；
3. `send_award`峰值积压和停压后排空时间是否降低；
4. HTTP QPS、平均延迟和P99是否改善；
5. Redis库存、completed task和积分变化是否仍闭环；
6. `send_award_dlq`增量是否仍为0。

只有这些指标同时满足，才能确认索引优化带来了有效且没有破坏正确性的收益。

#### 7.13.6 积分账户唯一索引的A/B结果

确认两库没有重复`user_id`后，在`big_market_01.user_credit_account`和`big_market_02.user_credit_account`上增加：

```sql
unique key uq_user_id (user_id)
```

实际用户`perf980-000111`位于db02，增加索引后的执行计划为：

```text
type          const
possible_keys uq_user_id
key           uq_user_id
rows          1
Extra         Using index
```

使用压测前后`performance_schema.events_statements_summary_by_digest`快照差值，而不是直接使用MySQL启动以来的累计值。三轮c20期间的积分更新差值为：

| 分库 | 执行增量 | 检查行增量 | 平均检查行数 | 索引前平均检查行数 | 索引后平均耗时 | 索引前平均耗时 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| db01 | 18518 | 18725 | 1.011 | 约500 | 0.157ms | 2.258ms |
| db02 | 18815 | 19016 | 1.011 | 约508 | 0.159ms | 2.319ms |

每次检查行数从约500/508降到1.011，降幅约99.8%；平均耗时分别降低约93.0%和93.1%。这直接证明索引命中并消除了积分更新的全表扫描。

索引后三轮c20结果：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 中位数 |
| --- | ---: | ---: | ---: | ---: |
| QPS | 283.09 | 278.11 | 277.76 | 278.11 |
| 平均延迟 | 70.87ms | 71.92ms | 71.87ms | 71.87ms |
| P99 | 118.63ms | 120.78ms | 117.71ms | 118.63ms |
| HTTP状态异常 | 0 | 0 | 0 | 0 |
| 业务码异常 | 0 | 0 | 0 | 0 |

数据闭环：

```text
压测前Redis库存       71739
压测后Redis库存       33899
库存总变化              -37840
db01 completed task        18783
db02 completed task        19057
completed task总增量      37840
send_award最终             ready=0、unacked=0
send_award_dlq             9 -> 9
路由错误/锁重试耗尽        0
```

积分UPDATE本身的成本已大幅降低，但HTTP QPS中位数没有上升；与索引前紧邻的两轮稳态值285.77和281.44 QPS相比，属于同一波动区间，甚至略低。这说明该SQL是真实的低效点，但它位于RabbitMQ发奖消费路径，不是当前HTTP抽奖吞吐的主导瓶颈。

队列峰值采样从索引前约8330降到本轮观测的约7300，且三轮均能排空；这与消费SQL变快的方向一致，但受采样间隔和单轮流量差异影响，不将它当作精确收益比例。

为了判断消费端的实际处理能力，进一步用“本轮生成并最终完成的task数 / 从施压开始到`send_award`完全归零的时间”计算端到端异步完成速率：

| 场景 | completed task | 施压开始 | 队列归零 | 总时间 | 端到端完成速率 |
| --- | ---: | --- | --- | ---: | ---: |
| 索引前相邻稳态轮 | 12889 | 11:16:18 | 11:18:10 | 112s | 115.1 task/s |
| 索引后第1轮 | 12770 | 11:38:07 | 11:39:40 | 93s | 137.3 task/s |
| 索引后第2轮 | 12542 | 11:40:14 | 11:41:46 | 92s | 136.3 task/s |
| 索引后第3轮 | 12528 | 11:41:59 | 11:43:29 | 90s | 139.2 task/s |

索引后三轮中位数约为137.3 task/s，相比可复核的索引前相邻轮115.1 task/s，观测提升约19.3%。结合积分UPDATE平均耗时降低约93%、队列峰值下降且最终排空，可以判断消费端处理能力存在明确提升。

但这个19.3%是“task查询/认领/发布 + RabbitMQ投递 + 发奖消费 + task完成”整条异步链路的端到端完成速率，不是单独Rabbit Listener的精确ACK速率；而且索引前只有一轮时间口径完全可复核，所以应将它表述为观测提升，而不是严格的3对3基准结论。单条SQL加速93%只能消除它在整条链路中占用的部分时间，task认领/完成UPDATE、COMMIT、其他发奖SQL和业务逻辑仍然存在，因此整体吞吐不会同比提升93%。

因此本轮结论是：

1. 保留`uq_user_id`，因为它消除了可量化的全表扫描，并补充了业务唯一性约束；
2. 不宣称该索引提升了HTTP QPS，因为A/B数据不支持这个结论；
3. 下一步需要把HTTP施压窗口和停压后队列排空窗口分开采集SQL摘要，从而区分同步抽奖SQL与异步task/发奖SQL的成本；
4. 若目标是HTTP QPS，下一个优化点应从同步事务路径继续定位；若目标是端到端持续吞吐，则task认领/完成产生的大量UPDATE和COMMIT是更明确的后续候选。

#### 7.13.7 分窗确认下一个HTTP瓶颈：即时派发中的两次持久化提交

为了避免把HTTP同步路径和停压后的RabbitMQ消费混在一起，本轮把SQL统计拆成两个互斥窗口：

1. 窗口A：清空`performance_schema.events_statements_summary_by_digest`后执行45秒c20压测；
2. HTTP结束时立即保存窗口A摘要，再次清空SQL摘要；
3. 窗口B：不再发送HTTP请求，只等待`send_award`从`ready=4157`排空到0；
4. 队列归零后保存窗口B摘要。

本轮HTTP结果：

```text
Requests/sec          298.38
平均延迟               67.16ms
P99                   110.40ms
收到响应               13436
HTTP/业务/奖品异常      0
```

窗口B中，增加唯一索引后的积分UPDATE平均只有约0.12～0.16ms；发奖记录状态UPDATE约0.19～0.24ms。队列从4157条在约24秒内排空，说明消费端单条业务SQL已经不是当前HTTP QPS的主导因素。

窗口A中累计耗时最高的语句是：

| 语句 | 分库 | 执行次数 | 平均耗时 |
| --- | --- | ---: | ---: |
| `COMMIT` | db01 | 17829 | 12.4420ms |
| `COMMIT` | db02 | 18079 | 12.4769ms |
| task认领UPDATE | db01 | 6650 | 12.9065ms |
| task认领UPDATE | db02 | 6769 | 12.8391ms |
| task完成UPDATE | db01 | 6616 | 13.0158ms |
| task完成UPDATE | db02 | 6731 | 12.9170ms |

两库task认领共13419次、task完成共13347次，与本轮13436个HTTP响应非常接近。与此同时，抽奖同步业务中的账户查询、额度UPDATE、订单查询和INSERT大多只有约0.08～0.24ms。由此排除“又有一条明显缺索引的同步SQL”这个假设，把问题缩小到事务提交成本和提交次数。

继续沿代码调用链核对：

```text
IRaffleActivityController.draw
  -> AwardService.saveUserAwardRecord
    -> AwardRepository.saveUserAwardRecord
      -> 中奖记录 + task + 订单状态的业务事务
      -> taskService.processTask（事务提交后仍在当前HTTP线程同步执行）
        -> claimTask：一次自动提交UPDATE
        -> RabbitMQ publish并等待Confirm
        -> completeClaimedTask：一次自动提交UPDATE
```

`claimTask`和`completeClaimedTask`没有包在显式事务中，因此每条语句各自都是一个自动提交事务。它们使用主键定位，检查行数约1，不是扫描慢；其约12.9ms平均耗时主要包含提交持久化等待。

测试MySQL的相关配置为：

```text
innodb_flush_log_at_trx_commit = 1
sync_binlog                    = 1
log_bin                        = ON
binlog_format                  = ROW
innodb_doublewrite             = ON
```

这是一组偏数据安全的持久化配置。事务提交需要保证InnoDB redo日志落盘，并同步binlog；在当前Docker磁盘环境中，一次提交约需要7～13ms。task认领和完成在HTTP调用链中顺序执行，所以仅这两次自动提交就可能给一次请求增加约26ms等待，并产生额外的MySQL竞争。

定位方法可以总结为：

```text
先按时间窗口隔离同步/异步流量
  -> 按总耗时和平均耗时找SQL类别
  -> 用rows_examined判断是不是扫描问题
  -> 用执行次数和请求数判断是否每请求必经
  -> 回到代码确认线程与事务边界
  -> 最后检查数据库持久化配置解释提交耗时
```

当前结论不是“关闭刷盘”。把`innodb_flush_log_at_trx_commit`改为2或把`sync_binlog`改为0可能让实验数字变好，但会改变故障时的数据丢失边界，不能当作等价的业务优化。下一个代码优化候选应是减少即时派发路径上的独立提交次数，同时保留task的宕机恢复、RabbitMQ Confirm和至少一次投递语义；修改前必须先设计并验证状态机，不能简单删除认领或完成步骤。

#### 7.13.8 临时2/0实验：确认提交持久化是HTTP吞吐主瓶颈

为了验证上一节的因果假设，在其他条件不变的情况下，仅临时修改压测MySQL的全局持久化策略：

```text
innodb_flush_log_at_trx_commit：1 -> 2
sync_binlog：1 -> 0
```

执行一轮c20/45s后立即恢复为`1/1`并复核。`2/0`只用于压测诊断，不作为生产配置建议。

与紧邻的`1/1`同条件分窗基线对比：

| 指标 | `1/1`基线 | 临时`2/0` | 变化 |
| --- | ---: | ---: | ---: |
| QPS | 298.38 | 431.06 | +44.5% |
| 平均延迟 | 67.16ms | 46.96ms | -30.1% |
| P50 | 未单列 | 31.85ms | - |
| P99 | 110.40ms | 104.10ms | -5.7% |
| 最大延迟 | 272.72ms | 296.50ms | +8.7% |
| 收到响应 | 13436 | 19407 | +44.4% |
| HTTP/业务/奖品异常 | 0 | 0 | 不变 |

task自动提交UPDATE的平均耗时也同步下降：

| SQL | 分库 | `1/1`平均耗时 | `2/0`实验平均耗时 | 降幅 |
| --- | --- | ---: | ---: | ---: |
| task认领 | db01 | 12.9065ms | 2.5519ms | 约80.2% |
| task认领 | db02 | 12.8391ms | 2.8068ms | 约78.1% |
| task完成 | db01 | 13.0158ms | 2.6626ms | 约79.5% |
| task完成 | db02 | 12.9170ms | 2.6571ms | 约79.4% |

task认领和完成发生在HTTP请求返回前，因此这组变化能直接解释平均延迟下降和QPS上升。实验没有改变SQL、索引、Java代码、并发数或数据规模，只降低了提交时等待稳定存储的成本，所以它为“事务持久化等待是当前HTTP吞吐主瓶颈”提供了强因果证据，而不只是相关性。

数据闭环：

```text
压测前Redis库存             20443
压测后Redis库存              1016
库存变化                   -19427
db01 completed task增量       9633
db02 completed task增量       9794
completed task总增量         19427
send_award最终               ready=0、unacked=0
send_award_dlq               9 -> 9
MySQL最终配置                1/1
```

库存变化与completed task增量完全一致。压测期间`send_award`采样峰值约10051，高于`1/1`基线的4157，原因是HTTP生产速率从约298 QPS提高到431 QPS，已经明显超过两个消费者的持续处理速率；停压后队列仍能排空。这说明降低提交等待提高了同步生产能力，但没有自动消除异步消费端的容量差距。

资源侧也发生了瓶颈转移：应用CPU约140%，MySQL CPU一度接近两核上限约198%，而不是继续大量等待刷盘。性能优化的常见规律是，移除一个等待瓶颈后，CPU或下游容量会成为新的上限。

本轮还在13:54:45捕获到一次task死锁，不能因数据最终闭环而忽略。死锁双方为：

```text
事务1：http线程完成task
UPDATE task
SET state='completed', owner_token=null, lease_until=null, ...
WHERE id=97636 AND state='processing' AND owner_token=...

事务2：定时任务清理重试耗尽的过期task
UPDATE task
SET state='dead', owner_token=null, lease_until=null, ...
WHERE state='processing'
  AND lease_until < current_timestamp(3)
  AND attempt_count >= 3
```

两条语句都会修改`idx_task_lease(state, lease_until, id)`中的索引项：

1. 事务1持有目标task旧索引记录的X记录锁；更新`state/lease_until`时还需要在二级索引中删除旧项并插入新项，因此继续申请插入意向锁；
2. 事务2沿`idx_task_lease`扫描过期的`processing`范围，持有该位置前的X间隙锁，同时等待事务1持有的记录锁；
3. 事务1等待事务2的间隙锁，事务2等待事务1的记录锁，形成闭环；
4. MySQL选择回滚事务2，即幂等的过期清理扫描。下一个5秒调度周期仍可再次执行，因此本轮没有造成任务丢失。

这次死锁不是`2/0`直接改变锁规则造成的；`2/0`提高了并发完成速率，使HTTP完成task与定时范围扫描更容易在同一个索引位置相遇，从而暴露了原有的锁顺序冲突。

因此实验结论分为两层：

1. 性能假设得到验证：正式优化方向应是减少即时派发路径中的独立持久化提交，而不是永久使用`2/0`；
2. 并发正确性出现新证据：在继续提高QPS前，需要让过期清理和单条task完成更少争用同一索引范围，或至少对幂等清理增加有界死锁重试。

#### 7.13.9 task过期清理死锁修复：无锁选ID后按主键更新

原清理SQL是一条范围UPDATE：

```sql
update task
set state = 'dead', ...
where state = 'processing'
  and lease_until < current_timestamp(3)
  and attempt_count >= 3;
```

执行计划显示`type=range`，当前统计信息下选择`idx_state`并出现`Using where; Using temporary`。压测死锁报告则显示实际冲突发生在`idx_task_lease(state, lease_until, id)`。两者不矛盾：EXPLAIN中的`key`只表示当前数据分布下的主要访问路径；UPDATE改变`state/lease_until`时仍然必须维护`idx_task_lease`。真正的锁冲突应以InnoDB死锁报告为准。

修复方案把它拆成两步：

```sql
-- 第一步：普通一致性读，不使用FOR UPDATE
select id
from task
where state = 'processing'
  and lease_until < current_timestamp(3)
  and attempt_count >= 3
order by lease_until, id
limit 100;

-- 第二步：逐个按主键条件更新
update task
set state = 'dead', ...
where id = ?
  and state = 'processing'
  and lease_until < current_timestamp(3)
  and attempt_count >= 3;
```

第二条SQL的执行计划为`key=PRIMARY、rows=1`。状态、租约和尝试次数必须再次检查，因为SELECT与UPDATE之间任务可能已被其他线程完成；此时UPDATE影响0行，不能把`completed`错误覆盖为`dead`。

实现位置：

- `ITaskDao`增加候选ID查询和单条条件更新；
- `task_mapper.xml`增加对应SELECT和主键UPDATE，并删除旧范围UPDATE；
- `TaskRepository`每轮最多查询100个候选ID，逐个更新并累加实际成功数；
- 整个循环不使用大事务，让每条记录锁在单条更新提交后立即释放。

逐条UPDATE在一次命中大量异常任务时会产生多次COMMIT，但该逻辑属于失败恢复路径。健康状态下候选数通常为0，此时只有普通SELECT，没有写日志刷盘；先选择最小锁范围保证并发正确性。若以后观测到每轮经常命中几十条以上，再根据数据改为每10～20个主键一批，而不是恢复范围UPDATE。

构建与定向验证：

```text
JDK 17 Maven package          BUILD SUCCESS
新镜像                        big-market-app:perf-2c4g
MySQL持久化配置               1/1
过期、attempt=3实验任务        processing -> dead
未来租约对照任务               保持processing
主键UPDATE                    执行1、检查1、影响1
Deadlock/扫描失败              0
```

随后在一轮c20/45s流量进行中插入第二批20条过期且重试耗尽的task，主动让清理调度与大量HTTP task完成并发。结果：

```text
并发实验任务                  20/20转为dead
日志转dead计数                count:20
候选SELECT累计                执行32、检查40
主键清理UPDATE累计            执行40、检查40、影响40
Deadlock                      0
扫描MQ任务分库失败             0
HTTP/业务/奖品异常             0
Redis库存                     50000 -> 41673，变化-8327
db01 completed task增量       4126
db02 completed task增量       4201
completed task总增量          8327
send_award最终                ready=0、unacked=0
send_award_dlq                9 -> 9
```

库存变化与completed task增量完全一致。两批共40条专用验证task在取证后已删除，残留0条。

该轮是应用容器重启后的首轮流量，包含JIT预热、连接池扩容和JFR启动，应用CPU约195%，QPS为184.45、平均延迟127.71ms、P99为920.85ms。因此本轮只用于死锁并发验证，不拿它与此前稳态QPS做性能回归结论。若要评价修复是否影响稳态吞吐，必须在相同热身条件下重复至少三轮。

三轮稳态回归使用正式持久化配置`innodb_flush_log_at_trx_commit=1`、`sync_binlog=1`，每轮固定`c20/45s`，并在下一轮开始前等待`send_award`排空。结果如下：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 中位数 |
|---|---:|---:|---:|---:|
| QPS | 269.35 | 262.01 | 259.74 | 262.01 |
| 平均延迟 | 74.17ms | 76.23ms | 77.02ms | 76.23ms |
| P50 | 71.52ms | 74.43ms | 75.30ms | 74.43ms |
| P99 | 136.96ms | 125.80ms | 120.65ms | 125.80ms |
| HTTP响应数 | 12129 | 11801 | 11696 | - |
| 业务异常 | 0 | 0 | 0 | - |
| 库存变化 | 12149 | 11821 | 11716 | - |
| completed task增量 | 12149 | 11821 | 11716 | - |

三轮合计库存从60000降到24314，变化35686；两个分库的`completed task`合计也增加35686，逐轮和总量都完全闭环。最终`send_award ready=0、unacked=0、consumers=2`，DLQ保持9不变。日志中没有Deadlock、MQ扫描失败、重试耗尽或新的ERROR/Exception。

资源与数据库证据：

```text
应用CPU峰值                     179.48%
MySQL CPU峰值                  171.90%
Redis CPU峰值                  6.29%
MySQL Threads_running峰值      24
InnoDB当前行锁等待峰值          0
send_award抽样最大ready         6982，停压后均能排空
候选清理SELECT                 每个分库101次，检查0行，平均约0.42ms
主键清理UPDATE                 0次（健康状态下没有过期任务）
旧范围清理UPDATE               0次
```

这组数据回答了“拆成逐条更新会不会产生很多COMMIT刷盘延迟”：只有真正查到过期且重试耗尽的异常任务时，才会执行逐条UPDATE并产生提交；本次健康压测中清理器只做了每5秒一次的普通一致性读，没有任何清理提交。两个分库合计202次查询，平均约0.42ms，对数分钟压测的开销可以忽略。逐条提交的成本被限制在失败恢复路径，换来的是不再用范围UPDATE持有大范围的记录锁和间隙锁。

当前QPS中位数262.01，比此前联合索引后的三轮中位数278.11低约5.8%，也低于单轮`1/1`对照的298.38。不能据此认定死锁修复造成回退，原因是：

1. 新清理逻辑在三轮中没有执行任何UPDATE或COMMIT；
2. 清理SELECT频率和总耗时极低；
3. 本轮task认领与完成UPDATE平均约13.9ms，较此前约12.9ms更慢；COMMIT平均约12.7ms，说明当前环境的持久化/数据库延迟本身发生了波动；
4. 应用与MySQL仍是主要资源消耗者，而Redis远未饱和。

因此本阶段的严谨结论是：死锁修复通过了并发正确性和三轮稳态稳定性验证，正常状态下额外开销可忽略；当前QPS仍主要受每次请求中的事务提交等待和同步数据库工作制约。若要严格量化修复前后的性能差异，需要在同一时刻、同一数据量下做旧实现与新实现A/B，但旧实现会重新引入已证实的死锁风险，不值得仅为追求一个QPS数字回滚线上候选方案。

#### 7.13.10 删除create中间状态：新task在业务事务内直接认领

上一节的SQL摘要显示，一条新task原来要经历：

```text
业务事务：INSERT task(state=create) -> COMMIT
即时派发：UPDATE task -> processing -> COMMIT
MQ Confirm：UPDATE task -> completed -> COMMIT
```

`claimTask`按主键更新，执行计划本身已经足够好，但其平均耗时约13.9ms，并且`2/0`实验已经证明同步持久化提交是HTTP路径的主要等待之一。因此继续给认领SQL加索引不能消除这次提交；真正的优化点是把“创建”和“首次认领”合并到已有业务事务中。

不考虑历史`create`数据后，状态机收敛为：

```text
processing -> completed
processing -> fail -> processing
processing -> dead
```

新流程为：

```text
业务事务：
  业务数据
  + INSERT task(
      state=processing,
      owner_token=当前实例唯一令牌,
      lease_until=数据库当前时间+租约,
      attempt_count=1)
  -> 一起COMMIT

事务提交后：
  直接发布MQ并等待Confirm
  -> UPDATE task -> completed
```

补偿扫描没有取消认领操作。它只查询到达重试时间的`fail`和租约过期的`processing`，然后继续使用CAS更新重新认领。这样正常路径少一次UPDATE和独立提交，故障路径仍然具备所有权隔离和租约恢复能力。

故障窗口分析：

1. 业务事务提交前宕机：业务数据和task一起回滚，不会出现孤立消息；
2. 业务事务提交后、发布前宕机：task保持`processing`，租约过期后由扫描任务重新认领；
3. MQ Confirm后、completed更新前宕机：task租约过期后可能再次发布，依赖已有消费者幂等保证至少一次投递安全；
4. 发布明确失败：当前owner把task转成`fail`并设置`next_retry_time`；
5. 达到最大尝试次数：任务最终进入`dead`。

实现同步修改了三个task生产入口：中奖记录、行为返利和积分交易。领域侧原先仅用于填充持久化字段的两个`TaskStateVO.create`枚举及实体状态字段已删除；task表`state`不再提供默认值，迫使所有写入方明确选择协议状态。两个分库初始化SQL同时补齐了`owner_token、lease_until、attempt_count、next_retry_time、last_error`以及ready/lease索引，避免新环境仍创建旧版task表。

构建与定向验证：

```text
JDK 17 Maven package                     BUILD SUCCESS
TaskServiceTest                          2/2通过
线上候选表state默认值                    NULL（NOT NULL列，无默认值）
单请求新task                             completed，attempt_count=1
单请求MQ任务认领成功日志                 0
短并发新task                             1527条全部completed
短并发claim UPDATE摘要                   0
Deadlock/ERROR/Exception                 0
```

随后在正式持久化配置`innodb_flush_log_at_trx_commit=1、sync_binlog=1`下，按相同的`c20/45s`执行三轮稳态回归，每轮都等待`send_award`排空后再开始下一轮：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 中位数 | 修改前中位数 |
|---|---:|---:|---:|---:|---:|
| QPS | 325.88 | 339.96 | 333.84 | 333.84 | 262.01 |
| 平均延迟 | 61.58ms | 58.87ms | 60.06ms | 60.06ms | 76.23ms |
| P50 | 57.38ms | 56.29ms | 57.50ms | 57.38ms | 74.43ms |
| P99 | 122.51ms | 111.44ms | 107.38ms | 111.44ms | 125.80ms |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | - | 0 |

中位QPS提升27.41%，平均延迟下降21.21%，P99下降11.41%。三轮库存从60000降到14916，变化45084；两个分库`completed task`也从244843增加到289927，增量45084，数据完全闭环。最终队列`ready=0、unacked=0`，DLQ保持9不变，InnoDB当前行锁等待为0，日志中没有任务认领、Deadlock、ERROR或Exception。

SQL摘要中只出现新task INSERT和owner条件的completed UPDATE，没有`attempt_count = attempt_count + 1`的claim UPDATE。这是判断优化真正生效的核心证据；只看到QPS上升不足以证明具体哪一步被消除了。

新的系统边界也更清楚：HTTP生产速度提高后，`send_award`抽样最大ready约9650，每轮停压后约60秒排空。它不是消息丢失，但说明两个消费者的处理能力已经低于新的HTTP瞬时生产速度。下一阶段若继续提高端到端处理能力，应分析消费者事务和消费并发，而不是继续削减HTTP task认领开销。

#### 7.13.11 消费者并发2→4：队列改善但整体吞吐恶化

两个消费者时，`send_award`每轮最大ready约9650，停压后约60秒排空。按`9650/60`估算，总消费能力约161条/秒，即单消费者约80条/秒、单条约12.5ms。SQL摘要显示中奖状态UPDATE约0.28ms、积分账户UPDATE约0.18ms，而COMMIT约12.16ms，因此提出假设：增加消费者并发可能通过并行等待和MySQL group commit提高消费吞吐。

实验只把`app.config.send-award-consumer-concurrency`从2改为4，其他条件保持`1/1、c20/45s、2核应用限制`不变。实验前确认`consumers=4、ready=0、unacked=0`，库存重置为60000并清空SQL摘要。

结果：

| 指标 | 2消费者稳态中位数 | 4消费者实验 | 变化 |
|---|---:|---:|---:|
| HTTP QPS | 333.84 | 179.38 | -46.27% |
| 平均延迟 | 60.06ms | 126.28ms | +110.26% |
| P99 | 111.44ms | 889.94ms | +698.58% |
| send_award最大ready | 约9650 | 2225 | 明显下降 |
| 停压后排空时间 | 约60s | 约15s | 明显缩短 |
| 应用CPU峰值 | - | 197.42% | 接近2核上限200% |
| MySQL CPU峰值 | - | 112.55% | 未到2核上限 |
| Threads_running峰值 | - | 15 | 无持续堆积 |
| 当前行锁等待峰值 | 0 | 0 | 无锁瓶颈 |

RabbitMQ五秒采样中，ACK速率在生产期间大多约95～165条/秒，短时达到230条/秒；停压后短时显示约329条/秒。队列峰值和排空时间改善，说明增加并发确实让消费者获得了更多执行机会，但它与HTTP线程共享同一个2核应用容器，最终把应用CPU推到约194%～197%，导致HTTP生产能力大幅下降。

数据库证据也否定了“消费者SQL扫描变慢”的解释：

```text
中奖记录UPDATE平均             0.16～0.20ms，约检查1行
积分账户UPDATE平均             0.12～0.15ms，约检查1行
COMMIT平均                    12.45ms
InnoDB当前行锁等待             0
Deadlock/ERROR/Exception      0
```

库存从60000降到51901，变化8099；两个分库`completed task`从289928增加到298027，增量同为8099。最终`ready=0、unacked=0`，业务数据完全闭环。

这个实验说明不能只看队列积压：消费者局部指标改善，但HTTP QPS、平均延迟和P99全面恶化，系统总资源并没有增加。当前部署下4消费者不是可接受优化，应恢复2消费者。若要同时保住HTTP吞吐并提高消费能力，下一步优先检查热路径INFO日志的CPU/磁盘开销，或把消费者拆到独立进程/实例获得独立CPU；不能继续在同一个2核进程中盲目提高并发。

#### 7.13.12 热路径成功日志降级：首轮提升，但随机messageId碰撞中止实验

日志实验保持2消费者，只把逐请求、逐消息的正常成功日志从INFO降为DEBUG，包括抽奖开始/订单创建、RabbitMQ Confirm、task完成以及发奖消费者开始/结束。失败、死锁、重试仍保留WARN/ERROR；正常消费超过100ms时额外记录慢消费WARN。

完成15秒预热、等待队列排空和JFR启动录制结束后，第一轮`c20/45s`结果为：

| 指标 | 修改前中位数 | 日志优化第1轮 | 变化 |
|---|---:|---:|---:|
| QPS | 333.84 | 362.21 | +8.50% |
| 平均延迟 | 60.06ms | 55.24ms | -8.03% |
| P99 | 111.44ms | 99.61ms | -10.62% |
| 应用CPU峰值 | - | 192.78% | 接近2核上限 |
| MySQL CPU峰值 | - | 132.16% | 未到2核上限 |
| 最大ready | 约9650 | 10703 | 生产速度提高后上升 |
| 停压后排空时间 | 约60s | 约51s | 初步改善 |

压测和排空期间，所统计INFO日志文件只增加54916字节，逐条成功INFO计数为0，慢消费WARN为3。首轮性能达到预设的5%提升标准，支持“热路径INFO日志存在可见成本”的假设，但本轮出现1个业务码异常，因此没有继续第二、第三轮，也不把单轮结果作为最终性能结论。

异常证据：

```text
新任务messageId                 22461053301
冲突索引                         task.uq_message_id
已有任务                         db02.id=22360
已有任务用户                     perf980-000890
已有任务创建时间                 2026-11-30 15:05:11
本次冲突用户                     perf980-000942
messageId生成方式                RandomStringUtils.randomNumeric(11)
```

11位数字只有`10^11`种取值。随着task累计到约30万条，生日悖论使“至少发生一次碰撞”的概率已经不可忽略；数据库唯一索引正确地拦截了碰撞，但当前抽奖流程在Redis库存扣减以后才写中奖记录和task，导致本轮库存减少16330，而`completed task`只增加16329，恰好相差1。

因此该异常不是日志降级的性能回归，而是压测放大后暴露的ID空间不足问题。继续压测会再次污染业务闭环。下一步必须先把事件ID改为足够大的全局唯一ID，并扩展`task.message_id`字段，再重新执行完整三轮日志A/B。

#### 7.13.13 修复messageId碰撞并完成日志优化三轮回归

先按兼容顺序完成修复：运行库`big_market_01.task`和`big_market_02.task`的`message_id`均从`varchar(11)`扩展为`varchar(32)`，保留原来的可空语义和`uq_message_id`唯一索引；随后新增统一的`EventIdGenerator`，使用去掉连字符的32位UUID。发奖、返利、积分调整成功、活动SKU库存清零四种事件不再各自生成11位随机数字。两份初始化SQL同步扩展到`varchar(32)`。

迁移前后验证结果：

```text
迁移前字段                         varchar(11)，允许NULL
迁移后字段                         varchar(32)，允许NULL
big_market_01存量task              157239
big_market_02存量task              159538
存量messageId最大长度              11
uq_message_id                      两个分库均保留，NON_UNIQUE=0
Java 17全量package                 通过
TaskServiceTest                    通过
UUID生成自检                       100000个，长度32，重复0
```

部署新镜像后发送单条冒烟请求，业务码为`0000`。对应task为：

```text
database     big_market_02
task.id      159604
message_id   c432b441b7654fff998efb49af1f61c3
长度          32
state        completed
```

随后等待启动JFR结束，执行15秒预热并等待队列排空。正式实验保持`innodb_flush_log_at_trx_commit=1、sync_binlog=1`、2个消费者、2核应用限制，每轮固定`c20/45s`，并在下一轮开始前等待`send_award`完全排空：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 中位数 | 日志优化前中位数 | 变化 |
|---|---:|---:|---:|---:|---:|---:|
| QPS | 357.91 | 358.59 | 346.73 | 357.91 | 333.84 | +7.21% |
| 平均延迟 | 55.90ms | 56.03ms | 58.11ms | 56.03ms | 60.06ms | -6.71% |
| P50 | 53.47ms | 53.12ms | 54.05ms | 53.47ms | - | - |
| P99 | 102.91ms | 106.07ms | 123.85ms | 106.07ms | 111.44ms | -4.82% |
| HTTP状态异常 | 0 | 0 | 0 | 0 | 0 | - |
| 业务码异常 | 0 | 0 | 0 | 0 | 0 | - |
| 非101奖品 | 0 | 0 | 0 | 0 | 0 | - |
| completed task增量 | 16137 | 16169 | 15633 | 47939合计 | - | - |
| 队列采样峰值 | 10923 | 10091 | 9984 | 10091 | 约9650 | 略有上升 |

三轮前把MySQL与Redis策略库存统一重置为60000，结束后两者均为12061，库存减少47939；两个分库`completed task`合计也增加47939。正式窗口新增的47939条task全部为`completed`，messageId长度全部为32。最终`send_award ready=0、unacked=0、consumers=2`，`Innodb_row_lock_current_waits=0`。错误日志仅新增6条超过100ms的慢消费WARN，没有新增`Duplicate entry`、`Data too long`、Deadlock、ERROR或Exception。

因此可以接受“热路径正常成功日志从INFO降为DEBUG、失败保留ERROR、超过100ms记录WARN”的优化：三轮中位QPS稳定提升7.21%，平均延迟下降6.71%，且业务与异步数据完全闭环。messageId修复同时消除了上一轮的随机碰撞故障。队列峰值仍接近1万，说明HTTP生产能力提高后，两个消费者的持续消费能力依然是独立的容量问题；本次日志优化没有解决该瓶颈，也不应通过在同一个2核进程内盲目增加消费者来掩盖。

#### 7.13.14 隔离消费者排水窗口：瓶颈是逐消息事务提交等待

为了把HTTP生产与RabbitMQ消费分开，本轮不修改业务代码，临时把启动JFR延长为300秒，完成15秒预热并等待队列归零。库存重置为30000后执行`c20/30s`制造积压；HTTP在`16:35:48`停止时立即清空`performance_schema.events_statements_summary_by_digest`，之后只观察两个消费者排水。RabbitMQ管理统计存在数秒刷新间隔，因此以窗口内采样峰值6363作为排水起点，队列在`16:36:29`归零。

```text
消费者                         2
prefetch                       1 / 1
纯排水稳定ACK                  约193～202条/秒
排水期间应用CPU                约16%～21%
排水期间MySQL CPU              约45%～46%
unacked                        队列有积压时稳定为2
InnoDB当前锁等待               0
```

JFR在`16:35:48～16:36:29`窗口内只有59个消费者线程ExecutionSample（线程#3-1为37个、#3-2为22个），说明消费者没有持续占用CPU。该窗口捕获到消费者线程访问MySQL端口3306的SocketRead共631次，合计约7.24秒，平均约11.48ms。`AMQP Connection`线程在5672端口的长SocketRead是Rabbit连接读线程等待网络帧的正常状态，不能误判为消费者业务瓶颈。

清空摘要后的主要SQL为：

| 语句 | 次数 | 平均耗时 | 总耗时 |
|---|---:|---:|---:|
| db01 COMMIT | 3148 | 7.779ms | 24.490s |
| db02 COMMIT | 3185 | 7.738ms | 24.644s |
| 查询award_key | 6317 | 0.123ms | 0.777s |
| 查询award_config | 6338 | 0.075ms | 0.478s |
| db01积分账户UPDATE | 3148 | 0.129ms | 0.405s |
| db02积分账户UPDATE | 3192 | 0.141ms | 0.451s |
| 各分表中奖记录UPDATE | 约6330 | 约0.21～0.24ms | 约1.42s |

两个分库COMMIT合计6333次，与该排水窗口处理的消息数量基本一致，说明当前是一条消息一个事务；COMMIT合计等待49.134秒，而核心业务UPDATE单次只有约0.13～0.24ms。代码映射也与数据一致：`SendAwardCustomer -> AwardService -> UserCreditRandomAward -> AwardRepository.saveGiveOutPrizesAggregate`，后者通过一个`TransactionTemplate`把中奖记录状态更新和积分账户更新放在同一个事务中。当前不存在“每条消息拆成多个业务事务”的问题，主要固定成本就是每条消息一次持久化提交；此外每条消息还会在事务外查询`award_key`和`award_config`，但两次查询总成本远低于COMMIT。

数据闭环为：正式窗口产生9492条新task，MySQL与Redis库存均从30000降到20508，减少9492；新task全部为32位messageId，最终`ready=0、unacked=0、consumers=2`，没有新增业务异常、Duplicate、Deadlock或Exception。

定位链路是：先通过“停压后应用CPU很低但队列仍缓慢排空”排除Java CPU饱和，再用独立排水窗口确认稳定ACK约200/s，随后用JFR确认消费者主要不是RUNNABLE，最后用SQL摘要把每条消息映射到一次约7.76ms的COMMIT。下一步不应先调高prefetch，因为`ready>0、unacked=2`证明两个消费者一直有消息可处理；应先用固定积压对比2个与4个消费者的纯排水能力，验证增加I/O等待并发能否接近线性扩展，再决定是拆分独立消费者实例，还是接受更复杂的批量事务方案。

#### 7.13.15 固定积压c2/c4排水对比：并发可重叠提交等待，但必须隔离HTTP资源

按上一节结论，保持`prefetch=1`和MySQL正式`1/1`持久化不变，只把消费者从2临时切换为4，并且测量阶段不再发送HTTP。第一次切换时只剩1599条积压，容器启动与RabbitMQ约5秒的管理统计刷新占据了大部分窗口，因此没有用该短窗口下结论；第二次把c2积压阶段延长到60秒，并让压测命令结束后立即自动重建c4容器，最终得到9419条可观测积压。

| 指标 | c2纯排水 | c4纯排水 | 变化 |
|---|---:|---:|---:|
| 稳定ACK | 约193～202/s | 约317～352/s | 中位约+73% |
| 代表性ACK中位数 | 约197.4/s | 约341.6/s | +73.05% |
| 含启动/尾部的端到端排水 | 约182/s | 约304/s | +67.0% |
| 消费线程活跃时应用CPU | 约17% | 约29% | 未到CPU上限 |
| MySQL CPU | 约45%～46% | 约47%～51% | 未到CPU上限 |
| unacked | 2 | 4 | 与消费者数一致 |
| InnoDB当前锁等待 | 0 | 0 | 无锁竞争恶化 |

c4从`16:51:36`开始显示4个消费者，当时`ready=9419、unacked=4`；稳定ACK依次达到316.6、341.6、338.0、351.6、346.2条/秒，并在`16:52:07`排空。该结果没有达到理论上的2倍，因为容器启动、尾部不足4条并行度、数据库连接和提交设备仍是共享资源，但足以证明主要等待可以通过并发重叠，而不是单条SQL扫描或Java计算无法扩展。

本轮数据也完全闭环：MySQL与Redis库存均从30000降到15426，减少14574；两个分库`completed task`同样增加14574，最终队列归零，没有新增Duplicate、Deadlock、ERROR或Exception，行锁等待为0。实验结束后已恢复`consumers=2、prefetch=1/1`。

这个结果不能推导出“当前进程直接改成4消费者”。此前相同2核进程的混合压测已经测得，c4虽然缩短队列排空，却使HTTP QPS从c2的333.84降到179.38，下降46.27%。两个实验放在一起才能得到正确结论：纯排水时c4有效，是因为消费者大部分时间等待MySQL；HTTP同时承压时，额外消费者、连接、对象分配和数据库事务会与请求线程争用同一份2核和数据库资源。因此首选方案是把发奖消费者拆到拥有独立CPU和连接池的实例，在独立实例上使用4消费者；HTTP实例不再消费`send_award`。提高prefetch不会增加同步处理并行度，缓存`award_key/award_config`只能减少约0.2ms/条的次要开销，批量提交虽然可能降低COMMIT次数，但会显著增加部分失败、ACK和幂等处理复杂度，不作为第一选择。

#### 7.13.16 固定总资源2C4G的角色拆分实验设计

> 后续拓扑纠错：本节以及7.13.17执行时，Worker的`cpuset=2,10`与MySQL的`cpuset=2,3,10,11`重叠在物理核2上。以下数据是该错误配置的真实表现，保留用于学习，但不能再把性能下降全部归因于拆进程或固定预算；正确拓扑必须把Worker迁移到空闲物理核6/14后重新验证。

准备把同一份应用镜像按部署角色启动为API和发奖Worker两个容器。它不是微服务拆分：没有拆代码仓库、领域模型、数据库或消息协议，只是利用条件配置控制同一个Spring Boot程序在不同进程中启用哪些入口。API启用HTTP、定时任务和非发奖消费者，但关闭`send_award`消费者；Worker使用非Web模式，只启用4个`send_award`消费者，并关闭定时任务和其他消费者。

最初可以给API和Worker分别配置`2C4G`与`2C2G`，但这样应用总资源会从基线`2C4G`增加到`4C6G`。即使性能提高，也无法判断提升来自进程隔离还是资源扩容。当前要验证的假设是“在相同总资源下，隔离能否防止消费者抢占HTTP资源”，所以第一轮必须把总资源作为控制变量：

| 角色 | CPU硬配额 | 内存硬限制 | JVM堆 | 主要职责 |
|---|---:|---:|---:|---|
| API | 1.5核 | 2.5GiB | 1.5GiB | HTTP、定时任务、非发奖消费者 |
| Award Worker | 0.5核 | 1.5GiB | 768MiB | 4个send_award消费者 |
| 合计 | 2核 | 4GiB | - | 与单体基线总量一致 |

没有采用机械的`1C/1C`平均分配，因为已有数据表明两类负载不同：HTTP混合压测时应用会使用约1～1.5核，而c4纯排水时Java应用CPU约29%，消费者的主要时间花在等待MySQL事务提交。因此先把较多CPU留给API，给Worker保留0.5核用于发起数据库操作和处理消息；如果Worker持续达到50%容器CPU配额，再在总量不变的前提下测试`1.25C/0.75C`，而不是直接增加总资源。

`cpuset`和`cpus`不能混为一谈。`cpuset`规定容器允许在哪些逻辑CPU上调度，用于避免两个角色落在同一物理核上；`cpus`才限制容器累计能获得多少CPU时间。本实验让API使用物理核0、1及其超线程兄弟，让Worker使用物理核2及其超线程兄弟，但硬配额仍分别为1.5和0.5核，不能因为`cpuset`列出了更多逻辑CPU就把它们相加成实际核数。

拆成两个JVM并非没有成本。两个进程会重复占用Metaspace、代码缓存、线程栈、Spring Bean、日志缓冲区和数据库连接池；而且硬隔离后，API空闲的CPU不能自动突破Worker的0.5核配额。因此“总资源相同的拆分实验”同时测量隔离收益和进程复制成本。如果固定2C4G仍能改善HTTP尾延迟和队列排水，才能把收益归因于角色隔离；后续再单独做扩容实验，回答Worker增加资源后的容量上限。

数据库连接池也需要纳入边界。API保留三个分片各`maximum-pool-size=25`，理论最大连接数75；Worker把三个池分别限制为最大8、最小2，理论最大连接数24。两者总上限99，低于当前MySQL `max_connections=151`，避免简单复制进程后把理论连接上限从75翻倍到150并挤占管理与监控连接。连接池最大值是容量上限而不是预创建数量；`minimum-idle`才影响启动后保持的空闲连接数量。

新增独立编排文件`docs/dev-ops/docker-compose-perf-split.yml`，不覆盖原来的单体基线文件。API与Worker分别写入`data/perf-api`和`data/perf-award-worker`，避免GC日志、JFR和业务日志互相覆盖。正式比较时必须继续固定MySQL `1/1`持久化、请求并发、压测时长、初始库存与测试数据，并同时记录HTTP QPS/P99、队列ready/unacked/ACK、两个容器CPU、MySQL提交等待和最终数据闭环。

首次启动还暴露了两个部署层问题。第一，宿主机空目录挂载到`/app/data`后会遮蔽容器该路径原有内容，JVM又会在Spring Boot启动之前打开`/app/data/log/gc.log`；如果`log`父目录不存在，JVM会直接以退出码1结束。因此首次部署必须先创建两个角色各自的`log`目录。第二，尝试用Docker环境变量把Worker三个Hikari池覆盖为`minimum-idle=2、maximum-pool-size=8`时，Worker报`Could not set property 'minimumIdle' ... value '2' ... argument type mismatch`。原因不是数字2非法，而是环境变量的值恒为字符串；当前自定义分库中间件把连接池属性放在通用Map里，再通过MyBatis反射直接写入Hikari的`int`属性，没有执行Spring Boot通常提供的字符串到整数类型转换。最终改为新增`application-worker.yml`，让Worker同时激活`dev,worker` profile，由YAML解析器保留整数类型。这个现象说明配置是否能用环境变量覆盖，不只取决于键名是否符合Spring relaxed binding，还取决于消费配置的第三方代码是否进行了类型绑定。

部署验收结果为：API与Worker使用相同镜像ID；API限制`1.5C/2.5GiB`并成功监听8091，Worker限制`0.5C/1.5GiB`且没有启动Tomcat；`send_award`消费者恰好为4，其他三个业务队列仍各有1个消费者。空闲内存分别约1.09GiB和695MiB，业务热身后分别约1.37GiB和746MiB，没有接近内存硬限制。Worker首次处理消息时成功启动db00、db01、db02三个连接池，证明`application-worker.yml`的数值覆盖已被接受。

两个JVM都完成120秒JFR后先执行两次15秒预热。第一次预热只有101.54 QPS，因为它同时触发Worker首次业务类加载和三个Hikari池初始化；第二次达到191.39 QPS。拆进程实验不能只预热HTTP入口，因为第一次消息到达之前Worker仍是冷的。待队列归零后才把MySQL与Redis库存同时重置为60000，并记录正式基线`completed task=407606、DLQ=9、innodb_flush_log_at_trx_commit=1、sync_binlog=1`。

三轮继续使用与历史完全相同的`wrk -t2 -c20 -d45s --timeout 3s`：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 中位数 | 单体c2稳态中位数 | 变化 |
|---|---:|---:|---:|---:|---:|---:|
| QPS | 278.49 | 267.23 | 256.14 | 267.23 | 357.91 | -25.34% |
| 平均延迟 | 72.30ms | 75.16ms | 78.28ms | 75.16ms | 56.03ms | +34.14% |
| P50 | 61.89ms | 64.97ms | 71.40ms | 64.97ms | 53.47ms | +21.51% |
| P99 | 163.03ms | 160.07ms | 163.40ms | 163.03ms | 106.07ms | +53.70% |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | - |
| 队列采样峰值 | 3699 | 2581 | 2667 | 2667 | 约10091 | 约-73.6% |

正式三轮库存从60000降到23834，减少36166；两个分库`completed task`从407606增加到443772，增量同为36166。MySQL与Redis最终库存完全相同，`send_award ready=0、unacked=0、consumers=4`，DLQ仍为9，`Innodb_row_lock_current_waits=0`。API和Worker正式窗口都没有Deadlock、ERROR、Exception、OOM、连接池超时或唯一键冲突。

队列局部指标确实改善，但整体候选方案不能接受。压测期间Worker ACK大多约170～208条/秒，采样队列峰值中位数从约1万降到2667；与此同时HTTP中位QPS下降25.34%，P99增加53.70%。API采样CPU大多约58%～106%，Worker约13%～20%，MySQL约107%～137%；第一轮初段Worker短时达到45%。两个应用容器并非一直打满各自配额，但cgroup仍记录到API 455次、Worker 497次短周期限流，说明平均CPU不高不代表突发执行不会被硬配额截断。`throttled_usec`可能按多个受限线程累计，不能直接当作墙钟时间解读，应主要结合`nr_throttled/nr_periods`和业务窗口采样判断。

本轮得到三个学习结论：

1. 固定总资源的硬拆分会产生资源碎片。单体可以在HTTP繁忙、消费者等待I/O时动态共享2核；拆分后API不能突破1.5核，Worker也不能把暂时空闲的CPU借给API。隔离减少了相互抢占，同时也取消了资源复用。
2. 进程隔离不等于依赖隔离。API和Worker虽然不再共享JVM CPU、堆和线程池，仍然同时访问同一个MySQL。c4纯排水时约342 ACK/s，但HTTP同时压库时只剩约170～208 ACK/s，MySQL CPU也明显升高，说明共享数据库仍会形成跨进程干扰。
3. 本轮相对单体基线同时改变了“进程布局”和“send_award并发2→4”，所以它能评价`API 1.5C + Worker 0.5C/c4`这个完整候选方案，却不能把25.34%的QPS下降全部单独归因于拆进程。若要回答纯粹的拆分因果，下一组必须保持Worker并发2；再与拆分c4对比，才能分别估算角色隔离和增加消费并发的影响。

因此当前结论不是“拆分永远无效”，而是“在总应用预算严格固定为2C4G时，这个1.5C/0.5C且Worker并发4的切分不优于单体c2”。如果业务目标优先保证HTTP吞吐，应继续保留单体c2或做拆分c2控制实验；如果目标要求同时提高异步持续吞吐，就需要允许Worker获得独立增量资源，或进一步降低逐消息数据库提交成本，不能把扩容收益伪装成同资源优化。

实验结束时队列已经完全排空，因此停止两个拆分容器并用最终镜像恢复单体基线。恢复后健康检查为`UP`，容器硬限制重新为`2C4G`，`send_award consumers=2、ready=0、unacked=0`，其他业务消费者各1个。拆分容器以退出码143正常停止并保留，两个角色的日志和JFR也分别保留在`data/perf-api`与`data/perf-award-worker`，用于后续复盘。

#### 7.13.17 拆分c2控制实验设计：一次只改变进程布局

> 后续拓扑纠错：本节同样受到Worker与MySQL共享物理核2的影响，因此原来的“已经足以否定固定预算拆分”结论需要降级为待重测。控制变量不仅包括CPU配额、内存和消费者数，也必须包括CPU亲和性以及依赖容器所占物理核。

上一轮完整候选相对单体基线同时改变了两个变量：从一个JVM变成API/Worker两个JVM，同时把发奖消费者从2增加到4。它能够回答完整候选是否值得采用，却不能单独测出拆进程的因果影响。因此增加拆分c2控制组：继续固定应用总资源`2C4G`、API `1.5C/2.5GiB`、Worker `0.5C/1.5GiB`、MySQL正式`1/1`持久化和相同的`c20/45s`流量，只把Worker消费者设为2。

拆分c2与单体c2的差值主要反映进程隔离、资源硬切片和第二个JVM的成本；拆分c4与拆分c2的差值主要反映同一拆分布局下增加两个消费者的影响。为了避免覆盖上一轮JFR，拆分编排增加`PERF_RUN_LABEL`；消费者数也改为可由`SEND_AWARD_CONCURRENCY`覆盖，默认值仍为4。控制实验使用`PERF_RUN_LABEL=split-c2、SEND_AWARD_CONCURRENCY=2`启动，不修改应用默认配置。

两个JVM完成JFR后仍执行两次15秒预热，待队列归零才把MySQL和Redis库存重置为60000。正式基线为`completed task=448252、DLQ=9`，MySQL继续使用`innodb_flush_log_at_trx_commit=1、sync_binlog=1`。三轮结果如下：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 拆分c2中位数 | 单体c2中位数 | 拆分c4中位数 |
|---|---:|---:|---:|---:|---:|---:|
| QPS | 251.74 | 249.74 | 242.59 | 249.74 | 357.91 | 267.23 |
| 平均延迟 | 79.73ms | 80.31ms | 82.72ms | 80.31ms | 56.03ms | 75.16ms |
| P50 | 73.94ms | 74.41ms | 78.14ms | 74.41ms | 53.47ms | 64.97ms |
| P99 | 167.14ms | 167.62ms | 174.66ms | 167.62ms | 106.07ms | 163.03ms |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | 0 |
| 队列采样峰值 | 7083 | 6235 | 6176 | 6235 | 约10091 | 2667 |

拆分c2相对单体c2，中位QPS下降30.22%，平均延迟增加43.33%，P50增加39.16%，P99增加58.03%。由于两组消费者都为2，这个差值不再包含消费者数量变化，主要反映把共享2C4G改成API `1.5C/2.5GiB`与Worker `0.5C/1.5GiB`两个硬边界后的整体代价，包括CPU不能互借、两个JVM的重复开销以及两个进程对同一MySQL的并发访问。严格来说，当前实验仍无法把“硬CPU配额切片”和“第二个JVM开销”彼此分开，但已经足以否定这套固定预算拆分方案。

拆分c4相对拆分c2，中位QPS反而提高7.00%，平均延迟下降6.41%，P99下降2.74%，队列采样峰值下降57.23%。拆分c2在生产期间ACK大多约86～105条/秒，停压纯排水约198～215条/秒；拆分c4生产期间约170～208条/秒。数据证明同一拆分资源下c4能更有效重叠提交等待，但不能只凭现有采样断言“c4一定直接提高HTTP性能”：7%的QPS差值还可能包含缓存温度、表数据增长、宿主机瞬时调度和压测顺序影响。可以确认的是，之前完整候选的主要HTTP损失并不是由c4独自造成，因为恢复为c2后HTTP没有回到单体水平。

三轮库存从60000降到26435，减少33565；`completed task`从448252增加到481817，增量同为33565。MySQL与Redis最终库存一致，队列完全排空，DLQ仍为9，行锁等待为0，两个进程都没有Deadlock、ERROR、Exception、OOM、连接池超时或唯一键冲突。应用API内存约1.38GiB，Worker约767MiB；生产期间API CPU大多约60%～125%，Worker约8%～19%，MySQL约99%～126%。cgroup记录API 386次、Worker 436次短周期限流，但没有持续贴满配额。

控制实验结束后再次恢复最终镜像的单体`2C4G/c2`基线。当前选择已经从“凭经验争论是否拆分”变成了数据决策：在不增加总资源时保留单体更合适；如果未来允许Worker拥有增量资源，应该把它作为独立的容量扩容实验，不能与本轮固定预算实验混合比较。

#### 7.13.18 增量资源实验设计：恢复API原资源并额外部署Worker

固定预算实验已经证明，把单体2C4G切成API `1.5C/2.5GiB`与Worker `0.5C/1.5GiB`会降低整体性能。下一步验证拆分架构是否只有在独立扩容时才有价值：API恢复单体原有的`2C4G、2GiB堆`，Worker额外使用`0.5C/1.5GiB、768MiB堆`并保持4消费者，总应用预算增加为`2.5C5.5GiB`。

这个实验不再用于证明“同资源优化”，因为总资源已经增加；它回答的是容量规划问题：归还API被切走的0.5核和1.5GiB后，HTTP能否恢复到单体基线附近，同时独立Worker是否仍能降低队列积压。为保持编排可重复，API的CPU、内存和堆改为可由`API_CPUS、API_MEMORY、API_HEAP`覆盖，默认值仍保持固定预算实验的`1.5C/2.5GiB/1.5GiB堆`。扩容组使用：

```text
API_CPUS=2.0
API_MEMORY=4g
API_HEAP=2g
SEND_AWARD_CONCURRENCY=4
PERF_RUN_LABEL=split-expanded-c4
```

扩容组应优先与固定预算拆分c4比较，因为两者进程布局和消费者数相同，主要变量是API资源；再把结果与单体c2对照，用来判断花费额外资源后是否同时获得HTTP和消费能力收益。

扩容组最初两轮分别只有201.14和189.15 QPS，API采样CPU仅约60%～128%，而MySQL多次达到约113%～181%。进一步核对`cpuset`发现实验编排存在关键错误：Worker使用`2,10`，MySQL使用`2,3,10,11`，二者共享物理核2及其超线程10。之前只检查了API与Worker不重叠，却遗漏了Worker与依赖容器的拓扑冲突。Redis固定在物理核4/12，RabbitMQ固定在5/13，因此把Worker迁移到空闲的物理核6/14。

这两轮只能作为“绑核冲突如何表现”的诊断样本，不能进入扩容方案的正式中位数。CPU配额和CPU亲和性是两个不同维度：`cpus=0.5`限制Worker最多获得多少CPU时间，`cpuset=2,10`决定这些时间从哪个物理核获取；即使Worker平均只使用约20%，它和MySQL落在同一物理核上仍会争抢执行槽、缓存和内存带宽。性能实验检查拓扑时必须覆盖应用和全部主要依赖，不能只检查新拆出的两个应用容器。

修正后的完整拓扑为：API使用物理核0/1及超线程8/9，MySQL使用2/3及10/11，Redis使用4/12，RabbitMQ使用5/13，Worker使用6/14。随后重新创建两个应用容器、重新生成独立JFR、执行两次预热，并在队列归零后把库存重置为60000。正式基线为`completed task=509013、DLQ=9`。

正确绑核的扩容组三轮结果：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 中位数 |
|---|---:|---:|---:|---:|
| QPS | 189.86 | 181.54 | 179.41 | 181.54 |
| 平均延迟 | 106.57ms | 110.10ms | 111.47ms | 110.10ms |
| P50 | 97.77ms | 103.86ms | 106.56ms | 103.86ms |
| P99 | 233.54ms | 226.40ms | 227.91ms | 227.91ms |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 |
| 队列采样峰值 | 1592 | 1340 | 1300 | 1340 |

库存从60000降到35133，减少24867；`completed task`从509013增加到533880，增量同为24867。MySQL与Redis库存一致，队列排空，DLQ仍为9，行锁等待、日志等待和错误计数均为0。API内存约1.67GiB/4GiB，Worker约746MiB/1.5GiB，都没有内存压力。API生产期大多约65%～96%，只有首段短时超过170%；MySQL则多次约122%～183%，说明新增API CPU的大部分时间没有转化为计算，而是在等待数据库链路。

由于旧的357.91 QPS单体基线是在更早的数据规模和系统时序下测得，当前task已超过53万，直接比较会把数据增长、缓存状态和连续压测影响误算成拆分效果。因此扩容组三轮结束后，立即恢复相同最终镜像的单体`2C4G/c2`，在当前数据规模重新执行两次预热和三轮正式压测。同期单体结果为：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 同期单体中位数 | 扩容拆分中位数 | 观察变化 |
|---|---:|---:|---:|---:|---:|---:|
| QPS | 175.70 | 166.03 | 170.35 | 170.35 | 181.54 | +6.57% |
| 平均延迟 | 113.74ms | 121.03ms | 117.55ms | 117.55ms | 110.10ms | -6.34% |
| P50 | 107.97ms | 114.17ms | 110.73ms | 110.73ms | 103.86ms | -6.20% |
| P99 | 212.49ms | 267.91ms | 241.30ms | 241.30ms | 227.91ms | -5.55% |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | - |
| 队列采样峰值 | 4235 | 3405 | 4156 | 4156 | 1340 | -67.76% |

同期单体库存从60000降到36879，减少23121；`completed task`从538734增加到561855，增量同为23121。最终队列排空，DLQ不变，锁等待和应用错误为0。

这组数据支持但没有完全证明“独立增加Worker资源有利”：HTTP中位QPS观察到6.57%的提升，延迟指标改善约5%～6%，队列峰值下降67.76%。队列改善幅度大且与之前c4纯排水能力一致，可以认为消费容量收益明确；HTTP差值只有6.57%，与连续三轮自身的下降幅度接近，而且实验按“扩容组在前、单体在后”顺序执行。单体最终快照还有1138个InnoDB脏页和1个待fsync，说明MQ归零并不等于数据库完全恢复空闲。因此HTTP收益只能记为正向迹象，若要作容量采购或生产拆分决策，应增加“等待MySQL脏页与pending fsync归零”的冷却条件，并采用ABBA顺序或多轮交错实验抵消执行顺序。

最终工程判断是：增加Java资源无法把QPS恢复到历史357.91，因为当前窗口API并未持续吃满CPU，而MySQL已经多次达到其2核上限附近。独立Worker能显著降低队列积压，并可能带来约6%的HTTP收益；下一性能优化点已从Java容器CPU转移到MySQL事务与当前数据规模下的SQL/提交成本。实验结束后保持单体`2C4G/c2`运行，扩容拆分方案保留为候选而不直接接受。

#### 7.13.19 当前数据规模下的MySQL热点定位

为了验证上一节观察到的MySQL瓶颈，先等待InnoDB脏页、pending fsync和行锁等待归零，再清空Performance Schema的语句、等待、事务和表I/O摘要。保持单体`2C4G/c2`、MySQL `2C4G`、`innodb_flush_log_at_trx_commit=1`、`sync_binlog=1`以及当前约56万条completed task不变，执行一次`c20/30s`诊断压测。结果为`192.06 QPS`、平均延迟`104.42ms`、P50 `100.01ms`、P99 `222.36ms`，发送5787次、收到5766次响应，没有HTTP或业务错误。

压测结束后立即读取语句摘要，累计耗时最高的业务SQL如下。`SUM_TIMER_WAIT`是多个并发调用墙钟耗时之和，可以超过30秒，只适合用于排序贡献，不能直接解释为单核CPU时间。

| SQL类别 | 分库 | 次数 | 累计耗时 | 平均耗时 | 检查/影响行 |
|---|---|---:|---:|---:|---:|
| COMMIT | 02 | 8385 | 117.916s | 14.063ms | - |
| COMMIT | 01 | 8310 | 116.452s | 14.013ms | - |
| task完成UPDATE | 02 | 2884 | 68.645s | 23.802ms | 检查2900/影响2891 |
| task完成UPDATE | 01 | 2843 | 60.927s | 21.430ms | 检查2864/影响2854 |
| task INSERT | 02 | 2899 | 18.172s | 6.268ms | 影响2906 |
| task INSERT | 01 | 2854 | 15.291s | 5.358ms | 影响2856 |
| 未使用订单SELECT | 8张分表 | 每表715～732 | 每表6.795～7.608s | 9.463～10.546ms | 均检查0行、返回0行 |

两库COMMIT合计16695次，约为5766个成功请求的2.9倍。这与当前链路的三个事务阶段一致：HTTP业务事务、task发布确认后的完成更新、发奖消费者事务。task完成UPDATE虽然按主键只检查约一行，平均仍达到21～24ms，因此不能把它解释成范围扫描；它包含等待并发写入、日志持久化和提交路径的时间。

全局等待进一步支持这个判断：`wait/io/table/sql/handler`累计170.282s，InnoDB data file累计56.696s，InnoDB log file累计39.539s，doublewrite file累计34.235s，binlog累计23.020s；表锁等待仅0.076s，`Innodb_log_waits=0`，取证结束时`Innodb_row_lock_current_waits=0`。这表示当前不是锁冲突或日志缓冲区太小，而是大量并发小事务共同消耗数据页、redo、doublewrite、binlog和fsync链路。

订单查询也做了反证。`user_raffle_order`已经存在`(user_id, activity_id, order_state, id)`联合索引；相同未命中条件在空闲期的`EXPLAIN ANALYZE`明确使用该索引反向查找，实际仅`0.006ms`。压测窗口里相同语句平均约10ms、检查0行，说明它在等待共享数据库资源，而不是因为少索引扫描了历史订单。继续添加相似索引只会增加写放大。

task表的索引读取一度显示`idx_state`约56万次，不能直接归因于应用。继续反查digest后确认，561856行来自取证时执行的一条completed task基线`COUNT(*)`，另外两条`GROUP BY state`也分别检查了整库约28万行；应用自身的失败/租约扫描在每库51次调用中均检查0行，平均仅约0.2～0.7ms。Performance Schema会记录诊断SQL本身，看到异常计数后必须用语句摘要验证来源，否则容易为了监控查询误改业务索引。

本轮定位方法可以概括为：先看资源时间线确认MySQL高负载，再清空摘要并制造一个短而可复现的窗口；按累计耗时找SQL类别，再同时核对平均耗时、检查行数、执行计划、锁等待和文件等待；最后用digest排除诊断命令对指标的污染。当前证据将下一优化方向从“继续加Java CPU或盲目加索引”收敛为“减少每请求持久化事务/写放大，或验证MySQL执行资源与存储提交能力”。下一组实验只扩大MySQL CPU并保持内存、持久化参数、应用拓扑和流量不变：若QPS明显提升，说明2核执行能力是主要约束；若COMMIT仍约14ms且QPS改善很小，则fsync/存储延迟才是更强约束。

#### 7.13.20 MySQL从2核扩到4核：小幅改善证明提交I/O才是更强约束

本轮只把`lab_mysql`从`2C4G`扩大到`4C4G`：CPU亲和性由物理核2/3及超线程10/11，扩大为物理核2/3/6/7及超线程10/11/14/15；应用仍为单体`2C4G/c2`，Redis与RabbitMQ资源不变，MySQL内存不变，`innodb_flush_log_at_trx_commit=1、sync_binlog=1`不变。这样可以把“更多MySQL执行时间”与“更大缓存、弱化刷盘、更多应用资源”分离。

正式实验前还纠正了一次压测工具错误。第一次预热使用`wrk -t2`，却向Lua传入了`-- 1 0`。脚本用第一个参数计算用户步长，因此两个工作线程生成的用户序列变成：

```text
线程0：perf980-000000、000001、000002……
线程1：perf980-000001、000002、000003……
```

两个线程几乎持续并发请求同一用户。一个请求创建并提交`create`订单后，另一个请求可能在订单被改成`used`前复用同一订单，最终两个事务尝试写入相同`order_id`的中奖记录，唯一索引拦截后表现为业务码`0003`。曾一度把12位数字误判为随机碰撞，并临时扩大ID字符空间；但字母数字ID仍立即出现相同重复，反证根因是“同一订单被并发处理”，而不是“两个生成器随机得到相同ID”。该临时代码已全部撤销，8张分表也不存在“中奖记录已存在但订单仍为create”的残留。12位随机数字本身仍是长期技术债，但不能用这次错误流量作为它已经碰撞的证据。

正确命令必须让Lua参数与wrk线程数一致：

```bash
wrk -t2 -c20 -d30s --timeout 3s --latency \
  -s docs/perf/wrk-draw.lua \
  http://127.0.0.1:8091 -- 2 0
```

正确参数下5秒验证和15秒热身的HTTP、业务码及奖品校验均为0异常。待MQ排空后，把MySQL与Redis库存统一重置为60000，记录`completed task=572853、DLQ=9`，清空Performance Schema摘要，再执行三轮正式`c20/30s`。每轮结束均等待MQ排空，并确认InnoDB脏页、pending fsync和当前行锁等待回到0后再开始下一轮：

| 指标 | 第1轮 | 第2轮 | 第3轮 | 4核中位数 | 2核诊断轮 | 观察变化 |
|---|---:|---:|---:|---:|---:|---:|
| QPS | 201.80 | 204.88 | 210.13 | 204.88 | 192.06 | +6.67% |
| 平均延迟 | 98.84ms | 98.68ms | 95.43ms | 98.68ms | 104.42ms | -5.50% |
| P50 | 93.97ms | 91.29ms | 89.35ms | 91.29ms | 100.01ms | -8.72% |
| P99 | 209.36ms | 236.09ms | 211.53ms | 211.53ms | 222.36ms | -4.87% |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | - |
| 队列采样峰值 | 3056 | 3358 | 3438 | 3358 | - | - |
| 队列排空时间 | 28s | 24s | 30s | 28s | - | - |

2核侧只有一轮同长度诊断数据，因此`+6.67%`只能作为当前数据规模下的强烈迹象，不能替代完整ABBA三轮对照；但资源与等待数据已经足够判断数量级。4核窗口中MySQL CPU稀疏采样的各轮中位数约117.91%～138.56%，全局峰值仅152.50%，远低于可用的400%。如果2核执行能力是主瓶颈，扩大到4核后应看到CPU继续增长并换来接近线性的吞吐提升；实际增加的两个核大部分时间处于空闲。

三轮语句摘要也没有发生质变：两库COMMIT合计54624次，平均仍为13.175～13.241ms；task完成UPDATE平均20.898～21.054ms；task INSERT平均5.285～5.387ms。相比2核诊断窗口COMMIT约14.0ms，提交延迟只改善约6%，与QPS提升幅度一致。文件等待仍由InnoDB data file `193.015s`、redo log file `128.656s`、doublewrite file `118.879s`和binlog `77.725s`主导；表锁累计仅`0.223s`，`Innodb_log_waits=0`，最终行锁等待为0。

数据闭环为：MySQL与Redis库存均从60000降到41425，减少18575；`completed task`从572853增加到591428，增量同为18575。三轮wrk收到响应18515次，另有60个请求在wrk停止统计后完成服务端提交；wrk共发出18578次，剩余3次没有形成业务提交。最终`send_award ready=0、unacked=0`，DLQ仍为9，正式窗口没有新增Deadlock、Duplicate、ERROR或Exception。实验结束后MySQL已恢复`2C4G`及原CPU亲和性。

结论是：MySQL的2核限制确实造成了约6%的额外排队，但不是当前第一主因；同步小事务的redo、doublewrite、binlog和fsync才是更强约束。继续堆CPU的性价比很低。下一步应优先研究如何减少每个请求约2.9次持久化提交，或在不改变正确性语义的前提下合并task完成写；不能为了跑分把正式`1/1`持久化长期改成`2/0`。

#### 7.13.21 从COMMIT摘要反推代码事务边界

两库三轮共有54624条显式COMMIT，而最终成功业务增量为18575，比例为`2.94 COMMIT/请求`。沿调用链检查三个`TransactionTemplate`，可以把这个比例映射回实际业务：

1. `ActivityRepository.saveCreatePartakeOrderAggregate`：扣减总/月/日额度并插入参与订单；
2. `AwardRepository.saveUserAwardRecord`：插入中奖记录和task，并把参与订单从create改为used；
3. `AwardRepository.saveGiveOutPrizesAggregate`：消费者把中奖记录改为completed并增加积分账户。

这三个显式事务解释了约3次COMMIT。MQ发布收到Confirm后，`TaskService.completePublishedTask -> TaskRepository.completeClaimedTask`还会执行一次task完成UPDATE；该调用不在`TransactionTemplate`中，在`autocommit=1`下由语句自身提交，所以摘要中不会再出现一条独立的`COMMIT`文本，但仍要完成redo/binlog持久化。它平均约21ms，说明端到端实际上接近4个持久化边界/成功抽奖。

不能为了让HTTP数字好看就简单删除即时发布：那只会把RabbitMQ Confirm和task完成提交从请求线程转移到定时任务，端到端写入总量没有减少，队列与处理延迟反而增大。真正减少提交次数可以考虑批量落库多个已Confirm的task完成状态，但需要同时设计有界缓冲、定时/数量触发flush、CAS owner校验、部分失败重试、进程崩溃后的租约恢复和重复投递幂等，复杂度明显高于单条更新，不作为第一项代码改造。

更低风险的候选是先减少task写放大。`sys.schema_redundant_indexes`确认`idx_state(state)`同时被`idx_task_ready(state,next_retry_time,id)`和`idx_task_lease(state,lease_until,id)`的最左前缀覆盖；使用`IGNORE INDEX(idx_state)`模拟删除后，失败/租约OR扫描改走`idx_task_ready`，过期任务清理继续走`idx_task_lease`，估算行数分别只有2和1。下一步可以只删除两个分库task表的`idx_state`，保持`idx_create_time`不动，再执行2核三轮A/B。若收益很小，就应停止在二级索引上微调，转向更高收益但更复杂的task完成批量提交设计。

#### 7.13.22 删除冗余idx_state：单条写入变快，但端到端QPS没有可确认提升

本轮验证`task.idx_state(state)`是否值得保留。它之所以是候选，不只是因为`sys.schema_redundant_indexes`给出了提示，而是因为两个仍需保留的联合索引都以`state`开头：

```text
idx_task_ready(state, next_retry_time, id)
idx_task_lease(state, lease_until, id)
```

根据B+Tree的最左前缀规则，只按`state`查找时，这两个联合索引都能承担`idx_state`的功能。反过来，每次插入task时，InnoDB都要向每个二级索引插入一条索引记录；task从`processing`改成`completed`时，所有包含`state`的索引还要删除旧键并插入新键。因此，单列`idx_state`虽然读能力重复，写维护成本却是真实存在的。

删除前没有直接执行DDL，而是先完成三项验证：

1. 两个分库的`sys.schema_redundant_indexes`均把`idx_state`判定为被联合索引覆盖；
2. 使用`IGNORE INDEX(idx_state)`模拟删除，失败/租约调度查询仍走`idx_task_ready`；
3. 过期租约清理查询仍走`idx_task_lease`，估算扫描行数分别为2和1。

随后在MySQL恢复为`2C4G`、应用仍为单体`2C4G/c2`、`innodb_flush_log_at_trx_commit=1、sync_binlog=1`的条件下，先执行一轮删除前A组，再删除两个分库的索引：

```sql
ALTER TABLE big_market_01.task
    DROP INDEX idx_state,
    ALGORITHM=INPLACE,
    LOCK=NONE;

ALTER TABLE big_market_02.task
    DROP INDEX idx_state,
    ALGORITHM=INPLACE,
    LOCK=NONE;
```

初始化脚本`big_market_01.sql`和`big_market_02.sql`也同步移除了该索引。删除后重新执行`EXPLAIN`，调度OR查询使用`idx_task_ready`，过期清理使用`idx_task_lease`，执行计划没有退化。应用健康检查为UP，调度任务未出现异常。

固定使用正确的`wrk -t2 -c20 -d30s ... -- 2 0`流量，删除前A组和删除后三轮B组结果如下。每轮开始前把MySQL与Redis库存统一恢复为60000，并等待上一轮MQ排空：

| 指标 | 删除前A | 删除后B1 | 删除后B2 | 删除后B3 | 删除后中位数 | 中位数相对A |
|---|---:|---:|---:|---:|---:|---:|
| QPS | 190.80 | 183.69 | 184.02 | 191.15 | 184.02 | -3.55% |
| 平均延迟 | 105.10ms | 108.69ms | 108.68ms | 104.93ms | 108.68ms | +3.41% |
| P50 | 98.55ms | 106.19ms | 103.56ms | 99.89ms | 103.56ms | +5.08% |
| P99 | 229.08ms | 212.02ms | 221.68ms | 226.13ms | 221.68ms | -3.23% |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | - |
| 队列采样峰值 | 3382 | 2666 | 3221 | 3400 | 3221 | - |

不能把中位数`-3.55%`解释为“删除索引让系统变慢”。三轮B自身从183.69到191.15 QPS，离散范围已经大于候选优化的预期收益；同时P99反而改善，指标方向并不一致。更关键的是Performance Schema揭示了两层不同的结果：

- A组task INSERT加权平均约`7.26ms`；B1约`6.81ms`，B2+B3约`6.51ms`，删除索引后单条插入耗时下降约6%～10%；
- A组显式COMMIT加权平均约`13.55ms`；B1约`14.39ms`，B2+B3约`14.02ms`，同期刷盘反而变慢；
- B2+B3累计文件等待仍由InnoDB data file `122.239s`、redo log `81.488s`、doublewrite `74.021s`和binlog `48.096s`主导，而表锁只有`0.154s`。

这解释了为什么“SQL局部优化成立”却没有表现为“端到端QPS提升”：删除`idx_state`只减少一次B+Tree维护，既不减少每次抽奖接近4个持久化边界，也不减少redo/binlog的fsync次数。INSERT节省的不到1ms，被每次约14ms且会波动的多次COMMIT覆盖。

数据闭环正常。A组`completed task`从591428增至597176、库存从60000降至54252，增量均为5748。三轮B共新增16838条completed task；最终B3的MySQL与Redis库存均为54242。最终`send_award ready=0、unacked=0`，Redis dirty set和processing owner hash均为0，DLQ仍为9，本次窗口没有新增Deadlock、ERROR或Exception。两个运行库均确认`idx_state`数量为0。

最终决定是保留删除结果。理由不是它提高了QPS，而是它在读路径上已经被联合索引覆盖，删除后执行计划和功能均正常，并且task INSERT成本有可重复的下降。学习上的关键区别是：**冗余索引清理属于降低写放大和长期存储成本；它不等于减少事务持久化次数。** 当前下一阶段的主要矛盾仍然是多事务、多次COMMIT与磁盘同步等待，不应继续在小索引上追求无法稳定测出的百分点。

#### 7.13.23 Publisher Confirm后的task完成批处理：实现完成，等待A/B验证

在确认请求侧事务1和事务2分别表达“创建参与订单”和“保存中奖结果+可靠消息”两个不同业务不变量后，不再为了少一次COMMIT强行合并它们。更小且职责单一的优化点是：保留即时发布RabbitMQ，只合并Publisher Confirm成功后的task完成更新。

原流程中，每条消息Confirm成功后都会执行一次：

```sql
UPDATE task
SET state = 'completed', ...
WHERE id = ?
  AND user_id = ?
  AND state = 'processing'
  AND owner_token = ?;
```

这条语句位于显式事务之外，在`autocommit=1`下每条任务都是一个独立事务。新实现增加`TaskCompletionBatcher`：Confirm成功后先把`taskId、userId、messageId、ownerToken`快照放入容量5000的有界内存队列，达到50条或等待50ms后刷新。队列满、批处理关闭或入队异常时，立即退化为原有单条CAS更新，不牺牲可用性。

批量持久层不能直接在DAO方法上使用现有`@DBRouter`。一个批次包含多个userId，注解无法推导唯一分库；实现按照db-router 1.0.2相同的扰动哈希算法先按分库分组，再手工设置ThreadLocal分库路由。每个分库内按task主键升序排序，并执行一条带多个OR分支的UPDATE。统一加锁顺序用于降低多个实例并发刷新时的反向加锁死锁概率；SQL仍逐项校验`id + user_id + owner_token + processing`，迟到的旧owner不能完成已经被新owner重新认领的任务。

可靠性边界保持不变：RabbitMQ Confirm仍发生在数据库事务外；Confirm失败继续走原失败/重试状态机。若Confirm成功后进程在批量落库前崩溃，task仍保持processing，租约到期后现有Job会重新发布，因此不会丢消息，但可能重复消息，继续依赖消费者的messageId幂等。批量数据库异常时，任务重新进入内存队列并退避1000ms；停机最多刷新3000ms，剩余任务同样交给租约恢复。

当前默认参数为：

```yaml
completion-batch-enabled: true
completion-batch-size: 50
completion-flush-interval-ms: 50
completion-buffer-capacity: 5000
completion-retry-delay-ms: 1000
completion-shutdown-timeout-ms: 3000
```

使用Java 17执行了三组定向测试，共6个测试、0失败：

1. 新task与恢复task在Confirm后都进入批处理，不再立即单条更新；
2. 缓冲区拒绝时退化为单条CAS更新；
3. 多条完成命令合并成一次repository调用；
4. 数据库异常后任务重新入队，解除退避后能够成功刷新；
5. 不同userId按现有哈希算法正确拆到两个分库；
6. 同一分库的task按主键升序提交。

另执行一次关闭定时Job的Spring Boot上下文测试，确认`TaskCompletionBatcher`依赖注入、MyBatis批量Mapper解析以及Redis/RabbitMQ连接初始化均成功；该测试1个、0失败。

这一步目前只能说明代码路径、降级和分库逻辑通过测试，不能说明QPS已经提升。下一节继续在相同`2C4G、1/1、t2/c20/30s`条件下执行关闭批处理与开启批处理的A/B，重点比较task完成UPDATE的语句次数、事务总数、COMMIT等待、QPS、P99、MQ排空时间及最终数据闭环。

#### 7.13.24 task完成批处理A/B：完成UPDATE减少约90%，中位QPS提升11.05%

本轮使用同一个新镜像，只通过`APP_CONFIG_MQ_TASK_COMPLETION_BATCH_ENABLED`切换实验组，避免把代码版本差异混入结果。A组关闭批处理，继续执行每条Confirm对应一次单条UPDATE；B组开启批处理，参数保持`batchSize=50、flushInterval=50ms、bufferCapacity=5000`。两组都使用单体应用`2C4G/c2`、MySQL `2C4G`、消费者并发2、RabbitMQ prefetch 1、`innodb_flush_log_at_trx_commit=1、sync_binlog=1`以及正确的`t2/c20/30s -- 2 0`流量。

每组先执行两次预热，待`send_award ready/unacked`归零后才把MySQL与Redis库存统一重置为60000、记录completed task基线并清空Performance Schema摘要。每轮正式测试也在开始前恢复库存，结束后等待MQ完全排空，再核对库存与task状态。A、B各执行三轮，结果如下：

| 指标 | A1 单条 | A2 单条 | A3 单条 | A中位数 | B1 批量 | B2 批量 | B3 批量 | B中位数 | 中位数变化 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| QPS | 166.80 | 164.83 | 165.05 | 165.05 | 182.46 | 184.05 | 183.29 | 183.29 | +11.05% |
| 平均延迟 | 120.04ms | 121.08ms | 120.79ms | 120.79ms | 109.52ms | 108.38ms | 109.06ms | 109.06ms | -9.71% |
| P50 | 115.93ms | 116.73ms | 118.98ms | 116.73ms | 104.75ms | 105.31ms | 104.05ms | 104.75ms | -10.26% |
| P75 | 143.66ms | 145.15ms | 145.36ms | 145.15ms | 130.95ms | 132.21ms | 130.75ms | 130.95ms | -9.78% |
| P90 | 172.57ms | 174.39ms | 168.95ms | 172.57ms | 157.98ms | 156.47ms | 157.27ms | 157.27ms | -8.87% |
| P99 | 240.39ms | 227.82ms | 224.01ms | 227.82ms | 205.87ms | 203.87ms | 219.94ms | 205.87ms | -9.63% |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | - |
| 队列采样峰值 | 2810 | 2762 | 2936 | 2810 | 3533 | 3709 | 3569 | 3569 | +27.01% |

队列峰值上升不是批处理退化的证据。B组HTTP吞吐提高后，30秒内进入RabbitMQ的消息也增加约11%；发奖消费者仍只有2个且prefetch为1，因此生产速率提高会暂时形成更高积压。三轮B结束后队列都能排空，说明批处理优化的是Confirm后的task完成写，不是发奖消费者本身。若目标是缩短异步发奖等待，消费者容量仍是独立的下一问题。

Performance Schema直接解释了吞吐变化：

| task完成写指标 | A 单条更新 | B 批量更新 | 变化 |
|---|---:|---:|---:|
| SQL执行次数 | 14807 | 1651 | 绝对值-88.85% |
| 影响行数 | 14877 | 16566 | B多处理11.35% |
| 每1000行需要的UPDATE | 995.29 | 99.66 | -89.99% |
| 每条UPDATE平均影响行数 | 1.00 | 10.03 | 约10倍合并 |
| UPDATE累计等待 | 362.563s | 46.659s | -87.13% |
| 平均到每个完成行的等待 | 24.37ms | 2.82ms | -88.44% |

配置允许最多50条，但实测平均批量只有约10条，这是正常的。当前到达速率约183条/秒，任务还要按两个分库拆分；50ms时间触发通常先于50条数量触发，所以单库每次只能积累个位数到十余条。它仍把约十次autocommit持久化合并为一次，已经获得主要收益。盲目把flush间隔继续扩大虽然可能形成更大批次，却会增加task停留在processing的时间、崩溃后的重复发布窗口和停机刷新压力。

显式`COMMIT`摘要从A的44032次增至B的48700次，不能据此得出“提交更多了”。前文已经确认task完成UPDATE位于显式事务外，其autocommit不会产生一条独立的`COMMIT`文本；该摘要主要对应请求与消费者的三个显式事务，并会随B组业务量增加。按完成行归一化后，显式COMMIT约从2.96次/行变为2.94次/行，基本不变。能包含autocommit边界的全局transaction摘要则从A的`225037 / 14877 = 15.13`次/完成行降为B的`233977 / 16566 = 14.12`次/完成行，约少一次，方向与“合并task完成事务”一致。该全局表也包含调度和诊断事务，因此只能作为辅助证据；最强证据仍是批量UPDATE的执行次数、影响行数和累计等待。

正确性闭环全部通过。A组completed task从617464增至632437，共增加14973；B组正式基线为636083，结束为652649，共增加16566。B三轮逐轮completed增量分别为5497、5546、5523，与各轮MySQL和Redis库存减少量完全相等。最终MySQL与Redis库存均为54477，task只有历史上的1条dead、没有create/fail/processing残留；`send_award ready=0、unacked=0、consumers=2`，DLQ保持9，Redis dirty set、processing owner和deadline均为0，当前行锁等待为0。

B组正式窗口新增12条日志，全部是消费者处理超过100ms的慢消费WARN；没有Deadlock、ERROR、Exception、Duplicate、批量刷新失败、CAS未命中或重新入队失败。实验结束后保留批处理开启状态。

这次定位和验证形成了一条完整学习链：先从JFR和Performance Schema发现task完成主键UPDATE本身不扫描多行，却因“一条消息一个autocommit”累计耗时很高；再沿代码确认它位于Publisher Confirm回调、且不属于必须与请求业务合并的事务；随后提出只合并完成状态写的假设，用开关做同镜像A/B；最后同时用QPS、延迟、SQL次数、影响行数、事务摘要和库存/task/MQ闭环证明收益与正确性。关键不是“看到慢SQL就加索引”，而是识别慢的来源究竟是扫描、锁、CPU，还是大量小事务的固定持久化成本。

#### 7.13.25 发奖消费者并发2/4：HTTP不变，队列排空时间下降65.52%

task完成批处理提高HTTP吞吐后，`send_award`队列峰值反而上升，说明生产能力已经超过两个发奖消费者的同步处理能力。本轮只把`app.config.send-award-consumer-concurrency`从2改为4，其他条件保持不变：同一批处理镜像、单体应用`2C4G/c2`、MySQL `2C4G`、RabbitMQ prefetch 1、`innodb_flush_log_at_trx_commit=1、sync_binlog=1`及`t2/c20/30s -- 2 0`流量。Compose中的并发配置改为`${SEND_AWARD_CONSUMER_CONCURRENCY:-2}`，默认仍是2，实验通过环境变量覆盖为4。

每组先确认队列为空并执行预热，随后把MySQL与Redis库存统一恢复为60000、清空Performance Schema摘要，再执行三轮正式测试。每轮从wrk停止后继续每秒读取队列，以“停压后的最高ready时刻”作为排水起点，以`ready=0、unacked=0`作为终点。这样测到的是不再产生新消息时的纯排水能力，避免用“压测期间生产量减消费量”的净积压变化冒充消费者吞吐。

| 指标 | c2第1轮 | c2第2轮 | c2第3轮 | c2中位数 | c4第1轮 | c4第2轮 | c4第3轮 | c4中位数 | 中位数变化 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| HTTP QPS | 176.34 | 176.79 | 179.22 | 176.79 | 180.36 | 175.20 | 175.96 | 175.96 | -0.47% |
| 平均延迟 | 113.17ms | 112.83ms | 112.43ms | 112.83ms | 110.80ms | 114.07ms | 113.70ms | 113.70ms | +0.77% |
| P50 | 109.88ms | 108.50ms | 106.96ms | 108.50ms | 106.74ms | 110.22ms | 107.86ms | 107.86ms | -0.59% |
| P99 | 217.06ms | 207.09ms | 264.11ms | 217.06ms | 219.34ms | 215.58ms | 219.89ms | 219.34ms | +1.05% |
| HTTP/业务/奖品异常 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | - |
| 队列峰值 | 3603 | 3398 | 3728 | 3603 | 1626 | 1946 | 2002 | 1946 | -45.99% |
| 排空时间 | 25.739s | 29.892s | 29.913s | 29.892s | 13.398s | 9.255s | 10.308s | 10.308s | -65.52% |
| 纯排水速度 | 139.98/s | 113.68/s | 124.63/s | 124.63/s | 121.36/s | 210.26/s | 194.22/s | 194.22/s | +55.84% |

HTTP指标的变化全部在约1%以内，不能宣称并发4提高了请求吞吐。消费者执行的是RabbitMQ后台线程，增加它的直接目标是降低异步等待；同时它会与HTTP线程共享同一个JVM、连接池和MySQL，因此HTTP不退化本身就是重要结果。异步指标则有数量级足够大的、一致方向的改善：队列峰值约减半，排空时间缩短约三分之二，纯排水中位数提高55.84%。

纯排水单轮从121.36/s到210.26/s波动较大，不能只取最快值。停压瞬间仍存在InnoDB脏页、group commit批次和少量请求尾流；并发4的积压本身也更小，使十秒左右的短窗口对一秒采样边界更敏感。因此结论以三轮中位数为主，并用队列峰值和排空时间交叉验证。

并发提升不是免费收益。正式窗口前约30秒的稀疏资源样本显示，应用CPU中位数从78.40%升至97.11%，MySQL CPU从141.45%升至159.05%；两组成功量几乎相同，显式COMMIT次数分别为47194和47177，但COMMIT累计等待从796.964s增至851.910s，单次加权平均约从16.89ms升至18.06ms。也就是说，4个消费者让更多事务并行重叠，缩短了整个队列的完成时间，却增加了单个事务在共享MySQL提交链路中的排队。不能把“整体排空更快”误解成“每条消息处理更快”。

日志也体现了这个区别。超过100ms的慢消费WARN从16条增至38条，但最大`deliveryLagMillis`从25783ms降至9211ms，最大`processingElapsedMillis`从333ms降至210ms。WARN条数增加表示更多并行事务跨过100ms固定阈值；投递延迟显著下降才表示用户等待发奖的尾部时间改善。阈值计数、单条处理时长和队列等待必须分开解释。

数据闭环全部通过。并发2三轮completed task共增加16042，并发4共增加16018；每轮都与MySQL、Redis库存减少量完全一致。最终task没有create/fail/processing残留，`send_award ready=0、unacked=0、consumers=4`，DLQ保持9，当前行锁等待为0；两组都没有Deadlock、ERROR、Exception、Duplicate、批处理失败或CAS未命中。

工程结论是：若目标是提高HTTP QPS，并发4没有收益；若目标是缩短异步发奖延迟，在当前`2C4G`流量下并发4有效，代价是应用和MySQL CPU更高、单次COMMIT等待略增。当前实验容器保留4个消费者用于后续观察，但Compose默认值仍保留2，避免未经容量决策就永久修改默认配置。上线选择4时应同时监控MySQL CPU、COMMIT延迟和连接池等待；继续盲目加到8很可能只会放大数据库竞争，下一步应先分析消费者事务内部是否还有可减少的提交或写入。

#### 7.13.26 消费者事务拆解：正常路径已经是单事务，主要时间在数据库等待

沿代码调用链检查`SendAwardCustomer -> AwardService.distributeAward -> UserCreditRandomAward.giveOutPrizes -> AwardRepository.saveGiveOutPrizesAggregate`，正常首次消费的实际步骤为：事务外查询`award_key`，奖品配置未随消息有效传递时再查询`award_config`；事务内先把中奖记录从`create`条件更新为`completed`以取得幂等执行权，再原子累加积分账户，最后提交一次事务。只有中奖状态UPDATE影响0行时才回查记录判断重复消息，只有积分账户不存在时才INSERT。

并发4三轮的Performance Schema摘要如下。COMMIT包含HTTP与消费者的所有显式事务，不能全部归给消费者，但其他SQL的调用次数与约16018条正式消息基本一致：

| 操作 | 调用次数 | 检查行 | 影响行 | 累计耗时 | 平均耗时 |
|---|---:|---:|---:|---:|---:|
| 显式COMMIT（全链路） | 47177 | 0 | 0 | 851.910s | 18.058ms |
| 中奖记录create→completed UPDATE | 15966 | 16006 | 15999 | 117.036s | 7.330ms |
| 积分账户原子累加UPDATE | 15730 | 15949 | 15913 | 5.395s | 0.343ms |
| 查询award_key | 15516 | 15820 | 0 | 3.265s | 0.210ms |
| 查询award_config | 15638 | 15906 | 0 | 1.668s | 0.107ms |
| 幂等失败回查 | 0 | 0 | 0 | 0 | - |
| 积分账户INSERT | 0 | 0 | 0 | 0 | - |

两个UPDATE的执行计划都已验证：中奖记录使用唯一索引`uq_order_id`，积分账户使用`uq_user_id`，均估算只访问1行。奖品配置表也使用`uq_award_id`只读1行。正式窗口表锁累计仅0.252秒，当前行锁等待和`Innodb_log_waits`均为0。因此中奖记录UPDATE的7.33ms不是全表扫描或缺少索引，继续添加相似索引不会解决问题；它反映较大中奖记录表的数据页访问、并发写入和共享数据库I/O等待。积分账户表只有约500个压测用户，热页常驻缓存，所以同样更新1行只需约0.34ms。

本轮120秒JFR覆盖并发4的启动、预热和部分正式窗口。4个消费者线程合计只有83个ExecutionSample，占全部767个样本约10.8%，叶子栈分散在MyBatis、反射、HashMap和事务框架，没有Java计算热点。相反，消费者线程访问MySQL 3306的SocketRead共4039次，合计等待73.334秒，平均18.156ms，4个线程各自平均约18.05～18.27ms。这与Performance Schema的提交等待数量级一致，证明消费者大部分时间在等MySQL响应。

当前事务边界本身是合理的：中奖状态更新既是幂等门闩，也是“只有首次消费才能加积分”的执行权；它必须与积分累加处于同一事务。若为了少等待而拆成两个事务，可能出现中奖状态已经completed但积分没有增加，重试又会被幂等条件拦截，造成永久少发积分。ACK也必须发生在事务成功之后，不能提前。

低风险候选是把`award_key`和`award_config`合并为一次查询、放入本地缓存，或者保证消息携带有效配置；但两次查询合计只有约0.317ms/条，即使完全消除也只占当前消费者数据库等待的小部分，预期不能带来数量级收益。真正能继续减少固定提交成本的方案是批量消费、让多条消息共享一次数据库事务，但它会引入RabbitMQ批量ACK、部分失败、同用户锁顺序、批次重试和幂等恢复等复杂度，不能直接修改。

随后在当前约69万条completed task的数据规模下执行纯消费者排水诊断。保持4消费者与prefetch 1不变，先用`t2/c20/60s`制造积压；该生产阶段只用于造数，不作为正式HTTP容量结果。wrk停止时记录`ready=2673、unacked=4`，清空Performance Schema三个摘要表只耗时111ms，清空前后ready均为2673。请求尾流继续发布消息，使停压后采样峰值达到2953；队列随后在14.398秒内归零，纯排水约205.10条/秒。

排水窗口摘要如下。RabbitMQ管理统计存在刷新延迟，且TRUNCATE时少量语句可能正在执行，因此SQL次数与采样峰值不会严格相等；本窗口用于分析平均耗时和相对贡献，不用二者差值推断消息丢失：

| 消费者操作 | 调用次数 | 平均耗时 | 混合HTTP窗口平均耗时 | 排水窗口变化 |
|---|---:|---:|---:|---:|
| COMMIT | 2737 | 10.175ms | 18.058ms | -43.65% |
| 中奖状态UPDATE | 2816 | 1.205ms | 7.330ms | -83.56% |
| 积分账户UPDATE | 2716 | 0.195ms | 0.343ms | -43.15% |
| 查询award_key | 2667 | 0.178ms | 0.210ms | -15.24% |
| 查询award_config | 2730 | 0.120ms | 0.107ms | +12.15% |

按平均值相加，一条正常消息的主要数据库语句约11.873ms，其中COMMIT约占85.7%；两次配置查询合计只有0.298ms，约占2.5%。停掉HTTP后，两次只读配置查询基本不变，而中奖UPDATE、积分UPDATE和COMMIT明显下降，尤其中奖UPDATE下降83.56%。这证明混合窗口中的7.33ms不是索引扫描，而是HTTP和消费者同时写库时的数据页、I/O与提交排队。

文件等待与结论一致：排水窗口InnoDB data file累计14.935秒、redo log 8.719秒、doublewrite 6.007秒、binlog 4.937秒，表锁只有0.012秒，最终行锁等待为0。排水阶段稀疏资源样本中应用CPU约23%～32%、MySQL约56%～68%，都没有计算饱和；增加消费者能提速，是因为它让多个等待数据库的事务重叠，而不是增加Java计算能力。

本轮生产阶段服务端新增8527个completed task，MySQL与Redis库存均从60000降到51473，历史209条create中奖记录没有增加。最终`send_award ready=0、unacked=0、consumers=4`，DLQ保持9，没有Deadlock、ERROR、Exception、Duplicate、批量刷新失败或行锁残留。新增247条日志全部是超过100ms的慢消费WARN，符合持续60秒制造积压时的预期。

至此已经不需要继续证明“消费者在等什么”：主要固定成本就是每条消息一次持久化COMMIT。合并/缓存配置查询可以作为低风险整洁性优化，但预期吞吐收益很小；若要获得显著提升，只剩改变提交粒度，例如小批量事务或把积分变化先写入可批量处理的可靠任务。进入代码设计前必须先明确可接受的发奖延迟、批次内部分失败语义和RabbitMQ ACK策略，不能只根据性能数字直接合并事务。

#### 7.13.27 五分钟稳定性基线：系统没有雪崩，但混合负载下消费能力低于生产能力

为了判断当前消费者瓶颈是否已经影响异步延迟，2026-12-02继续执行一轮长窗口稳定性测试。保持单体应用`2C4G`、4个`send_award`消费者、`prefetch=1`、MySQL `2C4G`、`innodb_flush_log_at_trx_commit=1`、`sync_binlog=1`和task完成批处理不变，HTTP固定使用正确的`wrk -t2 -c20 -d300s --timeout 3s --latency ... -- 2 0`。正式开始前确认队列为空、应用健康、4个消费者都在线，并把隔离活动980001的MySQL与Redis库存同步重置为100000，避免5分钟末段因库存耗尽改变业务路径。

监控没有每10秒扫描task表。`idx_state`已删除，对超过69万行的task按状态反复COUNT会人为增加数据库负载；生产窗口改用RabbitMQ累计publish/ack及其瞬时速率观察流量，业务表只在实验前后各核对一次。这是长时间压测必须注意的“观测成本”：监控SQL本身不能成为被测系统的主要工作。

HTTP结果：

| 指标 | 结果 |
|---|---:|
| 持续时间 | 300s |
| 发出请求 | 50680 |
| wrk收到响应 | 50659 |
| QPS | 168.81 |
| 平均延迟 | 118.52ms |
| P50 / P90 / P99 | 113.72 / 171.87 / 223.42ms |
| HTTP状态异常 / 业务码异常 / 非101奖品 | 0 / 0 / 0 |

生产期间RabbitMQ publish大多约156～190条/秒，ACK大多约104～134条/秒；按最终业务增量估算，消息产生速度`λ=50679/300≈168.93条/秒`。停压前观察到的ready至少为15008，说明生产窗口内约有35667条被完成，混合负载消费速度`μ₁≈(50679-15008)/300≈118.90条/秒`，净积压速度约50.03条/秒。该估算使用10～12秒粒度的队列采样峰值，适合判断容量级别，不应当作精确逐秒计数。

队列表现是近似线性增长而不是雪崩：`unacked`始终为4，对应4个消费者各处理1条；ACK持续前进，MySQL `Threads_connected`大多约68～76，`Threads_running`大多约14～27，行锁等待始终为0。应用CPU大多约61%～90%，MySQL大多约118%～183%。这说明消费者没有卡死或发生锁风暴，只是共享MySQL时稳定消费速度低于稳定生产速度。

wrk结束后仍有请求尾流，确认publish速率归零时记录`ready=12895、unacked=4`，42秒后队列完全归零，因此大积压下的纯排水速度`μ₂≈(12895+4)/42≈307.12条/秒`。排水阶段RabbitMQ瞬时ACK约234～323条/秒。它高于上一轮小积压测得的205.10条/秒，原因包括大队列让4个消费者持续饱和、数据库页和连接池已经热身，以及并发提交更容易形成group commit。纯排水吞吐不能代替混合负载吞吐：前者没有HTTP事务争用MySQL，回答的是“停流后恢复多快”；后者才回答“持续流量下会不会积压”。

消费者专属SQL在完整混合窗口中的平均耗时为：

| 操作 | 采样调用次数 | 平均耗时 |
|---|---:|---:|
| 中奖记录create→completed UPDATE | 50558 | 约5.99ms |
| 积分账户原子累加UPDATE | 49950 | 约0.35ms |
| 查询award_key | 49570 | 0.219ms |
| 查询award_config | 49678 | 0.106ms |

两个分库的COMMIT合计149613次、累计2902.593秒、加权平均约19.40ms。该统计同时包含HTTP和消费者事务，不能把全部COMMIT归给消费者；但调用数约为业务成功数的2.95倍，与当前每笔业务接近“两次同步提交加一次消费者提交”一致。文件等待仍由InnoDB data file 803.004秒、doublewrite 674.755秒、redo log 303.724秒和binlog 164.355秒主导；表锁累计只有0.826秒，最终`Innodb_log_waits=0、Innodb_row_lock_current_waits=0`。因此长窗口再次证明问题是大量小事务的持久化和共享I/O排队，而不是缺索引、行锁死锁或Java CPU计算。

最终数据完全闭环：completed task从696677增加到747356，增量50679；MySQL与Redis库存都从100000降到49321，同样减少50679；RabbitMQ publish和ack累计值都增加50679，主队列最终`ready=0、unacked=0、consumers=4`，DLQ保持9。wrk发出50680次而服务端形成50679笔业务提交，其中20笔在wrk停止接收响应后仍在服务端完成，另1次没有形成业务提交；这不是MQ丢失，因为服务端task、库存、publish和ack四者一致。新增错误日志实际都是慢消费WARN，没有Deadlock、ERROR、Exception、Duplicate或批处理刷新失败。

如果把“高峰结束后30秒内排空”或“消息延迟不超过10秒”作为暂定SLA，本轮不满足：确认停止发布后需要42秒排空，日志中的最大`deliveryLagMillis`约87.8秒。若真实业务允许约1～2分钟的高峰异步延迟，当前系统仍可保持正确并最终恢复；若要求更严格，下一步应设计小批量消费者事务以减少COMMIT次数，而不是继续增加索引或只缓存约0.325ms的配置查询。是否实施必须由业务SLA决定。

#### 7.13.28 小批量消费者方案：按分库分组提交，手动ACK隔离失败消息

本节只完成设计，不修改代码。目标是在保持“中奖状态与积分累加原子提交”和单消息幂等语义的前提下，减少消费者每条消息一次COMMIT的固定成本。首轮参数建议为`batchSize=5、receiveTimeout=20ms、concurrency=4`，并通过独立的`sendAwardBatchContainerFactory`只作用于`send_award`，不能全局改变其他消费者。

不能直接把任意5条消息放进同一个`TransactionTemplate`。当前路由是2库×4表，`DynamicDataSource`在事务开始取得连接时根据ThreadLocal数据库键选择实际DataSource；事务开始后再改变数据库键不会把已经绑定的连接切换到另一库。因此一个本地事务只能覆盖同一实际数据库。正确流程是先解析消息并计算路由，把一个Rabbit批次按db01/db02分成最多两组，再为每个数据库组分别开启一个本地事务。分表不要求额外事务：同一数据库连接可以在事务内更新不同后缀表，DAO路由切面负责在每条SQL执行前设置表键。

按当前两库均匀路由估算，5条消息触及数据库组数的期望为`2 × (1 - (1/2)^5) = 1.9375`，即平均约2次COMMIT，而不是原来的5次，消费者COMMIT理论上减少约61.25%。这不是把全部系统COMMIT减少61%；五分钟窗口每笔业务总计约2.95次提交，其中只有约1次属于消费者，因此全链路COMMIT预计从约2.95次/笔下降到约2.34次/笔，理论降幅约20.7%。实际收益仍需A/B测试，不能用公式代替实验。

每个数据库组进入事务前按`userId、orderId`稳定排序，并始终保持“先中奖记录create→completed，后积分账户累加”的锁顺序。批量事务会同时持有多位用户的锁；如果消费者A按用户甲→乙加锁、消费者B按乙→甲加锁，就可能重新制造循环等待。统一排序是批量化新增的必要约束，不是代码美化。相同用户在同一批中的多条积分可以逐条原子累加，首版不合并金额，先保持原有幂等门闩和审计粒度。

Rabbit监听器使用Spring AMQP 2.4.12已有的consumer batching能力：专用工厂设置`batchListener=true、consumerBatchEnabled=true、batchSize=5、receiveTimeout=20ms`。框架源码会把实际prefetch提升为`max(configuredPrefetch,batchSize)`，所以当前配置文件中的prefetch 1在该专用容器中实际至少为5；4个消费者最多约20条在途消息。监听方法接收原始`List<Message>`和当前Channel，以便保留每条消息的deliveryTag。

推荐使用MANUAL ACK，而不是让AUTO模式把整个Rabbit批次视为一个成功或失败单元：

1. 数据库组提交成功后，才对该组每条消息执行单条`basicAck(tag, false)`；
2. 数据库提交成功但ACK前进程崩溃时，Rabbit会重投；中奖记录状态CAS会把重复消息拦截，积分不会重复增加，然后补做ACK；
3. 数据库组失败时先整体回滚，不能ACK其中任何一条；
4. 对失败组降级为现有的逐条事务处理，以识别真正失败的消息；成功项单独ACK，最终仍失败的单条执行`basicReject(tag, false)`进入现有DLQ；
5. ACK与reject都在监听线程使用其Channel完成，不把Channel传给异步线程，因为Rabbit Channel不是供多个业务线程并发使用的对象。

专用批量监听器不再叠加当前容器级“整个回调重试3次”的语义，避免一批消息被双重重试。瞬时数据库异常可在数据库组层最多重试3次；组重试耗尽后才逐条降级。解析失败、缺少字段或不可恢复的业务状态不重试，直接只拒绝对应消息。这样一条毒消息不会让已经成功的其他4条一起进入DLQ。若首版为了简单继续使用AUTO ACK并让异常抛出，数据库正确性仍可依靠幂等保证，但最终重试耗尽会把整批消息送入DLQ，其中可能包含已经处理成功的消息，运维语义不清晰，因此不作为推荐最终方案。

代码职责建议分三层：监听器只负责解析、记录deliveryTag和ACK/reject；领域服务把消息转换为待发奖聚合并区分可批量的`user_credit_random`与未来不能批量的奖品类型；仓储层负责按实际数据库分组、设置数据库路由键、在每个`TransactionTemplate`内逐条执行中奖状态CAS和积分累加。非积分奖品或暂不支持批量的类型继续走现有单条路径，不能为了跑分假设所有奖品永远共享同一种落库逻辑。

实施分为两个可回退阶段：

1. 阶段A只引入专用批量容器、MANUAL ACK和逐条调用现有事务，不减少COMMIT；通过重复消息、解析失败、数据库异常、提交后ACK前崩溃等故障注入，先证明ACK与DLQ语义正确；
2. 阶段B再增加“同库组共享事务”，通过配置开关控制，关闭后立即回到阶段A逐条事务；这样性能变化可以归因于事务合并，而不是同时混入监听器和错误处理改造。

阶段B至少需要以下验证：同库不同分表的5条消息只提交1次；跨两个库的5条消息只提交2次；同一用户多条消息积分总额正确；批次中1条失败时其他消息不进DLQ；提交成功但ACK失败后重投不重复加积分；两个批次以相反输入顺序到达时排序后不产生死锁。性能A/B继续固定`t2/c20/c4/1-1`，验收指标为task、库存、publish、ack完全闭环，消费者COMMIT降到不高于约0.45次/消息，混合消费速度`μ₁`至少接近生产速度`λ`，积压斜率显著下降，HTTP P99不恶化超过10%，且DLQ、死锁和积分重复均为0。

#### 7.13.29 阶段A落地：先改变交付与ACK边界，不改变数据库事务边界

2026-12-02先实现上述阶段A，没有直接进入同库批量事务。新增专用`sendAwardBatchContainerFactory`，只为`send_award`启用consumer batching、`batchSize=5`、`receiveTimeout=20ms`、`prefetch=5`和MANUAL ACK；原单条监听器与批量监听器通过`app.config.send-award-batch-enabled`互斥启用，开关默认`false`，可以立即回退到原模式。

原监听器中的业务处理被抽到共享的`SendAwardMessageProcessor`。这样单条模式和批量模式执行完全相同的消息反序列化、发奖事务、幂等判断和慢消费统计，监听器只决定“怎样接收、怎样重试、何时ACK”。这是本次重构的关键：如果复制两份业务逻辑，之后即使性能数据不同，也无法判断差异来自批量交付还是两份逻辑已经发生偏移。

批量监听器按消息顺序逐条调用现有发奖事务。单条成功后立即执行`basicAck(deliveryTag, false)`；单条运行时异常最多尝试3次，最终失败时只对该消息执行`basicReject(deliveryTag, false)`，其余消息继续处理。`multiple=false`保证ACK不会连带确认前面或后面的消息。数据库已经提交但ACK发送失败时，监听器抛出AMQP异常并让连接恢复后重投；重投仍由原有订单状态CAS拦截重复发奖。阶段A因此验证的是批量容器、手动ACK和毒消息隔离语义，每条消息仍有一次独立数据库COMMIT，理论上不应期待它显著提高消费者吞吐。

构建和自动化验证使用JDK 17。第一次使用工作站默认JDK编译时，旧版Lombok访问新版javac内部字段产生`JCImport.qualid NoSuchFieldError`；这属于构建JDK不匹配，不是本次代码错误。切换`JAVA_HOME=/usr/lib/jvm/java-17-openjdk`后，7个模块离线打包全部成功。`SendAwardBatchCustomerTest`的3个用例全部通过，分别验证：正常消息逐条ACK、瞬时异常重试后ACK、永久异常尝试3次后只reject该消息且继续ACK同批其他消息。

随后重建`big-market-app:perf-2c4g`镜像，在单体`2C4G`环境以`batch=true、concurrency=4`启动。RabbitMQ管理接口实际返回4个消费者的prefetch均为5，即`[5,5,5,5]`；这比只检查YAML更可靠，因为它证明Broker看到的消费者配置已经改变。启动前队列为空，MySQL与Redis库存均为49321，completed task为747356，DLQ为9。

执行一次`t2/c20/5s -- 2 0`最小功能验收：wrk发出201次、收到180次响应，HTTP、业务码和奖品校验均为0异常；请求尾流结束后实际形成200笔业务提交。最终MySQL与Redis库存都从49321降到49121，completed task从747356增加到747556，三者增量完全相等；`send_award ready=0、unacked=0、consumers=4`，prefetch仍为`[5,5,5,5]`，DLQ仍为9，日志没有新增Deadlock、Duplicate、ERROR、Exception、reject或重试耗尽。

本轮35.94 QPS和较高延迟不能作为性能结论：它只有5秒，并且发生在容器刚重启、JIT、连接池和JFR仍处于冷启动阶段。本轮只回答“阶段A在真实消息下是否正确”。下一步应先做解析失败、暂时数据库失败和ACK失败等故障注入，再用与五分钟基线完全相同的热身、库存和`t2/c20/c4/1-1`条件对阶段A做对照；只有阶段A语义稳定后，才进入真正减少COMMIT次数的阶段B。

#### 7.13.30 阶段A故障注入：毒消息单独死信，重复消息不重复加积分

阶段A运行验收后继续做真实Broker故障注入。选择已完成订单`328043588066`对应的原始消息作为幂等样本，在毒消息前后快速发布共20份副本；中间插入一条唯一标记为`phase-a-poison-20261202-1`、`data=null`的非法消息。样本用户`perf980-000198`的积分基线为39853.23，completed task基线为747556，主队列为空，DLQ为9。

毒消息日志准确出现3次业务处理失败，时间依次为16:41:54.725、16:41:55.726、16:41:56.727，符合“首次执行加两次、间隔1秒重试”的配置；随后同一毫秒只出现1次`SendAwardBatchCustomer`重试耗尽日志。主队列最终`ready=0、unacked=0`，DLQ从9增加到10。使用RabbitMQ管理API的`ack_requeue_true`非破坏读取确认，新增死信payload正是该唯一标记消息，死信路由键为`send_award_dlq`。

20条已完成订单副本均被原有`create -> completed`状态门闩识别为重复消息并正常ACK。样本用户积分仍为39853.23，completed task仍为747556，证明重投没有重复增加积分，也没有改变原task。DLQ中的第10条是本轮有意保留的取证样本，后续统计必须把`DLQ=10`作为新基线，不能把它计为未知业务错误。

本轮运行在4个并发消费者下，Broker可以把21条消息分配给不同consumer，所以运行日志只能证明真实重试、单条reject、DLX路由和幂等链路正确，不能单独证明毒消息与某一成功消息必然位于同一个Java `List<Message>`。这一点由`SendAwardBatchCustomerTest`的永久失败用例补足：测试向同一次listener调用传入3条消息，验证中间消息重试3次后只被reject，而前后两条分别ACK。运行实验与单元测试回答的是不同层次的问题，不能用其中一个替代另一个。

#### 7.13.31 阶段B落地：先选数据库再开启事务，同库消息共享COMMIT

阶段A故障注入通过后实现阶段B，并新增独立开关`app.config.send-award-transaction-batch-enabled`，默认仍为`false`。只有批量监听和事务批量两个开关同时开启时才合并事务；关闭事务批量开关会退回已经验证过的阶段A，关闭批量监听开关则退回原单条监听器。

消息首先在trigger层解析成`PreparedAwardMessage`，保留messageId、orderId、deliveryLag和`DistributeAwardEntity`。领域服务再按实际`IDistributeAward`实现分组：不支持批量事务的奖品类型使用接口默认方法继续逐条发放；当前`user_credit_random`实现把消息转换为原有`GiveOutPrizesAggregate`后调用仓储批量方法。因此批量能力是奖品类型显式选择的，不能因为活动980001只有积分奖品就偷偷假设所有未来奖品都能共用相同事务。

仓储层使用与`DBRouterStrategyHashCode`完全相同的散列公式计算目标数据库，把一个Rabbit批次分成db01、db02两组。每组调用`TransactionTemplate.execute`前先执行`dbRouter.setDBKey(dbIndex)`。原因是`DataSourceTransactionManager`进入事务时就取得并绑定连接；如果进入回调后才切库，连接已经固定，后续ThreadLocal变化不能把事务迁移到另一数据库。进入事务后，每条记录仍调用`doRouter(userId)`选择对应分表；同一组用户都属于相同数据库，所以只改变表路由，不改变已绑定连接。

每个数据库组在加锁前统一按`userId、orderId`排序，然后仍保持“中奖记录create→completed CAS在前，积分账户累加在后”的单条锁顺序。排序不是为了结果美观，而是避免两个批次分别按甲→乙和乙→甲取得账户行锁，形成循环等待。一个5条Rabbit批次如果跨两个库，正常只产生2次本地COMMIT；如果全部属于同一个库，只产生1次。它不是分布式事务：db01组可能先提交、db02组随后失败。此时监听器会重试整个批次，已提交组由completed状态门闩幂等拦截，失败组继续处理；批次重试耗尽后再逐条降级，成功消息ACK，最终失败消息单独reject。

ACK异常与数据库批次异常被刻意分开。只有`processBatch`抛出的业务/数据库异常才触发逐条降级；批次已提交后，如果`basicAck`期间Channel异常，则直接把异常交给容器，让Broker重投尚未确认的消息。不能把ACK失败误判为数据库失败后在同一个已损坏Channel上继续逐条处理，否则会混淆“业务未提交”和“提交成功但确认丢失”两类故障。

自动化验证共6个用例全部通过。其中5个监听器用例覆盖阶段A成功、瞬时重试、毒消息隔离，以及阶段B批次成功和批次失败后逐条降级；仓储测试故意把5条跨两个数据库的消息逆序输入，验证`TransactionTemplate.execute`恰好2次、db01/db02各选择一次、5条更新全部执行，并捕获DAO调用顺序确认其按“数据库、userId、orderId”稳定排序。JDK 17离线打包的7个模块全部成功。

运行验收重建镜像后，以`batch=true、transaction-batch=true、concurrency=4、batchSize=5、prefetch=5`启动。应用健康为UP，Broker实际看到4个消费者的prefetch均为5。验收前MySQL与Redis库存均为49121，completed task为747556，DLQ基线为10；执行`t2/c20/5s -- 2 0`后，wrk发出392次、收到371次响应，HTTP、业务码和奖品校验均为0异常，最终形成391笔业务提交。MySQL与Redis库存都降到48730，completed task增加到747947，三者增量均为391；主队列最终`ready=0、unacked=0`，DLQ保持10，没有批次重试、逐条降级、Deadlock、Duplicate、ERROR或Exception。

本轮74.11 QPS仍不能直接与历史五分钟168.81 QPS基线比较，因为只有5秒并包含新容器首次连接、JIT和类加载。它只证明阶段B在真实分库数据上没有串库、漏ACK或重复发奖。性能结论必须使用同一镜像、相同热身、相同库存、相同`2C4G/c4/1-1`和`t2/c20`条件，只切换`send-award-transaction-batch-enabled`做A/B；同时清空并读取Performance Schema事务摘要，验证消费者COMMIT次数确实下降，而不能只看到QPS上涨就归因于批量提交。

#### 7.13.32 阶段A/B正式实验：COMMIT减少，但异步工作前移会挤占同步QPS

2026-12-02使用`run-consumer-batch-round.sh`完成3轮阶段A与3轮阶段B实验。两组使用同一个镜像、应用`2C4G`、MySQL`2C4G`、固定CPU集合、HTTP`t2/c20/30s`、4个消费者、`batchSize=5`、4个prefetch均为5，并保持MySQL`innodb_flush_log_at_trx_commit=1、sync_binlog=1`。每轮把MySQL与Redis库存重置为60000，清空Performance Schema语句、事务和等待摘要，确认主队列为空后才开始。实验采用`A1 → B1 → B2 → A2 → A3 → B3`交错顺序，每次切换模式均重启并等待15秒，避免把机器温度、缓存或运行顺序的漂移误判为事务批量效果。唯一变量是`send-award-transaction-batch-enabled=false/true`。

每轮均满足正确性闭环：HTTP、业务码和奖品校验0异常；MySQL库存、Redis库存和新增completed task增量完全相等；主队列最终`ready=0、unacked=0`；DLQ保持故障注入后的基线10；日志没有Deadlock、Duplicate、批次降级或处理异常。RabbitMQ管理接口的publish/ack累计计数存在刷新滞后，部分轮次在队列刚排空时读取的计数增量小于task增量，因此它不能独立作为丢消息证据；本实验以最终队列为空、两份库存一致、两个分库task全部completed的业务闭环为准。

| 轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务完成数 | 峰值ready | 停压后排空 | COMMIT/业务 | 端到端完成速度 |
|---|---:|---:|---:|---:|---:|---:|---:|
| A1 逐条事务 | 182.65 | 109.51/104.76/158.47/219.93 ms | 5504 | 1915 | 13.577 s | 2.9393 | 123.92/s |
| A2 逐条事务 | 184.95 | 106.78/101.00/158.62/216.53 ms | 5573 | 2147 | 10.420 s | 2.9363 | 135.17/s |
| A3 逐条事务 | 184.46 | 109.14/101.65/161.58/245.66 ms | 5557 | 1900 | 13.642 s | 2.9467 | 124.79/s |
| B1 同库批事务 | 164.31 | 120.97/116.06/172.16/231.62 ms | 4954 | 1 | 3.145 s | 2.3664 | 145.80/s |
| B2 同库批事务 | 175.14 | 114.28/107.96/168.85/228.62 ms | 5279 | 30 | 2.085 s | 2.3675 | 160.05/s |
| B3 同库批事务 | 167.70 | 119.06/112.32/179.80/231.18 ms | 5055 | 105 | 3.136 s | 2.3377 | 148.72/s |

端到端完成速度用`新增completed task /（30秒加压时间 + 停压后排空时间）`计算，表示系统从接受请求到异步发奖全部完成的整体能力，不等于HTTP QPS。取三轮中位数后，结果如下：

| 指标 | A中位数 | B中位数 | B相对A |
|---|---:|---:|---:|
| HTTP QPS | 184.46 | 167.70 | -9.09% |
| 平均延迟 | 109.14 ms | 119.06 ms | +9.09% |
| P50 | 101.65 ms | 112.32 ms | +10.50% |
| P90 | 158.62 ms | 172.16 ms | +8.55% |
| P99 | 219.93 ms | 231.18 ms | +5.12% |
| 峰值ready | 1915 | 30 | -98.43% |
| 停压后排空 | 13.577 s | 3.136 s | -76.90% |
| 显式COMMIT/业务 | 2.9393 | 2.3664 | -19.49% |
| 端到端完成速度 | 124.79/s | 148.72/s | +19.18% |

这组数据不能简单表述成“批量事务使性能下降”。A组的消费者明显跟不上HTTP生产速度，压测期间ready最高约1900，意味着一部分发奖SQL和COMMIT被推迟到30秒HTTP流量结束后才执行。A组较高的184.46 HTTP QPS，部分来自同步请求暂时把异步成本留在RabbitMQ里。B组几乎不积压，消费者在压测窗口内就完成绝大多数发奖，因此更多`user_award_record`更新、积分账户更新和COMMIT与HTTP请求同时争用相同MySQL、连接池、CPU和磁盘。它牺牲约9.09%的同步QPS，却把队列峰值降低98.43%，并把请求到发奖完成的端到端速度提高19.18%。这是一种资源调度上的取舍，不是消息吞吐退化。

Performance Schema进一步说明下降不是由死锁、redo空间不足或持续锁等待造成。六轮结束时`Innodb_log_waits=0、Innodb_row_lock_current_waits=0`，pending fsync最多为1；B组显式COMMIT/业务从0.9393个“HTTP固有约2次提交之外的剩余提交”降到0.3664个，消费者侧剩余COMMIT约减少60.99%，与5条消息按两个数据库分组后通常产生2次提交的理论值接近。单次COMMIT中位耗时从16.903 ms小幅增加到17.759 ms，约+5.06%，因为一次批事务包含更多修改并持锁更久；但每笔业务累计COMMIT等待从49.682 ms降到42.023 ms，约-15.42%。所以“单次批提交略重”是真实的，但它没有抵消提交次数减少带来的收益。

本实验教会我们的定位顺序是：先观察HTTP QPS下降；再检查队列，发现B不是消费变慢而是几乎没有积压；然后用task与库存证明工作没有丢失；再比较COMMIT次数和等待，确认批处理确实生效；最后把观察窗口从“只看30秒HTTP”扩展到“HTTP加队列排空”，才识别出同步吞吐与端到端吞吐的资源竞争。如果只看wrk，会错误地回退一个实际上提高异步完成能力的方案；如果只看队列，也会忽略它对前台延迟的影响。

阶段B达成了本阶段的主要目标：P99只增加5.12%，低于预设10%上限，队列积压基本消失，端到端能力提升且正确性闭环成立。它仍不是无条件最优配置：当前前台与消费者共享同一应用和MySQL资源，如果业务更重视接口峰值，可以限制消费者并发、拆分独立资源配额，或允许可控积压；如果更重视中奖到账时效，阶段B更合适。下一步不应继续盲目扩大批次，而应分别记录压测窗口内应用/MySQL CPU、连接等待和磁盘提交等待，再决定是在共享资源下寻找`concurrency=2/3/4`的平衡点，还是隔离消费者资源。

#### 7.13.33 消费者并发度实验：C4同时获得更高HTTP与端到端能力

阶段B确认有效后，继续固定同一镜像、应用`2C4G`、MySQL`2C4G`、`batchSize=5`、`prefetch=5`、MySQL`1/1`刷盘和`t2/c20/30s`，只比较消费者`concurrency=2/3/4`。实验脚本增加`EXPECTED_CONSUMERS`校验，并用独立监控脚本采集Docker CPU及MySQL`Threads_running、Threads_connected、Innodb_row_lock_current_waits、Innodb_log_waits`。正式顺序为`C2 → C3 → C4 → C4 → C3 → C2 → C2 → C3 → C4`，减少运行顺序造成的偏差。

实验发现15秒静态等待和10秒短流量都不足以消除Java冷启动：每次重启后的第一轮只有约122～152 QPS，紧接着同配置第二轮可恢复到约182～197 QPS。这不是消费者并发度效果，而是JIT分层编译、连接池和缓存仍在升温。后续每次切换配置都先执行完整30秒业务热身并等待队列排空，再采集正式轮次。学习上的结论是：`health=UP`只代表应用能服务，不代表性能已经进入稳态；重启后的首轮不能和已运行多轮的容器直接比较。

正式样本如下。C2第三个采用补跑的`C2-3R`，它与前一次`C2-3`都出现1次wrk客户端timeout；服务端task与库存仍完全闭环，所以保留吞吐数据，同时把超时作为C2尾部风险，而不是继续重跑直到得到没有错误的样本。

| 配置/轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务完成数 | 峰值ready | 排空时间 | COMMIT/业务 | 端到端完成速度 |
|---|---:|---:|---:|---:|---:|---:|---:|
| C2-1R | 184.52 | 108.31/103.04/158.74/206.43 ms | 5559 | 2712 | 16.729 s | 2.3375 | 116.55/s |
| C2-2 | 195.63 | 102.21/97.45/155.26/207.78 ms | 5892 | 2588 | 13.389 s | 2.3461 | 133.57/s |
| C2-3R | 194.26 | 102.98/99.14/153.53/209.68 ms | 5852 | 2408 | 10.288 s | 2.3477 | 142.65/s |
| C3-1R | 181.78 | 109.80/103.93/161.81/209.15 ms | 5477 | 820 | 8.385 s | 2.3414 | 139.24/s |
| C3-2 | 196.35 | 101.99/93.45/160.47/214.34 ms | 5916 | 1210 | 8.237 s | 2.3442 | 151.79/s |
| C3-3 | 190.92 | 104.94/99.14/164.66/226.61 ms | 5752 | 1567 | 13.394 s | 2.3427 | 130.44/s |
| C4-1 | 196.05 | 102.39/96.21/160.20/221.51 ms | 5907 | 79 | 8.242 s | 2.3492 | 151.69/s |
| C4-2 | 197.21 | 100.39/97.26/157.02/211.01 ms | 5941 | 67 | 9.286 s | 2.3550 | 148.52/s |
| C4-3 | 192.87 | 103.53/99.72/158.79/209.97 ms | 5810 | 248 | 4.119 s | 2.3377 | 166.76/s |

三轮中位数对比如下：

| 指标 | C2 | C3 | C4 |
|---|---:|---:|---:|
| HTTP QPS | 194.26 | 190.92 | **196.05** |
| 平均延迟 | 102.98 ms | 104.94 ms | **102.39 ms** |
| P99 | **207.78 ms** | 214.34 ms | 211.01 ms |
| 峰值ready | 2588 | 1210 | **79** |
| 排空时间 | 13.389 s | 8.385 s | **8.242 s** |
| COMMIT/业务 | 2.3461 | **2.3427** | 2.3492 |
| 端到端完成速度 | 133.57/s | 139.24/s | **151.69/s** |
| 压测窗口MySQL CPU | 120.2% | 117.2% | 128.0% |
| 压测窗口平均Threads_running | 22.8 | 23.4 | 24.9 |
| 压测窗口最大Threads_running | 25 | 26 | 27 |

C4相对C2的HTTP QPS高0.92%，端到端完成速度高13.57%，峰值积压低96.95%；相对C3的HTTP QPS高2.69%，端到端完成速度高8.94%，峰值积压低93.47%。C4的P99只比C2高1.55%，且比C3低1.55%。MySQL CPU从C2的120.2%增加到C4的128.0%，平均活跃线程从22.8增加到24.9，但`Innodb_row_lock_current_waits`和`Innodb_log_waits`所有采样均为0，说明额外并发主要利用了尚未耗尽的数据库能力，没有进入锁等待或redo容量阻塞区。

COMMIT/业务在三组都约为2.34，说明批事务合并比例没有因为消费者数改变。并发度改变的是同时执行多少个数据库组，而不是每批怎样提交。C2/C3减少的并发没有转化为更高HTTP QPS，却使消息在RabbitMQ等待；C4则在同步吞吐不退化的前提下基本追平生产速度。因此当前`2C4G/2C4G、t2/c20`环境推荐保持`concurrency=4、batchSize=5、prefetch=5`。这个结论只适用于当前资源和流量结构；提高HTTP并发、改变奖品SQL或缩小MySQL资源后必须重新测量，不能把4当作永久常量。

本轮还暴露了一个与消费者实验无关的正确性缺陷。作废样本`C2-1`中，新用户`perf980-000259`生成的12位订单号`679123227230`，与前一天用户`perf980-000446`的历史订单号相同，触发`uq_order_id`唯一索引。根因是`RandomStringUtils.randomNumeric(12)`只提供随机性，不提供唯一性；唯一索引正确地把概率碰撞变成显式失败。不能通过删除历史数据或忽略错误掩盖它。正式修复应统一评估所有引用`order_id`的表，将字段扩展到能承载UUID/雪花ID并使用统一ID生成器；若暂时保留12位随机号，至少需要在唯一冲突时重新生成并重试整个创建订单事务，但这仍只是概率缓解，不是唯一性设计。

原始实验数据保存在`/tmp/consumer-concurrency.1Pz36V`。`run-consumer-concurrency-round.sh`负责CPU和MySQL活跃状态采样，`run-consumer-batch-round.sh`负责库存重置、队列采样、wrk、Performance Schema摘要以及task/库存/DLQ闭环校验。

#### 7.13.34 数据规模复现实验：历史300+ QPS可以复现，主要差异是128MB Buffer Pool容纳不下当前工作集

为回答“以前约300～350 QPS、现在约150～200 QPS，是否主要因为MySQL数据量增加”，本轮没有直接删除历史数据，也没有拿不同版本的代码横向比较，而是使用同一个当前镜像、同一组资源和同一套配置，制作两个隔离数据集，只改变数据库数据规模。这样才能把“代码版本、消费者配置、JFR开销、缓存冷热、数据量”这些变量拆开。

先从历史记录还原基线。历史稳定结果为333.84 QPS和357.91 QPS；当时两个`task`表合计约316777行。通过时间和行数反查得到历史截点`2026-12-01 15:50:52.999999`，此时db01为157239行、db02为159538行。当前原库在克隆前有`task=875409、user_raffle_order=875286、user_award_record=875321`。当前三个热表族的数据与索引合计约710.7MB，而MySQL的`innodb_buffer_pool_size`只有128MB。

`clone-size-datasets.sh`使用`CREATE TABLE LIKE`和`INSERT SELECT`创建了四个隔离schema，原始`big_market_01/02`没有被删除或写入：

| 数据组 | schema | task | 订单 | 发奖记录 | 两库总大小 |
|---|---|---:|---:|---:|---:|
| S 历史规模 | `big_market_size_s_01/02` | 316777 | 316654 | 316689 | 约299.1MB |
| L 当前规模 | `big_market_size_l_01/02` | 875409 | 875286 | 875321 | 约820.6MB |

两组都使用当前同一个应用镜像、应用`2C4G`、MySQL`2C4G`、HTTP`t2/c20/45s`、2个消费者、prefetch 1、逐条消费事务、逐条task完成、MySQL`1/1`刷盘，并关闭JFR。这个拓扑特意对齐历史357.91 QPS时的条件，而不是使用后来优化过的C4批消费，以免把消费者优化混入“数据规模”实验。每组先做两轮完整热身，再做三轮正式压测；每轮都重置库存和用户总/月/日额度，清空Performance Schema摘要，并核对HTTP、库存、task、队列和DLQ。

热身本身就给出了第一条线索。S组冷启动首轮只有238.53 QPS，第二轮升至367.67 QPS；L组两轮只有125.67和155.28 QPS。这再次说明`health=UP`不代表性能已经稳定，也说明比较数据规模前必须分别热身，不能把小库热缓存和大库冷缓存直接比较。

正式有效样本如下：

| 数据组/轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务完成数 | 峰值ready | 排空时间 | COMMIT/业务 | 端到端完成速度 |
|---|---:|---:|---:|---:|---:|---:|---:|
| S1 | 367.59 | 54.45/52.82/64.00/98.11 ms | 16572 | 11241 | 61.728 s | 2.9515 | 155.17/s |
| S2 | 371.57 | 53.89/52.36/63.40/92.94 ms | 16753 | 11342 | 59.703 s | 2.9580 | 158.39/s |
| S3R | 313.07 | 64.45/55.26/98.45/154.15 ms | 14119 | 9196 | 49.330 s | 2.9556 | 148.04/s |
| L1 | 148.13 | 134.65/129.80/200.10/261.31 ms | 6692 | 3644 | 25.702 s | 2.9588 | 93.26/s |
| L2 | 145.45 | 137.26/132.38/201.85/270.79 ms | 6569 | 3626 | 27.783 s | 2.9611 | 88.99/s |
| L3 | 151.39 | 132.05/127.33/199.88/261.04 ms | 6838 | 4088 | 24.687 s | 2.9545 | 96.69/s |

S组第一次第三轮`S3`作废：它出现61次“账户总额度不足”，原因不是代码性能错误，而是克隆数据保留了用户当时的剩余额度，连续热身和正式轮次又持续扣减。实验脚本随后增加了每轮重置总/月/日额度，补跑得到`S3R`。S3R开始时S库已经被前面多轮增加到约38万行，超过历史正式区间，因此它比S1/S2慢，记录中保留这个样本和限制条件，不通过反复重跑挑选更好结果。

取三轮中位数，S组QPS为367.59，L组为148.13，下降59.70%；平均延迟从54.45ms升至134.65ms，增加147.29%；P99从98.11ms升至261.31ms，增加166.34%；端到端完成速度从155.17/s降至93.26/s，下降39.90%。更重要的是，S1/S2的367～372 QPS与历史357.91 QPS处于同一水平，说明“当前代码无法达到300+”这一假设不成立；把当前代码放回历史规模数据后，300+ QPS可以稳定复现。

队列峰值不能反过来证明L组消费者更快。L组ready只有约3600，主要是因为前台45秒只生产约6600条消息；S组生产约16500条，超过两个逐条消费者的处理速度，所以峰值更高。判断消费者能力必须同时看生产总量、排空时间和端到端速度，而不是只看ready的绝对值。

真正区分两组的是InnoDB缓存与文件I/O。下面使用各组三轮中位数；S组物理读中位数受S3R数据已经增大的影响，仍然远低于L组：

| 指标 | S组中位数 | L组中位数 | 变化 |
|---|---:|---:|---:|
| Buffer Pool逻辑读请求 | 3972423 | 1831127 | L组业务量较少，不能直接比绝对值 |
| Buffer Pool物理读 | 1549 | 54787 | **35.37倍** |
| 从数据文件读入字节 | 25378816 | 904626176 | **35.64倍** |
| `Innodb_buffer_pool_wait_free`增量 | 0 | 32814 | **从无等待变为频繁等待空闲页** |
| Buffer Pool命中率 | 99.9615% | 97.0080% | -2.9535个百分点 |
| InnoDB数据文件累计等待 | 约62.3s | 约125.4s | 约2.0倍 |
| doublewrite累计等待 | 约24.7s | 约96.5s | 约3.9倍 |
| 单次COMMIT平均耗时 | 约12.04ms | 约15.05ms | +25.00% |

上述数据不是某条SQL直接返回的“本轮结果”，而是通过两类采集方式得到：`SHOW GLOBAL STATUS`中的InnoDB指标是MySQL启动以来的累计计数器，必须在压测前后各拍一次快照并做差；Performance Schema的语句、事务和文件等待摘要则在每轮开始前清空，压测结束后直接查询本轮累计值。不能把MySQL启动以来的总数误当成本轮开销。

Buffer Pool容量和当前实例信息使用以下语句确认：

```sql
SELECT
    @@GLOBAL.innodb_buffer_pool_size,
    @@GLOBAL.innodb_buffer_pool_instances,
    @@GLOBAL.innodb_buffer_pool_chunk_size,
    @@GLOBAL.innodb_flush_log_at_trx_commit,
    @@GLOBAL.sync_binlog;
```

每轮压测前后使用同一条查询保存Buffer Pool和数据文件累计计数器：

```sql
SHOW GLOBAL STATUS
WHERE Variable_name IN (
    'Innodb_buffer_pool_read_requests',
    'Innodb_buffer_pool_reads',
    'Innodb_buffer_pool_wait_free',
    'Innodb_data_reads',
    'Innodb_data_read'
);
```

各字段含义如下：

| 状态量 | 含义 | 本轮计算方式 |
|---|---|---|
| `Innodb_buffer_pool_read_requests` | InnoDB逻辑页面读取请求 | after - before |
| `Innodb_buffer_pool_reads` | Buffer Pool未命中、需要从数据文件读入页面的次数 | after - before |
| `Innodb_buffer_pool_wait_free` | 没有可立即使用的空闲页，等待刷出或淘汰页面的次数 | after - before |
| `Innodb_data_reads` | InnoDB底层数据读取操作次数 | after - before，辅助观察 |
| `Innodb_data_read` | 从数据文件读取的累计字节 | after - before |

命中率必须先按每一轮分别计算，再对三轮命中率取中位数：

```text
logical  = after(Innodb_buffer_pool_read_requests)
         - before(Innodb_buffer_pool_read_requests)

physical = after(Innodb_buffer_pool_reads)
         - before(Innodb_buffer_pool_reads)

hitRate  = (1 - physical / logical) * 100%
```

前后快照文件可使用以下`awk`直接计算本轮结果：

```bash
awk -F '\t' '
NR == FNR {
    before[$1] = $2
    next
}
{
    delta[$1] = $2 - before[$1]
}
END {
    logical = delta["Innodb_buffer_pool_read_requests"]
    physical = delta["Innodb_buffer_pool_reads"]
    wait_free = delta["Innodb_buffer_pool_wait_free"]
    bytes = delta["Innodb_data_read"]
    hit_rate = 100 * (1 - physical / logical)

    printf "logical=%d\n", logical
    printf "physical=%d\n", physical
    printf "wait_free=%d\n", wait_free
    printf "read=%.1f MB / %.1f MiB\n", \
        bytes / 1000000, bytes / 1024 / 1024
    printf "hit_rate=%.4f%%\n", hit_rate
}
' innodb-before.tsv innodb-after.tsv
```

以L1为例，压测前后的关键原始值和做差结果为：

| 指标 | before | after | 本轮增量 |
|---|---:|---:|---:|
| `Innodb_buffer_pool_read_requests` | 394785827 | 396616954 | 1831127 |
| `Innodb_buffer_pool_reads` | 2800054 | 2854841 | 54787 |
| `Innodb_buffer_pool_wait_free` | 1259044 | 1291858 | 32814 |
| `Innodb_data_read` | 47520860672 | 48425486848 | 904626176字节 |

因此L1命中率为`(1 - 54787 / 1831127) × 100% = 97.0080%`，读取量为`904.6MB`，若使用二进制单位则为`862.7MiB`。S组三轮逻辑读为3972423、4022615、3398128，排序后的中位数是3972423；此前记录把S2单轮的4022615误写为中位数，现已更正。物理读、读取字节、命中率和35.37倍结论不受影响。不同指标独立取中位数，因此不能用表格中的“物理读中位数÷逻辑读中位数”重新拼出命中率中位数。

每轮开始前清空Performance Schema窗口摘要：

```sql
TRUNCATE TABLE performance_schema.events_statements_summary_by_digest;
TRUNCATE TABLE performance_schema.events_transactions_summary_global_by_event_name;
TRUNCATE TABLE performance_schema.events_waits_summary_global_by_event_name;
TRUNCATE TABLE performance_schema.file_summary_by_event_name;
```

压测和队列排空结束后，用以下语句查询InnoDB数据文件、doublewrite、redo和binlog等待；`SUM_TIMER_WAIT`以皮秒保存，除以`10^12`换算为秒：

```sql
SELECT
    EVENT_NAME,
    COUNT_STAR,
    ROUND(SUM_TIMER_WAIT / 1000000000000, 6) AS wait_seconds,
    SUM_NUMBER_OF_BYTES_READ,
    SUM_NUMBER_OF_BYTES_WRITE
FROM performance_schema.file_summary_by_event_name
WHERE EVENT_NAME LIKE 'wait/io/file/innodb/%'
   OR EVENT_NAME LIKE 'wait/io/file/sql/binlog%'
ORDER BY SUM_TIMER_WAIT DESC;
```

显式COMMIT次数和累计等待使用SQL摘要查询：

```sql
SELECT
    COALESCE(SUM(COUNT_STAR), 0) AS commit_count,
    ROUND(COALESCE(SUM(SUM_TIMER_WAIT), 0) / 1000000000000, 6)
        AS commit_wait_seconds
FROM performance_schema.events_statements_summary_by_digest
WHERE DIGEST_TEXT = 'COMMIT';
```

单次COMMIT平均耗时的计算公式为：

```text
commitAvgMillis = commit_wait_seconds * 1000 / commit_count
```

定位哪些普通SQL随数据规模变慢时，按累计等待降序查询SQL指纹，而不是只看一次手工执行的耗时：

```sql
SELECT
    SCHEMA_NAME,
    LEFT(DIGEST_TEXT, 240) AS digest_text,
    COUNT_STAR,
    SUM_ROWS_AFFECTED,
    ROUND(SUM_TIMER_WAIT / 1000000000000, 6) AS wait_seconds
FROM performance_schema.events_statements_summary_by_digest
WHERE DIGEST_TEXT IS NOT NULL
ORDER BY SUM_TIMER_WAIT DESC
LIMIT 30;
```

单条SQL的加权平均耗时为`wait_seconds × 1000 / COUNT_STAR`。本实验正是用该方法发现大数据组`task` INSERT从约0.21～0.25ms上升到约10.24～10.41ms，而不是通过挑选某一次最慢查询得出结论。自动采集已经固化在`run-consumer-batch-round.sh`：压测前快照位于脚本第95行，压测后快照位于第172行，文件等待查询位于第175行。

97%的命中率看起来很高，但在数百万次页访问下，剩余3%的miss仍会形成数万次物理读。L组完成的业务还不到S组一半，却从磁盘读入约0.9GB数据，并出现约3.2万次`wait_free`；这比单看命中率更有解释力。`wait_free`表示需要读入新页或修改页时，Buffer Pool缺少可立即替换的干净页，线程要等待脏页刷出或页面腾挪。此时一个原本走索引的点查仍然是B+树查找，不会退化成全表扫描，但B+树根、中间页、叶子页和数据页不一定在内存中，每次沿索引查找都可能夹杂磁盘读。

SQL指纹进一步验证这不是“查询次数变多”。显式COMMIT/业务在两组都约2.95，说明业务事务结构没有改变；改变的是每次操作的代价。S1/S2中`task`单行INSERT平均约0.21～0.25ms，L1/L2约10.24～10.41ms，慢约40倍；L组订单状态查询平均约16.5～18.4ms，订单状态UPDATE约14.6～16.4ms；单次COMMIT也慢约25%。因此不能只优化COMMIT：数据页和索引页换入换出已经让事务中的普通SELECT、INSERT和UPDATE一起变慢，COMMIT只是其中一部分。

资源曲线也符合I/O瓶颈。S1/S2压测窗口应用CPU约104%，MySQL约128%；L1/L2应用CPU只有约54～56%，MySQL约113～117%，且两组`Threads_running`都约21～23、行锁等待和`Innodb_log_waits`均为0。大数据组不是应用CPU打满，也不是锁等待或redo空间不足；前台线程在等待数据库，而数据库线程又频繁等待数据页读入、空闲页和脏页写出，所以CPU没有随数据量增加而跑满。

本轮结论是：**当前数据规模是历史300+ QPS无法复现的主导因素，直接机制是约820MB热表/索引面对128MB Buffer Pool产生缓存抖动，而不是“行数多所以索引失效”。** 小数据组两库总大小约299MB也大于128MB，但压测实际访问的热页仍大部分可以驻留；大数据组的热工作集明显超过缓存容量，导致频繁物理读和页面淘汰。

本轮新增`clone-size-datasets.sh`用于安全复制数据集，`docker-compose-perf-size.yml`只覆盖两个分库URL并关闭JFR；`run-consumer-batch-round.sh`增加可选schema、压测时长、额度重置、InnoDB状态和文件等待采集。原始结果保存在`/tmp/data-size-ab.AA4ngf`，四个克隆schema暂时保留供下一步验证。实验结束后应用已经恢复连接原始`big_market_01/02`，并恢复为已经验证的`concurrency=4、batchSize=5、prefetch=5、批接收、同库批事务、task完成批处理`配置，主队列为空。

下一步最有信息量的实验不是继续猜索引，而是在L大数据克隆上只把`innodb_buffer_pool_size`从128MB提高到适合MySQL 4GiB限制的2GiB，保持其余条件完全不变，再跑同样三轮。若物理读、`wait_free`和SQL平均耗时显著下降且QPS回升，就完成“数据规模 → 缓存不足 → I/O等待 → QPS下降”的因果验证；如果没有回升，再继续检查磁盘fsync、索引写放大和连接池等待。

#### 7.13.35 当前代码相对最初300+ QPS代码的优势：前台能力未退化，主要收益在数据库工作量和端到端完成能力

在数据规模实验之后，需要重新回答一个容易混淆的问题：“当前代码与最初跑到300+ QPS时的代码相比，究竟获得了什么？”不能直接用当前大库约150～200 QPS与历史小库357.91 QPS比较，因为两者的数据规模、缓存命中率和运行配置不同；也不能只用HTTP QPS评价异步系统，因为较高的HTTP生产速度可能只是把尚未完成的发奖工作留在RabbitMQ。

第一层是尽可能接近的前台能力对比。数据规模实验使用当前同一个镜像，但关闭后续新增的批接收、同库批事务和task完成批处理，恢复历史2消费者、prefetch 1和逐条处理方式，再连接历史规模克隆。这样测到的是当前代码在历史工作量下是否发生基础路径退化：

| 指标 | 历史357.91基线 | 当前代码历史规模中位数 | 变化 |
|---|---:|---:|---:|
| HTTP QPS | 357.91 | 367.59 | +2.70% |
| 平均延迟 | 56.03 ms | 54.45 ms | -2.82% |
| P99 | 106.07 ms | 98.11 ms | -7.50% |
| HTTP/业务/奖品异常 | 0 | 0 | 无退化 |

当前代码的S1/S2分别达到367.59和371.57 QPS，因此“后续重构把原有300+能力改坏了”不成立。这里的+2.70%只能说明没有退化，不能宣称所有后续代码共同带来稳定2.70%收益，因为历史与当前实验仍不是同一时刻，硬件缓存和数据内容也不可能完全相同。

第二层是task完成路径的确定性收益。最初每条消息收到Publisher Confirm后，都单独执行一次task完成UPDATE；该UPDATE处于`autocommit=1`路径，每条任务产生一个独立持久化边界。当前`TaskCompletionBatcher`按分库合并完成状态写，正式同镜像A/B已经证明：

| task完成指标 | 原逐条完成 | 当前批量完成 | 变化 |
|---|---:|---:|---:|
| 每1000个完成行需要的UPDATE | 995.29 | 99.66 | -89.99% |
| 每条UPDATE平均影响行数 | 1.00 | 10.03 | 约10倍合并 |
| 平均到每个完成行的等待 | 24.37 ms | 2.82 ms | -88.44% |
| HTTP QPS | 165.05 | 183.29 | +11.05% |
| P99 | 227.82 ms | 205.87 ms | -9.63% |

这部分是当前代码最明确的同步路径优势：完成相同数量的可靠消息任务，数据库执行的完成UPDATE约减少90%，而不是通过放松`innodb_flush_log_at_trx_commit=1、sync_binlog=1`换取数字。

第三层是发奖消费者的端到端效率。当前代码支持一次批接收5条消息，再按照分库把同库消息放入同一个事务。和逐条消费者事务相比：

| 指标 | 逐条事务 | 当前同库批事务 | 变化 |
|---|---:|---:|---:|
| 显式COMMIT/业务 | 2.9393 | 2.3664 | -19.49% |
| 扣除HTTP固有约2次后的消费者剩余COMMIT | 0.9393 | 0.3664 | -60.99% |
| 峰值ready | 1915 | 30 | -98.43% |
| 停压后排空 | 13.577 s | 3.136 s | -76.90% |
| 端到端完成速度 | 124.79/s | 148.72/s | +19.18% |
| HTTP QPS | 184.46 | 167.70 | -9.09% |

HTTP QPS下降9.09%并不等于系统处理能力下降。逐条组的消费者跟不上生产速度，一部分SQL和COMMIT被留到HTTP停压后执行，因此前台数字较高；批事务组在压测期间就完成了绝大多数发奖工作，消费者SQL与HTTP SQL同时使用MySQL，前台QPS受到资源竞争，但队列、排空和端到端能力明显改善。旧方式更像“前台先接单、仓库以后补做”，当前方式则让仓库基本跟上接单速度。两个数字回答的是不同问题。

在批接收和同库批事务已经启用的前提下，当前C4相对C2又把端到端中位速度从133.57/s提高到151.69/s，增加13.57%；峰值ready从2588降到79，降低96.95%；HTTP QPS从194.26变为196.05，增加0.92%，P99只增加1.55%。这说明后续增加消费者没有重演最初“c4使HTTP QPS骤降46.27%”的问题，原因不是线程数本身变得无成本，而是task完成写和消费者事务结构已经减少，当前MySQL在该窗口仍能承接额外并发。

可靠性方面也不能只看吞吐。当前代码已经把四类事件的11位随机`messageId`统一为32位UUID，解决task唯一索引的概率碰撞；task完成批处理保留有界队列、单条降级、数据库失败重新入队和租约恢复；消费者批事务仍依赖messageId幂等，只有数据库事务成功后才ACK。已知的12位随机`order_id`碰撞风险仍未解决，不能因为messageId已经修复就宣称所有业务ID都安全。

因此当前代码相对最初300+版本的准确结论是：**在同等历史规模下，前台QPS没有退化；真正可重复的数据优势是task完成UPDATE约减少90%、消费者剩余COMMIT约减少61%、端到端完成速度提高约19%，并显著降低RabbitMQ积压和奖励到账等待。** 当前大数据量下前台数字较低，主要是数据库缓存容量问题，不应错误归因于这些批处理代码。

为验证最后一条因果链，随后把大数据克隆保持不变，只把MySQL Buffer Pool从128MB临时提高到2GiB。第一轮冷缓存热身为273.33 QPS，第二轮热缓存热身为368.00 QPS；两轮HTTP、业务码、奖品、库存和task均闭环，主队列最终归零。第一次启动三轮正式实验时被人工中断，确认后台没有残留wrk或实验脚本；2026-12-03在相同环境继续完成正式三轮，结果见下一节。原始数据统一保存在`/tmp/buffer-pool-ab.4JYBil`。

#### 7.13.36 Buffer Pool 128MiB→2GiB正式验证：物理读减少99.87%，大数据QPS恢复到343.96

2026-12-03继续验证“当前数据规模下，128MiB Buffer Pool容纳不下热工作集”这一假设。实验使用与L组128MiB基线相同的当前镜像、大数据克隆`big_market_size_l_01/02`、应用`2C4G`、MySQL`2C4G`、HTTP`t2/c20/45s`、2消费者、prefetch 1、逐条消费事务、逐条task完成、关闭JFR，并保持`innodb_flush_log_at_trx_commit=1、sync_binlog=1`。唯一变量是动态执行：

```sql
SET GLOBAL innodb_buffer_pool_size = 2147483648;
```

2GiB是128MiB chunk的整数倍，MySQL接受动态扩容；它只扩大可用缓存，不会自动预加载数据页，因此正式实验前执行两轮完整热身。每轮继续重置库存和总/月/日额度、清空Performance Schema摘要、确认队列为空后开始，并在wrk结束后等待队列完全排空。三轮均满足HTTP、业务码、奖品0异常；MySQL库存、Redis库存、publish、ack和新增completed task完全相等；fail、processing、dead增量均为0；DLQ保持10；日志0错误。

| 轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务完成数 | 峰值ready | 排空时间 | COMMIT/业务 | 端到端完成速度 |
|---|---:|---:|---:|---:|---:|---:|---:|
| BP2G-1 | 343.26 | 58.30/55.78/72.22/103.25 ms | 15478 | 10492 | 73.118 s | 2.9377 | 131.04/s |
| BP2G-2 | 343.96 | 58.43/55.73/71.14/111.71 ms | 15515 | 10374 | 73.073 s | 2.9334 | 131.40/s |
| BP2G-3 | 352.29 | 56.75/55.01/69.83/97.26 ms | 15884 | 10789 | 74.068 s | 2.9376 | 133.40/s |

三轮HTTP QPS离散范围只有约2.63%，正式中位数为343.96，不能继续使用热身第2轮368.00作为正式结果。与128MiB大数据组三轮中位数对比如下：

| 指标 | 128MiB | 2GiB | 变化 |
|---|---:|---:|---:|
| HTTP QPS | 148.13 | 343.96 | **+132.20%** |
| 平均延迟 | 134.65 ms | 58.30 ms | **-56.70%** |
| P50 | 129.80 ms | 55.73 ms | -57.06% |
| P90 | 200.10 ms | 71.14 ms | -64.45% |
| P99 | 261.31 ms | 103.25 ms | **-60.49%** |
| 业务完成数 | 6692 | 15515 | +131.85% |
| 峰值ready | 3644 | 10492 | 不能直接比较，2GiB组生产消息更多 |
| 排空时间 | 25.702 s | 73.118 s | 不能直接比较，积压起点不同 |
| 端到端完成速度 | 93.26/s | 131.40/s | **+40.90%** |
| COMMIT/业务 | 2.9588 | 2.9376 | 基本不变 |
| 单次COMMIT平均耗时 | 15.05 ms | 12.447 ms | -17.30% |

队列峰值和排空时间变大不是消费者退化：两组仍只有2个逐条消费者，但2GiB组45秒生产约15500条消息，128MiB组只生产约6700条。以`业务数/(45秒+排空时间)`计算后，端到端完成速度仍从93.26/s提高到131.40/s。这个例子再次说明队列绝对值必须结合生产量解释。

决定根因的Buffer Pool证据如下，所有值都是每轮after-before后再取三轮中位数：

| InnoDB指标 | 128MiB | 2GiB | 变化 |
|---|---:|---:|---:|
| 逻辑读请求 | 1831127 | 4107610 | 2GiB完成业务更多，绝对值不直接比较 |
| Buffer Pool物理读 | 54787 | 69 | **-99.87%，约减少794倍** |
| 从数据文件读取 | 904626176 B | 1130496 B | **-99.88%，约减少800倍** |
| `Innodb_buffer_pool_wait_free`增量 | 32814 | 0 | **页面腾挪等待消失** |
| 命中率 | 97.0080% | 99.9983% | +2.9903个百分点 |
| InnoDB数据文件累计等待 | 125.3833 s | 77.3148 s | -38.34% |
| doublewrite累计等待 | 96.4759 s | 30.4965 s | -68.39% |

2GiB三轮的物理读分别为69、22、787，读取字节分别为1130496、360448、12894208，`wait_free`全部为0。第3轮物理读略高，但仍远低于128MiB基线；它没有造成QPS下降，反而是三轮最高352.29。这说明少量未命中是正常缓存行为，问题在于128MiB时数万次miss与页面腾挪形成持续缓存抖动。

文件等待总秒数是多线程累计等待，不等于墙钟延迟。2GiB组业务量约为128MiB组2.32倍，redo和binlog写入也更多，因此不能只看文件等待绝对值；即便如此，数据文件和doublewrite累计等待仍分别下降38.34%和68.39%，证明更大的Buffer Pool减少了强制页面换入换出和脏页提前刷出。

SQL指纹也恢复到小数据水平。128MiB大数据组`task` INSERT平均约10.24～10.41ms，2GiB正式三轮聚合平均约0.194～0.201ms，中位约0.197ms，下降98.08%、约快52倍。BP2G-3中订单状态查询聚合平均0.201ms，订单状态UPDATE平均0.238ms；128MiB时同类操作约为16.5～18.4ms和14.6～16.4ms。执行计划和索引没有改变，改变的是B+Tree页面和数据页是否留在内存，进一步排除了“SQL突然不走索引”的解释。

资源利用率方向同样合理。2GiB三轮压测窗口应用CPU中位约112.86%，MySQL CPU约137.05%，MySQL平均`Threads_running`约19.17、峰值24，行锁等待与`Innodb_log_waits`始终为0。128MiB组应用CPU约53.57%、MySQL CPU约112.70%；扩容后CPU升高不是退化，而是线程不再大量等待磁盘和空闲页，能够执行更多有效工作。采样到的MySQL容器内存峰值约1474.6MiB，低于4GiB限制，但Buffer Pool按需使用且短压测不能证明长期内存安全，仍需在正式持久化前执行更长时间的内存和连接压力观察。

本实验完成了因果链验证：

```text
数据与索引增长到约821MB
    -> 128MiB Buffer Pool无法容纳热工作集
    -> 每轮约5.5万次物理读、3.2万次wait_free
    -> 普通SELECT/INSERT/UPDATE和COMMIT一起变慢
    -> 大数据QPS约148

只把Buffer Pool提高到2GiB
    -> 物理读中位数降到69、wait_free归零
    -> SQL耗时恢复到约0.2ms量级
    -> 大数据QPS恢复到343.96
```

因此2GiB不是通过放松事务持久性获得的“虚假性能”，而是让现有索引和数据页得到足够缓存。当前动态设置在MySQL重启后不会保留；在改成永久配置前，下一步应测试较小的1GiB是否也能达到同等命中率和吞吐，从而找到满足当前工作集的最小安全容量，并继续观察4GiB容器下的长期内存余量。原始正式结果保存在`/tmp/buffer-pool-ab.4JYBil`。

#### 7.13.37 Buffer Pool容量下探：1GiB与2GiB吞吐相同，当前工作集无需占用2GiB

2GiB验证根因后没有立即写成永久配置。数据库内存调优的目标不是“越大越好”，而是在业务工作集可以稳定驻留的前提下，为连接、Performance Schema、排序缓冲、服务自身和未来波动保留空间。因此继续保持大数据克隆、历史2消费者逐条拓扑和`1/1`持久性不变，只把Buffer Pool动态缩小到1GiB：

```sql
SET GLOBAL innodb_buffer_pool_size = 1073741824;
```

动态缩容会淘汰部分原有缓存页，第一轮热身只有227.04 QPS、P99为647.31ms；第二轮热身恢复到345.66 QPS、P99为101.51ms。这再次证明冷缓存轮不能作为容量结论。完成两轮热身后执行三轮正式测试，结果如下：

| 轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务完成数 | 峰值ready | 排空时间 | COMMIT/业务 | 端到端完成速度 |
|---|---:|---:|---:|---:|---:|---:|---:|
| BP1G-1 | 350.57 | 57.05/54.99/70.67/92.82 ms | 15810 | 10551 | 76.321 s | 2.9416 | 130.32/s |
| BP1G-2 | 332.90 | 60.43/56.50/76.86/138.47 ms | 15011 | 10229 | 73.184 s | 2.9380 | 127.01/s |
| BP1G-3 | 345.06 | 58.11/55.57/71.41/100.64 ms | 15559 | 10330 | 78.369 s | 2.9459 | 126.12/s |

三轮均为0 HTTP、业务码和奖品异常；库存、task、publish、ack完全闭环；主队列最终归零，DLQ保持10，日志0错误。1GiB第2轮的QPS和P99波动较大，但该轮物理读只有85、`wait_free=0`，因此不能把波动归因于缓存容量不足；COMMIT平均耗时12.871ms也高于另外两轮的12.348/12.413ms，更符合共享磁盘提交时延的正常波动。

1GiB与2GiB的三轮中位数对比如下：

| 指标 | 1GiB | 2GiB | 1GiB相对2GiB |
|---|---:|---:|---:|
| HTTP QPS | 345.06 | 343.96 | +0.32% |
| 平均延迟 | 58.11 ms | 58.30 ms | -0.33% |
| P50 | 55.57 ms | 55.73 ms | -0.29% |
| P90 | 71.41 ms | 71.14 ms | +0.38% |
| P99 | 100.64 ms | 103.25 ms | -2.53% |
| 端到端完成速度 | 127.01/s | 131.40/s | -3.34% |
| COMMIT/业务 | 2.9416 | 2.9376 | 基本相同 |
| COMMIT平均耗时 | 12.413 ms | 12.447 ms | -0.27% |
| Buffer Pool物理读 | 85 | 69 | 都接近0，绝对差16次 |
| 数据文件读取 | 1392640 B | 1130496 B | 都约1MiB量级 |
| `Innodb_buffer_pool_wait_free` | 0 | 0 | 相同 |
| 命中率 | 99.9979% | 99.9983% | 相同量级 |
| 数据文件累计等待 | 77.5955 s | 77.3148 s | +0.36% |
| doublewrite累计等待 | 30.4409 s | 30.4965 s | -0.18% |

1GiB物理读三轮分别为229、85、3，读取字节为3751936、1392640、49152，`wait_free`全部为0。虽然中位物理读比2GiB的69多23.19%，但绝对差只有16次，面对约429万次逻辑读没有业务意义。两组QPS、延迟、COMMIT和文件等待也都没有稳定差异，因此不能宣称2GiB比1GiB更快。

BP1G-3的SQL指纹中，订单状态查询平均0.207ms、订单状态UPDATE平均0.274ms、task INSERT平均0.199ms，与2GiB约0.2ms的量级一致，也远低于128MiB时的十几毫秒。执行计划没有改变，1GiB已经足以让本次业务路径的热索引和数据页驻留。

正式三轮结束后查询页面占用：

```text
innodb_page_size                  16384
Innodb_buffer_pool_pages_total    65536   = 1GiB
Innodb_buffer_pool_pages_data     27198   ≈ 425MiB页面容量
Innodb_buffer_pool_bytes_data     445612032字节
Innodb_buffer_pool_pages_free     38036   ≈ 58.04%空闲
Innodb_buffer_pool_pages_dirty    0       队列排空后的采样
```

这说明本次抽奖和发奖路径的稳定热工作集约为445MB，而不是表与索引总大小约821MB；并非所有历史页面都会在本次流量中被访问。1GiB压测后仍有约58%的Buffer Pool页面空闲，2GiB对当前单一工作负载没有额外收益。

Docker采样中的MySQL RSS仍约1.5GiB，不能用来证明1GiB缩容没有节省内存：实验先运行过2GiB，动态缩容后MySQL内存分配器不一定立即把已申请内存归还给操作系统。判断当前Buffer Pool实际容量应使用`@@innodb_buffer_pool_size`和页面统计；若要准确比较容器RSS，需要分别以1GiB和2GiB配置重启MySQL后再测试。

当前结论限定为本次抽奖压测工作集：**1GiB与2GiB性能等价，1GiB是更合理的候选起点；128MiB明确不足。** 它不能证明1GiB能覆盖所有后台任务、管理查询和未来数据增长。永久配置前还应使用当前C4批消费者正式拓扑做回归，并执行更长时间的混合负载与内存观察。原始1GiB结果保存在`/tmp/buffer-pool-1g.cgimDw`。

#### 7.13.38 当前C4批处理拓扑回归：1GiB下HTTP中位461.72 QPS，缓存根因修复仍然成立

容量下探使用的是历史2消费者逐条处理拓扑，只能回答“1GiB是否足以容纳工作集”。为了确认它与当前优化代码组合后仍然成立，随后保持大数据克隆`big_market_size_l_01/02`、应用`2C4G`、MySQL`2C4G`、HTTP`t2/c20/30s`以及正式`innodb_flush_log_at_trx_commit=1、sync_binlog=1`不变，恢复当前候选配置：4个消费者、`batchSize=5`、`prefetch=5`、同分片消费事务批处理和task完成批处理。Buffer Pool继续使用1GiB。

两轮预热分别为199.49和311.91 QPS；第二轮出现779.63ms的P99，说明仅预热HTTP入口还不能完全消除JIT、业务类加载和消费者路径的初期波动。正式三轮结果如下：

| 轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务完成数 | 峰值ready | 排空时间 | COMMIT/业务 | 端到端完成速度 |
|---|---:|---:|---:|---:|---:|---:|---:|
| TUNED-1 | 461.72 | 43.40/42.05/51.54/75.38 ms | 13885 | 3 | 7.328 s | 2.3517 | 371.97/s |
| TUNED-2 | 439.24 | 62.41/42.36/59.17/800.26 ms | 13208 | 13 | 3.158 s | 2.3455 | 398.34/s |
| TUNED-3 | 468.71 | 42.66/41.61/49.58/65.93 ms | 14091 | 3 | 7.329 s | 2.3494 | 377.48/s |

三轮均为0 HTTP、业务码和奖品错误；MySQL/Redis库存、task、发布、确认全部闭环，队列最终归零，DLQ保持10。中位QPS为461.72，平均延迟43.40ms，P50为42.05ms，P90为51.54ms，P99为75.38ms，端到端完成速度为377.48/s。

缓存证据仍然稳定：三轮Buffer Pool物理读分别只有436、159、0，`Innodb_buffer_pool_wait_free`全部为0，中位命中率99.9951%。MySQL平均CPU三轮约157.07%、162.98%、155.74%，中位157.07%；`Threads_running`平均中位约21.18、峰值27，行锁等待和`Innodb_log_waits`始终为0。这说明当前拓扑已经把更多工作送入数据库，但1GiB仍没有重新出现128MiB时的物理读和页面腾挪问题。

TUNED-2的P99为800.26ms、最大1.17s，需要单独解释，不能因为中位数正常而隐去。该时间窗内：

- G1 Young GC停顿约1.87～5.69ms，没有Full GC；
- Buffer Pool物理读159次、`wait_free=0`，不存在缓存抖动；
- 行锁等待和redo log容量等待均为0；
- 应用日志没有超时、死锁或连接池告警；
- COMMIT聚合平均13.496ms，仅略高于另外两轮的13.295/13.090ms。

因此当时的证据能够排除GC长停顿、锁冲突、Buffer Pool不足和redo空间耗尽，但无法从30秒聚合摘要精确定位少量1秒请求。后续4核实验也没有复现相同量级的长尾，所以当时暂记为一次未归因的短时调度或存储提交抖动，而不是据此修改MySQL参数。7.13.40的5分钟长测随后稳定复现了该现象，并修正了“一次性偶发”的判断。

本轮原始数据保存在`/tmp/mysql-tuned-current.QOBG4J`。

#### 7.13.39 Buffer Pool修复后的MySQL 2核/4核实验：瞬时触顶不等于需要扩容

1GiB消除物理读瓶颈后，2核实验中MySQL CPU曾出现196.50%的瞬时峰值。为判断瓶颈是否已经转移到CPU，保持上一节的代码、数据、1GiB Buffer Pool、4消费者批处理拓扑和`1/1`持久性完全不变，只把MySQL CPU配额从2核临时提高到4核，CPU集合从`2,3,10,11`扩大到`2,3,6,7,10,11,14,15`；应用仍固定2核。两轮预热为446.79和474.34 QPS，随后执行三轮正式测试：

| 轮次 | HTTP QPS | 平均/P99 | 业务完成数 | 峰值ready | 排空时间 | 端到端完成速度 | MySQL CPU平均/峰值 |
|---|---:|---:|---:|---:|---:|---:|---:|
| CPU4-1 | 443.55 | 45.97/123.01 ms | 13336 | 7 | 3.147 s | 402.33/s | 154.09%/198.59% |
| CPU4-2 | 475.23 | 42.06/70.75 ms | 14289 | 4 | 7.350 s | 382.57/s | 134.82%/197.95% |
| CPU4-3 | 470.77 | 42.50/65.68 ms | 14157 | 9 | 3.156 s | 426.98/s | 168.08%/203.69% |

三轮全部0错误并完成业务闭环。2核与4核三轮中位数如下：

| 指标 | MySQL 2核 | MySQL 4核 | 变化 |
|---|---:|---:|---:|
| HTTP QPS | 461.72 | 470.77 | +1.96% |
| 平均延迟 | 43.40 ms | 42.50 ms | -2.07% |
| P99 | 75.38 ms | 70.75 ms | -6.14% |
| 端到端完成速度 | 377.48/s | 402.33/s | +6.58% |
| COMMIT/业务 | 2.3494 | 2.3233 | 基本相同 |
| COMMIT平均耗时 | 13.295 ms | 13.672 ms | +2.84%，没有改善 |
| MySQL平均CPU | 157.07% | 154.09% | 没有使用新增CPU |
| `Threads_running`平均值 | 21.18 | 15.26 | -27.95% |
| Buffer Pool物理读 | 159 | 3 | 两者都可忽略 |
| `Innodb_buffer_pool_wait_free` | 0 | 0 | 相同 |

4核降低了运行队列并让异步排空的中位速度提升约6.6%，但HTTP吞吐只提高1.96%，COMMIT平均时延反而没有下降，MySQL平均CPU仍只有约1.54核。新增的两个核绝大部分时间空闲，因此本阶段不应靠扩到4核解决问题。这里最重要的判断方法是：**CPU出现一次接近配额的峰值，只证明某一瞬间有足够并行工作，不证明CPU是持续瓶颈；必须同时看平均占用、运行队列和固定变量A/B后的吞吐增益。**

实验后已把运行中的`lab_mysql`恢复为2核CPU配额。原始结果保存在`/tmp/mysql-cpu4-1g.DTlW9L`。

综合7.13.36～7.13.39，正式配置候选确定为1GiB Buffer Pool，而不是2GiB或增加MySQL CPU。项目的本地与阿里云Compose已加入`--innodb-buffer-pool-size=1G`；动态`SET GLOBAL`只影响当前进程，而Compose启动参数会在容器重建后继续生效。当前实验使用的`lab_mysql`来自工作区外的独立Compose项目，随后执行`SET PERSIST innodb_buffer_pool_size=1073741824`写入其数据目录中的持久变量文件；只要沿用同一MySQL数据卷，重启仍会加载1GiB。若删除数据卷并重建，则仍需在该独立Compose中同步启动参数。

#### 7.13.40 1GiB五分钟稳定性验证：缓存稳定，但约800ms长尾可以重复出现

短轮回归通过后，保持大数据克隆、当前C4批处理拓扑、应用/MySQL各`2C4G`、1GiB Buffer Pool和`1/1`持久性不变，把HTTP窗口延长到5分钟。为避免60000库存提前耗尽，压测脚本增加可选`TARGET_STOCK`，本轮设为200000；默认仍为60000。

结果为413.65 QPS，平均/P50/P90/P99为71.44/43.38/66.46/818.82ms，最大1.09s；124131笔业务全部完成，主队列峰值ready只有8，停止HTTP后8.380秒排空，0 HTTP、业务码和奖品错误，DLQ保持10。应用CPU平均/峰值129.64%/161.10%，MySQL为161.76%/195.61%。

Buffer Pool在长窗口内仍然稳定：逻辑读31698754次、物理读757次、读取12402688字节、`wait_free=0`，命中率99.9976%。COMMIT聚合平均13.885ms。因此五分钟长尾不是1GiB容量不足；P50仍约43ms也说明大多数请求保持原有速度，是少部分请求发生了阶段性停顿。

后续取证按“先排除，再缩小”的顺序进行：

1. 长测窗口没有超过20ms的GC，Young GC通常约2～6ms，没有Full GC；
2. 不同表的INSERT/UPDATE最大耗时同时达到约1.02～1.11s，事务最大1.135s，说明不是单一SQL执行计划退化；
3. 单次数据文件、redo、binlog和doublewrite等待最大约77～82ms，行锁当前等待和`Innodb_log_waits`为0；
4. 临时开启105个InnoDB同步闩锁计时后，最大`log_writer_mutex`等待114ms，其他mutex/rwlock更低，没有发现1秒内部闩锁；
5. MySQL cgroup在200ms采样段内最大节流约134ms，也不能单独解释1秒停顿。

第一次串行探针错误地使用了不存在的`perf980-900xxx`用户，只走“账户总额度不足”快速失败路径，产生2517行预期错误日志；这组探针延迟被丢弃。这个失误再次说明诊断请求也必须验证业务码和是否覆盖真实事务，不能只看HTTP 200。第二次改用有效用户后捕获到992.755ms响应，但它恰好发生在60秒wrk结束边界，不能代表稳态请求；该轮wrk自身P99只有105.25ms。

原始五分钟数据位于`/tmp/mysql-1g-long.4yf8qH`，闩锁/cgroup诊断位于`/tmp/mysql-tail-diag.EOgE6G`，有效用户慢日志诊断位于`/tmp/mysql-slow-diag.ClIgwO`。

#### 7.13.41 参数反证：自动统计、io_capacity和放松持久性都不是完整解法

尾延迟实验期间，`mysql.innodb_table_stats.last_update`恰好显示task、订单和中奖记录分表在10:53:22～10:54:32连续自动重算，且`innodb_stats_auto_recalc=ON`。这构成了合理假设：大量INSERT使表变化超过约10%，后台统计重算造成长尾。但时间相关不等于因果，因此继续做OFF/ON对照。

第一次OFF/ON轮次在前序长测后立即执行，结束时仍有约1.2万～1.4万脏页，混入了上一轮page cleaner的刷盘债务，不能作为公平性能结论。停止写入后脏页在约10秒内从8067降到738再到0，证明每轮开始前必须控制数据库初始状态。压测脚本随后加入以下前置护栏：

```text
Innodb_buffer_pool_pages_dirty <= 128
Innodb_data_pending_fsyncs     = 0
Innodb_os_log_pending_fsyncs   = 0
```

等待最长180秒、每2秒检查一次，超时则停止实验。这样避免把上一轮后台刷页I/O误判成当前参数效果。

从相同低脏页状态重新执行90秒公平对照：

| 组别 | HTTP QPS | 平均/P50/P90/P99 | 最大延迟 | 统计更新时间变化 |
|---|---:|---:|---:|---:|
| `innodb_stats_auto_recalc=OFF` | 282.80 | 84.58/69.42/99.73/663.57 ms | 1.10 s | 0张表 |
| `innodb_stats_auto_recalc=ON` | 293.02 | 83.23/67.82/100.02/646.64 ms | 1.07 s | 1张分表 |

OFF没有消除长尾，ON也没有明显恶化；参数最终恢复ON。统计重算与早先长尾同窗发生，但不是充分原因，不能通过永久关闭自动统计解决问题。若未来关闭，必须另设低峰`ANALYZE TABLE`计划，否则优化器统计会逐渐失真。

随后临时使用`innodb_flush_log_at_trx_commit=2、sync_binlog=0`执行90秒诊断。COMMIT聚合平均降到约3.014ms，但QPS为294.56、P99仍为926.23ms，长尾没有消失；实验后立即恢复`1/1`。这说明同步提交是重要成本，却不是当前全部1秒停顿的唯一来源，也再次证明不能把降低持久性当正式修复。

在后续更差的一轮`1/1`稳态中，300ms慢日志终于直接捕获到多批0.45～0.57秒的`COMMIT`；COMMIT聚合平均36.670ms、最大575ms，而普通账户UPDATE平均约0.27ms，行锁次数和累计行锁时间增量都为0，应用/MySQL平均CPU只有约67%/84%。这证明该阶段线程确实在等待提交/存储，而不是CPU、行锁或索引查找。需要注意宿主存储时延本身会随连续实验、其他进程和后台刷页波动，因此不同时间的单轮绝对QPS不能混成严格A/B。

当前默认`innodb_io_capacity=200`、`innodb_io_capacity_max=2000`。由于持续写入结束时有约1.4万脏页，进一步测试把基础后台刷页目标提高到1000：

| `innodb_io_capacity` | QPS | 平均/P50/P90/P99 | COMMIT平均 | 结束脏页 |
|---:|---:|---:|---:|---:|
| 200 | 284.01 | 105.23/64.85/159.29/878.07 ms | 21.810 ms | 14258 |
| 1000 | 284.23 | 104.55/64.27/190.26/811.81 ms | 21.284 ms | 13793 |

吞吐只差0.08%，COMMIT、长尾和脏页也没有实质改善；提高后台刷页目标既没有解决问题，也没有证据支持持久化，最终恢复200。

相关诊断查询如下：

```sql
-- 自动统计是否开启，以及哪些表在压测窗口内重新统计
SELECT @@GLOBAL.innodb_stats_auto_recalc;
SELECT database_name, table_name, last_update, n_rows
FROM mysql.innodb_table_stats
WHERE database_name IN ('big_market_size_l_01', 'big_market_size_l_02')
ORDER BY last_update DESC;

-- 判断下一轮能否从相同刷盘稳态开始
SHOW GLOBAL STATUS
WHERE Variable_name IN (
  'Innodb_buffer_pool_pages_dirty',
  'Innodb_data_pending_fsyncs',
  'Innodb_os_log_pending_fsyncs'
);

-- 排除行锁等待
SHOW GLOBAL STATUS LIKE 'Innodb_row_lock%';

-- 查看后台刷页参数
SELECT
  @@GLOBAL.innodb_io_capacity,
  @@GLOBAL.innodb_io_capacity_max,
  @@GLOBAL.innodb_max_dirty_pages_pct,
  @@GLOBAL.innodb_max_dirty_pages_pct_lwm;
```

宿主盘诊断使用`iostat -x -y -t 1`观察`w_await、f_await、aqu-sz、%util`，使用`pidstat -dur -p <mysqld宿主PID> 1`区分CPU、I/O等待和进程写入。慢日志只在短诊断中临时设为300ms，结束后已恢复`slow_query_log=OFF、long_query_time=10s`；InnoDB同步闩锁计时和`events_waits_current`也已关闭。

本阶段最终运行状态为：1GiB Buffer Pool、`1/1`持久性、`innodb_stats_auto_recalc=ON`、`innodb_io_capacity=200`、MySQL 2核限制；只有1GiB Buffer Pool是被数据稳定支持并持久化的调优项。其余参数均恢复默认。此时继续枚举MySQL参数的收益已经很低，下一步应优先减少业务提交次数、使用独立稳定存储做对照，或转向JVM/线程调度分析，而不是牺牲持久性。

原始数据分别保存在`/tmp/mysql-stats-recalc-fair.ApvoTT`、`/tmp/mysql-durability-current.Y2BkWs`、`/tmp/mysql-slow-tail2.qkoqxb`和`/tmp/mysql-io-capacity-ab.QNuPcT`。第一次未控制脏页的统计实验保存在`/tmp/mysql-stats-recalc-ab.fW8A1A`，仅保留用于说明实验设计错误，不参与参数结论。

#### 7.13.42 固定黄金快照基线：数据漂移被消除，但提交存储仍使两次重复实验相差28%

前面的连续实验会不断向task、抽奖订单和中奖记录分表追加数据，即使每轮都重置库存和账户额度，也不能保证后一组与前一组从同样的表大小和数据分布出发。因此新增`fixed-baseline-dataset.sh`，将数据集分成三层：

```text
原始源库 big_market_01/02
  -> 只创建一次的黄金副本 big_market_baseline_gold_01/02
  -> 可删除重建的工作副本 big_market_baseline_run_01/02
```

应用只连接`run`，不连接`gold`。`create`通过`CREATE TABLE LIKE + INSERT SELECT`复制表结构、索引和数据，`reset-run`只会删除命名精确匹配的两个工作库，并且发现应用仍指向工作库时会拒绝执行。每次复制后脚本对63张表逐表执行精确`COUNT(*)`比对，不使用InnoDB的估算`TABLE_ROWS`判断是否一致。

黄金副本的固定数据为：

| 数据库 | 表数 | 精确总行数 | `DATA_LENGTH + INDEX_LENGTH` |
|---|---:|---:|---:|
| `big_market_baseline_gold_01` | 31 | 1307229 | 约419.3MiB |
| `big_market_baseline_gold_02` | 32 | 1326897 | 约435.4MiB |
| 合计 | 63 | **2634126** | **约854.7MiB** |

其中抽奖订单875286行、中奖记录875321行、task 875409行，三类共2626016行，占全部记录约99.7%。一次成功抽奖大级产生一条订单、一条中奖记录和一条可靠任务，所以这份数据集表示约87.5万次历史抽奖。若仅为容量解释假设30天/月、DAU/MAU=20%、每天30%的DAU参与、每个参与用户抽3次，则约等价于3.24万DAU、16.2万MAU运行一个月后的核心历史数据；这只是显式业务模型，不是通过压测用户ID数直接推导的真实DAU。

每组正式实验从黄金副本重建工作库，重新创建应用JVM，使用当前候选配置：应用/MySQL各`2C4G`、1GiB Buffer Pool、`1/1`持久性、4消费者、`batchSize=5`、`prefetch=5`、同库批事务与task完成批处理。每组先执行两轮30秒完整业务预热，再执行三轮30秒正式测试；每轮开始前继续要求脏页不高于128且待fsync为0。

第一次恢复后，预热从204.35 QPS上升到379.53 QPS，证明刚创建表空间和刚启动JVM的第一轮不能用作基线。正式结果为：

| 轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务数 | 峰值ready | 排空 | COMMIT/业务 | COMMIT平均 | 物理读 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| F1-1 | 390.40 | 51.42/44.40/72.83/107.32ms | 11740 | 5 | 9.251s | 2.3457 | 17.106ms | 33 |
| F1-2 | 388.03 | 52.28/45.40/72.85/100.66ms | 11669 | 10 | 7.198s | 2.3489 | 17.184ms | 34 |
| F1-3 | 380.46 | 52.90/44.51/76.97/106.05ms | 11442 | 6 | 2.066s | 2.3470 | 17.515ms | 41 |
| 中位数 | **388.03** | **52.28/44.51/72.85/106.05ms** | **11669** | **6** | **7.198s** | **2.3470** | **17.184ms** | **34** |

第一组QPS最高与最低只相差约2.61%，看似已经形成稳定基线。但从黄金副本第二次完整重建后，相同顺序和配置得到：

| 轮次 | HTTP QPS | 平均/P50/P90/P99 | 业务数 | 峰值ready | 排空 | COMMIT/业务 | COMMIT平均 | 物理读 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| F2-1 | 313.79 | 67.90/61.70/100.24/265.73ms | 9438 | 21 | 4.128s | 2.3443 | 22.613ms | 37 |
| F2-2 | 276.60 | 72.65/68.41/98.25/143.89ms | 8324 | 3 | 2.065s | 2.3370 | 26.079ms | 28 |
| F2-3 | 279.39 | 73.89/68.17/93.56/217.02ms | 8408 | 6 | 8.251s | 2.3387 | 25.815ms | 20 |
| 中位数 | **279.39** | **72.65/68.17/98.25/217.02ms** | **8408** | **6** | **4.128s** | **2.3387** | **25.815ms** | **28** |

两组的中位QPS相差28.00%，超过用于下一步小改动A/B的可接受噪声。但数据已经把原因缩小：

- 两组`COMMIT/业务`都约2.34，事务结构没有变；
- 第二组COMMIT平均从17.184ms升到25.815ms，增劦50.23%；
- 每笔业务的累计COMMIT等待中位从40.364ms升到60.375ms，增劦49.58%；
- 两组Buffer Pool物理读中位只有34和28次，命中率都约99.999%，`wait_free=0`；
- 行锁等待和`Innodb_log_waits`全部为0，应用/MySQL CPU反而在慢组下降；
- 所有6轮都满足MySQL/Redis库存变化与新增completed task一致，最终队列为0、DLQ不变、fail/processing/dead增量为0、日志0错误。

因此，固定黄金快照成功消除了数据量和数据分布漂移，但它不能消除宿主机共享存储的fsync时延漂移。第一组`388.03 QPS`可作为当前软件栈在快存储窗口的参考，第二组`279.39 QPS`则表示同一数据和代码在慢提交窗口的表现；在存储环境固定前，不应从中任选一个宣称为唯一可重复基线。

原计划中`batchSize/prefetch 5 -> 10`预计只能将总COMMIT/业务从约2.35降到2.17～2.20，理论空间约5%～8%。当前28%的跨恢复噪声足以完全淹没这个改动，所以没有继续执行该A/B，避免通过挑选快窗口制造虚假收益。下一个有信息量的实验是将MySQL数据目录放到独立且延迟稳定的本地SSD/NVMe或具有明确IOPS保证的卷上，保持`1/1`持久性和其他变量不变，再重复本节的两次快照基线。

创建日志保存在`/tmp/fixed-baseline-create.iWIae4.log`，两组原始结果分别保存在`/tmp/fixed-baseline-rounds.ox3ONf`和`/tmp/fixed-baseline-repeat.LbNFYa`。

#### 7.13.43 单盘ABBA配对实验：batch 5→10减少5.23% COMMIT，但端到端只提升4.32%

7.13.42证明同一份快照在不同存储窗口的QPS仍可相差28%。当前机器只有一块物理磁盘，不能用独立磁盘隔离MySQL fsync、doublewrite、页刷新、Docker日志和操作系统I/O。把同一块盘分区也不会产生新的I/O队列，所以本轮不再比较相隔很久的绝对QPS，而是使用两个相反顺序的配对块：

```text
A = concurrency 4, batchSize 5,  prefetch 5
B = concurrency 4, batchSize 10, prefetch 10

块1：恢复黄金快照 -> A预热2轮 -> A1 -> B预热2轮 -> B1 -> B2 -> A预热2轮 -> A2
块2：恢复黄金快照 -> B预热2轮 -> B3 -> A预热2轮 -> A3 -> A4 -> B预热2轮 -> B4
```

每次切换A/B都重新创建JVM，并丢弃两轮30秒预热。冷启动第一轮在约193～244 QPS，第二轮恢复到约356～383 QPS，再次验证`health=UP`不代表性能已稳定。每轮仍要求队列起点为0、脏页不高于128、待fsync为0，并核对MySQL/Redis库存、task、DLQ与错误日志。

8个有效样本如下：

| 样本 | batch | HTTP QPS | 平均/P99 | 业务数 | 端到端速度 | COMMIT/业务 | COMMIT平均 | 每业务COMMIT等待 | 物理读 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| A1 | 5 | 388.65 | 51.79/97.38ms | 11688 | 332.49/s | 2.3470 | 17.317ms | 40.644ms | 45 |
| B1 | 10 | 384.76 | 52.21/103.86ms | 11571 | 339.04/s | 2.2200 | 18.190ms | 40.383ms | 16 |
| B2 | 10 | 376.16 | 54.41/117.71ms | 11311 | 331.49/s | 2.2259 | 18.689ms | 41.599ms | 12 |
| A2 | 5 | 367.86 | 54.90/130.57ms | 11063 | 305.77/s | 2.3430 | 18.550ms | 43.464ms | 21 |
| B3 | 10 | 390.73 | 51.97/132.80ms | 11751 | 334.34/s | 2.2200 | 17.842ms | 39.608ms | 39 |
| A3 | 5 | 375.40 | 53.93/128.94ms | 11288 | 295.14/s | 2.3482 | 18.006ms | 42.282ms | 29 |
| A4 | 5 | 374.13 | 53.72/105.77ms | 11253 | 340.04/s | 2.3443 | 17.914ms | 41.996ms | 6 |
| B4 | 10 | 366.12 | 55.15/108.04ms | 11012 | 287.85/s | 2.2343 | 19.498ms | 43.565ms | 22 |

块1以A1/A2的平均`378.26 QPS`表示该时间窗的A参考值，B1/B2中位为`380.46 QPS`，B相对只增劦0.58%。块2中B3/B4两端参考值为`378.43 QPS`，中间A3/A4中位为`374.77 QPS`，B相对增劦0.98%。两个相反顺序块的方向一致，但幅度都远小于事先设定的10%验收线。

四个A与四个B分别取中位数：

| 指标 | A: batch 5 | B: batch 10 | B相对A |
|---|---:|---:|---:|
| HTTP QPS | 374.77 | 380.46 | +1.52% |
| 平均延迟 | 53.83ms | 53.31ms | -0.96% |
| P99 | 117.36ms | 112.88ms | -3.82% |
| 端到端速度 | 319.13/s | 332.92/s | +4.32% |
| COMMIT/业务 | 2.3457 | 2.2230 | **-5.23%** |
| 单次COMMIT平均 | 17.960ms | 18.440ms | +2.67% |
| 每业务COMMIT等待 | 42.139ms | 40.991ms | -2.72% |
| Buffer Pool物理读 | 25 | 19 | 都可忽略 |

batch 10使消费者每次同库事务承载更多消息，所以COMMIT/业务确实下降；这不是配置没有生效。但一次事务修改更多行、持锁更久，单次COMMIT反而稍慢，最终每业务累计提交等待只减少2.72%。这与当前总计约2次前台事务无法被消费者batch合并的结构相符：扩大消费批次只能优化剩余约0.35次消费提交，不能消除前台提交。

所8轮的MySQL/Redis库存变化与新增completed task完全一致，fail/processing/dead增量为0，队列最终为0，DLQ保持10，错误日志为0。B没有出现正确性问题，但它使4个消费者最多持40条未确认消息，并增大事务行数、回滚与逐条降级的代价。在端到端收益仅4.32%且未达验收线时，不应为了“COMMIT数字更小”保留更大batch。运行配置已恢复`batchSize=5、prefetch=5、concurrency=4`。

两个配对块的原始数据保存在`/tmp/batch-abba-block1.5Ge6j9`和`/tmp/batch-abba-block2.549Y3W`。本轮结论是：**保留batch 5；消费者批次已不是下一个高价值性能点，后续若继续提升吞吐，要么稳定提交存储，要么重新设计前台两个事务的边界，而不是继续扩大batch。**

#### 7.13.44 JVM结项诊断：高分配率存在，但GC、CPU、锁与Safepoint都不是当前吞吐和1秒长尾根因

为了结束“是否应该继续调JVM”的分支，本轮不改堆大小、垃圾收集器、线程数或业务代码，只在当前固定快照基线上增加JFR。应用继续使用`2C4G`、`-Xms2g -Xmx2g`、G1、`ActiveProcessorCount=2`，MySQL继续使用`2C4G`、1GiB Buffer Pool和`1/1`持久性；业务拓扑保持4消费者、`batchSize=5`、`prefetch=5`、同库批事务和task完成批处理。

实验前先验证运行时事实，而不是只阅读配置文件。`docker inspect`和`/proc/1/cmdline`确认容器CPU配额确实为2核、内存上限4GiB、堆固定2GiB。大数据覆盖文件会整体替换基础编排中的`JAVA_OPTS`，导致原基础文件里的`StartFlightRecording`实际没有生效，因此新增`docker-compose-perf-jvm-diagnostic.yml`，完整重复基线JVM参数并只增加900秒`settings=profile`录制。启动后同时检查JVM启动日志和JFR目标文件，形成“配置解析、实际命令行、运行产物”三层确认。

工作库先从黄金副本重建并逐表执行精确`COUNT(*)`校验。新JVM启动后执行两轮30秒预热：第一轮只有193.42 QPS、P99 304.48ms，第二轮升至348.57 QPS、P99 112.01ms，两轮均0错误且数据闭环。这说明`health=UP`只代表功能可用，不能代表JIT、类加载、连接池和缓存已经进入性能稳态。正式窗口只使用第二轮预热之后的`15:49:16.119～15:54:21.051`，避免把启动成本混入稳态结论。

5分钟正式结果如下：

| 指标 | 结果 |
|---|---:|
| HTTP QPS | 294.11 |
| 平均/P50/P90/P99/最大延迟 | 106.55/64.42/117.49/997.55/1460ms |
| 成功业务数 | 88281 |
| 队列峰值ready/停压后排空 | 31/4.122s |
| HTTP/业务/奖品错误 | 0/0/0 |
| task completed/fail/processing/dead | 88281/0/0/0 |
| DLQ | 10 -> 10 |

该轮稳定复现了“多数请求几十毫秒、少量请求接近1秒”的长尾，适合进行排除性诊断。`settings=profile`存在低但非零的采集开销，加上单盘提交时延窗口本来就会漂移，因此294.11 QPS只用于描述本轮负载，不替代关闭JFR时的容量基线。JFR覆盖启动、预热和正式窗口，但离线分析严格按正式窗口的epoch毫秒过滤。新增`JfrWindowAnalyzer.java`使用JDK自带`jdk.jfr.consumer.RecordingFile`读取事件，分别统计CPU采样、GC、堆、分配、SocketRead、ThreadPark、Monitor、Safepoint和JIT，避免把不同单位的事件数量混成一个排行榜。

GC和堆结果：

| 指标 | 正式窗口结果 |
|---|---:|
| Young GC | 115次 |
| Old/Full GC | 0次 |
| GC总停顿 | 282.774ms |
| GC停顿占窗口 | 0.0927% |
| 最大单次停顿 | 3.756ms |
| GC后堆占用 | 45.04MiB -> 46.97MiB |
| GC后堆最小/最大 | 45.01/46.97MiB |
| Safepoint进入累计 | 25.413ms |
| Java Monitor竞争 | 0次 |

因此997.55ms的P99不可能由最大3.756ms的GC直接造成；5分钟内GC后存活集只增加约1.9MiB，也没有老年代持续上涨、Full GC、晋升失败或疏散失败证据。当前2GiB堆和G1不存在需要通过调大堆、切换收集器或修改`MaxGCPauseMillis`解决的问题。

CPU证据来自三个相互独立的口径：

| 指标 | 结果 |
|---|---:|
| cgroup CPU时间/正式窗口 | 312.525s/304.932s |
| cgroup平均使用核数 | 1.025核 |
| Docker应用CPU平均/P95/峰值 | 99.95%/152.82%/163.62% |
| 2核配额节流时间 | 29.539ms，窗口占比0.0097% |
| JFR主机口径JVM CPU平均/峰值 | 6.26%/10.05% |
| Java ExecutionSample | 7729 |

JFR的CPU比例以宿主16个逻辑CPU为分母，6.26%约等于1个逻辑核；Docker的100%表示1核，两者与cgroup的1.025核一致。应用没有长期接近2核上限，容器节流也可忽略。ExecutionSample中HTTP线程占81.60%、消费者占13.70%、Redisson占2.86%；这说明Java计算主要发生在请求路径，但不能把81.60%误读成应用已打满CPU。

15097个NativeMethodSample单独统计，叶子方法中`EPoll.wait`和`Net.poll`合计97.12%，线程主要是Redisson、HTTP和消费者。NativeMethodSample表示线程采样点位于native方法，当前大部分是网络等待，不应和Java执行热点直接相加后宣称CPU繁忙。

等待证据与MySQL独立指标高度吻合：

| 指标 | 结果 |
|---|---:|
| MySQL SocketRead事件 | 211388次 |
| 所有线程MySQL SocketRead累计 | 5399.540s |
| HTTP线程MySQL SocketRead累计 | 4385.205s |
| 消费者MySQL SocketRead累计 | 841.280s |
| HTTP MySQL等待/业务 | 49.673ms |
| COMMIT次数/业务 | 2.3402 |
| Performance Schema COMMIT累计 | 4377.2457s |
| COMMIT等待/业务 | 49.583ms |

SocketRead和ThreadPark是各线程可重叠的等待时间之和，不能与304.932秒墙钟时间比较占比；它们用于说明线程在哪里等待。HTTP线程JDBC等待折算每笔业务49.673ms，而Performance Schema独立统计的COMMIT等待为49.583ms/业务，数量级几乎完全一致。普通账户UPDATE平均约2～3ms，但多类INSERT/UPDATE最大同时达到约1.11～1.21s；COMMIT平均约21.19ms、最大约280.50ms。结合应用只使用约1核，当前长尾继续指向MySQL事务/存储阶段，不是JVM暂停、Java锁或CPU配额。

本轮确实发现了高分配率：

| 指标 | 结果 |
|---|---:|
| 5分钟线程分配增量 | 约126.97GiB |
| 估算分配速率 | 426.38MiB/s |
| HTTP线程分配占比 | 80.69% |
| 消费者分配占比 | 17.40% |

主要分配类型是`byte[]`、`java.lang.reflect.Method`、String、Class数组、HashMap节点、StringBuilder和Object数组；它们与JDBC/MyBatis编解码、反射结果映射、字符串键和集合组装相符。分配调用路径中，`ActivityRepository.saveCreatePartakeOrderAggregate`约占采样权重15.88%，`StrategyRepository.queryRuleTreeVOByTreeId`约14.35%，消费者发奖持久化约7.43%。Java执行样本叶子也集中在String hash、HashMap、Class/反射和MyBatis类型解析。

`queryRuleTreeVOByTreeId`当前每次抽奖都会查询规则树、节点和节点连线，再使用Stream、HashMap和`BeanUtils.copyProperties`重新组装规则树；策略实体和奖品规则模型也在请求路径重复查询。这形成一个有证据的后续代码假设：把活动期内不变的策略元数据和规则树在装配阶段构建成只读缓存，可以同时减少SQL、反射、HashMap和临时对象。但它不是本轮1秒长尾根因，也不能仅凭426MiB/s就直接修改。若继续学习，应先设计缓存一致性/失效语义，再使用相同快照做开关A/B，验收CPU、分配率、SQL次数、QPS、P99和数据正确性；不能把高分配率自动等同于GC问题。

本轮JVM结项结论是：**当前JVM健康，G1停顿、堆容量、Safepoint、Java锁、JIT和CPU配额均不是主要瓶颈，不调整JVM参数。应用存在可优化的重复静态配置组装和较高临时对象分配，但现阶段主要等待仍是每笔业务约2.34次COMMIT对应的存储提交时延。**

原始数据保存在`/tmp/jvm-final-20261203-154213`，完整JFR同时保存在`data/perf-app/log/jvm-final-20261203-154213.jfr`。实验后应用已恢复为不带JFR的原基线启动参数，健康检查为UP。JMC复核时应先把全局时间范围设为`15:49:16.119～15:54:21.051`，再分别查看Method Profiling、Memory/Allocations、Garbage Collections和Threads；不能用整段900秒录制直接评价正式窗口。

#### 7.13.45 静态策略配置本地缓存：每笔少约4.92条SQL，配对QPS提升4.61%，暂不默认开启

7.13.44的JFR结项没有发现GC、CPU或Java锁瓶颈，但给出了一个明确的代码热点：`StrategyRepository.queryRuleTreeVOByTreeId`约占分配采样权重14.35%、Java执行样本12.63%。沿调用链继续阅读代码后发现，一次抽奖会重复执行以下静态配置工作：

1. `DefaultLogicChainFactory`查询一次`strategy`并构造`StrategyEntity`；
2. `DefaultRaffleStrategy`查询一次`strategy_award.rule_models`；
3. 查询`rule_tree`、`rule_tree_node`、`rule_tree_node_line`三张表；
4. 每次使用Stream、`BeanUtils.copyProperties`、分组和`HashMap`重新构建整棵规则树。

这些数据在一次活动运行期间不随用户和抽奖次数变化，适合缓存；库存、用户账户、抽奖订单、中奖记录和task会持续变化，绝对不能放进这个缓存。这个分类原则比“哪些查询次数多”更重要：缓存的前提是数据语义稳定，而不只是查询昂贵。

本轮实现三个进程内`ConcurrentHashMap`，分别以`strategyId`、`(strategyId, awardId)`和`treeId`为键缓存`StrategyEntity`、`StrategyRuleModelVo`和`RuleTreeVO`。首次加载使用`computeIfAbsent`，避免同一个配置在并发首访时被多个线程同时回源；规则树中的Map和List在发布前包装为只读集合，防止共享缓存被某个请求修改。项目编译目标仍是Java 8，所以组合键使用普通不可变类并实现`equals/hashCode`，没有因为运行时使用JDK 17就误用`record`。

缓存通过`app.config.strategy-config-local-cache-enabled`控制，默认`false`。`StrategyArmoryDispatch.assembleLotteryStrategy`在装配开始时显式清空三个缓存，使数据库配置变更后可通过重新装配触发下一次回源。这个方案只解决当前单实例实验的显式失效；多实例生产部署还需要版本号、消息广播或配置中心通知，并最好用不可变聚合快照原子切换，当前三个Map分别清理不等价于生产级原子发布。因此本轮不会仅凭性能提升就默认开启。

代码验证包括：同一规则树连续读取只访问DAO一次、清理后再次访问DAO、规则树集合不可修改、策略与奖品规则模型具有相同缓存/失效语义，以及军械库装配确实调用清理入口。使用项目兼容的JDK 17工具链运行相关测试，4个测试全部通过；直接用宿主默认JDK 21会因旧版Lombok访问`JCTree.qualid`失败，这是构建工具链兼容问题，不是业务代码编译错误。

性能实验使用同一候选镜像、固定黄金数据源、工作副本、应用/MySQL各`2C4G`、1GiB Buffer Pool、`1/1`持久性、4消费者、`batchSize=5`、`prefetch=5`、同库批事务与task完成批处理。单盘fsync存在时间漂移，所以执行一个两端配对块：

```text
恢复黄金副本
  -> 缓存OFF预热2轮 -> OFF1
  -> 缓存ON预热2轮  -> ON1 -> ON2
  -> 缓存OFF预热2轮 -> OFF2
```

两次JVM冷启动第一轮分别只有197.00和204.10 QPS，再次证明冷启动轮不能进入正式统计。4个正式样本如下：

| 样本 | 缓存 | QPS | 平均/P50/P90/P99 | 业务数 | COMMIT/业务 | COMMIT平均 |
|---|---|---:|---:|---:|---:|---:|
| OFF1 | 关 | 375.53 | 53.37/48.12/73.60/105.86ms | 11295 | 2.3449 | 17.86ms |
| ON1 | 开 | 381.24 | 53.44/49.49/71.39/153.96ms | 11465 | 2.3436 | 19.04ms |
| ON2 | 开 | 391.49 | 52.15/48.83/69.03/102.74ms | 11775 | 2.3369 | 18.68ms |
| OFF2 | 关 | 363.15 | 56.67/47.94/76.49/177.19ms | 10923 | 2.3429 | 18.72ms |

两端OFF的平均参考值为369.34 QPS，中间两个ON平均386.37 QPS，配对提升**4.61%**；平均延迟从55.02ms降到52.80ms，约下降4.04%。P99从两端OFF平均141.53ms降到ON平均128.35ms，但四轮P99波动较大，不能把9.31%的表面差值单独作为稳定收益。COMMIT/业务只从2.3439变为2.3403，事务结构没有变化；ON的单次COMMIT反而约慢3%，但QPS仍提高，说明收益不是来自更快的fsync窗口。

Performance Schema提供了更直接的因果证据。OFF1中5类静态配置查询共执行55628次，除以11295笔业务为4.9259条/业务；OFF2为53744/10923=4.9203条/业务。ON时它们全部跌出总等待Top 30，符合每个静态配置键仅首次回源、随后本地命中的预期。`run-consumer-batch-round.sh`已经增加独立的`*-static-config-digests.tsv`，后续实验会精确记录这5类SQL，即使它们不再出现在Top 30也不会误写成“无法观察”。

四轮均满足HTTP、业务码、奖品0异常，MySQL与Redis库存完全一致，新增task全部completed，fail/processing/dead为0，DLQ保持10，错误日志为0。最后应用已经恢复缓存关闭，数据库持久性仍为`1/1`。

本轮证明了JFR热点可以转化为真实、方向正确的代码优化：每笔业务消除约4.92条静态SQL和相应对象组装，并带来约4.61%的配对吞吐收益。但它没有达到预设10%验收线，且多实例一致性尚未解决。因此结论是：**保留可复现实验代码和默认关闭的开关，不把它宣称为当前生产默认优化；主要吞吐与长尾仍由每笔约2.34次提交及单盘fsync决定。**

原始结果保存在`/tmp/strategy-cache-abba-20261203`，实验编排固化在`run-strategy-cache-abba.sh`。

### 7.14 停止加压的条件

出现以下任意情况时，暂停提高并发并定位原因：

- HTTP 或业务错误持续出现；
- P99 延迟发生数量级上升；
- 应用 CPU 长时间接近两核上限，即接近 `200%`；
- HikariCP 出现等待连接或 `Connection is not available`；
- MySQL `Threads_running`、锁等待或慢 SQL 显著增长；
- RabbitMQ `messages_ready` 持续增长且停压后不能排空；
- task 的 `create/fail/processing` 持续积压；
- Redis 延迟或内存异常；
- Redis、MySQL、订单、任务之间的数据无法闭环。

## 8. 当前阶段得到的工程认识

1. 提高 QPS 不能只调整线程数或连接池；必须先减少热数据的写放大。
2. Redis dirty set 适合表达“某个聚合状态需要同步”，队列适合表达“每个事件都必须逐条处理”，二者业务语义不同。
3. 两阶段认领协议解决的是任务在多实例、宕机和 ACK 失败情况下的可恢复性。
4. 幂等和单调更新使重复执行变得安全，是至少一次处理模型成立的前提。
5. HTTP 200 不代表异步发奖成功，必须继续检查 task、RabbitMQ、消费者和最终业务数据。
6. 压测工具的响应统计不一定等于服务端事务提交数，数据核对必须以服务端状态为准。
7. 短暂积压不是故障；停止流量后无法在合理时间内排空，才说明消费能力低于到达速率或链路已经异常。
8. 性能优化必须采用“提出假设 -> 固定变量 -> 压测 -> 多层取证 -> 数据核对 -> 再调整”的闭环方式。
