-- All keys share a hash tag: cookie/IP quotas and execution capacity are reserved atomically.
-- KEYS: cookie history, IP history, cookie execution lease, global execution leases.
-- ARGV: operation, request ID, cookie limit, IP limit, window ms, lease ms, global limit.
local operation, id = ARGV[1], ARGV[2]
if operation == 'release' or operation == 'refund' then
    if operation == 'refund' then
        redis.call('ZREM', KEYS[1], id)
        redis.call('ZREM', KEYS[2], id)
    end
    if redis.call('GET', KEYS[3]) == id then redis.call('DEL', KEYS[3]) end
    redis.call('ZREM', KEYS[4], id)
    return {0, 0}
end

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local window, lease = tonumber(ARGV[5]), tonumber(ARGV[6])
local retry = 0
for index = 1, 2 do
    redis.call('ZREMRANGEBYSCORE', KEYS[index], '-inf', now - window)
    local count = redis.call('ZCARD', KEYS[index])
    local limit = tonumber(ARGV[index + 2])
    if count >= limit then
        local oldest = redis.call('ZRANGE', KEYS[index], count - limit, count - limit, 'WITHSCORES')
        retry = math.max(retry, tonumber(oldest[2]) + window - now)
    end
end
if retry > 0 then return {1, retry} end
local activeTtl = redis.call('PTTL', KEYS[3])
if activeTtl > 0 then return {2, activeTtl} end
redis.call('ZREMRANGEBYSCORE', KEYS[4], '-inf', now)
if redis.call('ZCARD', KEYS[4]) >= tonumber(ARGV[7]) then
    local first = redis.call('ZRANGE', KEYS[4], 0, 0, 'WITHSCORES')
    return {3, math.max(1, tonumber(first[2]) - now)}
end
for index = 1, 2 do
    redis.call('ZADD', KEYS[index], now, id)
    redis.call('PEXPIRE', KEYS[index], window)
end
redis.call('SET', KEYS[3], id, 'PX', lease)
redis.call('ZADD', KEYS[4], now + lease, id)
redis.call('PEXPIRE', KEYS[4], lease)
return {0, 0}
