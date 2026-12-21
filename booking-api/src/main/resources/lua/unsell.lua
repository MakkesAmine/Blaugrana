-- A cancelled ticket gives its seat back: sold (2) becomes free (0). Other states are left alone.
-- KEYS: 1 state, 2 holdexp, 3 deltas    ARGV: 1 match, 2.. seat ids
local freed = 0
for i = 2, #ARGV do
  local s = ARGV[i]
  if getState(KEYS[1], s) == 2 then
    setState(KEYS[1], s, 0)
    delta(KEYS[3], s, 0, '-')
    freed = freed + 1
  end
end
return {freed}
