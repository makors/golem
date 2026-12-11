-- Mine a straight 1x2 tunnel at the current level in direction DX,DZ (edit constants) until WANT cobblestone or LEN blocks. Uses move() not walkTo. Fills floor holes with dirt/cobble, fails near lava/water, prefers stone_pickaxe. Start position is read lazily on the first tick (self() can be nil at top level right after a reconnect). Works as night-time stone gathering from inside a sealed shelter: 9 blocks -> 8 cobble in ~20 s; wall the tunnel mouth off with 2 dirt afterwards.
-- saved 2026-12-11 16:58
local DX, DZ = 1, 0
local WANT, LEN = 16, 9
local start
local phase = "dig"
local moveTicks = 0
local fails = 0
local function danger(x,y,z)
  for _, d in ipairs({{0,0,0},{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) do
    local b = blockAt(x+d[1], y+d[2], z+d[3])
    if b:find("lava") or b:find("water") then return b end
  end
end
onTick(function()
  local s = self()
  if not s then return end
  start = start or s
  if count("cobblestone") >= WANT then stop() done("cobblestone " .. count("cobblestone") .. " at " .. s.bx .. " " .. s.by .. " " .. s.bz) end
  if math.abs(s.bx - start.bx) + math.abs(s.bz - start.bz) >= LEN then stop() done("tunnel length reached, cobble " .. count("cobblestone")) end
  if busy() then return end
  local x, y, z = s.bx + DX, s.by, s.bz + DZ
  if phase == "move" then
    moveTicks = moveTicks + 1
    if (s.bx == x - DX and s.bz == z - DZ) and moveTicks < 30 then
      lookAt(s.bx + DX*2 + 0.5, s.y + 1.6, s.bz + DZ*2 + 0.5); move(1, 0) return
    end
    if moveTicks >= 30 then fails = fails + 1 end
    move(0,0); phase = "dig"; moveTicks = 0
    return
  end
  if fails > 5 then fail("stuck at " .. s.bx .. " " .. s.by .. " " .. s.bz) end
  if blockAt(x, y-1, z) == "air" then
    if count("dirt") > 0 then place(x, y-1, z, "dirt") else place(x, y-1, z, "cobblestone") end
  end
  for _, yy in ipairs({y+1, y}) do
    local b = blockAt(x, yy, z)
    if b ~= "air" and b ~= "cave_air" then
      local dz = danger(x, yy, z)
      if dz then fail("danger " .. dz .. " near " .. x .. " " .. yy .. " " .. z) end
      if count("stone_pickaxe") > 0 then equip("stone_pickaxe") else equip("wooden_pickaxe") end
      local ok, err = mine(x, yy, z)
      if not ok then fails = fails + 1; log("mine failed " .. tostring(err)) end
      return
    end
  end
  phase = "move"
end)
onMobNear(4, function(m) log("mob near: " .. m.type) end)
onJobDone(function(kind, ok, reason) if not ok then fails = fails + 1; log(kind .. " failed: " .. tostring(reason)) end end)
