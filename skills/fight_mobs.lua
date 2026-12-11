-- fight_mobs: fight every hostile mob within 16 blocks, then report done.
-- Uses only player actions: walk toward the target, attack when the cooldown is ready.
local target = nil
local idle = 0
equip_ok = equip("#swords") or equip("#axes")

onTick(function()
  if target == nil or target.health == nil then
    local ms = mobs(16, true)
    if #ms == 0 then
      idle = idle + 1
      if idle > 40 then done("no hostile mobs left") end
      return
    end
    idle = 0
    target = ms[1]
  end
  -- refresh the target's info
  local found = nil
  for _, m in ipairs(mobs(20, true)) do if m.id == target.id then found = m end end
  if not found then target = nil; return end
  target = found
  if found.in_reach then
    stop()
    lookAt(found.x, found.y + 1, found.z)
    if attackReady() then
      local r, err = attack(found.id)
      if r then log("hit " .. found.type .. " hp=" .. tostring(r.target_health)) end
    end
  elseif not busy() then
    walkTo(found.x, found.y, found.z, 2)
  end
end)

onHurt(function(amount, source)
  log("hurt " .. amount .. " by " .. source .. ", health " .. self().health)
  if self().health < 6 then report("low health", "health " .. self().health) end
end)
