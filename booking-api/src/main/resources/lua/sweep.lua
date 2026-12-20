-- Frees every hold whose expiry has passed. Never relies on Redis expiry notifications.
-- KEYS: 1 state, 2 holdexp, 3 deltas
-- ARGV: 1 match, 2 now ms, 3 batch size
-- Returns the number of seats freed.
local m, now, limit = ARGV[1], tonumber(ARGV[2]), tonumber(ARGV[3])
local freed = 0
local members = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', now, 'LIMIT', 0, limit)
for _, member in ipairs(members) do
  local sep = string.find(member, '|', 1, true)
  local s, holdId = string.sub(member, 1, sep - 1), string.sub(member, sep + 1)
  freed = freed + freeSeat(m, KEYS[1], KEYS[2], KEYS[3], s, holdId)
  cleanupIfEmpty(m, holdId)
end
return freed
