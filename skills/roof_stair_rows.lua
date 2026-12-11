-- Lay a gable-roof slope of stairs row by row, each stair facing the correct way. Edit the constants: SIDE = "west" or "east", X_EAVE (x of the lowest stair row), Y_EAVE (its y), ROWS (count), Z0..Z1 (row length). It walks onto the row below, stands at the same z as the target (so no neighbouring stair side face is in view) and calls place(), so the stair takes the player's east/west yaw. Rows 2+ need a solid support under or behind each cell: the ring beam on top of the walls for row 2, and a hidden attic fill (dirt layers stepped inward, planks on the gable ends) for rows 3+. Row 1 (eaves) can be placed from the ground below with place() aimed at the ring beam's outer face (worked from 1-2 blocks out). Used on the 7x9 cabin: 72 stairs, all facing correctly, about 400 ticks per slope. Known limit: the gable overhang cells (z outside the walls) have no support, so this skips them.
-- saved 2026-12-11 20:33
-- Gable roof slope, rows 2..ROWS (row 1 = eaves placed separately from the ground).
local SIDE = "west"          -- "west": stairs rise toward +x (player faces east); "east": mirror
local X_EAVE, Y_EAVE = -23, 73
local ROWS = 4
local Z0, Z1 = 15, 23
local dir = (SIDE == "west") and 1 or -1
local rows = {}
for r = 2, ROWS do
  local list = {}
  for z = Z0, Z1 do list[#list+1] = z end
  rows[#rows+1] = {x = X_EAVE + dir * (r - 1), y = Y_EAVE + (r - 1), zs = list}
end
local ri, zi, phase, t, wt = 1, 1, "rows", 0, 0
onTick(function()
  t = t + 1
  for _, m in ipairs(mobs(4, true)) do
    if m.in_reach and attackReady() then equip("#swords"); attack(m.id); return end
  end
  local s = self()
  if s.y < Y_EAVE - 2 then fail("fell off at "..s.x.." "..s.y.." "..s.z) end
  if busy() then return end
  local row = rows[ri]
  if not row then done("rows done") end
  local z = row.zs[zi]
  if not z then ri = ri + 1; zi = 1; phase = "rows"; return end
  if blockAt(row.x, row.y, z):find("stairs") then zi = zi + 1; phase = "rows"; return end
  if phase == "rows" then
    -- stand on the row below, same z, one cell toward the eave
    local ok, e = walkTo(row.x - dir + 0.5, row.y, z + 0.5, 0.15)
    if not ok then log("walk r"..ri.." z"..z.." "..tostring(e)) end
    phase = "look"; wt = 0; return
  elseif phase == "look" then
    equip("#stairs"); lookAt(row.x + 0.5 - dir * 0.2, row.y, z + 0.5); phase = "place"; return
  elseif phase == "place" then
    wt = wt + 1
    if wt == 2 then
      local ok, e = place(row.x, row.y, z, nil)
      log("r"..(ri+1).." z"..z.." "..tostring(ok and "ok" or e).." yaw "..string.format("%.0f", self().yaw))
    end
    if wt > 6 then zi = zi + 1; phase = "rows" end
  end
end)
