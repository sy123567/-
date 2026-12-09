-- KEYS[1] bucket hash
-- ARGV[1] capacity
-- ARGV[2] refill tokens per second
-- ARGV[3] requested tokens
-- ARGV[4] key ttl seconds
--
-- 时间来源：用 Redis 服务端时间（redis.call('TIME')），不用客户端传来的时间戳。
-- 原因：并发下各线程的 System.currentTimeMillis() 到达 Redis 时是乱序的，
-- 用客户端时间算 elapsed 会让 ts 来回倒退、把同一段时间重复计入补充，
-- 实测 32 线程压测时放行数会比理论值多 50%~80%（120 次 vs 理论 94 次）。
-- Redis 单线程执行脚本，TIME 在执行顺序上单调递增，不会倒退。
local capacity = tonumber(ARGV[1])
local rate = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])
local ttl = tonumber(ARGV[4])
local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local data = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(data[1])
local ts = tonumber(data[2])
if tokens == nil then
  tokens = capacity
  ts = now
end
local elapsed = math.max(0, now - ts) / 1000.0
tokens = math.min(capacity, tokens + elapsed * rate)
local allowed = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
end
redis.call('HSET', KEYS[1], 'tokens', tokens, 'ts', now)
redis.call('EXPIRE', KEYS[1], math.max(1, math.floor(ttl)))
return {allowed, tostring(tokens)}
