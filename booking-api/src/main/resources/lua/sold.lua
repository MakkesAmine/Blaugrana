-- Marks seats sold after a payment. Whatever hold they were in is forgotten; the state becomes 2.
-- KEYS: 1 state, 2 holdexp, 3 deltas
-- ARGV: 1 match, 2 holdId (for the delta), 3.. seat ids
local m, holdId = ARGV[1], ARGV[2]
for i = 3, #ARGV do
  local s = ARGV[i]
  local owner = redis.call('GET', holdKey(m, s))
  if owner then
    redis.call('ZREM', KEYS[2], s .. '|' .. owner)
    redis.call('SREM', hseatsKey(m, owner), s)
    redis.call('DEL', holdKey(m, s))
    cleanupIfEmpty(m, owner)
  end
  if getState(KEYS[1], s) ~= 2 then
    setState(KEYS[1], s, 2)
    delta(KEYS[3], s, 2, holdId)
  end
end
return #ARGV - 2
