-- Generic block-list builder. Edit the PLAN section (add(x,y,z,item,alt) calls; FY = foundation y gets dirt filled below). For each block: skips if already right, mines what's in the way, walks to one of ~20 candidate stand spots around the target until place() succeeds, mines soft blockers (leaves/rose bush/grass) named in line-of-sight errors, retries skipped blocks once at the end, hits hostile mobs in reach. Built a 7x9 cabin foundation (63) + 3-high walls (~80) in ~6 min, at night, zero skips. Order the list bottom-up and far-to-near. Clear trees/leaves around the site first (clear_box).
-- saved 2026-12-11 19:18
-- ===== PLAN (edit) =====
local X0, X1, Z0, Z1, FY = -22, -16, 15, 23, 69
local L = {}
local function add(x,y,z,item,alt) L[#L+1] = {x=x,y=y,z=z,item=item,alt=alt} end
for z = Z1, Z0, -1 do for x = X0, X1 do add(x, FY, z, "cobblestone", "andesite") end end
local function isCorner(x,z) return (x==X0 or x==X1) and (z==Z0 or z==Z1) end
local windows = {["-19,15"]=true, ["-19,23"]=true, ["-22,17"]=true, ["-22,21"]=true, ["-16,17"]=true, ["-16,21"]=true}
for y = FY+1, FY+3 do
  for x = X0, X1 do for z = Z0, Z1 do
    if x==X0 or x==X1 or z==Z0 or z==Z1 then
      local k = x..","..z
      if isCorner(x,z) then add(x,y,z,"oak_log")
      elseif x==X1 and z==19 and y <= FY+2 then
      elseif windows[k] and y == FY+2 then
      else add(x,y,z,"oak_planks") end
    end
  end end
end
-- ===== generic builder =====
local REPL = {air=true, cave_air=true, short_grass=true, leaf_litter=true, tall_grass=true, fern=true}
local SOFT = function(n) return n:find("leaves") or n == "rose_bush" or n == "short_grass" or n == "tall_grass" or n == "leaf_litter" end
local CAND = {{0,-2},{-2,0},{2,0},{0,2},{-2,-1},{2,-1},{-2,1},{2,1},{-1,-2},{1,-2},{-1,2},{1,2},{0,-3},{-3,0},{3,0},{0,3},{-2,-2},{2,-2},{-2,2},{2,2}}
local i, t, waitT, ci = 1, 0, 0, 0
local skipped, mode = {}, nil
local jobFailed, blocker = false, nil
local function nextBlock() i = i + 1; ci = 0 end
local function skip(b, why) log("skip "..b.x.." "..b.y.." "..b.z.." "..tostring(why)); skipped[#skipped+1] = b; nextBlock() end
local function feetAt(x, z) for fy = 73, 67, -1 do if standable(x, fy, z) then return fy end end end
local function gotoCandidate(b)
  while true do
    ci = ci + 1
    local c = CAND[ci]
    if not c then return false end
    local cx, cz = b.x + c[1], b.z + c[2]
    local fy = feetAt(cx, cz)
    if fy and math.abs(fy - b.y) <= 4 then
      if walkTo(cx + 0.5, fy, cz + 0.5, 0.4) then return true end
    end
  end
end
local function errBlocker(err)
  local x,y,z = tostring(err):match("at (%-?%d+), (%-?%d+), (%-?%d+)")
  if x then x,y,z = tonumber(x),tonumber(y),tonumber(z); if SOFT(blockAt(x,y,z)) then return {x,y,z} end end
end
local function onFail(b, err)
  local bl = errBlocker(err)
  if bl then blocker = bl return end
  if not gotoCandidate(b) then skip(b, err) end
end
onTick(function()
  t = t + 1
  for _, m in ipairs(mobs(4, true)) do
    if m.in_reach and attackReady() then if count("stone_sword")>0 then equip("stone_sword") else equip("stone_axe") end; attack(m.id); return end
  end
  if busy() then return end
  if waitT > 0 then waitT = waitT - 1 return end
  local b = L[i]
  if not b then
    if #skipped > 0 and not mode then L = skipped; skipped = {}; i = 1; ci = 0; mode = "retry"; log("retrying "..#L) return end
    done("built; skipped "..#skipped) return
  end
  if blocker then local bl = blocker; blocker = nil; equip("stone_axe"); mine(bl[1],bl[2],bl[3]); return end
  if jobFailed then local e = jobFailed; jobFailed = false; onFail(b, e) return end
  local cur = blockAt(b.x, b.y, b.z)
  if cur == b.item or (b.alt and cur == b.alt) then nextBlock() return end
  local s = self()
  if s.bx == b.x and s.bz == b.z and (s.by == b.y or s.by + 1 == b.y) then
    if not gotoCandidate(b) then skip(b, "standing in it") end
    return
  end
  if not canReach(b.x, b.y, b.z) then
    if not gotoCandidate(b) then skip(b, "unreachable") end
    return
  end
  if not REPL[cur] then
    if cur:find("log") or cur:find("plank") or cur == "crafting_table" or SOFT(cur) then equip("stone_axe") elseif cur:find("dirt") or cur:find("grass") then equip("stone_shovel") else equip("stone_pickaxe") end
    local ok, err = mine(b.x,b.y,b.z)
    if not ok then onFail(b, err) end
    return
  end
  if b.y == FY and REPL[blockAt(b.x, b.y-1, b.z)] then
    local ok, err = place(b.x,b.y-1,b.z,"dirt")
    if not ok then onFail(b, err) end
    waitT = 2; return
  end
  local item = b.item
  if count(item) == 0 then if b.alt and count(b.alt) > 0 then item = b.alt else fail("out of "..item.." at #"..i) end end
  local ok, err = place(b.x,b.y,b.z,item)
  if ok then nextBlock(); waitT = 1 else onFail(b, err); waitT = 2 end
end)
onJobDone(function(kind, ok, reason) if not ok and kind ~= "walk" then jobFailed = tostring(reason); log(kind.." "..tostring(reason)) end end)
onHurt(function(a, src) log("hurt "..a.." "..tostring(src)) end)
