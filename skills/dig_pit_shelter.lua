-- Emergency shelter: center on the current block, dig straight down DEPTH (3) blocks, then place dirt/cobble above the head, leaving a sealed 1x1x2 room. Fails on lava/water below. Centering matters: standing even 0.05 over the edge of the dug block keeps the player from dropping. Gotcha: if the player is already overhanging when started (fall stuck) it may time out; nudge with move first.
-- saved 2026-12-11 15:50
-- Dig straight down DEPTH blocks, then seal the hole above the head. Leaves a 1x1x2 sealed room.
-- Centers on the block first (when overhanging an edge by even 0.05 the player will not fall into the hole).
local DEPTH = 3
local s0 = self()
local cx, cz = s0.bx + 0.5, s0.bz + 0.5
local bottom = s0.by - DEPTH
local t = 0
onTick(function()
  t = t + 1
  if t > 600 then move(0,0) fail("timeout") end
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
    if b ~= "air" then equip("stone_pickaxe"); mine(s.bx, s.by - 1, s.bz) end
    return
  end
  if not s.onGround then return end
  if blockAt(s.bx, s.by + 2, s.bz) == "air" then
    local item = count("dirt") > 0 and "dirt" or "cobblestone"
    local ok, err = place(s.bx, s.by + 2, s.bz, item)
    if not ok then fail("seal failed: " .. tostring(err)) end
    return
  end
  done("sealed in at " .. s.bx .. " " .. s.by .. " " .. s.bz)
end)

