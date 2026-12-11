-- Chop logs at roughly the player's height (y-2..y+3) within 24 blocks until WANT logs (edit constant). Mines any blocker named in error coords (leaves, snow, litter — matcher now parses bare 'x, y, z' coords from ANY failure reason, including 'line of sight blocked: the crosshair is on X at x, y, z'), treats a walk 'no path' as OK if the log is now in reach, picks up log drops, skips unreachable logs. Uses wooden_axe if present. Fixed 2026-12-11: previous version's onJobDone regex 'blocked by X at' never matched the real 'line of sight blocked: the crosshair is on X at' error and failed after 12 unparseable errors inside a leaf-dense spruce canopy; the fixed version chopped 4 spruce logs in ~1900 ticks while standing in the canopy.
-- saved 2026-12-11 19:33
-- Chop logs at roughly the player's height (y-2..y+3) within 24 blocks until WANT logs (edit constant). Clears blockers named in any error containing coords (leaves, snow, leaf_litter).
local WANT = 10
local target, clear = nil, nil
local bad = {}
local fails, t = 0, 0
local function key(b) return b.x..","..b.y..","..b.z end
onTick(function()
  t = t + 1
  if count("#logs") >= WANT then done("have " .. count("#logs") .. " logs") end
  if t > 3000 then done("timeout, logs " .. count("#logs")) end
  if fails > 15 then fail("too many failures") end
  if busy() then return end
  local s = self()
  local its = items(6)
  for _, it in ipairs(its) do
    if it.item:find("log") and it.dist > 1.2 then walkTo(it.x, it.y, it.z, 0.5) return end
  end
  if clear then
    local c = clear; clear = nil
    if blockAt(c.x, c.y, c.z) ~= "air" then mine(c.x, c.y, c.z) return end
  end
  if target and blockAt(target.x, target.y, target.z):find("log") then
    if canReach(target.x, target.y, target.z) then
      if count("wooden_axe") > 0 then equip("wooden_axe") end
      local ok, err = mine(target.x, target.y, target.z)
      if not ok then
        local x, y, z = tostring(err):match("(%-?%d+), (%-?%d+), (%-?%d+)")
        if x then clear = {x=tonumber(x), y=tonumber(y), z=tonumber(z)} else bad[key(target)] = true; target = nil; fails = fails + 1 end
      end
    else walkTo(target.x, target.y, target.z, 2.5) end
    return
  end
  target = nil
  local best
  for _, b in ipairs(findBlocks("#logs", 24, 60)) do
    if not bad[key(b)] and b.y <= s.by + 3 and b.y >= s.by - 2 then best = b break end
  end
  if not best then fail("no reachable logs") end
  target = best
end)
onJobDone(function(kind, ok, reason)
  if ok then return end
  reason = tostring(reason)
  local x, y, z = reason:match("(%-?%d+), (%-?%d+), (%-?%d+)")
  if x then clear = {x=tonumber(x), y=tonumber(y), z=tonumber(z)} return end
  if kind == "walk" and target and canReach(target.x, target.y, target.z) then return end
  log(kind .. " failed: " .. reason)
  if target then bad[key(target)] = true end
  target = nil; fails = fails + 1
end)
