-- All keys use the same Redis Cluster hash tag (one outbound-IP group).
-- Redis TIME avoids differences between API/batch clocks. Windows are rolling,
-- deliberately more conservative than Binance's UTC fixed-minute windows.
local state, reservations, observations, cooldown = KEYS[1], KEYS[2], KEYS[3], KEYS[4]
local op, id = ARGV[1], ARGV[2]
local weight, budget, window, lease = tonumber(ARGV[3]), tonumber(ARGV[4]), tonumber(ARGV[5]), tonumber(ARGV[6])
local observed, pause = tonumber(ARGV[7]), tonumber(ARGV[8])
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

for _, expired in ipairs(redis.call('ZRANGEBYSCORE', reservations, '-inf', now)) do
    redis.call('HDEL', state, 'w:' .. expired, 'p:' .. expired)
    redis.call('ZREM', reservations, expired)
end
for _, expired in ipairs(redis.call('ZRANGEBYSCORE', observations, '-inf', now)) do
    redis.call('HDEL', state, 'o:' .. expired)
    redis.call('ZREM', observations, expired)
end

local total = tonumber(redis.call('HGET', state, 'total') or '0')
local used, pending = 0, 0
for _, active in ipairs(redis.call('ZRANGE', reservations, 0, -1)) do
    local cost = tonumber(redis.call('HGET', state, 'w:' .. active) or '0')
    used = used + cost
    if redis.call('HEXISTS', state, 'p:' .. active) == 1 then pending = pending + cost end
end

if op == 'cancel' then
    local cost = tonumber(redis.call('HGET', state, 'w:' .. id) or '0')
    redis.call('HDEL', state, 'w:' .. id, 'p:' .. id)
    redis.call('ZREM', reservations, id)
    total = total - cost
    used = used - cost
    redis.call('HSET', state, 'total', total)
elseif op == 'complete' then
    local cost = tonumber(redis.call('HGET', state, 'w:' .. id) or '0')
    if redis.call('HEXISTS', state, 'p:' .. id) == 1 then pending = pending - cost end
    redis.call('HDEL', state, 'p:' .. id)
    if cost > 0 then redis.call('ZADD', reservations, now + window, id) end
    if observed >= 0 then
        -- Include other requests still in flight; never replace a newer/higher
        -- reading with an older/lower one. Later reservations add to this floor.
        redis.call('HSET', state, 'o:' .. id, observed + pending - total)
        redis.call('ZADD', observations, now + window, id)
    end
    if pause > 0 then
        local untilAt = math.max(tonumber(redis.call('GET', cooldown) or '0'), now + pause)
        redis.call('SET', cooldown, string.format('%.0f', untilAt), 'PX', untilAt - now)
    end
end

for _, reading in ipairs(redis.call('ZRANGE', observations, 0, -1)) do
    used = math.max(used, total + tonumber(redis.call('HGET', state, 'o:' .. reading) or '0'))
end
local retry = tonumber(redis.call('GET', cooldown) or '0')
local allowed = 1
if op == 'reserve' then
    local policy = budget .. ':' .. window .. ':' .. lease
    local existing = redis.call('HGET', state, 'policy')
    if existing and existing ~= policy then return redis.error_reply('Binance limiter policy mismatch') end
    redis.call('HSET', state, 'policy', policy)
    if retry > now then
        allowed = 0
    elseif used + weight > budget then
        allowed = 0
        local firstReservation = redis.call('ZRANGE', reservations, 0, 0, 'WITHSCORES')
        local firstObservation = redis.call('ZRANGE', observations, 0, 0, 'WITHSCORES')
        retry = now + window
        if #firstReservation > 0 then retry = math.min(retry, tonumber(firstReservation[2])) end
        if #firstObservation > 0 then retry = math.min(retry, tonumber(firstObservation[2])) end
    else
        total = total + weight
        redis.call('HSET', state, 'total', total, 'w:' .. id, weight, 'p:' .. id, 1)
        -- A lost response/crashed process never refunds an uncertain request.
        redis.call('ZADD', reservations, now + window + lease, id)
        used = used + weight
        retry = 0
    end
end
for _, key in ipairs({state, reservations, observations}) do
    redis.call('PEXPIRE', key, 2 * (window + lease))
end
return {allowed, now, retry, used}
