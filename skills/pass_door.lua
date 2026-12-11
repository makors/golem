-- Go in or out through a 1-wide door the pathfinder can't route through. Edit DX, DY, DZ (door block, lower half), AXIS_Z (the z line to steer along, offset about 0.45 from the door's hinge side so the open panel doesn't catch the hitbox; 19.45 for the cabin door at -16,70,19), and DIR = "in" (walk west) or "out" (walk east). It opens the door, steers with raw move() while correcting yaw toward the z line, jumps the 1-block step, and closes the door behind you. Used at the cabin door; finishes in about 30 ticks. Don't call useOn every tick: that toggles the door shut again.
-- saved 2026-12-11 20:33
local DX, DY, DZ = -16, 70, 19
local AXIS_Z = 19.45
local DIR = "in"                    -- "in" = walk west into the cabin, "out" = east
local INSIDE_X, OUTSIDE_X = -17.3, -13.8
local t, phase = 0, "approach"
onTick(function()
  t = t + 1
  local s = self()
  if t > 300 then move(0,0); fail("timeout "..phase.." "..s.x.." "..s.z) end
  if phase == "approach" then
    if busy() then return end
    if DIR == "in" then walkTo(DX + 1.5, DY - 1, AXIS_Z, 0.25) else walkTo(DX - 1.5, DY, AXIS_Z, 0.15) end
    phase = "open"; return
  elseif phase == "open" then
    if busy() then return end
    useOn(DX, DY, DZ); phase = "go"; return
  elseif phase == "go" then
    local doneX = (DIR == "in") and (s.x < INSIDE_X and s.y >= DY) or (DIR == "out" and s.x > OUTSIDE_X)
    if doneX then move(0,0); useOn(DX, DY, DZ); done("through door at "..s.x.." "..s.y.." "..s.z) end
    local base = (DIR == "in") and 90 or -90
    local corr = (DIR == "in") and (s.z - AXIS_Z) * 60 or -(s.z - AXIS_Z) * 60
    look(base + corr, 0); move(1, 0)
    if DIR == "in" and s.onGround and s.x > DX - 0.2 and s.y < DY then jump() end
    if t % 80 == 79 then useOn(DX, DY, DZ) end
  end
end)
