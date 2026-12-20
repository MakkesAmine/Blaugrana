-- Extends a hold once.
-- KEYS: 1 holdexp
-- ARGV: 1 match, 2 holdId, 3 user, 4 now ms, 5 extra ms
-- Returns {1, newExpiresAt} | {0} not found or not the owner or already expired | {-1} already extended
local m, holdId, user = ARGV[1], ARGV[2], ARGV[3]
local now, extra = tonumber(ARGV[4]), tonumber(ARGV[5])
if redis.call('GET', uholdKey(m, user)) ~= holdId then return {0} end
local seats = redis.call('SMEMBERS', hseatsKey(m, holdId))
if #seats == 0 then return {0} end
local current = tonumber(redis.call('ZSCORE', KEYS[1], seats[1] .. '|' .. holdId))
if not current or current <= now then return {0} end
if redis.call('SET', hextKey(m, holdId), '1', 'NX', 'PX', 3600000 + extra) == false then return {-1} end
local newExpiry = current + extra
for _, s in ipairs(seats) do
  redis.call('ZADD', KEYS[1], newExpiry, s .. '|' .. holdId)
end
return {1, newExpiry}
