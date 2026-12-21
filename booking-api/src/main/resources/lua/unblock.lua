-- Reopens closed seats. KEYS: 1 state, 2 holdexp, 3 deltas    ARGV: 1 match, 2.. seat ids
local opened = 0
for i = 2, #ARGV do
  local s = ARGV[i]
  if getState(KEYS[1], s) == 3 then
    setState(KEYS[1], s, 0)
    delta(KEYS[3], s, 0, '-')
    opened = opened + 1
  end
end
return {opened}
