-- Hunt passive food animals (cow, pig, sheep, chicken, rabbit) within RADIUS with the stone sword and pick up the raw meat until WANT pieces (edit constants). Repaths every 10 ticks. Worked: 2 sheep -> 4 mutton in 15 s. Needs a stone_sword (falls back to fists if missing).
-- saved 2026-12-11 15:47
-- Hunt passive food animals within RADIUS and pick up the meat until WANT raw meat or none left.
local RADIUS, WANT = 24, 4
local FOOD = {cow=true, pig=true, sheep=true, chicken=true, rabbit=true}
local MEAT = {"beef","porkchop","mutton","chicken","rabbit"}
local t, lastRepath = 0, -100
local function meat() local n=0 for _,m in ipairs(MEAT) do n = n + count(m) end return n end
onTick(function()
  t = t + 1
  if meat() >= WANT then stop() done("meat " .. meat()) end
  if t > 2400 then stop() done("timeout, meat " .. meat()) end
  local its = items(8)
  for _, it in ipairs(its) do
    for _, m in ipairs(MEAT) do
      if it.item == m or it.item == "cooked_" .. m then
        if t - lastRepath > 10 then walkTo(it.x, it.y, it.z, 0.3); lastRepath = t end
        return
      end
    end
  end
  local target
  for _, m in ipairs(mobs(RADIUS, false)) do
    if FOOD[m.type] then target = m break end
  end
  if not target then
    if busy() then return end
    stop() done("no more animals, meat " .. meat())
  end
  if target.in_reach then
    if busy() then stop() end
    if count("stone_sword") > 0 then equip("stone_sword") end
    lookAt(target.x, target.y + 0.5, target.z)
    if attackReady() then attack(target.id) end
  elseif t - lastRepath > 10 then
    walkTo(target.x, target.y, target.z, 2); lastRepath = t
  end
end)

