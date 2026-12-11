-- Wait inside a shelter next to a bed at BX,BY,BZ (edit constants) until time 12600, right-click the bed every 2 s until asleep, and finish when the next day starts. Eats cooked_mutton below 14 food, hits hostile mobs in reach. Worked: from t4830 slept at t12630 and woke on day 3 t=11 at full health (~7 real minutes, mostly daytime waiting). Right-clicking the bed by day already sets the respawn point.
-- saved 2026-12-11 17:12
-- Wait in the shelter until the bed is usable (time 12542+), sleep, and finish when morning comes.
local BX, BY, BZ = 116, 65, -72
local t, tries, startDay = 0, 0, nil
onTick(function()
  t = t + 1
  local tm = time()
  startDay = startDay or tm.day
  local s = self()
  if not s then return end
  if tm.day > startDay and tm.time_of_day < 12000 then done("woke up: day " .. tm.day .. " t=" .. tm.time_of_day .. " hp=" .. s.health) end
  if s.food < 14 and not busy() and count("cooked_mutton") > 0 then use("cooked_mutton") return end
  local m = mobs(4, true)[1]
  if m and m.in_reach and attackReady() then equip("stone_sword"); lookAt(m.x, m.y + 1, m.z); attack(m.id) return end
  if tm.time_of_day >= 12600 and t % 40 == 0 then
    tries = tries + 1
    local ok, err = useOn(BX, BY, BZ)
    if tries % 5 == 1 then log("bed click at t=" .. tm.time_of_day .. ": " .. tostring(ok) .. " " .. tostring(err)) end
  end
  if t % 1200 == 0 then log("t=" .. tm.time_of_day .. " hp=" .. s.health .. " food=" .. s.food) end
end)
onHurt(function(amount, source) report("hurt", "took " .. amount .. " from " .. tostring(source)) end)
