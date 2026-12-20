-- Reserves k seats, all or nothing.
-- KEYS: 1 state, 2 holdexp (sorted set seat|hold -> expiry ms), 3 deltas (stream), 4 idempotency key
-- ARGV: 1 match, 2 holdId, 3 user, 4 now ms, 5 ttl ms, 6 max seats, 7 use idempotency (0/1), 8.. seat ids
-- Returns: {1, holdId, expiresAt} reserved | {2, "holdId|expiresAt"} replay of an earlier request
--          {0, seat, seat...} refused seats (nothing changed) | {-1, reason} invalid request
local m, holdId, user = ARGV[1], ARGV[2], ARGV[3]
local now, ttl, maxSeats = tonumber(ARGV[4]), tonumber(ARGV[5]), tonumber(ARGV[6])
local useIdem = ARGV[7]

if useIdem == '1' then
  local previous = redis.call('GET', KEYS[4])
  if previous then return {2, previous} end
end

local seats, seen = {}, {}
for i = 8, #ARGV do
  local s = ARGV[i]
  if seen[s] then return {-1, 'duplicate seat'} end
  seen[s] = true
  seats[#seats + 1] = s
end
if #seats == 0 or #seats > maxSeats then return {-1, 'seat count'} end

-- A user holds at most one reservation per match: the previous one is replaced.
local oldHold = redis.call('GET', uholdKey(m, user))

local refused = {}
for _, s in ipairs(seats) do
  local st = getState(KEYS[1], s)
  if st ~= 0 then
    local mine = false
    if st == 1 and oldHold then mine = (redis.call('GET', holdKey(m, s)) == oldHold) end
    if not mine then refused[#refused + 1] = s end
  end
end
if #refused > 0 then return {0, unpack(refused)} end

if oldHold then freeHold(m, KEYS[1], KEYS[2], KEYS[3], oldHold) end

local expires = now + ttl
local grace = ttl + 3600000 -- the keys are cleaned by the sweeper; this is only a safety net
for _, s in ipairs(seats) do
  setState(KEYS[1], s, 1)
  redis.call('SET', holdKey(m, s), holdId, 'PX', grace)
  redis.call('ZADD', KEYS[2], expires, s .. '|' .. holdId)
  redis.call('SADD', hseatsKey(m, holdId), s)
  delta(KEYS[3], s, 1, holdId)
end
redis.call('PEXPIRE', hseatsKey(m, holdId), grace)
redis.call('SET', uholdKey(m, user), holdId, 'PX', grace)
redis.call('SET', huserKey(m, holdId), user, 'PX', grace)
if useIdem == '1' then
  redis.call('SET', KEYS[4], holdId .. '|' .. expires, 'PX', ttl)
end
return {1, holdId, expires}
