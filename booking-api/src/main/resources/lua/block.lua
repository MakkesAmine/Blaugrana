-- Closes seats (state 3), all or nothing: a held or sold seat refuses the whole request.
-- With force = 1 (repair after a Redis restart) free seats are closed and the others are left alone.
-- KEYS: 1 state, 2 holdexp, 3 deltas    ARGV: 1 match, 2 force, 3.. seat ids
-- Returns: {1, closed} or {0, refused seat...} (at most 50 named)
local force = ARGV[2] == '1'
if not force then
  local refused = {}
  for i = 3, #ARGV do
    local st = getState(KEYS[1], ARGV[i])
    if (st == 1 or st == 2) and #refused < 50 then refused[#refused + 1] = ARGV[i] end
  end
  if #refused > 0 then return {0, unpack(refused)} end
end
local closed = 0
for i = 3, #ARGV do
  local s = ARGV[i]
  if getState(KEYS[1], s) == 0 then
    setState(KEYS[1], s, 3)
    delta(KEYS[3], s, 3, '-')
    closed = closed + 1
  end
end
return {1, closed}
