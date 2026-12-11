-- Emergency shelter: center on the current block, dig straight down DEPTH (3) blocks, then seal the hole above the head with dirt, cobble or oak_planks, leaving a sealed 1x1x2 room. Uses stone_pickaxe, else wooden_pickaxe. Fails on lava/water below. Worked at dusk with only a wooden pickaxe and planks: sealed in 78 ticks (the dug dirt becomes the roof). Gotcha: if the player is already overhanging an edge when started it may time out; nudge with move first.
-- saved 2026-12-11 16:58
local DEPTH = 3
local s0 = self()
local cx, cz = s0.bx + 0.5, s0.bz + 0.5
local bottom = s0.by - DEPTH
local t = 0
onTick(function()
  t = t + 1
  if t > 900 then move(0,0) fail("timeout") end
  if busy() then return end
  local s = self()
  local dx, dz = cx - s.x, cz - s.z
  if s.by > bottom and (math.abs(dx) > 0.08 or math.abs(dz) > 0.08) then
    lookAt(cx + dx * 10, s.y + 1.6, cz + dz * 10); move(0.3, 0) return
  end
  move(0, 0)
  if s.by > bottom then
    local b = blockAt(s.bx, s.by - 1, s.bz)
    if b:find("lava") or b:find("water") then fail("danger below: " .. b) end
    if b ~= "air" then
      if count("stone_pickaxe") > 0 then equip("stone_pickaxe") else equip("wooden_pickaxe") end
      mine(s.bx, s.by - 1, s.bz)
    end
    return
  end
  if not s.onGround then return end
  if blockAt(s.bx, s.by + 2, s.bz) == "air" then
    local item = "oak_planks"
    if count("dirt") > 0 then item = "dirt" elseif count("cobblestone") > 0 then item = "cobblestone" end
    local ok, err = place(s.bx, s.by + 2, s.bz, item)
    if not ok then fail("seal failed: " .. tostring(err)) end
    return
  end
  done("sealed in at " .. s.bx .. " " .. s.by .. " " .. s.bz)
end)
