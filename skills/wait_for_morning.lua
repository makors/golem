-- Sit in a shelter until morning (time_of_day >= 23000 or the day counter increments). Hits hostile mobs that come into reach with the stone sword, eats cooked food when food < 14, logs hp/food every minute and reports hurt events. Takes ~9 real minutes from dusk; run with wait_seconds=600.
-- saved 2026-12-11 16:00
-- Stay put in a shelter until morning (time_of_day >= 23000 or a new day). Hits hostile mobs that get in reach, eats when hungry.
local startDay = time().day
local t = 0
onTick(function()
  t = t + 1
  local tm = time()
  if tm.day > startDay or tm.time_of_day >= 23000 then done("morning: day " .. tm.day .. " t=" .. tm.time_of_day) end
  local s = self()
  if s.food < 14 and not busy() then
    for _, f in ipairs({"cooked_porkchop", "cooked_mutton", "cooked_beef"}) do
      if count(f) > 0 then use(f) return end
    end
  end
  local m = mobs(4, true)[1]
  if m and m.in_reach and attackReady() then
    equip("stone_sword"); lookAt(m.x, m.y + 1, m.z); attack(m.id)
  end
  if t % 1200 == 0 then log("t=" .. tm.time_of_day .. " hp=" .. s.health .. " food=" .. s.food) end
end)
onHurt(function(amount, source) report("hurt", "took " .. amount .. " from " .. tostring(source)) end)

