local key = KEYS[1]
local operation = ARGV[1]
local connection = ARGV[2]
local owner = ARGV[3]
local limit = tonumber(ARGV[4])
local ttl = tonumber(ARGV[5])

local current = redis.call('HGET', key, connection)
local currentOwner, currentExpiry
if current then
    currentOwner, currentExpiry = string.match(current, '^([^:]+):(%d+)$')
end

-- A delayed callback from the previous instance must not release the replacement.
if operation == 'release' then
    if currentOwner == owner then return redis.call('HDEL', key, connection) end
    return 0
end

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

if operation == 'renew' then
    if currentOwner ~= owner or tonumber(currentExpiry) <= now then return 0 end
elseif operation == 'acquire' then
    local entries = redis.call('HGETALL', key)
    local earliestExpiry = now + ttl
    for index = 1, #entries, 2 do
        local _, expiryText = string.match(entries[index + 1], '^([^:]+):(%d+)$')
        local expiry = tonumber(expiryText)
        if expiry <= now then
            redis.call('HDEL', key, entries[index])
        else
            earliestExpiry = math.min(earliestExpiry, expiry)
        end
    end
    if redis.call('HEXISTS', key, connection) == 0 and redis.call('HLEN', key) >= limit then
        return math.max(1, earliestExpiry - now)
    end
else
    return redis.error_reply('Unknown SSE lease operation')
end

redis.call('HSET', key, connection, owner .. ':' .. string.format('%.0f', now + ttl))
redis.call('PEXPIRE', key, ttl)
if operation == 'renew' then return 1 end
return 0
