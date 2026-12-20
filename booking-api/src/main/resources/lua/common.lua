-- Shared helpers, glued in front of every script by the Java loader.
-- Seat state (2 bits per seat in the "state" bitfield): 0 free, 1 held, 2 sold, 3 blocked.
-- All keys of a match share the hash tag {matchId}.
local function holdKey(m, s) return 'hold:{' .. m .. '}:' .. s end
local function hseatsKey(m, h) return 'hseats:{' .. m .. '}:' .. h end
local function hextKey(m, h) return 'hext:{' .. m .. '}:' .. h end
local function huserKey(m, h) return 'huser:{' .. m .. '}:' .. h end
local function uholdKey(m, u) return 'uhold:{' .. m .. '}:' .. u end

local function getState(stateKey, s)
  return redis.call('BITFIELD', stateKey, 'GET', 'u2', '#' .. s)[1]
end
local function setState(stateKey, s, v)
  redis.call('BITFIELD', stateKey, 'SET', 'u2', '#' .. s, v)
end
local function delta(stream, s, state, holdId)
  redis.call('XADD', stream, 'MAXLEN', '~', 100000, '*', 'seat', s, 'state', state, 'hold', holdId)
end

-- Frees seat s if it belongs to the hold. Ownership is the membership of the hold's seat set.
local function freeSeat(m, stateKey, expKey, stream, s, holdId)
  redis.call('ZREM', expKey, s .. '|' .. holdId)
  if redis.call('SISMEMBER', hseatsKey(m, holdId), s) == 1 then
    redis.call('SREM', hseatsKey(m, holdId), s)
    if getState(stateKey, s) == 1 then
      setState(stateKey, s, 0)
      delta(stream, s, 0, holdId)
    end
    if redis.call('GET', holdKey(m, s)) == holdId then
      redis.call('DEL', holdKey(m, s))
    end
    return 1
  end
  return 0
end

-- Forgets a hold once it has no seat left.
local function cleanupIfEmpty(m, holdId)
  if redis.call('SCARD', hseatsKey(m, holdId)) == 0 then
    local u = redis.call('GET', huserKey(m, holdId))
    if u and redis.call('GET', uholdKey(m, u)) == holdId then
      redis.call('DEL', uholdKey(m, u))
    end
    redis.call('DEL', huserKey(m, holdId), hextKey(m, holdId), hseatsKey(m, holdId))
  end
end

local function freeHold(m, stateKey, expKey, stream, holdId)
  local freed = 0
  for _, s in ipairs(redis.call('SMEMBERS', hseatsKey(m, holdId))) do
    freed = freed + freeSeat(m, stateKey, expKey, stream, s, holdId)
  end
  cleanupIfEmpty(m, holdId)
  return freed
end
