-- Mine visible surface stone (findBlocks 'stone' r24, y >= feet-3) with the best pickaxe until WANT cobblestone (edit constant); clears blocks named in 'line of sight blocked' errors, picks up drops, skips unreachable. 24 cobble in ~48 s with a wooden pickaxe on a stony hillside.
-- saved 2026-12-11 16:38
local WANT = 24
local target, clear = nil, nil
local bad = {}
local fails, t = 0, 0
local function key(b) return b.x..","..b.y..","..b.z end
onTick(function()
  t = t + 1
  if count("cobblestone") >= WANT then stop() done("have " .. count("cobblestone") .. " cobblestone") end
  if t > 4000 then done("timeout, cobble " .. count("cobblestone")) end
  if fails > 15 then fail("too many failures") end
  if busy() then return end
  local s = self()
  for _, it in ipairs(items(6)) do
    if (it.item == "cobblestone" or it.item:find("raw_") ) and it.dist > 1.0 then walkTo(it.x, it.y, it.z, 0.5) return end
  end
  if clear then
    local c = clear; clear = nil
    if blockAt(c.x, c.y, c.z) ~= "air" then equip("wooden_pickaxe"); mine(c.x, c.y, c.z) return end
  end
  if target and blockAt(target.x, target.y, target.z) == "stone" then
    if canReach(target.x, target.y, target.z) then
      if count("stone_pickaxe") > 0 then equip("stone_pickaxe") else equip("wooden_pickaxe") end
      local ok, err = mine(target.x, target.y, target.z)
      if not ok then
        local x, y, z = tostring(err):match("at (%-?%d+), (%-?%d+), (%-?%d+)")
        if x then clear = {x=tonumber(x), y=tonumber(y), z=tonumber(z)} else bad[key(target)] = true; target = nil; fails = fails + 1 end
      end
    else
      local ok, err = walkNear(target.x, target.y, target.z)
      if not ok then bad[key(target)] = true; target = nil end
    end
    return
  end
  target = nil
  for _, b in ipairs(findBlocks("stone", 24, 80)) do
    if not bad[key(b)] and b.y >= s.by - 3 then target = b break end
  end
  if not target then fail("no reachable stone") end
end)
onJobDone(function(kind, ok, reason)
  if ok then return end
  reason = tostring(reason)
  local x, y, z = reason:match("blocked by [%w_]+ at (%-?%d+), (%-?%d+), (%-?%d+)")
  if x then clear = {x=tonumber(x), y=tonumber(y), z=tonumber(z)} return end
  if kind == "walk" and target and canReach(target.x, target.y, target.z) then return end
  log(kind .. " failed: " .. reason)
  if target then bad[key(target)] = true end
  target = nil; fails = fails + 1
end)
