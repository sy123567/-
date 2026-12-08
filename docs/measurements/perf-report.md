# 压测记录

工具是 Apache JMeter **5.6.3**（从 Apache 发行包解压到本机 `/opt/apache-jmeter-5.6.3`，非 GUI：`jmeter -n -t … -l 结果.csv`）。Ubuntu 源里的 `jmeter 2.13` 太旧，没有用来出数。JDBC 计划额外把本机 Maven 仓库里的 `mysql-connector-j-8.3.0.jar` 放进 JMeter 的 `lib/`，否则驱动类加载不到。

汇总脚本是 `perf/summarize.py`。QPS = 样本数 /（最后一条 `timeStamp` − 第一条 `timeStamp`）的秒数。延迟百分位用 nearest-rank：`ceil(p/100×N)`。JMeter 的 `elapsed` 是整数毫秒，低于 1 毫秒的样本记成 0。

下面的表用的是 CSV 算出来的数。JMeter 自己的 summariser 行也抄在每节后面，两套都来自同一次运行，算法不同所以 QPS 会差一点点。

## 环境

| 项 | 实测 |
| --- | --- |
| CPU | 4 核，`/proc/cpuinfo` 的 model name 是 `Intel(R) Xeon(R) Processor` |
| 内存 | `MemTotal` 16387320 kB |
| 操作系统 | Linux，单机。JMeter、Spring Boot、MySQL、Redis 都在这台机器上 |
| JDK | OpenJDK 21.0.13.0.3 |
| MySQL | 8.0.46-0ubuntu0.24.04.6，库 `trip_bench`，本机 3306 |
| Redis | 本机 `redis-server` 7.0.15，127.0.0.1:6379。这次压测没有用嵌入式 Redis |
| 应用 | `./mvnw spring-boot:run`，`PERF_ENABLED=true`，`app.seed.enabled=false`，`MQ_ENABLED=false`，数据源指向 `trip_bench` |
| 负载模型 | 闭合模型：固定线程数，没有思考时间。ramp 1 秒，调度时长 15 秒 |

这组数字只代表这台 4 核虚拟机。没有 Docker，没有多实例。

原始 CSV：

- `docs/measurements/perf/hot-db.csv`
- `docs/measurements/perf/hot-cache.csv`
- `docs/measurements/perf/idempotency-no-index.csv`
- `docs/measurements/perf/idempotency-index.csv`
- `docs/measurements/perf/rate-limit.csv`

计划文件：`perf/hot-read.jmx`、`perf/idempotency-lookup.jmx`、`perf/rate-limit.jmx`。

## 场景 A：热点行，直查 MySQL 对比 Redis 缓存

接口是压测开关打开后才注册的：

- `GET /api/perf/hot/db?id=1`：每次 `SELECT … FROM external_event WHERE id = 1`
- `GET /api/perf/hot/cache?id=1`：走 `ResilientRedisCache.resolve`。未命中时 SETNX 互斥回源；命中则直接读 Redis

表里有 120000 行。`id=1` 存在。缓存这次在计时前用 curl 打过一次，所以计时窗口里是热 key 命中，不是冷启动击穿。互斥重建在 miss 路径上，这一轮没有把它单独再压一遍。

16 线程，ramp 1 秒，时长 15 秒。错误率按 JMeter `success != true` 计。

| 路径 | 样本 | 跨度 (s) | QPS | 平均 (ms) | P50 | P95 | P99 | 最小 | 最大 | 错误率 | HTTP |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 直查 MySQL | 52100 | 14.946 | 3485.88 | 4.40 | 4 | 9 | 13 | 0 | 34 | 0 | 全部 200 |
| Redis 缓存 | 77774 | 14.958 | 5199.49 | 2.95 | 3 | 6 | 8 | 0 | 23 | 0 | 全部 200 |

JMeter summariser：直查 `52100 in 00:00:15 = 3464.3/s Avg: 4 Min: 0 Max: 34 Err: 0 (0.00%)`；缓存 `77774 in 00:00:15 = 5173.9/s Avg: 2 Min: 0 Max: 23 Err: 0 (0.00%)`。

