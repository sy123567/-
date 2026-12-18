# 行迹应变 —— 面试学习手册

> **这份手册是写给谁的**：写给项目作者本人。作者会 Java，正在学黑马 Java+AI 课；
> 这个项目是 Java Spring Boot 后端（MySQL + Redis + RabbitMQ）。
> 手册的目标有两个：**一是真弄懂这个项目，二是面试能讲清楚**。所有内容以真实代码为准，
> 不确定的地方明确标出来，不编。
>
> **版本说明（先读这段，面试时别说错）**：
>
> - 本手册以仓库 `sy123567/-` 的 **PR #74 分支**为准，
>   分支 `cursor/backend-resilience-features-f4c1`，PR 头提交 `762b52bb`（2026-12-09），
>   基底是 `main` 的 `e5236cf`（PR #73 合并点）。
> - PR #74 的标题是“补上缓存、锁、索引、队列和限流，并附实测数据”，共 11 个提交、75 个文件。
>   手册讲的就是这 11 个提交里做出来的东西：缓存三防、Redisson 分布式锁、乐观锁、幂等索引、
>   缓存一致性、RabbitMQ、Redis Lua 令牌桶、Outbox、Docker 部署。
> - **诚实提醒**：本手册的第 2 章已按简历原文逐条对齐（简历见 2.0 节）。
>   简历上“AI 行程规划（结构化输出校验）”这一句也已核实：代码里真有这个接口，
>   是 `GET /api/ai/plan`（`AiController.plan`），结构化输出校验在
>   `parsePlaces` + `constrainToCity` 里，详见 6.1 补充和 14.11。
>   注意它不是 PR #74 新加的，是 2026-07-20 的老代码（提交 `dfc7b10`），
>   所以本手册原来按 PR #74 范围写的时候漏了它。
> - 数字口径：所有实测数字都来自 `docs/八股特性实现说明.md` 和
>   `docs/measurements/perf-report.md`，原始 CSV 在 `docs/measurements/perf/`。
>   压测只代表一台 4 核虚拟机本机实测，没有 Docker、没有第二台机器。
>
> **怎么用这份手册**：先读第 1 章建立全局，再按第 6 章走一遍“一次请求/一次事件”的完整流程，
> 然后重点读第 7 章（令牌桶多放行，这是最值得讲的故事）和第 8–11 章（缓存、锁、队列、索引），
> 最后用第 4 章自测、第 5 章背介绍稿。每节末尾都有“面试官可能这样问”的追问链，照着练就行。

---

## 目录

