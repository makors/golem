-- Cobblestone farm: tunnel 1x2 in direction DX,DZ (edit) and also mine stone/ore in both side walls (head level first so the feet block is visible), until WANT cobble or LEN blocks. Stops on water/lava next to a target. ~21 cobble per 4 blocks of tunnel in solid stone (~30 s). Fills floor holes with dirt.
-- saved 2026-12-11 18:57
local DX, DZ = -1, 0
local WANT, LEN = 70, 14
local start
local phase = "dig"
local moveTicks, fails = 0, 0
local bad = {}
local function danger(x,y,z)
  for _, d in ipairs({{0,0,0},{1,0,0},{-1,0,0},{0,1,0},{0,0,1},{0,0,-1}}) do
    local b = blockAt(x+d[1], y+d[2], z+d[3])
    if b:find("lava") or b:find("water") then return b end
  end
end
local function isAir(b) return b == "air" or b == "cave_air" end
local last
onTick(function()
  local s = self()
  if not s then return end
  start = start or s
  if count("cobblestone") >= WANT then stop() done("cobblestone " .. count("cobblestone") .. " at " .. s.bx .. " " .. s.by .. " " .. s.bz) end
  if busy() then return end
  if math.abs(s.bx - start.bx) + math.abs(s.bz - start.bz) >= LEN then stop() done("tunnel length reached, cobble " .. count("cobblestone")) end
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
  if fails > 8 then fail("stuck at " .. s.bx .. " " .. s.by .. " " .. s.bz) end
  for _, c in ipairs({{s.bx+DZ, s.by+1, s.bz+DX}, {s.bx+DZ, s.by, s.bz+DX}, {s.bx-DZ, s.by+1, s.bz-DX}, {s.bx-DZ, s.by, s.bz-DX}}) do
    local k = c[1]..","..c[2]..","..c[3]
    local b = blockAt(c[1], c[2], c[3])
    if not bad[k] and (b == "stone" or b:find("ore")) and not danger(c[1], c[2], c[3]) then
      equip("stone_pickaxe"); last = k; local ok = mine(c[1], c[2], c[3]); if ok then return end
      bad[k] = true
    end
  end
  last = nil
  if isAir(blockAt(x, y-1, z)) or blockAt(x,y-1,z):find("water") then
    if count("dirt") > 0 then place(x, y-1, z, "dirt") else place(x, y-1, z, "cobblestone") end
  end
  for _, yy in ipairs({y+1, y}) do
    local b = blockAt(x, yy, z)
    if not isAir(b) and not b:find("water") then
      local dz = danger(x, yy, z)
      if dz then fail("danger " .. dz .. " near " .. x .. " " .. yy .. " " .. z) end
      equip("stone_pickaxe")
      local ok, err = mine(x, yy, z)
      if not ok then fails = fails + 1; log("mine failed " .. tostring(err)) end
      return
    end
  end
  phase = "move"
end)
onHurt(function(a, src) log("hurt "..a.." "..tostring(src)) end)
onJobDone(function(kind, ok, reason) if not ok then if last then bad[last] = true else fails = fails + 1 end; log(kind .. " failed: " .. tostring(reason)) end end)
