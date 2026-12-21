-- Releases a hold, only for the user who owns it (also a hold already being paid for, see ReservationEngine.detach).
-- KEYS: 1 state, 2 holdexp, 3 deltas
-- ARGV: 1 match, 2 holdId, 3 user
-- Returns the number of seats freed (0 when the hold is unknown or belongs to someone else).
local m, holdId, user = ARGV[1], ARGV[2], ARGV[3]
if redis.call('GET', huserKey(m, holdId)) ~= user then return 0 end
return freeHold(m, KEYS[1], KEYS[2], KEYS[3], holdId)