- [第 1 章 项目全局](#第-1-章-项目全局)
- [第 2 章 简历每条深挖与追问链](#第-2-章-简历每条深挖与追问链)
- [第 3 章 技术八股](#第-3-章-技术八股)
- [第 4 章 自测题与练习](#第-4-章-自测题与练习)
- [第 5 章 介绍稿](#第-5-章-介绍稿)
- [第 6 章 一次请求 / 一次事件的完整流程](#第-6-章-一次请求--一次事件的完整流程)
- [第 7 章 令牌桶多放行：根因与修复](#第-7-章-令牌桶多放行根因与修复)
- [第 8 章 缓存：雪崩、穿透、击穿与一致性](#第-8-章-缓存雪崩穿透击穿与一致性)
- [第 9 章 锁与并发：Redisson 看门狗与乐观锁](#第-9-章-锁与并发redisson-看门狗与乐观锁)
- [第 10 章 消息队列与 Outbox](#第-10-章-消息队列与-outbox)
- [第 11 章 索引与压测：数字怎么来的](#第-11-章-索引与压测数字怎么来的)
- [第 12 章 Docker 部署](#第-12-章-docker-部署)
- [第 13 章 代码归属：哪些是自己写的，哪些是 AI 写的](#第-13-章-代码归属哪些是自己写的哪些是-ai-写的)
- [第 14 章 简历与代码不一致的地方与修改建议](#第-14-章-简历与代码不一致的地方与修改建议)
- [附录 A 文件与函数速查表](#附录-a-文件与函数速查表)
- [附录 B 配置速查表](#附录-b-配置速查表)
- [附录 C 不确定的地方清单](#附录-c-不确定的地方清单)

---

# 第 1 章 项目全局

## 1.1 一句话讲清这个项目是做什么的

这是一个**多人出行动态规划与中断恢复平台**，名字叫“行迹应变”。

大白话：一群人一起出去玩，先定一个行程计划；玩的过程中天气变了、出了突发事件，
系统会重新算影响、给出替代方案，大家投票决定换不换，最后把新计划落下来，
换错了还能回退。整个过程形成一个闭环：

```
成员约束 → 初始计划 → 外部事件 → 影响分析 → 替代方案 → 集体确认 → 新计划 → 变更回退
```

除此之外，平台还有好友/群聊、攻略社区、预算分账、首页智能体这些协作能力。

## 1.2 三个核心概念（先把词弄懂）

- **外部事件（ExternalEvent）**：天气、城市突发事件这些“计划之外的事”。
  每条事件有来源（`source`，比如 `weathercn-25`）、地点（`place_name`）、
  开始时间（`start_time`）和所属行程（`trip_id`）。这四个字段合起来是事件的
  “身份证”，用来去重（见 1.5 节和第 11 章）。
- **影响评估（ImpactAssessment）**：事件进来后，系统算它命中了行程里的哪些节点、
  风险有多大。评估前会先清理掉已经失效的旧事件（比如换掉某个景点后残留的天气记录），
  再重算。
- **替代方案（AlternativePlan）与投票（PlanVote）**：影响太大时系统按三种重规划策略
  生成替代方案，大家投票决定采不采纳。方案按“轮次”（`roundNo`）管理，
  每次监测生成的方案共用一个轮次号；通过后同轮其它方案置为 `REJECTED` 并归档。

## 1.3 技术栈

| 层 | 技术 | 说明 |
| --- | --- | --- |
| 后端 | Spring Boot 3.3 + Spring Data JPA | Java 17，Maven 3.9+ |
| 安全 | Spring Security + JWT | 登录后拿 token 调接口 |
| 实时 | WebSocket / STOMP | 群聊与实时消息 |
| 数据库 | MySQL 8.0 | 本地开发默认连 MySQL；测试用 H2 |
| 缓存与锁 | Redis 7 | 缓存、布隆过滤器、令牌桶、Redisson 分布式锁 |
| 消息队列 | RabbitMQ 3.13 | 外部事件接入与定时扫描（默认关闭） |
| AI | DeepSeek（`deepseek-chat`） | 首页智能体，密钥只在服务端 |
| 前端 | React + TypeScript + Vite + TanStack Query + Tailwind | 在 `frontend/` |
| 部署 | Docker Compose | 4 个容器：MySQL、Redis、RabbitMQ、应用 |

## 1.4 仓库地图：代码都在哪

```
sy123567/-
├── src/main/java/com/trip/adaptive
│   ├── ai/            AI 客户端与首页智能体（AiClient、AssistantService、AiTokenBucket）
│   ├── cache/         缓存防护（ResilientRedisCache、TtlJitter、RedisBloomFilter、GuideExistenceFilter）
│   ├── config/        安全、WebSocket、OpenAPI、Redisson、数据种子
│   ├── controller/    /api REST 接口
│   ├── domain/        JPA 实体（Trip、ExternalEvent、AlternativePlan、PlanVote、OutboxMessage…）
│   ├── monitor/       事件采集、影响匹配、重规划、投票、变更记录、队列（queue/）
│   ├── repository/    数据访问层
│   └── service/       行程、群组、社区、预算、聊天等业务服务
├── src/main/resources
│   ├── application.yml          # 全部默认值都在这里（见附录 B）
│   └── redis/token-bucket.lua   # ★ 令牌桶 Lua 脚本
├── src/test/java/com/trip/adaptive   # 24 个测试类（见 1.6 节）
├── docs/
│   ├── 八股特性实现说明.md       # ★ PR #74 的八个特性 + 全部实测数字
│   ├── measurements/            # 压测记录与原始 CSV、EXPLAIN 输出
│   ├── sql/schema.sql           # 建表与种子脚本
│   └── …需求、设计、数据库、UML、前后端对接说明
├── frontend/                    # React 前端
├── docker-compose.yml           # 4 个容器
├── Dockerfile                   # eclipse-temurin:17-jdk，装 curl，mvnw 打包
└── perf/                        # JMeter 计划（hot-read.jmx、idempotency-lookup.jmx、rate-limit.jmx）
```

## 1.5 PR #74 到底做了什么（八个特性，一句话版）

| # | 特性 | 一句话 |
| --- | --- | --- |
| 1 | 缓存雪崩：TTL 抖动 | 同一时刻写入的 key 过期点打散，最多晚过期 20% |
| 2 | 缓存穿透：短 TTL 空值 + 布隆过滤器 | “查过但没有”记 60 秒；攻略 id 用 Redis 位图布隆过滤器挡掉 |
| 3 | 缓存击穿：SETNX 单飞重建 | 热点 key 过期瞬间只让一个线程回源，其他线程等 300ms 复用结果 |
| 4 | 分布式锁：Redisson | 行程监测流水线跨实例串行，看门狗续期，Redis 挂了退回 JVM 锁 |
| 5 | 乐观锁：`@Version` | 方案、投票、攻略三张表加版本号，冲突重试最多 3 次 |
| 6 | 幂等索引 | `external_event` 四字段复合索引，等值查询 21.739ms → 0.079ms |
| 7 | 缓存一致：先改库再删缓存 + 延迟双删 | 收藏/评论数先落库再删缓存，500ms 后再删一次 |
| 8 | 消息队列 + 限流 + Outbox | RabbitMQ 接事件（confirm、手动 ack、重试、死信）；AI 接口 Lua 令牌桶；发件箱先落库再发 |
| + | Docker 部署 | compose 四容器、MySQL 命名卷、`/actuator/health` 放行与健康检查 |

其中第 8 项里的**令牌桶多放行根因与修复**和 **Outbox** 是 PR #74 创建之后又补进去的两块
（2026-12-08/09），也是面试最值得讲的两段故事，见第 7 章和第 10 章。

## 1.6 怎么跑、怎么测

本地跑（没有 Docker 时，队列关闭，锁会在 Redis 不可用时退回 JVM 锁）：

```bash
export DB_HOST=localhost DB_USER=trip DB_PASSWORD=trip
./mvnw spring-boot:run
```

Docker 一键启动（见第 12 章）：

```bash
docker compose up --build -d
```

测试：

```bash
./mvnw test          # 全量
./mvnw spotless:apply  # Google Java Format
```

测试规模（2026-12-09 全量实测）：**57 个测试，56 通过，1 个失败**。
唯一失败的是 `ExternalEventIndexExplainTest`，原因是本机 3306 没有 MySQL，
和改动无关（PR #74 创建时写的是 50 个测试，后来补测加到 57 个，见附录 C）。
24 个测试类里和 PR #74 直接相关的是：
`AiTokenBucketTest`（3/3）、`OutboxRelayTest`（5/5）、`TripMonitorGuardRedisTest`（2/2）、
`CacheProtectionTest`（3/3）、`TtlJitterTest`（1/1）、`GuideCacheConsistencyTest`、
`OptimisticLockingTest`、`EventIngestQueueTest`、`ActuatorHealthPermittedTest`（1/1）。

> **面试官可能这样问**：这个项目是做什么的？PR #74 为什么要做？——
> 先讲 1.1 的闭环，再讲：原来这条链路（监测/管理/智能体）缺缓存防护、跨实例锁、
> 幂等保障和限流，单机能跑、多实例和突发流量下会出问题；PR #74 就是把这八块补上，
> 并且每个都附了实测数字，不是只写了代码。

---

# 第 2 章 简历每条深挖与追问链

## 2.0 先说清楚：本章已按简历原文逐条对齐

简历原文（时间 2026.07，3 人小组，你负责监测应变/后台/AI 模块）：

>
> 技术栈：Spring Boot 3.3、Spring Data JPA、Spring Security + JWT、MySQL 8、Redis / Redisson、RabbitMQ、DeepSeek
> 背景：多人出行协作平台：外部事件 → 影响分析 → 替代方案 → 集体投票 → 应用/回退的动态重规划闭环
> 我的职责：负责监测与应变链路（事件接入、影响匹配、风险评分、重规划、投票、变更回退、通知）、数据看板与 AI 旅行助手

本章就是按上面这段逐句拆的：四个亮点各成一节（2.3、2.5、2.7 + 2.9、2.8），
“其他”里的每一项也各有位置（2.1、2.2、2.4、2.6）。每节开头先贴简历原文，
再写“这句话对应什么”“面试时这样说”“数字”和“追问链”。

简历每句话 → 手册位置对照表：

| 简历里的内容 | 在手册的位置 |
| --- | --- |
| 背景：外部事件 → 影响分析 → 替代方案 → 集体投票 → 应用/回退的闭环 | 第 1 章 1.1、1.2，第 6 章三条链路 |
| 职责：监测与应变链路（事件接入、影响匹配、风险评分、重规划、投票、变更回退、通知） | 2.3、2.5、2.7、2.9；流程见第 6 章 |
| 职责：数据看板 | 不在 PR #74 的改动范围里，本手册没有展开；面试时按你实际做的讲 |
| 亮点 ① 分布式锁 | 2.3 |
| 亮点 ② 覆盖索引 | 2.5 |
| 亮点 ③ MQ 可靠投递与幂等消费 | 2.7（队列）+ 2.9（Outbox） |
| 亮点 ④ 令牌桶多放行 | 2.8（根因与修复详见第 7 章） |
| 其他：缓存击穿/穿透/雪崩治理 | 2.1（三防）+ 2.2（布隆过滤器） |
| 其他：延迟双删 | 2.6 |
| 其他：@Version 乐观锁 | 2.4 |
| 其他：AI 旅行助手（关键词检索 + 上下文拼接） | 第 6.1 链路 A；措辞核对见 14.9 |
| 其他：AI 行程规划（结构化输出校验） | ✅ 代码里真有，`GET /api/ai/plan`，校验见 6.1 补充和 14.11 |

---

## 2.1 “其他：缓存击穿/穿透/雪崩治理——8 线程同时起跑，同一热点 key 仅回源 1 次”

**简历原文**：“其他：缓存击穿/穿透/雪崩治理（CountDownLatch 让 8 线程同时起跑，同一热点 key 仅回源 1 次）”

**这句话对应什么**：`cache/ResilientRedisCache.java` + `TtlJitter.java`。
天气和地图的外部接口调用先走缓存，三种防护各管一种故障。

**面试时这样说**：

> “天气和地图接口是调外部服务（和风/百度），不能每次请求都打过去。
> 我做了三层防护：第一，TTL 只向后抖动 20%，同一批写入的 key 不会在同一秒一起过期，
> 防雪崩；第二，上游明确说没有数据时写一个 `\0nil` 标记、60 秒短 TTL，
> 空地址反复查不会每次都穿透到上游；第三，热点 key 过期瞬间用 SETNX 只让一个线程回源，
> 其他线程等 300 毫秒复用结果，防击穿。Redis 挂了直接回源，不把缓存故障放大成接口故障。”

**数字**（实测，见 `docs/八股特性实现说明.md`）：

- 抖动：200 个样本、基础 60 秒、比例 0.2，197 个不同毫秒值，全部落在 60000–72000 毫秒；
真实 Redis 上基础 30 秒的值 TTL 返回 33 秒，空值 60 秒返回 69 秒。
- 单飞：8 个线程用 `CountDownLatch` 同时起跑，加载一个要睡 80 毫秒的 loader，
`cache-breakdown-loads=1`，8 个线程都拿到 `"fresh"`。

**追问链**：

- 问“为什么只向后抖动，不向前？”——答：向前会让热点提前失效，等于人为制造击穿；
向后最多晚过期 20%，换来的是不会提前击穿。
- 问“空值缓存有什么风险？”——答：新出现的数据最多等一个 TTL（60 秒左右）；
另外网络异常不写空值，只在上游明确返回空或业务错误时才写，避免短暂故障被缓存成“没有这条数据”。
- 问“SETNX 锁删不掉怎么办？”——答：锁有 10 秒租约，删不掉也会自己过期；
等待者超时后自己加载，不会把 key 打成黑洞（可用性优先）。
- 问“布隆过滤器为什么只挡攻略 id，不挡天气/地图？”——答：天气和地图的 key 是开放的
（任意地址、任意坐标），没法预热“全部合法 key”；攻略 id 是有限集合，才能建过滤器。
具体见 2.2。

## 2.2 “攻略 id 用 Redis 布隆过滤器挡穿透”（“其他”缓存治理的一部分）

**简历原文**：这一条没有单独写在简历里，它是“其他：缓存击穿/穿透/雪崩治理”中“穿透”那一半的
第二条路——有限集合（攻略 id）用布隆过滤器，开放 key（天气/地图）用短 TTL 空值（见 2.1）。

**这句话对应什么**：`cache/RedisBloomFilter.java` + `GuideExistenceFilter.java`，
`TravelGuideService.get` / `publishFromTrip` / `create`。

**面试时这样说**：

> “攻略 id 是有限集合，适合布隆过滤器：Redis 位图 2^20 bit、7 个哈希，
> 启动后第一次访问把已有 id 装进去，发布攻略时再 add。
> 过滤器说‘一定不存在’时直接返回 404，不再查库；Redis 故障或过滤器还没装好时放行查库，
> 宁可多查一次也不错杀。”

**数字**：预热 id 为 1、2、8，`definitelyAbsent(99)` 在 `add(99)` 之前为 true，之后为 false。

**追问链**：

- 问“布隆过滤器会误判吗？”——答：会，但误判方向是“可能存在”，请求仍会查库，
只是多一次查询；反方向“一定不存在”是准确的，所以不会把存在的攻略挡掉。
- 问“为什么不登记‘确认不存在’的 id？”——答：布隆过滤器不能删除位，
登记了就擦不掉；只登记存在的 id，误判方向才可控。
- 问“过滤器和空值缓存是什么关系？”——答：两条路，因为 key 空间不一样：
开放 key（天气/地图）用短 TTL 空值，有限集合（攻略 id）用布隆过滤器。

## 2.3 亮点 ①“并发竞态与分布式锁：Redisson 按行程串行化，锁在事务外，Redis 故障降级本地锁”

**简历原文**：“①并发竞态与分布式锁｜针对定时轮询与手动监测并发重建同一行程，排查到写影响评估时外键冲突，根因是两条流水线都‘先删旧事件再重建’且单机锁挡不住多实例；用 Redisson 分布式锁按行程串行化、锁置于事务之外解决（Redis 故障时降级为 ConcurrentHashMap + ReentrantLock 本地锁）；效果：同一行程同一时刻只由一个实例重建，最大并发为 1”

**这句话对应什么**：`monitor/service/TripMonitorGuard.java`，锁 `lock:trip-monitor:{tripId}`。

**面试时这样说**：

> “原来行程监测用的是 JVM 内的 `ConcurrentHashMap<Long, ReentrantLock>`，
> 两台实例同时重建同一行程的事件时，会删掉对方刚写入的事件，
> 影响评估再写 `event_id` 外键就失败。改成 Redisson 锁之后，锁在 Redis 上，
> 两个实例抢同一把锁只能进一个。`lock()` 不传租期，靠看门狗续期；
> 锁在事务外面拿，控制器和队列消费者都是先 `runExclusively` 再进带 `@Transactional` 的方法，
> 否则锁住了事务还没提交，等于白锁。”

**数字**：

- 两个独立的 Redisson 客户端连同一个嵌入式 Redis，同时进同一行程 7：
`distributed-lock-max-concurrent=1`。
- 看门狗租约 3000 毫秒，持有 4102 毫秒后另一个客户端 `tryLock(100ms)` 仍拿不到锁
（`other-acquired=false`）；没有续期的话锁会在 3000 毫秒时放掉。
生产配置看门狗是 30000 毫秒。

**追问链**：

- 问“为什么 `lock()` 不传租期？”——答：显式租期会关掉看门狗，
慢的监测流水线可能在租期到之前还没跑完，锁就被别人抢走；不传租期，
业务线程还活着看门狗就一直续。
- 问“看门狗有什么弱点？”——答：依赖持有锁的进程还活着；进程被杀死时，
锁最多再活一个看门狗周期（生产 30 秒）。这是 Redisson 的固有取舍。
- 问“Redis 挂了怎么办？”——答：`lock()` 抛运行时异常时退回本机 JVM 锁，
单机仍能串行，但挡不住另一台实例。这是降级，不是多实例正确性——
面试时要主动说出这个边界，别把降级说成正确性。
- 问“为什么锁要在事务外面拿？”——答：事件接入和影响评估都会先清理旧事件再重新落库；
如果先开事务再拿锁，两个事务可能一个删了另一个刚写的数据。
锁在事务外面，等于把“清理+重建”整个流水线串行化。
- 问“解锁为什么要先判断 `isHeldByCurrentThread`？”——答：锁超时被别人拿走后，
当前线程再 `unlock` 会把别人的锁解掉；先判断持有者是自己才解。

## 2.4 “其他：@Version 乐观锁”（方案、投票、攻略）

**简历原文**：“其他：……@Version 乐观锁”

**这句话对应什么**：`AlternativePlan`、`PlanVote`、`TravelGuide` 三个实体的 `version` 字段，
`OptimisticRetries.java`，`VotingService` 的 `start` / `vote` / `tally` / `revert`。

**面试时这样说**：

> “方案状态和投票行会被并发更新，后写的事务如果按旧快照覆盖，会丢掉前一个事务的状态变化。
> 三个实体加了 `@Version`，`VotingService` 的方法冲突时在事务外面重试，最多 3 次：
> 失败的事务先回滚，再开一个新事务重读。`tally` 如果发现方案已经是 `ACCEPTED` 就直接返回，
> 避免重试把节点变更再应用一遍。”

**数字**：两个线程在各自读完同一版本后同时 `extraDelayMinutes + 1`：
`optimistic-conflicts=1`，最终 `delay=2`（两次加一都在）；接着调生产代码 `VotingService.start`，
状态变为 `VOTING`，`version=4`（插入后是 0，摘要更新到 1，两次延迟递增到 3，`start` 再更新到 4）。

**追问链**：

- 问“为什么重试要在事务外面？”——答：重试发生在事务方法外面，失败的事务先回滚，
再开新事务重读；如果在事务里面重试，读到的还是旧快照。
- 问“3 次之后还冲突怎么办？”——答：把 `OptimisticLockingFailureException` 抛给调用方，
不无限重试。
- 问“`@Version` 会出现在 JSON 里吗？”——答：会，前端多一个字段；
但这些接口不是把整个实体再 POST 回来的，所以没有要求客户端回传 version。
- 问“为什么不用悲观锁（`SELECT … FOR UPDATE`）？”——答：投票是低频操作，
冲突是偶发的；乐观锁无锁读、冲突才重试，开销小。热点行才值得上悲观锁。

## 2.5 亮点 ②“慢 SQL 与覆盖索引：扫描行 120000→2，幂等查重 21.739→0.079ms，QPS 147→4.2万、P99 140→1ms”

**简历原文**：“②慢 SQL 与覆盖索引｜针对外部事件入库前的幂等查重，EXPLAIN 发现 12 万行测试数据上全表扫描，根因是查重条件无索引；按等值条件建复合覆盖索引解决（扫描行数 120000 → 2）；效果：幂等查重平均耗时 21.739 → 0.079 ms（100 次平均）；JDBC 直连压测（JMeter 16 线程 15 秒，错误率 0）QPS 147→4.2 万，P99 140→1 ms”

**这句话对应什么**：`ExternalEvent` 实体上的
`@Index(name = "idx_external_event_idempotency", columnList = "source, place_name, start_time, trip_id")`。

**面试时这样说**：

> “事件去重是按来源、地点、开始时间、行程 id 四个字段等值查，没有索引时是对 12 万行全表扫描。
> 我按查询的等值条件顺序建了复合索引，同一会话 100 次平均从 21.739 毫秒降到 0.079 毫秒；
> EXPLAIN 从 `type=ALL`、120000 行变成 `type=ref`、`Using index`、2 行。”

**数字**（MySQL 8.0.46，12 万行，见 `docs/measurements/external-event-index.txt`）：

- 查询：`source='weathercn-25' AND place_name='place-345' AND start_time='2024-01-09 13:45:00' AND trip_id=96`，`hits=2`。
- 加索引前 `EXPLAIN ANALYZE`：全表扫描 `actual time=0.0333..23.8`，过滤后 `actual time=4.24..29.1 rows=2`。
- 加索引后 `EXPLAIN ANALYZE`：覆盖索引查找 `actual time=0.0117..0.0142 rows=2`。
- JMeter 场景 B（16 线程 JDBC 直打，不经过应用）：无索引 146.71 QPS、平均 105.78ms；
有索引 41778.86 QPS、平均 0.36ms。
- 核对：简历写的 QPS 147→4.2 万、P99 140→1ms 是 11.2 场景 B 实测表的约数
（146.71→41778.86，P99 140→1），口径一致，可以直接这样说。

**追问链**：

- 问“为什么列顺序是 source、place_name、start_time、trip_id？”——答：就是查询的等值条件顺序，
最左前缀匹配才能用上。
- 问“为什么不做成唯一索引？”——答：历史数据里可能已经有重复键，
`ddl-auto: update` 建唯一索引会失败。索引解决的是查找成本，不是写入竞态——
两个事务同时看到“不存在”时仍可能各插一行，消费端仍然是先查再插（`saveIfAbsent`）。
- 问“`Using index` 是什么意思？”——答：覆盖索引，查询要的列都在索引里，
不用回表查数据行。
- 问“索引有没有代价？”——答：写放大和空间占用；这个表是事件流水，读多写少，
值得。但面试时要说出“索引不是免费的”。

## 2.6 “其他：延迟双删（ScheduledExecutorService 定时二次删除）”

**简历原文**：“其他：……延迟双删（ScheduledExecutorService 定时二次删除）”

**这句话对应什么**：`GuideEngagementService`、`GuideStatsPersistenceService`，
`TravelGuideService.toggleSave` / `addComment`。

**面试时这样说**：

> “原来收藏数、评论数是先改 Redis，再异步写数据库。缓存成功、数据库失败，
> 或者两次写交错，读到的数会和库不一致。改成先在当前事务里更新数据库，
> 事务提交之后删缓存，再按 500 毫秒延迟删第二次。读路径是缓存旁路：
> miss 时读数据库并回填，TTL 30 分钟加 20% 抖动。”

**数字**：库里收藏集合大小是 3，Redis 里预先放了过期值 `"1"`。
`adjustSaves` 之后 key 被删掉；测试立刻把 `"1"` 写回去模拟并发回填；
等待第二次删除后 key 再次消失；`saveCount` 回填为 `3`。
输出：`guide-cache-after-double-delete=miss refilled=3`。
第二次删除是定时任务触发的（简历写的是 `ScheduledExecutorService` 定时二次删除）。

**追问链**：

- 问“为什么不用‘先删缓存再更新数据库’？”——答：删除和提交之间的读会把旧值填回去，
而且没有第二次机会。
- 问“延迟双删是强一致吗？”——答：不是。窗口大约是这几百毫秒：
一个读请求可能在第一次删除之前把旧值又写回去，第二次删除把这次回填清掉。
计数可以接受这个窗口。
- 问“为什么 `GuideStatsPersistenceService` 去掉了 `@Async`？”——答：要让它加入调用方事务，
保证“先改库”真的在事务里；异步写就保证不了顺序。
- 问“为什么不上分布式锁把读和写串起来？”——答：收藏计数不值得为每次阅读加锁，
延迟双删的窗口可以接受。

## 2.7 亮点 ③“MQ 可靠投递与幂等消费：publisher confirm + 手动 ack、Outbox、幂等键去重、TTL 重试 + 死信”

**简历原文**：“③ MQ 可靠投递与幂等消费｜针对外部事件经 RabbitMQ 异步接入时的重复投递与反复消费失败，用 publisher confirm + 手动 ack、Outbox 发件箱（先落库再发、定时补投）、幂等键去重消费、TTL 重试队列 + 死信队列解决；效果：重复投递不重复落库（只落 1 行），毒消息 3 次重试后转入死信队列，不再反复消费失败”

**这句话对应什么**：`monitor/queue/` 下的配置、发布者、监听器，
`EventController`、`WeatherPollingJob`、`EventIngestionService.saveIfAbsent`。
Outbox 的细节在 2.9。

**面试时这样说**：

> “原来事件接入和定时扫描在请求线程或调度线程里同步落库。
> 改成 `MQ_ENABLED=true` 时走 RabbitMQ：交换机 `trip.events`（direct），
> 主队列 `trip.events.ingest`、重试队列（TTL 2000 毫秒，过期死信回主队列）、
> 死信队列 `trip.events.ingest.dlq`。发布用 correlated confirm，最多等 5 秒，
> nack 或超时抛错；消费手动 ack，成功才确认，失败把 `attempt+1` 发到重试或死信队列，
> 再 ack 原消息。默认最多处理 3 次。幂等键还是原来的四字段，消费端 `saveIfAbsent` 去重。”

**数字**：同一幂等键发布两次，`mq-idempotent-rows=1`；
毒消息经过重试进入死信队列，`poison-attempt=3`。

**追问链**：

- 问“为什么失败后要 ack 原消息，而不是 nack 回原队列？”——答：nack 回原队列会立刻重回，
失败的消息会原地打转；发到重试队列（带 TTL）才能延迟重试，超过次数进死信。
- 问“发布重试消息本身失败怎么办？”——答：`basicNack(requeue=true)`，让原消息回队列，
不丢。
- 问“为什么页面上的手动扫描还保持同步？”——答：前端要那份事件列表，
改异步会改前端契约。代价是这条 HTTP 路径不经过队列。
- 问“消息会不会丢？会不会重复？”——答：可能重复（at-least-once），
靠幂等键去重；confirm + outbox 保证不丢（见 2.9）。
- 问“`POST /api/events` 在队列开启时返回什么？”——答：202，正文是尚未落库的事件。

## 2.8 亮点 ④“令牌桶多放行：Lua 改 Redis 服务端 TIME，放行 149/175→83”

**简历原文**：“④令牌桶多放行｜针对 AI 助手接口限流压测，32 线程下放行数超出理论上限（约 95），根因是 Lua 脚本用客户端时间戳、并发到达乱序使同一段时间被重复补充令牌；改用 Redis 服务端 TIME 解决，并加 Micrometer 计数与 fail-open 告警；效果：放行数回落到理论上限以内，同条件 JMeter 放行 149/175 → 83 次，fail-open 为 0”

**这句话对应什么**：`ai/AiTokenBucket.java`、`AiAssistantRateLimitInterceptor.java`、
`src/main/resources/redis/token-bucket.lua`。

**面试时这样说**：

> “`POST /api/ai/assistant` 会查攻略并调模型，按调用方限流。令牌桶是 Lua 脚本在 Redis 里
> 原子执行的：读剩余令牌、按时间补桶、扣减、设过期，一次完成，不存在读和写之间的竞态。
> 身份优先用登录用户 id，否则用 IP。容量 20，每秒补充 5。Redis 挂了放行，
> 限流组件故障不把助手打挂；超限返回 429。”

**数字**（JMeter 5.6.3，32 线程、15 秒，见第 7 章和第 11 章）：

- 修复后：1193 样本，放行 83 次、拒绝 1109 次，首秒 20 次、之后每秒 4–6 次，
计数器 `allowed=83、rejected=1109、failopen=0`。
- 单元测试：容量 3、补充速率 0，连续申请 5 次，`allowed=3、rejected=2`。

**追问链**：

- 问“为什么用 Lua 脚本，不用几条 Redis 命令？”——答：Redis 单线程执行脚本，
读-算-写是原子的；拆成多条命令，两个并发请求可能同时读到同一个余量、都扣成功，
就超发了。
- 问“为什么 Redis 故障要放行？”——答：可用性选择。限流是保护组件，
它挂了不应该把主功能（助手）一起打挂。但放行必须计数并记日志，
否则压测里会出现无法解释的多放行（这个坑我们真踩过，见 7.3 节）。
- 问“令牌桶和固定窗口比好在哪？”——答：允许突发到容量上限，
比固定窗口更不容易在窗口边界放进两倍流量。
- 问“为什么只拦截这一个接口？”——答：只有这个接口会调模型，成本高；
其它接口不需要限流。

**这条最值得讲的后续是第 7 章**：一开始 Lua 用客户端时间算补充，
32 线程压测放行 120 次、比理论 94 次多；根因查清后改成 Redis 服务端 TIME，
放行回到 83 次。面试讲这个故事，比只讲“用了令牌桶”强得多。

## 2.9 亮点 ③ 的另一半：“Outbox 发件箱：先落库再发，10 秒补投，指数退避”

**简历原文**：亮点 ③ 里写的是“Outbox 发件箱（先落库再发、定时补投）”。

**这句话对应什么**：`domain/OutboxMessage.java`、`monitor/queue/EventIngestPublisher.java`、
`monitor/queue/OutboxRelay.java`。

**面试时这样说**：

> “发布事件消息时，先写一行 outbox（PENDING，立即提交），再发到 RabbitMQ，
> 确认到达后标 SENT。写行后、发送前崩溃，或者发送被 nack/超时，
> 行会留在 PENDING，由 OutboxRelay 每 10 秒捞起补投：指数退避 5 秒起、上限 5 分钟，
> 10 次失败标 FAILED；超过 5 分钟没更新的 SENDING 行重置回 PENDING。
> 重发是 at-least-once，重复投递靠消费端的幂等键去重，是安全的。”

**数字**：`OutboxRelayTest` 5/5（2 个原有 + 3 个新增：失败重试退避、达最大次数标 FAILED、
超时 SENDING 重置并恰好一次落库）。

**追问链**：

- 问“为什么发送失败时还要抛错？”——答：保持原有行为，调用方要知道这次没发出去；
但消息已落库，不会丢，relay 会补投。
- 问“为什么 outbox 写行要用仓库自带的事务立即提交？”——答：不依赖调用方的事务，
这样写行后崩溃也能被 relay 捞起；如果跟着调用方事务一起回滚，行就没了。
- 问“at-least-once 和 exactly-once 的区别？”——答：Outbox 保证至少投递一次，
不保证恰好一次；重复投递靠 `saveIfAbsent` 按幂等键去重。面试时别把 at-least-once 说成 exactly-once。
- 问“`sendRaw` 是干嘛的？”——答：不写 outbox 的裸发送，供两处用：
relay 补投（行已经在库里了）和 listener 的重试/死信转发
（原消息本身还在队列里，丢了会由 requeue 兜底，不需要再写一行）。
- 问“FAILED 的行后来怎么办？”——答：目前是标 FAILED 留在库里等人看，
没有自动恢复。这是已知的缺口，见附录 C。

> **面试官可能这样问**：你简历上写“用 Redis 做了缓存和限流”，展开讲讲？——
> 别只报名词，按 2.1、2.2、2.8 的顺序讲：缓存三防各防什么、数字是多少；
> 令牌桶为什么用 Lua、为什么用服务端时间（第 7 章的故事）。
> 每讲一个点都主动说出它的边界和取舍，面试官最爱问这个。

---

# 第 3 章 技术八股

> 这一章是面试常考的通用知识，但每一条都对照着本项目的代码写，
> 背的时候能直接举项目里的例子，不用空背概念。

## 3.1 Redis 基础

**大白话**：Redis 是放在内存里的键值数据库，读写比 MySQL 快一到两个数量级，
但数据在内存里，适合放“算起来贵、丢了能重建”的东西（缓存、锁、计数器、限流桶）。

**本项目用到的四种结构**：

| 结构 | 用在哪 | 大白话 |
| --- | --- | --- |
| String | 缓存值（天气/地图 JSON、`\0nil` 空值标记）、SETNX 锁 | 最简单的 key-value |
| Hash | 令牌桶（`tokens` + `ts` 两个字段存在一个 key 里） | 一个 key 下挂多个字段 |
| Bitmap | 布隆过滤器（2^20 bit） | 用位存“在不在”，极省空间 |
| （键过期） | 所有缓存 key 的 TTL、锁的租约、令牌桶 key 的过期 | key 到时间自动消失 |

**Lua 脚本**：Redis 单线程执行脚本，脚本里的多条命令是原子的。
本项目令牌桶的“读余量 → 算补充 → 扣减 → 写回”必须一次完成，否则两个并发请求
可能同时读到同一个余量、都扣成功。见 7.2 节。

**面试考点**：Redis 为什么快？（内存操作 + 单线程无锁竞争 + IO 多路复用）；
Redis 挂了怎么办？（本项目：缓存直接回源、锁退回 JVM 锁、限流放行——三个降级口径不一样，
见 3.10 节）；Redis 持久化 RDB/AOF 是什么？（本项目没用到，知道概念即可：
RDB 是快照，AOF 是操作日志；缓存丢了能重建，所以没配持久化也能接受）。

## 3.2 缓存三大问题：雪崩、穿透、击穿

| 问题 | 大白话 | 本项目的解法 |
| --- | --- | --- |
| 雪崩 | 大量 key 在同一秒一起过期，请求全打到数据库/上游 | TTL 只向后抖动 20%，过期点打散 |
| 穿透 | 查不存在的数据，每次都穿过缓存打到数据库/上游 | 短 TTL 空值（开放 key）+ 布隆过滤器（有限集合） |
| 击穿 | 热点 key 过期的瞬间，大量线程同时回源 | SETNX 单飞重建，只让一个线程回源 |

**面试常问**：三者有什么区别？——雪崩是“一起过期”，穿透是“查没有的东西”，
击穿是“热点过期瞬间并发回源”。解法不能混着说。

## 3.3 分布式锁

**大白话**：一台机器内的锁（`synchronized`、`ReentrantLock`）只能管住当前 JVM；
多台实例时，要一把所有实例都认的锁，就得放在 Redis 这种共享存储上。

**Redisson 的做法**：

- `lock()` 不传租期 → 看门狗每 `watchdog-timeout / 3` 续期一次（默认看门狗 30 秒），
  业务线程还活着锁就不会丢。
- 传了显式租期 → 看门狗关闭，到期自动放锁，适合“最多执行这么久”的场景。
- 解锁要判断 `isHeldByCurrentThread`，防止把别人的锁解掉。

**本项目没有的东西（诚实说明）**：

- **没有 fencing token（防误删/防旧锁写）**。Redisson 的锁没有 generation 机制；
  极端情况下（进程假死后恢复、时钟跳变），旧持有者可能在锁易主后继续写。
  本项目的锁只用来串行“清理+重建”流水线，写操作都在锁内完成，
  风险可接受；但面试时如果被问到，要主动说出这个边界。
- **没有 RedLock**（多 Redis 节点共识）。单 Redis 实例 + 看门狗，简单够用。

**面试考点**：分布式锁要满足什么？（互斥、防死锁、可重入、容错）；
Redis 锁和数据库行锁、Zookeeper 锁怎么选？（Redis 快但有丢锁风险，
Zookeeper 强一致但慢；本项目选 Redis 是因为锁的粒度是行程、持有时间短）。

## 3.4 乐观锁 vs 悲观锁

**大白话**：悲观锁是“先锁上再办事”，乐观锁是“先办事，提交时检查有没有人改过”。

- **乐观锁**：每行一个版本号（`@Version`），更新时 `WHERE version = 旧版本`，
  影响行数为 0 说明有人先改了，抛 `OptimisticLockingFailureException`，调用方重试。
  适合冲突少的场景（投票是低频操作）。
- **悲观锁**：`SELECT … FOR UPDATE`，读的时候就锁住行，别人只能等。
  适合冲突频繁、重试成本高的场景。

**本项目**：`AlternativePlan`、`PlanVote`、`TravelGuide` 加 `@Version`，
`VotingService` 冲突后在事务外面重试，最多 3 次（见 2.4）。

## 3.5 索引

**大白话**：索引是给表建的目录。没有目录要一页页翻（全表扫描），有目录直接翻到那页。

- **B+ 树**：MySQL InnoDB 索引的结构，叶子节点按顺序排好，范围查和等值查都快。
- **最左前缀**：复合索引 `(a, b, c)` 能用在“查 a”、“查 a+b”、“查 a+b+c”上，
  但不能单独查 b 或 c。本项目索引列顺序就是查询的等值条件顺序。
- **覆盖索引**：查询要的列都在索引里，不用回表查数据行。EXPLAIN 里显示 `Using index`。
- **回表**：索引里没有要的列，还得按主键再查一次数据行。

**怎么读 EXPLAIN**（本项目实测）：

| 字段 | 加索引前 | 加索引后 | 意思 |
| --- | --- | --- | --- |
| `type` | `ALL` | `ref` | ALL 是全表扫描，ref 是按索引等值查 |
| `rows` | 120000 | 2 | 估计要扫描的行数 |
| `Extra` | `Using where` | `Using index` | Using index = 覆盖索引，不回表 |

**面试考点**：索引是不是越多越好？（不是：写放大 + 空间占用；更新频繁的表索引是负担）；
为什么本项目没用唯一索引？（历史数据可能有重复键，`ddl-auto: update` 建唯一索引会失败；
索引解决查找成本，不解决写入竞态——见 2.5）。

## 3.6 RabbitMQ

**大白话**：消息队列是“送信的人”。生产者把信（消息）交给交换机，
交换机按路由键投到队列，消费者从队列取信。生产者和消费者不用同时在线，
峰值来了先排队，不用硬扛。

**本项目的拓扑**（`EventQueueConfig`）：

```
生产者 → 交换机 trip.events (direct)
  ├─ 路由键 event.ingest      → 主队列 trip.events.ingest
  ├─ 路由键 event.ingest.retry → 重试队列 trip.events.ingest.retry (TTL 2000ms，过期死信回主队列)
  └─ 路由键 event.ingest.dead  → 死信队列 trip.events.ingest.dlq
```

**三个关键机制**：

- **Publisher Confirm**：生产者发完等 broker 回执（最多 5 秒），nack 或超时抛错，
  调用方不会误以为已经入队。`publisher-confirm-type: correlated`。
- **手动 ack**：`acknowledge-mode: manual`，处理成功才 `basicAck`；
  失败时把 `attempt+1` 的消息发到重试/死信队列，再 ack 原消息（避免原地打转）；
  转发本身失败时 `basicNack(requeue=true)`。
- **死信**：重试队列的消息 TTL 到期后自动死信回主队列；超过 3 次进死信队列，
  等人处理。

**投递语义**：本项目是 **at-least-once（至少一次）**，不是 exactly-once。
重复投递靠消费端 `saveIfAbsent` 按幂等键去重。面试时别把 at-least-once 说成 exactly-once。

**面试考点**：消息积压怎么办？（扩消费者、看 prefetch——本项目 prefetch=10）；
消息怎么保证顺序？（单队列单消费者才有顺序；本项目不需要全局顺序，只要求同一行程串行，
靠分布式锁保证）；队列和数据库事务怎么配合？（本项目用 Outbox，见第 10 章）。

## 3.7 限流算法

| 算法 | 大白话 | 缺点 |
| --- | --- | --- |
| 固定窗口 | 每分钟最多 100 次，到点清零 | 窗口边界能放进两倍流量（59 秒 100 次 + 01 秒 100 次） |
| 滑动窗口 | 窗口跟着时间走 | 实现复杂，要记每次请求的时间戳 |
| 漏桶 | 请求先进桶，桶按固定速率往外漏 | 不允许突发，桶满了直接拒绝 |
| **令牌桶** | 桶里有令牌，请求拿令牌，没令牌拒绝；令牌按速率补充 | 需要原子操作（本项目用 Lua） |

**本项目选令牌桶的原因**：允许突发到容量上限（20），比固定窗口更不容易在窗口边界
放进两倍流量；补充速率 5/秒，稳态可控。代价是读-算-写必须原子化，用 Lua 脚本解决。

## 3.8 缓存一致性

**大白话**：数据库和缓存是两份数据，改了一份没改另一份，读到的就是旧的。
业界常用 **Cache-Aside（旁路缓存）**：读时 miss 才回填，写时改库再删缓存。

**写顺序的坑**：

- 先删缓存再改库：删除和提交之间的读会把旧值填回去，而且没有第二次机会。
- 先改库再删缓存（本项目）：删除和提交之间的读也可能把旧值填回去，
  所以要**延迟双删**——提交后删一次，500 毫秒后再删一次，把并发回填清掉。
- 延迟双删不是强一致，窗口大约几百毫秒；计数可以接受，钱不行。

**面试考点**：为什么不用“更新缓存”而用“删除缓存”？——更新缓存要算新值，
并发写容易互相覆盖；删缓存让下一次读回填，简单且最终一致。
什么场景必须强一致？——库存、余额这种，直接读库或加锁，别走缓存。

## 3.9 Spring 事务

**大白话**：事务就是“要么全做、要么全不做”的一组数据库操作。
`@Transactional` 标在方法上，进方法开事务，出方法提交，抛异常回滚。

**本项目里三个容易错的点**：

1. **锁要在事务外面拿**（`TripMonitorGuard.runExclusively` 先拿锁，再调带 `@Transactional` 的方法）。
   反过来拿，两个事务可能一个删了另一个刚写的数据。
2. **Outbox 写行要用独立事务**（`EventIngestPublisher.send` 里 `outbox.save(row)` 立即提交，
   不依赖调用方的事务）。否则调用方事务回滚，outbox 行跟着没了，relay 捞不到。
3. **`@Transactional` 自调用失效**：同一个类里的方法直接调另一个带 `@Transactional` 的方法，
   不走代理，事务不生效。本项目 `VotingService` 用代理调用事务方法，
   就是为了避开这个坑。

**面试考点**：事务传播行为（`REQUIRED` / `REQUIRES_NEW`）是什么？
——`REQUIRED` 是加入已有事务，`REQUIRES_NEW` 是挂起当前事务、开一个新事务；
Outbox 写行就是“必须独立提交”的场景。

## 3.10 降级与可用性：fail-open 还是 fail-closed

**大白话**：依赖的组件挂了，是“放行”（fail-open）还是“拒绝”（fail-closed），
要按业务定，没有标准答案。

| 组件挂了 | 本项目的做法 | 为什么 |
| --- | --- | --- |
| Redis（缓存）挂了 | 直接回源，不写缓存 | 缓存是加速，不是正确性 |
| Redis（锁）挂了 | 退回 JVM 锁 | 单机仍能串行；多实例不保证互斥（降级，不是正确性） |
| Redis（限流）挂了 | 放行 + 计数 + 记日志 | 限流是保护组件，不能把主功能打挂 |
| RabbitMQ 挂了 | 队列关闭，走同步路径（`MQ_ENABLED=false` 时的行为） | 接入方仍能用，只是没有削峰 |
| DeepSeek 挂了 / 没配 key | 退回本地攻略与目录导航答案，`source` 标 `local` / `offline` | 助手是增值功能，不能没有它就报错 |

**面试考点**：降级和熔断的区别？——降级是“换一条便宜的路走”，
熔断是“这条路暂时别走了，等恢复再试”。本项目三个 Redis 降级都是降级，不是熔断。

---

# 第 4 章 自测题与练习

## 4.1 自测题（先自己答，再对照第 2、3、7、8、9、10、11 章）

1. **概念**：缓存雪崩、穿透、击穿各是什么意思？本项目分别用什么办法防？（答案见 3.2、2.1）
2. **概念**：为什么 TTL 抖动只向后、不向前？向前会出什么问题？（答案见 2.1）
3. **概念**：布隆过滤器的误判方向是哪边？为什么只登记存在的 id？（答案见 2.2）
4. **概念**：SETNX 单飞重建里，等待者 300 毫秒后仍然 miss 怎么办？（答案：自己加载，避免把 key 打成黑洞；见 2.1）
5. **计算**：令牌桶容量 20、补充 5/秒，15 秒里最多放行多少次？写出算式。
   （答案：`20 + 5 × 15 = 95` 次。注意 JMeter 实测修复后是 83 次，比理论上限少，
   因为请求不是均匀到达的；修复前 149/175 次才是异常，见第 7 章。）
6. **计算**：重试队列 TTL 2000 毫秒，`max-attempts=3`，一条毒消息从第一次处理失败到进死信队列，
   最少要经过几次转发、多少时间？（答案：失败 → 发到重试队列（attempt=1），
   2 秒后过期回主队列 → 再失败发重试（attempt=2），2 秒后回主队列 →
   第三次失败 attempt=3，进死信队列。共 2 次重试等待，约 4 秒。）
7. **计算**：Outbox 退避基数 5000 毫秒、上限 300000 毫秒，第 1、2、3、4 次失败后分别等多久？
   （答案：`5000 × 2^(n-1)`：第 1 次 5 秒，第 2 次 10 秒，第 3 次 20 秒，第 4 次 40 秒……
   第 7 次起封顶 300000 毫秒即 5 分钟。）
8. **情景**：两个实例同时重建同一行程的事件，JVM 锁为什么挡不住？Redisson 锁为什么能挡住？
   （答案：JVM 锁只在当前进程内有效；Redisson 锁在 Redis 上，两个实例抢同一把锁。见 2.3）
9. **情景**：Redis 挂了，缓存、锁、限流分别会怎样？哪种是 fail-open、哪种是 fail-closed？
   （答案见 3.10：缓存直接回源、锁退回 JVM 锁、限流放行——三个都是 fail-open，
   但边界不一样：锁的降级不保证多实例互斥。）
10. **情景**：收藏数在 Redis 里是 1、库里是 3，用户点了一下收藏，读到的数应该是多少？
    延迟双删的两次删除分别起了什么作用？（答案：回填为 3；第一次删清掉旧值，
    第二次删清掉并发回填的旧值。见 2.6）
11. **情景**：`POST /api/events` 在 `MQ_ENABLED=true` 时返回 202，正文是“尚未落库的事件”。
    前端拿到 202 后应该怎么处理？（答案：202 是“已接受、还没处理完”，
    前端不能当成已落库；要轮询或等推送。页面上的手动扫描保持同步返回，就是为了不改这个契约。）
12. **分析**：EXPLAIN 里 `type=ALL`、`rows=120000`、`Using where` 和
    `type=ref`、`rows=2`、`Using index` 各说明什么？（答案见 3.5）
13. **分析**：为什么令牌桶修复前 JMeter 放行 120 次、理论只有 94 次？
    用一句话说出根因。（答案：Lua 用客户端传来的 `System.currentTimeMillis()` 算补充，
    并发下各线程的 now 到达 Redis 时乱序，ts 倒退，同一段时间被重复计入补充。见第 7 章。）
14. **分析**：Outbox 保证的是 at-least-once 还是 exactly-once？重复投递靠什么去重？
    （答案：at-least-once；靠消费端 `saveIfAbsent` 按四字段幂等键去重。）
15. **分析**：投票时两个线程同时给同一个方案 `extraDelayMinutes + 1`，最后 `delay` 是几？
    为什么？（答案：2。乐观锁让第二次重试重读后再加，两次加一都在；见 2.4）

## 4.2 动手练习（在本地仓库做，只读代码，不用联网、不用 key）

1. **读 Lua**：打开 `src/main/resources/redis/token-bucket.lua`，
   逐行说出 `TIME`、`HMGET`、`HSET`、`EXPIRE` 各在干什么；
   再说出如果把 `redis.call('TIME')` 换回客户端传来的时间戳，会出什么问题。
2. **算令牌**：容量 20、补充 5/秒，桶里现在剩 3 个令牌，上次 `ts` 是 2 秒前。
   现在来一个请求，能不能拿到令牌？拿完剩几个？（答案：补 10 个 → 13 个，
   扣 1 个剩 12 个；注意不能超过容量 20。）
3. **走读 Outbox**：从 `EventIngestPublisher.send` 开始，跟到 `OutboxRelay.relay`，
   画出 PENDING → SENDING → SENT / FAILED 的状态机，标出每条边是谁触发的。
4. **走读队列**：从 `EventIngestListener.onMessage` 开始，
   说出一条毒消息（标题 `__poison__`）从进主队列到进死信队列要经过哪几步、几个队列。
5. **读 EXPLAIN**：打开 `docs/measurements/external-event-index.txt`，
   找出加索引前后 `EXPLAIN` 和 `EXPLAIN ANALYZE` 各三行关键输出，说出每行是什么意思。

---

# 第 5 章 介绍稿

## 5.1 一分钟版（电梯演讲）

> “行迹应变是一个多人出行动态规划平台：大家先定行程，玩的过程中天气变了、
> 出了突发事件，系统重新算影响、给出替代方案，大家投票决定换不换，换错了还能回退。
> 我主要做的是 PR #74 这块后端加固：缓存三防、Redisson 分布式锁、乐观锁、
> 幂等索引、延迟双删、RabbitMQ、令牌桶限流和 Outbox 发件箱，
> 每个都附了实测数据。比如等值查询加复合索引后从 21 毫秒降到 0.08 毫秒；
> 令牌桶还查出一个真 bug——客户端时间乱序导致多放行，改成 Redis 服务端时间后放行数回到理论值。”

## 5.2 三分钟版（面试标准版）

> “行迹应变是一个多人出行动态规划与中断恢复平台。核心闭环是：
> 成员约束 → 初始计划 → 外部事件 → 影响分析 → 替代方案 → 集体确认 → 新计划 → 变更回退。
> 技术栈是 Spring Boot 3.3 + MySQL + Redis + RabbitMQ，前端是 React。
>
> 我负责的 PR #74 是把监测、管理、智能体这条链路上的后端能力补齐，
> 分成缓存、锁、索引、队列、限流五块。缓存上，天气和地图接口做了 TTL 抖动、
> 短 TTL 空值和 SETNX 单飞重建，攻略 id 用布隆过滤器挡穿透；
> 锁上，行程监测从 JVM 锁改成 Redisson 分布式锁，看门狗续期，
> 方案、投票、攻略三张表加了乐观锁；索引上，事件幂等查询加了四字段复合索引，
> 12 万行数据等值查询从 21.7 毫秒降到 0.08 毫秒；队列上，事件接入和定时扫描
> 走 RabbitMQ，publisher confirm、手动 ack、重试加死信，再配一个 Outbox 发件箱
> 先落库再发，保证消息不丢；限流上，AI 助手接口用 Redis Lua 令牌桶，容量 20、补充 5/秒。
>
> 最值得讲的是令牌桶那次：JMeter 压测发现放行 120 次、比理论 94 次多，
> 根因是 Lua 用客户端传来的时间算补充，并发下时间乱序、同一段时间被重复计入。
> 改成 Redis 服务端 TIME 后，同样条件放行回到 83 次，稳态每秒 5 次，
> 和配置一致。每个数字都有 JMeter 的原始 CSV 和测试用例对得上。”

## 5.3 五分钟版（深挖版，在三分钟版基础上加下面这段）

> “再补充三个能体现思考深度的点。第一是取舍：Redis 挂了，缓存直接回源、
> 锁退回 JVM 锁、限流放行——三个降级口径不一样，因为缓存是加速、锁是正确性、
> 限流是保护组件，挂了不能把主功能打挂；但我也明确说了边界，
> 比如锁退回 JVM 锁后多实例下不保证互斥，这是降级不是正确性。
> 第二是 Outbox 的 at-least-once：先落库再发、10 秒补投、指数退避，
> 重复投递靠幂等键去重，我没把它说成 exactly-once。
> 第三是诚实复盘：Docker compose 在沙箱里从没跑起来过，
> Windows 实测发现过 mvnw 换行、JDBC 参数、命名卷这些问题，修完后的完整实跑还没验证，
> 我不会在面试里说‘已经验证一键拉起’。”

---

# 第 6 章 一次请求 / 一次事件的完整流程

> 面试官最爱问“一次请求从进来到出去经过了什么”。这一章把两条最常问的链路走一遍，
> 每一步都标出对应的文件和函数。

## 6.1 链路 A：`POST /api/ai/assistant`（首页智能体问答）

```
浏览器 → JWT 鉴权 → AiAssistantRateLimitInterceptor → AssistantService → DeepSeek / 本地降级 → 返回
```

| 步骤 | 在哪 | 干什么 |
| --- | --- | --- |
| 1. 鉴权 | `JwtAuthenticationFilter` | 校验 JWT，取到登录用户 id |
| 2. 限流 | `AiAssistantRateLimitInterceptor.preHandle` | 只拦截这个 POST；身份优先用用户 id，否则用 IP；调 `AiTokenBucket.tryAcquire` |
| 3. 拿令牌 | `AiTokenBucket.tryAcquire` → `redis/token-bucket.lua` | Lua 在 Redis 里原子执行：读余量 → 用服务端 TIME 算补充 → 扣 1 个 → 写回 → 设过期；Redis 抛 `DataAccessException` 时放行并计数记日志 |
| 4. 超限 | 拦截器 | 返回 429，`{"message":"请求过于频繁，请稍后再试"}` |
| 5. 检索攻略 | `AssistantService.searchGuides` | 按标题/城市/主题/标签/正文关键词计分排序，取前 3 条 |
| 6. 匹配目录 | `AssistantService.searchCatalog` | 站内功能目录关键词匹配，取前 4 条（“XX 功能在哪里”这类问题就靠它） |
| 7. 调模型 | `AiClient.chatText` | DeepSeek `/chat/completions`，`temperature=0.6`，连接超时 10 秒、读超时 40 秒；没配 key 或调用失败返回 null |
| 8. 降级 | `AssistantService.ask` | 模型可用返回 `source=ai`；不可用时用纯站内素材拼规则答案，`source=local`（有素材）或 `offline`（什么都没匹配到） |

**注意**：模型调用都在服务端完成，密钥不会下发到浏览器；
`POST /api/ai/assistant` 是唯一被限流的接口。

### 6.1 补充：`GET /api/ai/plan`（AI 行程规划，结构化输出校验）

同一个 `AiController` 里还有另一条 AI 链路，简历“其他”里那句
“AI 行程规划（结构化输出校验）”对应的就是它。
它不是 PR #74 新加的，是 2026-07-20 的老代码（提交 `dfc7b10`，
“Add DeepSeek AI itinerary planner with selectable place list and offline fallback”），
所以本手册原来按 PR #74 范围写的时候漏了它；团队分工文档里也写明这块是宋研实现的。

```
浏览器 → GET /api/ai/plan?city=&days=&interests=&groupId= → AiConstraintService → DeepSeek / 本地降级 → 返回
```

| 步骤 | 在哪 | 干什么 |
| --- | --- | --- |
| 1. 约束 | `AiConstraintService.forGroup(groupId)` | 取该小组的成员约束（必去地点等），拼进提示词 |
| 2. 提示词 | `AiController.plan` | 系统提示词写死“只输出严格 JSON 对象，不要 Markdown、解释文字或代码围栏”；用户提示词给死 schema：`{"places":[{"placeName":"地点名","category":"吃","nodeType":"MEAL","description":"一句话介绍","latitude":31.2,"longitude":121.4,"suggestedDurationMinutes":90}]}`，约 10–16 个地点 |
| 3. 调模型 | `AiClient.chatJson` | DeepSeek `/chat/completions`，`temperature=0.7`；没配 key、城市为空或天数小于 1 时直接走降级 |
| 4. 结构化校验 | `AiController.parsePlaces` | 逐条校验，不合格的直接丢掉：地点名、介绍不能为空；名字去重；`category` 只能是吃/喝/玩/乐/住；`nodeType` 只能是 ATTRACTION、MEAL、LODGING、TRANSPORT、OTHER；经纬度必须是数字且有限；`suggestedDurationMinutes` 必须是正整数；最多收 16 条 |
| 5. 地理校验 | `AiController.constrainToCity` | 用百度地图查城市中心，逐个比对：经纬度偏出城市范围的先按城市重新定位，定位不到就丢弃，保证生成的节点都在这座城市里 |
| 6. 降级 | `AiController.plan` / `fallback` | 模型不可用、校验后为空、或必去地点没覆盖全时，返回 `source=offline` 的站内精选地点；模型可用返回 `source=ai` |

**面试时这样说**：

> “行程规划不是让模型自由发挥写一段话，而是先把 schema 写死在提示词里，
> 只让它返回严格 JSON；回来之后我不信任它，再过两道校验：第一道是字段级校验，
> 类别和节点类型必须是枚举值，经纬度必须是数字、时长必须是正整数，不合格的整条丢掉；
> 第二道是地理校验，用百度地图拿城市中心，偏出城市的点重新定位，定位不到就丢掉。
> 两道都过不了就降级成本地精选地点。这样模型再怎么幻觉，也落不到库里错误的数据。”

**注意**：这条接口不在限流拦截器里（拦截器只拦 `POST /api/ai/assistant`），
产出的节点会进入同一条路线计算和预算校验链路，和手工节点走一样的规则。

## 6.2 链路 B：外部事件从接入到落库（`MQ_ENABLED=true` 时）

```
接入方 → POST /api/events → EventIngestPublisher.send → Outbox 行 → RabbitMQ → 监听器 → 幂等落库
```

| 步骤 | 在哪 | 干什么 |
| --- | --- | --- |
| 1. 接入 | `EventController` | 收事件，`MQ_ENABLED=true` 时走队列，返回 202（正文是尚未落库的事件） |
| 2. 落库 | `EventIngestPublisher.send` | 先写 outbox 行（PENDING，独立事务立即提交），再发消息 |
| 3. 发送 | `EventIngestPublisher.sendRaw` | `convertAndSend` 到 `trip.events`，等 correlated confirm 最多 5 秒；nack 或超时抛 `IllegalStateException` |
| 4. 标 SENT | `EventIngestPublisher.send` | 确认到达后 `markSent`；发送失败时抛错（调用方知道没发出去），但行已落库 |
| 5. 消费 | `EventIngestListener.onMessage`（手动 ack） | 先 `handle`，成功 `basicAck` |
| 6. 幂等落库 | `EventIngestionService.saveIfAbsent` | 按 `source + placeName + startTime + tripId` 查，没有才插；重复投递只留 1 行 |
| 7. 失败 | 监听器 `catch` | `attempt+1` 发到重试队列（TTL 2000ms，过期死信回主队列）或死信队列，再 ack 原消息；转发本身失败时 `basicNack(requeue=true)` |
| 8. 补投 | `OutboxRelay.relay`（每 10 秒） | 捞 PENDING 行：先 CAS 抢占（`claimPending`），再 `sendRaw`，成功标 SENT，失败指数退避；超 5 分钟没更新的 SENDING 行重置回 PENDING |

**`MQ_ENABLED=false` 时**：事件接入走同步路径，直接落库，不经过队列；
页面上的手动扫描（`POST /api/trips/{id}/events/scan`）始终同步返回，
因为前端要那份事件列表。

## 6.3 链路 C：定时扫描（SCAN 消息）

```
WeatherPollingJob → publishScan → 主队列 → 监听器 → 分布式锁 → ingestAllForTrip 事务
```

1. 定时任务发 SCAN 消息（带 `tripId` 和 `force`）。
2. 监听器收到后，先 `TripMonitorGuard.runExclusively(tripId, …)` 拿分布式锁，
   再进 `ingestAllForTrip` 的事务——**锁在事务外面拿**（见 2.3 的追问链）。
3. 事务里：先清理该行程已失效的旧事件，再重新拉取、落库、算影响。

> **面试官可能这样问**：画一下事件从接入到落库的时序图？——
> 按 6.2 的 8 步画，重点标出三个“为什么”：为什么先写 outbox 再发（写行后崩溃也能补投）、
> 为什么失败后 ack 原消息（避免原地打转）、为什么重试靠 TTL 而不是 `Thread.sleep`
> （不占消费者线程）。

---

# 第 7 章 令牌桶多放行：根因与修复

> **这一章是整份手册最值得讲的故事**。面试讲技术，讲“查出一个真 bug 并修好它”
> 比讲“用了什么技术”强得多。按时间线讲，数字都对得上。

## 7.1 现象：放行 120 次，理论只有 94 次

2026-12-08 之前，PR #74 的限流已经写好了：容量 20、补充 5/秒。
JMeter 场景 C（32 线程、15 秒、一个用户共用一枚 JWT、共用一个令牌桶 `rl:ai:u:1`）
跑出来的结果是：

| 结果 | 数量 |
| --- | --- |
| 样本总数 | 33886 |
| 放行 HTTP 200 | **120** |
| 拒绝 HTTP 429 | 33766 |

理论上限是 `20 + 5 × 14.854 ≈ 94` 次。实测 120 次，比理论多 26 次。
按秒数的放行分布是：25, 7, 7, 8, 6, 7, 7, 6, 9, 8, 6, 6, 6, 6, 6——
第一秒放了 25 次，超过了容量 20。这说明桶在“多发令牌”。

**大白话**：令牌桶像一个每秒往里加 5 个令牌、最多装 20 个的桶。
15 秒里最多能拿走 20（初始）+ 5×15（补充）= 95 个。
实测拿走了 120 个，等于桶凭空多发了 25 个令牌。

## 7.2 根因：客户端时间乱序，同一段时间被重复计入

先看修好之前的 Lua 脚本逻辑（已废弃，别再用）：

```
-- 旧逻辑（已废弃）：now 由客户端传进来
elapsed = now(客户端) - ts(上次存的时间)
tokens = min(容量, tokens + elapsed × 补充速率)
```

问题出在 `now` 的来源。Java 端调脚本时传的是各线程自己的
`System.currentTimeMillis()`。32 个线程并发时：

1. 线程 A 的 `now` 是 10:00:00.100，线程 B 的 `now` 是 10:00:00.090
   （B 的时钟读数比 A 早 10 毫秒——两个线程读系统时间的时刻本来就有先后，
   加上网络到达 Redis 的顺序也是乱的）。
2. A 先到 Redis，把 `ts` 写成 00.100；B 后到，把 `ts` 写回 00.090——
   **`ts` 倒退了**。
3. 下一个请求再从倒退的 `ts` 算 `elapsed`，00.090 到 00.100 这 10 毫秒
   就被**重复计入**补充，令牌凭空多出来。

**复现数据**（用 Redis 直跑脚本，200 次调用）：

| 条件 | 放行次数 | 理论值 |
| --- | --- | --- |
| `now` 无抖动 | 94 | 约 95 |
| `now` 加 ±30ms 随机抖动 | 161 | 约 95 |
| `now` 加 ±100ms 随机抖动 | 396 | 约 95 |

抖动越大，多放越多——证明根因就是客户端时间乱序。

**排除掉的其它可能**（查的时候都验过，不是猜的）：

- Lua 脚本本身逐行看过，单看逻辑是对的；
- 拦截器只挂在 `/api/ai/assistant` 上，没有旁路；
- 不是按用户分桶的问题（32 线程共用一枚 JWT、同一个桶）；
- 不是 Redis 超时放行（计数器里 fail-open 是 0）。

## 7.3 修复：改用 Redis 服务端 TIME

**改动**（`src/main/resources/redis/token-bucket.lua`）：

```lua
-- 新逻辑：now 由 Redis 服务端给
local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
```

同时 `AiTokenBucket.java` 不再传 `now` 参数。
原理：Redis 单线程执行脚本，`TIME` 在执行顺序上单调递增，不会倒退。
另外加了 Micrometer 计数器 `ai.bucket.tryAcquire`（`allowed` / `rejected` / `failopen`）
和 fail-open 的 WARN 日志——之前没有计数，多放行了都不知道从哪多出来的。

**修复前后实测**（同为 32 线程、15 秒、容量 20、补充 5/秒，JMeter 5.6.3）：

| | 样本 | 放行 200 | 拒绝 429 | 跨度 (s) | 理论上限 |
| --- | --- | --- | --- | --- | --- |
| 修复前（复现 1） | 1547 | 149 | 1397 | 15.05 | 约 95 |
| 修复前（复现 2） | 1913 | 175 | 1737 | 15.15 | 约 96 |
| **修复后** | **1193** | **83** | **1109** | **14.89** | 约 95 |

修复后每秒放行：首秒 20（初始容量），之后每秒 4–6 次，稳态约 5/秒，
与配置一致；计数器 `allowed=83、rejected=1109、failopen=0`。

**回归测试**：`AiTokenBucketTest.concurrentCallsDoNotOverAdmit`
（16 线程压约 3 秒，断言放行不超过 50 次）。

**面试时这样讲**（照这个顺序，30 秒讲完）：

> “先说现象：32 线程压 15 秒，理论最多放行 94 次，实测放行 120 次。
> 根因是 Lua 用客户端传来的系统时间算补充，并发下各线程的 now 到达 Redis 时乱序，
> ts 倒退，同一段时间被重复计入。我用 Redis 直跑脚本复现过：
> now 加 ±30 毫秒抖动放行从 94 涨到 161，加 ±100 毫秒涨到 396。
> 修复是改用 Redis 服务端的 TIME，单线程执行保证单调递增；
> Java 端不再传 now 参数。修复后同样条件放行 83 次，稳态每秒 5 次，
> 和配置一致。还补了计数器，以后多放行一眼就能看出来。”

> **面试官可能这样问**：为什么不用 `System.nanoTime()`？——
> 答：`nanoTime` 只能保证同一 JVM 内单调，不同线程、不同机器之间没有可比性；
> 而且问题不在精度，在“谁的时间为准”——必须以 Redis 服务端的时间为准，
> 因为 Redis 是执行脚本、写 `ts` 的那一方。
> 问：为什么不用 Redisson 的 `RRateLimiter`？——答：项目已经用 Lua 脚本实现了，
> 自己写脚本能精确控制桶的字段和过期；Redisson 的限流器也是 Lua 实现的，
> 原理一样。关键不是换轮子，是修时间源。

---

# 第 8 章 缓存：雪崩、穿透、击穿与一致性

## 8.1 TTL 抖动防雪崩

**代码**：`TtlJitter.apply(base, ratio)`，`ResilientRedisCache.put` 写 Redis 时走这个抖动。

**规则**：实际 TTL 落在 `[base, base + base × ratio]`，ratio 默认 0.2。
只向后加，不会比配置的基础 TTL 更短，避免热点提前失效。
随机源是 `ThreadLocalRandom`，不追求密码学随机。

**数字**：200 个样本、基础 60 秒、比例 0.2：197 个不同毫秒值，
抽到的前几个是 `60052, 60097, 60101, 60110, 60218, 60266, 60294, 60301`，
全部落在 60000 到 72000 毫秒。真实 Redis：基础 30 秒的值 TTL 返回 33 秒。

**调用点**：天气 `locationKey` 原先没有过期时间，现在是 7 天再加抖动；
`WeatherClient` 和 `BaiduMapClient.getCached` 都走 `put`。

## 8.2 短 TTL 空值 + 布隆过滤器防穿透

**两条路，因为 key 空间不一样**：

| key 类型 | 办法 | 为什么 |
| --- | --- | --- |
| 天气/地图（开放 key） | 短 TTL 空值 `\0nil`，60 秒 + 抖动 | 任意地址、任意坐标，没法预热“全部合法 key” |
| 攻略 id（有限集合） | Redis 位图布隆过滤器（2^20 bit、7 个哈希） | id 是有限集合，启动后第一次访问装进去，发布时再 `add` |

**空值的边界**：上游明确返回空或百度业务错误时才写 `\0nil`；
网络异常抛出去，不写成空值，避免短暂故障被缓存成“没有这条数据”。
新出现的数据最多等一个 TTL（60 秒左右）。

**布隆过滤器的边界**：过滤器说“一定不存在”时直接 404，不再查库；
Redis 故障或过滤器还没装好时放行查库。误判方向是“可能存在”，请求仍会查库。

## 8.3 SETNX 单飞重建防击穿

**代码**：`ResilientRedisCache.resolve`，锁 key 是 `lock:cache:{业务 key}`，租约默认 10 秒。

**流程**：

```
读缓存 → 命中直接返回 / 空值返回 null
  → miss → SETNX 抢锁
    → 抢到：再读一次（可能别人刚写好）→ 回源 → 回填（null 写空值）→ 删锁
    → 没抢到：300 毫秒内轮询缓存（每 20 毫秒读一次）→ 等到结果直接复用
      → 超时仍 miss：自己加载（避免把 key 打成黑洞）
```

**数字**：8 个线程同时加载一个会睡 80 毫秒的 loader，
`cache-breakdown-loads=1`，8 个线程都拿到 `"fresh"`。

**两个细节**：

- 抢到锁后要**再读一次缓存**：等锁的工夫里可能别的线程已经回填好了，
  没必要再回源一次。
- 写缓存失败不影响本次结果（`catch (DataAccessException ignored)`），
  锁删不掉靠 10 秒租约过期。

## 8.4 延迟双删保一致

**场景**：攻略收藏数、评论数。原来先改 Redis 再异步写数据库，
缓存成功、数据库失败，或者两次写交错，读到的数会和库不一致。

**改后顺序**：

```
1. 当前事务里更新数据库（GuideStatsPersistenceService 去掉 @Async，加入调用方事务）
2. 事务提交后删缓存 guide:saves:{id} / guide:reviews:{id}
3. 500 毫秒后再删一次（默认；测试里 80 毫秒）
读路径：缓存旁路，miss 时读库回填，TTL 30 分钟 + 20% 抖动
```

**为什么不是强一致**：窗口大约几百毫秒，一个读请求可能在第一次删除之前
把旧值又写回去，第二次删除把这次回填清掉。计数可以接受这个窗口。
（钱和库存不行，见 3.8。）

> **面试官可能这样问**：缓存和数据库一致性，你选了哪种方案？为什么不用 Canal/先删后改？
> ——答：选了“先改库再删缓存 + 延迟双删”。先删后改的问题是删除和提交之间的读
> 会把旧值填回去，而且没有第二次机会；Canal 是更重的方案，要多一个中间件，
> 收藏计数不值得。取舍要按业务价值说，不能只背方案名。

---

# 第 9 章 锁与并发：Redisson 看门狗与乐观锁

## 9.1 为什么需要分布式锁：`event_id` 外键的故事

**背景**：事件接入与影响评估都会先清理该行程的旧事件再重新落库。
两个请求同时跑同一行程时，一方读到的事件可能已被另一方删除，
写 `impact_assessment` 时就会撞上 `event_id` 外键。

**原来**：JVM 内的 `ConcurrentHashMap<Long, ReentrantLock>`。
单机能串行，两台实例同时跑就挡不住了——锁只在当前进程内有效。

**改后**：`TripMonitorGuard.runExclusively(tripId, …)`，
有 `RedissonClient` 时用锁 `lock:trip-monitor:{tripId}`。

## 9.2 看门狗是怎么回事

```
lock.lock()            // 不传租期 → 看门狗启动，默认每 10 秒续期一次（看门狗超时 30 秒）
  → 业务代码（清理 + 重建 + 评估）
  → finally 里 isHeldByCurrentThread() 成立才 unlock
```

**为什么不传租期**：显式租期会关掉看门狗，慢的监测流水线可能在租期到之前还没跑完，
锁就被别人抢走。不传租期，业务线程还活着看门狗就一直续。

**数字**：看门狗租约 3000 毫秒（测试配置），持有 4102 毫秒后
另一个客户端 `tryLock(100ms)` 仍拿不到锁；没有续期的话锁会在 3000 毫秒时放掉。
生产配置看门狗是 30000 毫秒。

**边界**（面试要主动说）：

- 进程被杀死时，锁最多再活一个看门狗周期（生产 30 秒）。
- Redis 不可用时退回 JVM 锁：单机仍能串行，但挡不住另一台实例。
  这是降级，不是多实例正确性。
- 没有 fencing token：极端情况下旧持有者可能在锁易主后继续写（见 3.3）。

## 9.3 乐观锁：`@Version` + 事务外重试

**哪三张表**：`AlternativePlan`、`PlanVote`、`TravelGuide`。

**流程**（`VotingService` 的 `start` / `vote` / `tally` / `revert`）：

```
代理调用事务方法
  → 更新时 WHERE version = 旧版本
    → 影响行数 0 → 抛 OptimisticLockingFailureException
      → 事务回滚 → 新事务重读 → 重试（最多 3 次）
      → 3 次之后还冲突 → 抛给调用方
```

**`tally` 的特殊处理**：如果发现方案已经是 `ACCEPTED`，直接返回，
避免重试把节点变更再应用一遍。

**数字**：两个线程同时 `extraDelayMinutes + 1`，`optimistic-conflicts=1`，
最终 `delay=2`（两次加一都在）；`version` 在一串操作里从 0 走到 4。

> **面试官可能这样问**：分布式锁和乐观锁分别解决什么问题？能不能互相替代？——
> 答：分布式锁解决“同一行程的流水线不能并发跑”（互斥执行一段逻辑）；
> 乐观锁解决“同一行数据不能被两个事务按旧快照互相覆盖”（并发写同一行）。
> 一个管执行顺序，一个管数据版本，不能互相替代。
> 本项目两个都用了，因为两个问题都存在。

---

# 第 10 章 消息队列与 Outbox

## 10.1 为什么上队列

**原来**：外部事件接入和定时扫描在请求线程或调度线程里同步落库。
接入方只需要把事件交出去，不应该等落库；重复投递也不能插出两行。

**改后**：`app.mq.enabled=true` 时启用 RabbitMQ（compose 里 `MQ_ENABLED=true`）。
默认关闭，没有 broker 时行为与原来一致。

## 10.2 拓扑（`EventQueueConfig`）

```
交换机 trip.events (direct, durable)
  ├─ event.ingest       → 主队列 trip.events.ingest
  │     (死信到 event.ingest.dead)
  ├─ event.ingest.retry → 重试队列 trip.events.ingest.retry
  │     (TTL 2000ms，过期死信回 event.ingest)
  └─ event.ingest.dead  → 死信队列 trip.events.ingest.dlq
```

- 发布用 correlated confirm（`publisher-confirm-type: correlated`），
  `RabbitTemplate` 设了 `mandatory=true`。
- 消费 `acknowledge-mode: manual`，`prefetch: 10`。

## 10.3 发送端：confirm + Outbox

**`EventIngestPublisher.send` 的顺序**（先落库再发）：

```
1. 写 outbox 行：exchange、routingKey、payload JSON、PENDING、attemptCount=0
   （仓库自带的事务立即提交，不依赖调用方的事务）
2. sendRaw：convertAndSend，等 correlated confirm 最多 5 秒
   → nack 或超时抛 IllegalStateException
3. 确认到达后 markSent
```

**发送失败时仍抛错**：保持原有行为，调用方知道这次没发出去；
但消息已落库，不会丢，relay 会补投。

**`sendRaw` 不写 outbox**，供两处用：relay 补投（行已经在库里了），
和 listener 的重试/死信转发（原消息本身还在队列里，丢了会由 requeue 兜底）。

## 10.4 OutboxRelay：补投的状态机

```
PENDING ──claimPending(CAS)──▶ SENDING ──sendRaw 成功──▶ SENT
   ▲                              │
   │                              └─失败──▶ PENDING（指数退避，下次再试）
   │                                         │
   │                              10 次失败 ──▶ FAILED（留在库里等人看）
   └──── 超 5 分钟没更新的 SENDING 行重置回 PENDING
```

- 每 10 秒扫一次（`app.mq.outbox-relay-delay-ms`，默认 10000），一批最多 100 行。
- 退避：`min(300000, 5000 × 2^(attempts-1))` 毫秒，5 秒起、上限 5 分钟。
- 抢占靠 `claimPending` 的 CAS：`UPDATE … WHERE status='PENDING'`，
  返回 1 才算抢到，避免两个 relay 实例重复发同一行。
- 计数器和日志：每轮记“发送 N 条，失败 M 条”；FAILED 和重置 SENDING 记 WARN。

**数字**：`OutboxRelayTest` 5/5——

- broker 挂了：行留 PENDING，`attemptCount=1`，`nextAttemptAt` 推后 60 秒，
  立刻再扫一轮不会重复发；
- `maxAttempts=2`、已有 1 次尝试的行再失败一次 → 标 FAILED，之后不再被捞起；
- 6 分钟前更新的 SENDING 行被重置回 PENDING 并成功补投，事件恰好落库 1 次。

## 10.5 消费端：手动 ack、重试、死信

**`EventIngestListener.onMessage`**：

```
handle(message) 成功 → basicAck
handle 抛异常 →
  attempt+1 ≥ 3 → sendRaw(死信路由, attempt+1) → basicAck 原消息
  attempt+1 < 3 → sendRaw(重试路由, attempt+1) → basicAck 原消息
  转发本身失败 → basicNack(requeue=true)，原消息回队列
```

**为什么失败后 ack 原消息**：nack 回原队列会立刻重回，失败的消息会原地打转；
发到带 TTL 的重试队列才能延迟重试，超过次数进死信。

**SCAN 消息**：先拿行程分布式锁，再进 `ingestAllForTrip` 的事务（见 6.3）。
事件消息：先校验四字段幂等键齐全，再 `saveIfAbsent` 落库。

**数字**：同一幂等键发布两次，`mq-idempotent-rows=1`；
毒消息（标题 `__poison__`，测试钩子）经过重试进入死信队列，`poison-attempt=3`。

**两个诚实点**：

- 重试间隔是队列 TTL（固定 2000 毫秒），不是指数退避——
  指数退避只在 Outbox 补投里有，别混着说。
- 页面上的手动扫描保持同步返回，不经过队列（前端契约，见 2.7）。

> **面试官可能这样问**：Outbox 和直接发消息有什么区别？——
> 答：直接发是“发完就不管”，写行后、发送前崩溃就丢了；
> Outbox 是“先落库再发”，崩溃后 relay 捞起补投，配合幂等消费做到不丢、
> 不重复落库。代价是多一张表和一个定时任务。
> 问：为什么不用本地消息表 + 定时任务之外的方案，比如 RocketMQ 事务消息？——
> 答：项目用的是 RabbitMQ，没有事务消息；Outbox 是通用做法，不依赖中间件特性。

---

# 第 11 章 索引与压测：数字怎么来的

> 这一章只讲数字的出处和口径。面试时数字说错口径比不说更糟，
> 每个数字后面都标了“怎么测的”。

## 11.1 幂等索引：EXPLAIN 怎么读

**环境**：MySQL 8.0.46，`trip_bench` 库，`external_event` 表 120000 行。
脚本 `scripts/measure-external-event-index.sh`：建库、写 12 万行、
在同一个会话里把等值查询跑 100 遍，分别在加索引前后记平均耗时。

**查询**：

```sql
SELECT id FROM external_event
WHERE source='weathercn-25' AND place_name='place-345'
  AND start_time='2024-01-09 13:45:00' AND trip_id=96
```

| | 加索引前 | 加索引后 |
| --- | --- | --- |
| 100 次平均 | 21.739 ms | **0.079 ms** |
| `EXPLAIN type` | `ALL` | `ref` |
| `EXPLAIN rows` | 120000 | 2 |
| `EXPLAIN Extra` | `Using where` | `Using index` |
| `EXPLAIN ANALYZE` | 全表扫描 `actual time=0.0333..23.8`，过滤后 `actual time=4.24..29.1 rows=2` | 覆盖索引查找 `actual time=0.0117..0.0142 rows=2` |

原始输出在 `docs/measurements/external-event-index.txt`。
`hits=2`：种子数据里这个键有两行，扫描和索引都返回 2 行。

## 11.2 JMeter 三组场景（`docs/measurements/perf-report.md`）

**环境**：4 核虚拟机，JDK 21，MySQL 8.0.46、Redis 7.0.15、本机跑应用，
`PERF_ENABLED=true`，`MQ_ENABLED=false`，数据源指向 `trip_bench`。
工具是 Apache JMeter 5.6.3（非 GUI）。负载模型是闭合模型：固定线程数，
没有思考时间，ramp 1 秒，调度时长 15 秒。

### 场景 A：热点行，直查 MySQL 对比 Redis 缓存

接口是压测开关打开后才注册的（`/api/perf/hot/db`、`/api/perf/hot/cache`）。
缓存这次在计时前用 curl 打过一次，计时窗口里是热 key 命中，
不是冷启动击穿。16 线程、15 秒。

| 路径 | 样本 | QPS | 平均 (ms) | P50 | P95 | P99 | 错误率 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 直查 MySQL | 52100 | 3485.88 | 4.40 | 4 | 9 | 13 | 0 |
| Redis 缓存 | 77774 | 5199.49 | 2.95 | 3 | 6 | 8 | 0 |

**口径提醒**：这是热 key 命中对比，不是过期瞬间的互斥重建；
重建逻辑在 `ResilientRedisCache.resolve` 里，这轮压测没有单独打 miss。

### 场景 B：幂等查重，无索引对比覆盖索引

JDBC 计划直接打 MySQL，不经过应用。16 线程、15 秒。

| 索引 | 样本 | QPS | 平均 (ms) | P50 | P95 | P99 |
| --- | --- | --- | --- | --- | --- | --- |
| 无 | 2200 | 146.71 | 105.78 | 107 | 127 | 140 |
| 有 `idx_external_event_idempotency` | 626474 | 41778.86 | 0.36 | 0 | 1 | 1 |

P50 为 0 是毫秒取整，不是没有延迟；平均 0.36ms。
最大 155ms 落在开跑后的第一条样本上。

**口径提醒**：场景 B 是 JDBC 直打、不经过应用；11.1 的 21.739ms → 0.079ms
是同一会话 100 次平均。两个数字口径不同，面试时别混着说。

### 场景 C：智能体接口限流

`POST /api/ai/assistant`，正文 `{"question":"上海三天怎么玩"}`。
先注册一个用户（1 次，不计入下表），后面的线程共用这一枚 JWT，
因此共用一个 Redis 令牌桶 `rl:ai:u:1`。32 线程、15 秒。

| | 样本 | 放行 200 | 拒绝 429 | 跨度 (s) | 理论上限 |
| --- | --- | --- | --- | --- | --- |
| 修复前（原始记录） | 33886 | 120 | 33766 | 15.005 | 约 94 |
| 修复前（复现 1） | 1547 | 149 | 1397 | 15.05 | 约 95 |
| 修复前（复现 2） | 1913 | 175 | 1737 | 15.15 | 约 96 |
| **修复后** | **1193** | **83** | **1109** | **14.89** | 约 95 |

修复后每秒放行：首秒 20（初始容量），之后每秒 4–6 次，稳态约 5/秒；
计数器 `allowed=83、rejected=1109、failopen=0`。原始 CSV 在
`docs/measurements/perf/rate-limit-repro2.csv`、`rate-limit-repro3.csv`、
`rate-limit-fixed.csv`。根因与修复见第 7 章。

**环境问题（与代码无关）**：复现时发现本机 Java 走 IPv4 回环连 MySQL/Redis
会丢包重置——JDBC 报 `EOFException`、Lettuce 报 `Unable to connect to localhost:6379`、
JMeter 报 `Connection reset`。应用改用 IPv6 回环
（`DB_HOST=[::1]`、`REDIS_HOST=ip6-localhost`）后恢复；JMeter 用 `-Jhost=ip6-localhost`。
Docker compose 内服务间走容器网络，不受此影响。

## 11.3 没测成的（诚实清单）

- 没有用 Docker，也没有第二台机器。缓存、数据库、压测客户端抢同一台 4 核 CPU。
- 缓存对比测的是热 key 命中，不是过期瞬间的互斥重建。
- `docker compose` 没有跑（沙箱内核拦截容器启动，见第 12 章）。

> **面试官可能这样问**：你这个 21 毫秒到 0.08 毫秒是怎么测出来的？——
> 答：不是生产数据，是本机 MySQL 8.0.46、12 万行、同一会话跑 100 遍的平均；
> JMeter 场景 B 是另一组口径（JDBC 直打、16 线程），QPS 从 146 涨到 41778。
> 两个口径要分开说。再补一句：生产数据量和硬件不一样，数字只代表趋势，
> 不是生产承诺。

---

# 第 12 章 Docker 部署

## 12.1 四个容器（`docker-compose.yml`）

| 容器 | 镜像 | 端口 | 说明 |
| --- | --- | --- | --- |
| mysql | mysql:8.0 | `${MYSQL_PORT:-3306}` | 库 `trip_adaptive`，用户 `trip` / `trip`，root 密码 `root`；数据存在命名卷 `mysql-data` 里 |
| redis | redis:7-alpine | 6379 | 令牌桶与缓存 |
| rabbitmq | rabbitmq:3.13-management | 5672 / 15672 | 消息队列；管理台 `http://localhost:15672`（guest / guest） |
| app | 本地构建（eclipse-temurin:17-jdk） | 8080 | 应用；等上面三个健康检查通过后才启动 |

```bash
docker compose up --build -d   # 首次构建会下载 Maven 依赖，需要能访问 Maven Central
docker compose ps              # 四个容器都 healthy 后应用才启动
docker compose logs -f app     # 看应用日志
docker compose down            # 停掉；MySQL 用了命名卷，数据仍在，只有 down -v 会删掉
```

**健康检查**：MySQL 用 `mysqladmin ping`（5 秒间隔、30 次重试）；
Redis 用 `redis-cli ping`；RabbitMQ 用 `rabbitmq-diagnostics ping`；
app 用 `curl -f http://localhost:8080/actuator/health`（10 秒间隔、5 秒超时、
10 次重试、启动宽限 60 秒）。app 的 `depends_on` 要求三个依赖都 healthy 才启动。

**`Dockerfile`**：`eclipse-temurin:17-jdk`，先装 curl
（基础镜像里没有 curl，healthcheck 要用），`COPY . .` 后 `mvnw package`，
入口是 `java -jar target/trip-adaptive-platform-0.0.1-SNAPSHOT.jar`，暴露 8080。

## 12.2 Windows 实测发现的问题与修复（2026-12-09）

宋研在 Windows（Docker Desktop 28.3.2）上实测发现了五个问题，都已修掉，
提交在 PR #74 里（本地提交 `b7bce8d`，PR 头提交 `762b52bb`）：

| # | 问题 | 修复 | 验证 |
| --- | --- | --- | --- |
| 1 | `mvnw` 在 Windows 下检出成 CRLF，容器报 not found | 新增 `.gitattributes`，强制 `mvnw` 与 `*.sh` 为 LF | 仓库现有文件已是 LF，`.gitattributes` 是标准根治办法 |
| 2 | JDBC 连不上 | `application.yml` 里实际在用的 URL 加 `allowPublicKeyRetrieval=true` | 配置已改，连接行为需实跑验证 |
| 3 | `docker compose down` 后数据丢了 | MySQL 加命名卷 `mysql-data`；README 写明只有 `down -v` 会删 | `docker compose config` 核实卷挂在 `/var/lib/mysql`；持久性需实跑 down/up 验证 |
| 4 | `/actuator/health` 不带 token 返回 401 | `SecurityConfig` 的 permitAll 加 `/actuator/health`（只放行 health，metrics 仍需认证）；app 容器加 healthcheck；Dockerfile 加装 curl | `ActuatorHealthPermittedTest` 1/1（不带 token 返回 200、`status: UP`）；`docker compose config` 核实健康检查为 curl |
| 5 | 本机 3306 被占用时起不来 | compose 里 MySQL 宿主机端口改成 `${MYSQL_PORT:-3306}:3306`，默认不变 | `MYSQL_PORT=3307 docker compose config` 核实解析为 3307 |

## 12.3 诚实说明：容器实跑还没验证

**沙箱里 `docker compose up` 从没跑起来过**：内核拦截容器启动
（runc `setns: operation not permitted`），包括 `--privileged`。
`docker compose config` 通过不等于容器能跑起来。

**修完后的完整实跑还需要一次**：在 Windows 真机或 CI 上跑
`docker compose up -d --build`，验证四个容器都 healthy、应用能起来、
MySQL 数据 down/up 后还在。面试和简历里别说“已经验证一键拉起”，
要说“compose 已写好，Windows 实测发现并修复了 5 个问题，完整实跑待验证”。

> **面试官可能这样问**：Docker Compose 里服务启动顺序怎么保证？——
> 答：`depends_on` 的 `condition: service_healthy`，不是简单的 `depends_on`
> （后者只保证容器启动，不保证服务就绪）。MySQL 首次初始化要半分钟，
> app 会等它健康后再启动。健康检查本身也要写对：MySQL 用 `mysqladmin ping`，
> app 用 `curl -f` 探 `/actuator/health`（`-f` 让 HTTP 非 2xx 时 curl 返回非零退出码，
> 否则健康检查永远成功）。

---

# 第 13 章 代码归属：哪些是自己写的，哪些是 AI 写的

> 面试官问“这个项目是你一个人做的吗”时，诚实比完美重要。
> 下面写的是**能从仓库里直接看出来的部分**，看不出来的地方明确标了“需要你确认”，
> 不要背一个自己都不确定的版本。

## 13.1 能从仓库里直接看出来的

| 证据 | 说明 |
| --- | --- |
| PR #74 的分支名 `cursor/backend-resilience-features-f4c1` | `cursor/` 前缀说明这个分支是 Cursor 后台 agent 开的 |
| PR #74 描述里的 `CURSOR_AGENT_PR_BODY_BEGIN/END` 标记和 cursor.com 页脚链接 | 描述本身由 Cursor agent 生成 |
| `main` 最近的两个合并 PR #72、#73，来源分支是 `devin/1785119181-…`、`devin/1785121871-…` | `devin/` 前缀说明那两次合并来自 Devin agent 的分支 |
| PR #74 的 11 个提交 | 包括令牌桶、Outbox、Docker 修复和全部实测文档；提交信息是中文，内容是 agent 在本机跑出来的实测数字 |

## 13.2 需要你确认的（手册里没法替你定）

- PR #74 的**设计决策**（比如“用 Lua 而不用 Redisson 限流器”“失败时放行而不是拒绝”）
  是你定的，还是 agent 定的？你只需要在面试时讲清楚：需求是你提的、
  方案是你选的、数字是你验收的，实现可以借助 AI 助手。
- 仓库里更早的代码（行程、投票、攻略、聊天这些业务功能）是谁写的？
  如果是你自己写的，面试就按“我写的”讲；如果是 AI 助手写的，
  讲你是怎么验收的（测试、实测、修 bug）。
- 令牌桶根因（客户端时间乱序）是谁先定位的？第 7 章的故事是你讲给面试官听的，
  定位过程要能说出自己的思考，不能只背结论。

## 13.3 面试口径（建议，你确认后用）

> “这个项目是我负责的，PR #74 的后端加固是我主导的：需求、方案选型、
> 验收标准是我定的，实现借助了 AI 编程助手（Cursor/Devin），
> 每次改动我都要求附实测数据才接受。比如令牌桶多放行那个 bug，
> 是压测数字对不上理论值，我让助手去查根因，最后定位到客户端时间乱序，
> 修复方案是我拍板的。”

关键是：**决策和验证是你的，实现可以借助工具**。面试官不反感用 AI 助手，
反感的是讲不清、没验证。

---

# 第 14 章 简历与代码不一致的地方与修改建议

> 这一章是给简历改错的。每一项都写了“问题 → 建议改法”，
> 改完再投，面试时就不会被一句话问倒。

## 14.1 ✅ 已解决：简历原文已拿到，第 2 章已按原文对齐

- **原来**：仓库和文档里找不到简历上写这个项目的原文，第 2 章是按真实功能反推的。
- **现在**：简历原文已拿到（2026.07，3 人小组，负责监测应变/后台/AI 模块），
  第 2 章已按原文逐条重写，每节开头都贴了简历原文（对照表见 2.0）。
  下面几项是这次对齐时逐项核对的结果。

## 14.2 “50 个测试”已经过时了

- **问题**：PR #74 描述里写的是创建时的数字：`./mvnw test` 50 个测试全部通过。
  后来补了 Outbox 重试测试（3 个）和健康检查测试（1 个），
  2026-12-09 全量是 **57 个测试，56 通过，1 个失败**。
- **建议**：简历和面试里说“57 个测试”或“50+ 个测试”，别说 50。
  那个失败的 `ExternalEventIndexExplainTest` 是环境问题（本机没有 MySQL），
  不是代码问题，面试时可以主动提。

## 14.3 “Docker 一键启动”别说成“已验证”

- **问题**：`docker compose up --build -d` 的命令是写好的，`docker compose config` 也通过，
  但沙箱里容器从没跑起来过；Windows 实测发现 5 个问题并修了（见 12.2），
  修完后的完整实跑还没验证。
- **建议**：写“编写 Docker Compose 实现一键部署（MySQL/Redis/RabbitMQ/应用四容器），
  并根据 Windows 实测反馈修复换行符、JDBC 参数、命名卷等问题”，
  别写“已验证一键拉起”。

## 14.4 令牌桶的两个数字别混着说

- **问题 1**：PR #74 描述里“容量 3、补充速率 0 时，5 次申请里放行 3 次、拒绝 2 次”
  是单元测试 `AiTokenBucketTest` 的小例子，不是生产配置。生产默认值是容量 20、补充 5/秒。
- **问题 2**：修复后 JMeter 的样本量不大（1193 样本），“稳态每秒 5 次”是压测结论，
  不是生产实测。
- **建议**：说“生产默认容量 20、补充 5/秒；压测验证稳态约 5/秒”，
  别把单元测试的 3 说成生产容量。

## 14.5 索引的两个口径别混着说

- **问题**：21.739ms → 0.079ms 是同一会话 100 次平均；
  QPS 146.71 → 41778.86 是 JMeter 16 线程 JDBC 直打。
  两个数字口径不同。
- **建议**：说哪个数字就说哪种测法：“同一会话 100 次平均从 21.7 毫秒降到 0.08 毫秒；
  JMeter 16 线程压测 QPS 从 147 涨到 41778”。
- **核对（2026-12-10）**：简历写的 QPS 147→4.2 万、P99 140→1ms 与 11.2 场景 B 的实测表一致
  （146.71→41778.86，P99 140→1），约数没问题，可以直接这样说。

## 14.6 缓存 QPS 对比是热 key，不是击穿

- **问题**：直查 MySQL 3485 QPS、Redis 缓存 5199 QPS，这组对比测的是热 key 命中。
  过期瞬间的互斥重建逻辑（`resolve`）这轮压测没有单独打过。
- **建议**：说“热 key 命中场景下缓存比直查数据库快约 50%”，
  别说成“防击穿让 QPS 涨了 50%”。单飞重建的证据是另外那个 8 线程测试
  （`cache-breakdown-loads=1`），不是 QPS 对比。

## 14.7 Outbox 是 at-least-once，不是 exactly-once

- **问题**：Outbox 保证的是“至少投递一次”，重复投递靠消费端幂等键去重。
- **建议**：简历里写“Outbox + 幂等消费保证消息不丢、不重复落库”，
  别写“保证消息恰好投递一次（exactly-once）”。
- **核对（2026-12-10）**：简历 ③ 的措辞是对的——“Outbox + 幂等消费保证消息不丢、不重复落库”，
  没有写成 exactly-once，继续保持。

## 14.8 分布式锁的降级边界要写进简历吗？

- **问题**：Redis 故障时退回 JVM 锁，多实例下不保证互斥；另外没有 fencing token。
- **建议**：简历正文不用写这么细，但面试被问到要主动说（见 2.3 的追问链）。
  如果简历写了“保证多实例互斥”，改成“正常情况下保证多实例互斥，
  Redis 故障时降级为单机锁”。
- **核对（2026-12-10）**：简历亮点 ① 已写明“Redis 故障时降级为 ConcurrentHashMap + ReentrantLock 本地锁”，
  没有夸大成任何情况下都互斥；“最大并发为 1”是正常情况的实测结果（见 2.3），表述没问题。

## 14.9 “AI 助手”别写成 RAG

- **问题**：`AssistantService` 的检索是关键词匹配
  （标题/城市/主题/标签/正文计分排序，取前 3 条），不是向量检索；
  模型是 DeepSeek `deepseek-chat`，`temperature=0.6`；没配 key 时退回本地答案。
- **建议**：写“站内攻略关键词检索 + 目录匹配作为上下文，调用 DeepSeek 生成回答，
  模型不可用时降级为本地规则答案”，别写“RAG”或“向量检索”。
- **核对（2026-12-10）**：简历“其他”里写的是“AI 旅行助手（关键词检索 + 上下文拼接）”，
  与代码一致（第 6.1 链路 A：关键词计分取前 3 条 + 目录匹配取前 4 条，拼进上下文调模型），
  没有写 RAG/向量，措辞是对的，继续保持。
  但同一行里的另一句“AI 行程规划（结构化输出校验）”也已核实：代码里真有这个接口，
  是 `GET /api/ai/plan`（`AiController.plan`，2026-07-20 的老代码），详见 6.1 补充和 14.11。

## 14.10 一个小笔误：天气缓存 TTL 的注释和值对不上

- **问题**：`application.yml` 里 `weather.cache-ttl-minutes` 的值是 60，
  但同一行的注释写的是“alerts/forecast 缓存 30 分钟”。
- **建议**：改注释或改值，对齐后再说。面试一般不会问到，但自己代码里留着就是个小雷。

## 14.11 ✅ 已核实：简历写了“AI 行程规划（结构化输出校验）”，代码里真有

- **结论（2026-12-10 核实）**：这句简历措辞是对的，不用改。接口是
  `GET /api/ai/plan?city=&days=&interests=&groupId=`，在
  `controller/AiController.java` 的 `plan` 方法里，2026-07-20 的提交 `dfc7b10`
  （“Add DeepSeek AI itinerary planner with selectable place list and offline fallback”）
  加进来，比 PR #74 早得多——这就是本手册原来漏掉它的原因：手册只覆盖了 PR #74 的
  11 个提交，没覆盖 PR #74 之前的老代码。团队分工文档
  （`docs/团队协作与分工开发规范.md`）也写明“AI 辅助行程生成”是宋研实现的。
- **结构化输出校验分两道**（都在 `AiController` 里）：
  1. `parsePlaces`：提示词先写死“只输出严格 JSON 对象”和 schema，回来再逐条校验——
     类别只能是吃/喝/玩/乐/住，节点类型只能是 ATTRACTION、MEAL、LODGING、TRANSPORT、
     OTHER，经纬度必须是数字且有限，时长必须是正整数，名字去重，最多 16 条，
     不合格的整条丢掉。
  2. `constrainToCity`：用百度地图拿城市中心，逐个比对经纬度，偏出城市范围的先按城市
     重新定位，定位不到就丢弃。
  校验后为空、必去地点没覆盖全、或模型不可用时，降级返回站内精选地点
  （`source=offline`）。
- **面试时可以讲**：完整链路见 6.1 补充。注意一点：这条接口不在限流拦截器里
  （拦截器只拦 `POST /api/ai/assistant`），被问到“AI 接口都限流了吗”要照实说。

---

# 第 15 章 面试官视角：他会怎么问你（2026-12-16 融入）

这一章不是新知识，是换一副眼睛看前面 14 章：面试官拿着你的简历，
会从哪一行切入、问什么、答对了再往哪挖。框架取自两个真实的面试官 skill：
**面试官.skill**（github.com/Bughouse1024/interviewer-skill）的追问切入逻辑——
**数字挖掘**（简历里每个量化数字都是追问素材）、**规模判断**（参与/负责/主导，
到底是不是你做的）、**时间轴分析**（时间对不上必追问）、**追问链**（答对了深挖一层，
过度包装当场识破）；**ai-interviewer**（github.com/ouxxyy/ai-interviewer）的五维评估——
切题、事例具体性、个人贡献、结果与反思、表达结构。
一句话：**每一行他都在查数字能不能核对、是不是你做的、时间对不对得上。**

## 15.1 简历这一段的钩子与雷区

修订版简历（2026-12-15）对行迹段做了三处关键改动：

- **时间 2026.07 → 2026.07–2026.12**：原只写一个月，做这么多东西一个月不合理，
  时间轴一对就被怀疑；PR #74 的实际工作在 12 月，改完与事实一致。
- **删"QPS 147→4.2 万"**：那是 JDBC 直连压测、不是接口 QPS，
  数字挖掘一问"怎么测的"就穿。留同口径对比 21.739→0.079 ms 足够，
  那个数字经得起追问（见下）。
- **"其他"一行保留但要能逐项接**：缓存治理、延迟双删、@Version 乐观锁、
  AI 行程规划——写了就默认你能讲。AI 助手别写成 RAG（14.9 节），
  AI 行程规划已核实属实（14.11 节）。

## 15.2 追问地图：他会问什么，你怎么接

- **"3 个人你负责哪块？其他人做什么？"**（个人贡献，必问）
  边界说清：监测应变链路、数据看板、AI 助手是你负责的；
  团队成绩不当个人贡献，五维里这一维最容易翻车，也最容易加分。
- **"21.739 到 0.079 ms，怎么测的？"**（数字挖掘）
  答口径：同会话 100 次平均、EXPLAIN 扫描行数 120000→2、复合覆盖索引
  按等值条件建。两个索引性能口径别混（14 章核查）；数字精确不可怕，
  可怕的是说不清测量方法。
- **"令牌桶为什么会多放行？"**（全简历最好的故事）
  根因：Lua 用客户端时间戳，32 线程并发到达乱序，同一段时间被重复补令牌；
  改 Redis 服务端 TIME 后放行 149/175→83，fail-open 为 0。
  他会往下挖：Lua 为什么原子、服务端 TIME 精度、fail-open 的取舍
  （限流挂了放行还是拒绝）。这条追问链提前备满。
- **"Outbox 和直接发 MQ 有什么区别？"**
  答先落库再发、定时补投，解决写库与发消息不一致；
  at-least-once 不是 exactly-once，靠幂等键去重兜底。
  追问毒消息：3 次重试进死信，不再反复消费。
- **"分布式锁降级成本地锁，还算分布式吗？"**（边界题）
  诚实答：降级后无跨实例互斥、没有 fencing token（14.8 节），
  这是可用性优先的取舍。主动交代边界比被问穿强。
- **"AI 助手是 RAG 吗？"** 不是，关键词检索+上下文拼接，照实说（14.9 节）。
  追问结构化输出校验：parsePlaces 逐字段校验 + constrainToCity 城市比对，
  不合格丢弃、为空降级站内精选（14.11 节）。

## 15.3 练习法

按 ai-interviewer 的五维流程练：自我介绍里行迹只占一句（3 人小组负责哪块），
经历题主练令牌桶一条追问链（根因→改法→数字→fail-open 取舍），
再练 Outbox 与慢 SQL 各一题。每题只追事实缺口、每次只问一个点；
答完按五维自查：切题、具体、个人贡献、结果与边界、结构。

---

# 附录 A 文件与函数速查表

## A.1 缓存与限流

| 文件 | 关键东西 | 一句话 |
| --- | --- | --- |
| `cache/ResilientRedisCache.java` | `resolve`、`put`、`putNull`、`lookup`、`tryLock`、`await` | 缓存三防的集中实现 |
| `cache/TtlJitter.java` | `apply(base, ratio)` | TTL 只向后抖动 `[base, base+base×ratio]` |
| `cache/RedisBloomFilter.java` | 位图布隆过滤器 | 2^20 bit、7 个哈希 |
| `cache/GuideExistenceFilter.java` | `definitelyAbsent`、`add` | 攻略 id 挡穿透，故障时放行 |
| `ai/AiTokenBucket.java` | `tryAcquire(owner)` | 调 Lua 脚本拿令牌；容量 20、补充 5/秒 |
| `ai/AiAssistantRateLimitInterceptor.java` | `preHandle` | 只拦截 `POST /api/ai/assistant`；Redis 故障放行；超限 429 |
| `redis/token-bucket.lua` | `TIME`、`HMGET`、`HSET`、`EXPIRE` | 用服务端时间算补充，原子扣减 |
| `ai/AssistantService.java` | `ask`、`searchGuides`、`searchCatalog` | 检索攻略（前 3）+ 目录匹配（前 4）+ DeepSeek |
| `ai/AiClient.java` | `chatText`（temperature 0.6）、`chatJson`（0.7） | 调 DeepSeek，失败返回 null 降级 |

## A.2 锁与并发

| 文件 | 关键东西 | 一句话 |
| --- | --- | --- |
| `monitor/service/TripMonitorGuard.java` | `runExclusively(tripId, …)` | Redisson 锁 `lock:trip-monitor:{tripId}`，看门狗续期，失败退回 JVM 锁 |
| `domain/AlternativePlan.java`、`PlanVote.java`、`TravelGuide.java` | `@Version` | 乐观锁版本号 |
| `service/OptimisticRetries.java`（`VotingService` 调用） | 最多重试 3 次 | 事务外面重试，先回滚再重读 |

## A.3 队列与 Outbox

| 文件 | 关键东西 | 一句话 |
| --- | --- | --- |
| `monitor/queue/EventQueueConfig.java` | 交换机、三个队列、绑定 | direct 交换机 + 主/重试/死信三个队列 |
| `monitor/queue/EventQueueNames.java` | 常量 | `trip.events` / `trip.events.ingest[.retry]` / `trip.events.ingest.dlq` |
| `monitor/queue/EventIngestPublisher.java` | `send`（先落库再发）、`sendRaw` | confirm 最多等 5 秒，nack/超时抛错 |
| `monitor/queue/EventIngestListener.java` | `onMessage`（手动 ack） | 成功 ack；失败发重试/死信再 ack；转发失败 `basicNack(requeue=true)` |
| `monitor/queue/OutboxRelay.java` | `relay`（每 10 秒）、`resetStale`、`handleFailure` | 补投 + 指数退避 + FAILED + SENDING 重置 |
| `domain/OutboxMessage.java` | `Status`（PENDING/SENDING/SENT/FAILED） | 发件箱行：exchange、routingKey、payload、attemptCount、nextAttemptAt |
| `monitor/service/EventIngestionService.java` | `saveIfAbsent`、`ingestAllForTrip` | 幂等落库；扫描先拿锁再进事务 |

## A.4 索引与一致性

| 文件 | 关键东西 | 一句话 |
| --- | --- | --- |
| `domain/ExternalEvent.java` | `@Index idx_external_event_idempotency` | `(source, place_name, start_time, trip_id)` |
| `service/GuideEngagementService.java` | `toggleSave` / `addComment` | 先改库再调持久化服务 |
| `service/GuideStatsPersistenceService.java` | 去掉 `@Async`、加入调用方事务 | 延迟双删（500ms） |

## A.5 部署

| 文件 | 关键东西 | 一句话 |
| --- | --- | --- |
| `docker-compose.yml` | 4 个服务 + `mysql-data` 卷 | app 等三个依赖 healthy 才启动；`MQ_ENABLED=true` |
| `Dockerfile` | 装 curl、`COPY . .`、`mvnw package` | 健康检查要 curl，基础镜像里没有 |
| `.gitattributes` | `mvnw text eol=lf`、`*.sh text eol=lf` | Windows 检出强制 LF |
| `config/SecurityConfig.java` | permitAll 加 `/actuator/health` | 只放行 health，metrics 仍需认证 |

---

# 附录 B 配置速查表

> 来源：`src/main/resources/application.yml`。面试时问“默认值是多少”就查这张表。

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `app.ai.rate-limit.enabled` | `true` | 限流开关 |
| `app.ai.rate-limit.capacity` | 20（`AI_RATE_CAPACITY`） | 令牌桶容量 |
| `app.ai.rate-limit.refill-per-second` | 5（`AI_RATE_REFILL`） | 每秒补充令牌数 |
| `app.cache.jitter-ratio` | 0.2 | TTL 抖动比例（只向后） |
| `app.cache.null-ttl-seconds` | 60 | 空值 TTL（秒） |
| `app.cache.rebuild-lock-seconds` | 10 | SETNX 重建锁租约（秒） |
| `app.cache.rebuild-wait-millis` | 300 | 等待者轮询缓存的最长等待（毫秒） |
| `app.cache.double-delete-delay-ms` | 500 | 延迟双删的间隔（毫秒） |
| `app.cache.bloom-bits` / `bloom-hashes` | 1048576 / 7 | 布隆过滤器位图大小与哈希个数 |
| `app.lock.watchdog-timeout-ms` | 30000 | Redisson 看门狗超时（毫秒） |
| `app.mq.enabled` | `false`（`MQ_ENABLED`） | 队列默认关闭；compose 里打开 |
| `app.mq.retry-ttl-ms` | 2000 | 重试队列 TTL（毫秒） |
| `app.mq.max-attempts` | 3 | 消费最多处理次数（attempt 到 3 进死信） |
| `app.mq.outbox-relay-delay-ms` | 10000 | Outbox 补投间隔（毫秒） |
| `app.mq.outbox-max-attempts` | 10 | 补投最多次数，超了标 FAILED |
| `app.mq.outbox-backoff-base-ms` / `max-ms` | 5000 / 300000 | 退避基数 5 秒、上限 5 分钟 |
| `app.deepseek.model` | `deepseek-chat` | 模型；key 用 `DEEPSEEK_API_KEY` |
| `spring.rabbitmq.listener.simple.acknowledge-mode` | `manual` | 手动 ack |
| `spring.rabbitmq.listener.simple.prefetch` | 10 | 每个消费者最多同时处理 10 条 |
| `spring.rabbitmq.publisher-confirm-type` | `correlated` | 发布确认 |

---

# 附录 C 不确定的地方清单

> 这一章是手册的诚实底线。面试时被问到这些，照实说“这块我不确定”，
> 比编一个答案强。

1. **简历原文**：已拿到简历原文并按原文对齐了第 2 章（见 2.0 节）。
   简历“AI 行程规划（结构化输出校验）”一句也已核实：代码里真有 `GET /api/ai/plan`
   接口和两道校验（见 6.1 补充和 14.11），简历措辞不用改。
2. **测试总数**：PR #74 创建时写的是 50 个测试，2026-12-09 全量实测是 57 个
   （56 通过，1 个因环境失败）。从 50 到 57 中间加了哪些测试，本手册没有逐个核对。
3. **Docker 实跑**：沙箱里 `docker compose up` 从没跑起来过；Windows 实测发现 5 个问题并修了，
   修完后的完整实跑还没验证。compose 文件本身只通过了 `docker compose config`。
4. **代码归属**：PR #74 的分支名和描述带 Cursor agent 标记，`main` 最近两次合并来自 Devin 分支；
   但每个提交具体是谁写的（用户本人还是 AI 助手）、设计决策是谁拍的，需要用户确认（见第 13 章）。
5. **令牌桶修复后的样本量**：修复后 JMeter 只跑了 1193 个样本（15 秒），
   “稳态每秒 5 次”是短时压测结论，不是长时间生产实测。
6. **布隆过滤器的误判率**：文档只给了位图大小（2^20 bit）和哈希个数（7 个），
   没有给出装了多少 id 之后的理论误判率；本手册没有算这个数。
7. **Outbox FAILED 行的后续**：标 FAILED 后留在库里等人看，没有自动恢复或告警；
   这是已知的缺口，不是手册漏写。
8. **天气缓存 TTL**：`application.yml` 里值是 60 分钟，注释写“30 分钟”，
   两处对不上（见 14.10），以哪个为准需要核对代码调用点。
