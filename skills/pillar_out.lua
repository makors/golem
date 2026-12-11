-- Climb straight up out of a pit or underground room: mines blocks above the head with the stone pickaxe, jumps and places dirt below until 4 blocks of air are above and the player is >= 3 blocks above the start. Needs dirt. Worked: from y62 to the surface (y67) in 134 ticks.
-- saved 2026-12-11 16:59
-- Climb straight up out of a pit: mine blocks above the head, jump and place dirt below until the sky is open.
local t, startY = 0, nil
onTick(function()
  t = t + 1
  if t > 600 then fail("timeout") end
  local s = self()
  if not s then return end
  startY = startY or s.by
  if busy() then return end
  local open = true
  for y = s.by + 1, s.by + 4 do if blockAt(s.bx, y, s.bz) ~= "air" then open = false end end
  if open and blockAt(s.bx, s.by - 1, s.bz) ~= "air" and s.by >= startY + 3 then done("out at " .. s.bx .. " " .. s.by .. " " .. s.bz) end
  if blockAt(s.bx, s.by + 2, s.bz) ~= "air" then
    if count("stone_pickaxe") > 0 then equip("stone_pickaxe") else equip("wooden_pickaxe") end
    mine(s.bx, s.by + 2, s.bz) return
  end
  if s.onGround then jump() return end
  if blockAt(s.bx, s.by - 1, s.bz) == "air" and s.y - math.floor(s.y) > 0.15 then
    place(s.bx, s.by - 1, s.bz, "dirt")
  end
end)
