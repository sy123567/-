# 中间件生产化约定

## Redis

- 天气、地图和攻略互动计数使用带 TTL 的缓存。MySQL 是事实来源，缓存读失败会回源或返回可解释的降级结果，不把 Redis 当作持久化数据库。
- AI 助手接口使用 Lua 固定窗口限流，按认证用户或远端地址分桶。计数器第一次写入时设置 TTL，避免并发下出现永不过期的限流键。默认 30 次/分钟，Redis 故障默认返回 503，策略可通过 `APP_AI_RATE_LIMIT_REDIS_FAIL_OPEN` 显式调整。
- WebSocket 事件通过 `trip:ws:events` 做 Redis Pub/Sub 跨实例扇出。发布实例不直接重复发送，所有实例的订阅器各自向本机 STOMP 客户端广播。Redis 只承担瞬时广播，掉线客户端通过数据库通知记录和下一次查询补偿。
- WebSocket 事件在事务提交后才发布。事务回滚时不会把未提交的行程变更推给客户端。Redis 连接失败时保留本机直发，避免缓存故障阻断已提交的业务操作。
- `APP_WEBSOCKET_REDIS_ENABLED=false` 可用于单机测试，测试配置默认关闭订阅长连接。生产和多实例部署保持开启，并为 Redis 配置独立密码、网络隔离和连接超时。

## RabbitMQ 与 Outbox

- 监测事件先写 Outbox，再由 relay 发布到 RabbitMQ。publisher confirm、手动 ack、有限 prefetch、退避重试和死信队列共同保证消息不会因为进程重启而静默丢失。
- RabbitMQ 用于可重试的异步事件。行程快照、投票状态、锁租约和幂等记录仍由 MySQL 事务与行锁维护，RabbitMQ 不承担并发正确性的最后判断。

## 分布式并发边界

- `TripMonitorGuard` 继续使用 MySQL 租约和 fencing token，提交前再次核验 token。它保护的是行程状态写入，不能用 Redis Pub/Sub 或普通缓存锁替代。
- `Idempotency-Key` 的记录也在 MySQL 中加锁并带 owner token、generation 和租约。Redis 适合热路径、限流和广播，不负责关键写链路的最终幂等。
- 所有外部调用都应有超时、失败日志和 traceId。缓存和消息中间件的故障策略必须与业务数据源的权威边界一起评审。