## 场景 B：幂等查重，无索引对比覆盖索引

JDBC 计划直接打 MySQL，不经过应用。SQL 与之前的 EXPLAIN 相同：

```sql
SELECT id FROM external_event
WHERE source='weathercn-25' AND place_name='place-345'
  AND start_time='2024-01-09 13:45:00' AND trip_id=96
```

数据量 120000 行。先 `DROP INDEX idx_external_event_idempotency` 跑一轮，再 `ADD INDEX (source, place_name, start_time, trip_id)` 跑一轮。16 线程，ramp 1 秒，时长 15 秒。JDBC 成功时 JMeter 把响应码记成 200。

| 索引 | 样本 | 跨度 (s) | QPS | 平均 (ms) | P50 | P95 | P99 | 最小 | 最大 | 错误率 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 无 | 2200 | 14.996 | 146.71 | 105.78 | 107 | 127 | 140 | 26 | 234 | 0 |
| 有 `idx_external_event_idempotency` | 626474 | 14.995 | 41778.86 | 0.36 | 0 | 1 | 1 | 0 | 155 | 0 |

P50 为 0 是毫秒取整，不是没有延迟；平均 0.36 ms。最大 155 ms 落在开跑后的第一条样本上（JMeter summariser 里第一条 Avg 105 ms）。

JMeter summariser：无索引 `2200 in 00:00:15 = 145.8/s Avg: 105 Min: 26 Max: 234 Err: 0`；有索引 `626474 in 00:00:15 = 41659.4/s Avg: 0 Min: 0 Max: 155 Err: 0`。

跑完后索引留在表上。

## 场景 C：智能体接口限流

`POST /api/ai/assistant`，正文 `{"question":"上海三天怎么玩"}`。计划先注册一个用户（1 次，HTTP 201，耗时 376 ms，不计入下表），后面的线程共用这一枚 JWT，因此共用一个 Redis 令牌桶 `rl:ai:u:1`。

进程环境变量：`AI_RATE_CAPACITY=20`，`AI_RATE_REFILL=5`。32 线程，ramp 1 秒，时长 15 秒。JMeter 把非 2xx 当成失败，所以 429 会计入它的 Err。这里没有出现 401、500 或连接错误。

| 样本 | 跨度 (s) | QPS | 平均 (ms) | P50 | P95 | P99 | 最小 | 最大 | JMeter 失败率 |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 33886 | 15.005 | 2258.31 | 13.63 | 12 | 25 | 32 | 2 | 106 | 0.996459（33766/33886） |

按状态码：

| 结果 | 数量 | 占比 | 平均 (ms) | P50 | P95 | P99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 放行 HTTP 200 | 120 | 0.354% | 26.57 | 26 | 43 | 76 |
| 拒绝 HTTP 429 | 33766 | 99.646% | 13.59 | 12 | 24 | 32 |

200 的时间戳相对第一条放行，按秒计数是：25, 7, 7, 8, 6, 7, 7, 6, 9, 8, 6, 6, 6, 6, 6（15 个桶，跨度 14.854 秒）。配置是容量 20、每秒补充 5。实测放行 120 次，比 `20 + 5 × 14.854 ≈ 94` 多。多出来的部分没有再拆原因，上面这串计数就是 CSV 里的全部放行。

JMeter summariser（含那一次注册）：`33887 in 00:00:16 = 2148.7/s Avg: 13 Err: 33766 (99.64%)`。

## 没测成的

- 没有用 Docker，也没有第二台机器。缓存、数据库、压测客户端抢同一台 4 核 CPU。
- 缓存对比测的是热 key 命中，不是过期瞬间的互斥重建。重建逻辑在 `ResilientRedisCache.resolve` 里，这轮压测没有单独打 miss。
- 限流数字不能当成“刚好等于容量 + 补充速率 × 时间”的证明，实测放行次数高于这个式子。
- `docker compose` 没有跑。
