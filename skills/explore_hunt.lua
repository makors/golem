-- Explore in 40-block legs (8 directions, 2 legs each) until a food animal (cow/pig/sheep/chicken/rabbit) is within 32, hunt it with the stone sword and pick up the meat, until WANT raw meat (edit constant). Skips animals and drops standing in water; swims up after 2 s in water. Use when hunt_food finds no animals nearby. Worked: 7 mutton + 4 wool in ~3.5 min from a forest start; first run (no water checks) got only 1 chicken in 4 min.
-- saved 2026-12-11 17:02
local WANT = 6
local FOOD = {cow=true, pig=true, sheep=true, chicken=true, rabbit=true}
local MEAT = {"beef","porkchop","mutton","chicken","rabbit"}
local DIRS = {{0,1},{1,0},{0,-1},{-1,0},{1,1},{-1,1},{-1,-1},{1,-1}}
local di, leg = 1, 0
local t, lastRepath, legStart = 0, -100, 0
local wetT = 0
local function meat() local n=0 for _,m in ipairs(MEAT) do n = n + count(m) end return n end
local function wet(x,y,z) local b = blockAt(math.floor(x), math.floor(y), math.floor(z)); return b:find("water") ~= nil end
onTick(function()
  t = t + 1
  local s = self()
  if not s then return end
  if meat() >= WANT then stop() done("meat " .. meat() .. " at " .. s.bx .. " " .. s.by .. " " .. s.bz) end
  if t > 6000 then stop() done("timeout, meat " .. meat()) end
  if s.inWater then
    wetT = wetT + 1
    if wetT > 40 then stop(); look(s.yaw, -45); jump(); move(1,0); return end
  else
    if wetT > 40 then move(0,0) end
    wetT = 0
  end
  for _, it in ipairs(items(8)) do
    for _, m in ipairs(MEAT) do
      if it.item == m and not wet(it.x, it.y, it.z) then
        if t - lastRepath > 10 then walkTo(it.x, it.y, it.z, 0.3); lastRepath = t end
        return
      end
    end
  end
  local target
  for _, m in ipairs(mobs(32, false)) do
    if FOOD[m.type] and not wet(m.x, m.y, m.z) then target = m break end
  end
  if target then
    if target.in_reach then
      if busy() then stop() end
      equip("stone_sword")
      lookAt(target.x, target.y + 0.5, target.z)
      if attackReady() then attack(target.id) end
    elseif t - lastRepath > 10 then
      walkTo(target.x, target.y, target.z, 2); lastRepath = t
    end
    return
  end
  if busy() and t - legStart < 400 then return end
  if t - lastRepath < 10 then return end
  lastRepath = t
  local d = DIRS[di]
  local ok, err = walkTo(s.bx + d[1]*40, s.by, s.bz + d[2]*40, 4)
  legStart = t
  if not ok then log("explore dir " .. di .. " failed: " .. tostring(err)) end
  leg = leg + 1
  if not ok or leg >= 2 then di = di % #DIRS + 1; leg = 0 end
end)
onMobNear(6, function(m) log("hostile near: " .. m.type) end)
onJobDone(function(kind, ok, reason)
  if kind == "walk" and ok then log("leg ended at " .. self().bx .. " " .. self().bz) end
end)
