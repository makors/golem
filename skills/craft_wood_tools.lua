-- From >=5 logs: craft 16 planks, crafting table (placed next to the player), sticks, wooden pickaxe and wooden axe. Sequential craft-step pattern (steps list + onJobDone craft) reusable for any craft chain. Worked in 52 ticks on a fresh start.
-- saved 2026-12-11 18:51
local steps = {
 {"craft","oak_planks",16},
 {"craft","crafting_table",1},
 {"place_table"},
 {"craft","stick",8},
 {"craft","wooden_pickaxe",1},
 {"craft","wooden_axe",1},
}
local i, waiting, wt = 1, false, 0
onTick(function()
  if waiting then wt = wt + 1; if wt > 100 then fail("craft timeout at step "..i) end return end
  local st = steps[i]
  if not st then done("crafted") return end
  if st[1] == "craft" then
    local ok, err = craft(st[2], st[3])
    if not ok then fail("craft "..st[2].." failed: "..tostring(err)) end
    waiting = true; wt = 0
  else
    local s = self()
    local spots = {{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,-1}}
    for _, d in ipairs(spots) do
      local x, z = s.bx + d[1], s.bz + d[2]
      local b = blockAt(x, s.by, z)
      if b == "air" or b == "leaf_litter" or b == "short_grass" then
        local ok, err = place(x, s.by, z, "crafting_table")
        if ok then log("table at "..x.." "..s.by.." "..z); i = i + 1; return end
        log("place fail "..tostring(err))
      end
    end
    fail("could not place table")
  end
end)
onJobDone(function(kind, ok, reason)
  if kind == "craft" then
    waiting = false
    if not ok then fail("craft failed step "..i..": "..tostring(reason)) end
    log("ok "..steps[i][2]); i = i + 1
  end
end)
