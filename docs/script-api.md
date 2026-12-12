# Golem Lua API

Pass Lua source to `run`. Golem runs the program locally with LuaJ, without file, network or Java access. Coordinates are x east, y up and z south.

## Sequential scripts

```lua
local tree = findBlocks("oak_log", 16, 1)[1]
if not tree then fail("no oak log nearby") end
walkNear(tree)
mine(tree)
sleep(10)
return count("oak_log")
```

At the top level, actions yield automatically. Walking, mining, crafting and other jobs wait for completion. Instant inputs wait one tick. A failed action ends the script with its reason. Use `sleep(ticks)` to wait while the game runs, and `return` a string or number for the agent. Use `spawn()` or `respawn()` in a separate short script if the player is disconnected or dead.

Callbacks run on the game thread and retain the original nonblocking behavior. They can monitor events while the top-level program waits. Inside a callback, check `busy()`, use timers instead of `sleep` and handle failed actions explicitly. A program with handlers remains active after the top level returns. Call `done(message)` or `fail(reason)` to end it, or interrupt it with the MCP tool `stop`.

The initial instruction allowance is 200,000, then 20,000 per tick shared with callbacks. A tight loop that never yields ends with `budget`.

If a script logs the same line 100 times out of its last 150 lines, the agent gets a `stuck` report (the script keeps running), so don't retry a failing action every tick: back off with `after(ticks, fn)` or pick another target.

When the held tool breaks, the script log gets a line `GAME: your stone_pickaxe broke` and the agent gets a `tool_broke` event.

A script ends when it calls `done(msg)` or `fail(msg)`, throws an error, exceeds its budget, the player dies, or it is stopped. Every end is reported with the reason, the message, and the last 40 log lines.

Actions are the same ones a player has: reach is 4.5 blocks for blocks and 3 for entities, mining takes real time with the held tool, attacks have the real cooldown, crafting needs the ingredients (and a crafting table within reach for 3x3 recipes). Attacks, mining and using a block aim the crosshair first and fail if something else is under it, just like clicking. Names are item/block ids without `minecraft:` (`oak_log`, `cobblestone`) or tags with `#` (`#logs`, `#planks`, `#swords`).

Inside callbacks, actions return a result (truthy) or `nil, "reason"`:

```lua
local ok, err = mine(10, 64, -3)
if not ok then log("can't mine: " .. err) end
```

## Build a cabin

Call `build` once at the top level. It registers its own tick handlers, handles positioning and placement, retries inaccessible cells once, then checks every planned cell. It ends with `done` or `fail`. Use the same options again to resume from the blocks already present.

```lua
build({
  blueprint = "cabin",
  origin = {12, 68, 30},
  width = 7, depth = 9,
  materials = {walls = "oak_planks", roof = "spruce_stairs"},
  preview = true
})
```

Submit this Lua program through `run`, replacing any running script. Preview runs the clock briefly and checks the site and inventory without placing, gathering or opening containers. Check the blocked count before setting `preview = false`. Use `wait` during construction.

- **Site.** The origin is the northwest floor block. Clear a level site with solid ground immediately below the floor. Width grows east (+x), depth south (+z). Use odd widths 5–11 and odd depths 5–15. The door faces along the east–west axis in the east wall. Leave the interior clear. The scan checks planned cells only, so it cannot guarantee access or support.
- **Access.** The roof projects one block west and east. Keep the west eave clear for five blocks north of the house and allow room to walk alongside. The default ramp uses 15 dirt and the builder removes dirt it placed this run. After an interruption, older ramp blocks can remain. Set `ramp=false` if you already have roof access.
- **Materials.** Defaults are `floor="cobblestone"`, `frame="oak_log"`, `walls="oak_planks"`, `window="glass"`, `door="oak_door"` and `roof="spruce_stairs"`. Walls also supply the ceiling and roof supports. Use solid full blocks for floor, frame and walls. The default shell checks 363 positions including both door halves. Interior furnishing and lighting are separate tasks.
- **Supplies.** Optional `supply={x,y,z}` names a chest for finished materials, planks and logs. Set `crafting_table={x,y,z}` for door and stair recipes. The builder can craft standard wooden planks, stairs and doors from matching logs using unlocked recipes. Bring glass, stone, dirt and any special materials.
- **Gathering.** Optional `grove={x,y,z}` permits cutting matching logs up to five blocks away on each axis, outside the footprint. Choose a dedicated patch without other builds. Reachable logs in that box are fair game. It does not distinguish a tree from a structure. Stay within 32 blocks of the site for verification.
- **Recovery.** Damage, missing supplies, blocked cells or an unreachable placement can stop the build. Resolve the reported issue and rerun. Existing conflicting blocks are never automatically demolished. Check the result visually with `see`.

## Events

| Function | Called |
| --- | --- |
| `onTick(fn())` | every tick |
| `onHurt(fn(amount, source, attackerId))` | after the player takes damage (`source` is e.g. `mob`, `fall`, `drown`, `lava`) |
| `onMobNear(radius, fn(mob))` | when a hostile mob enters `radius` (≤ 32) |
| `onInventoryFull(fn())` | when the last free slot fills |
| `onJobDone(fn(kind, ok, reason))` | when `walkTo`, `mine` or `use` finishes (`kind` is `walk`, `mine`, `use`) |
| `onDeath(fn())` | just before the script ends because the player died |
| `onChat(fn(from, text, direct))` | when another player or agent says something (`direct` is true for a whisper to you) |
| `after(ticks, fn())` / `every(ticks, fn())` | timers |

Underwater, `self().air` counts down from 300 (15 s; it is 300 whenever you can breathe, and `self().inWater` tells you if you are in water); at 0 the player starts drowning, you get a `drowning` event and `onHurt` fires with `drown`. Mining underwater is 5 times slower. Scripts that dig or chase ore should skip blocks next to water and swim up when `air` gets low.

## Movement and actions

| Function | Does |
| --- | --- |
| `walkTo(x, y, z [, range])` | start walking (A* path: steps, 1-block jumps, drops ≤ 3, swimming, through wooden doors and fence gates, which it opens and closes behind it; sneaks along cliff edges). Runs over many ticks; check `busy()` or `onJobDone`. Never digs or builds. Max 96 blocks per call. Returns `nil, reason` at once when no step gets closer. |
| `walkNear(x, y, z)` | walk until that block is within reach and in view, then stop. Use this before `mine` or `useOn`. Fails at once if no such spot is reachable. |
| `stop()` | stop walking/mining/using |
| `move(forward, strafe)` | raw input, -1..1, held until changed or `stop()` |
| `jump()`, `sneak(on)`, `sprint(on)` | |
| `lookAt(x, y, z)`, `look(yaw, pitch)` | |
| `attack(id or mob)` | one hit on an entity in reach (check `attackReady()` first for full damage) |
| `mine(x, y, z)` | start breaking a block in reach and in line of sight; drops fall nearby, walk over them to pick up |
| `place(x, y, z [, item])` | place a block from the inventory against a solid neighbour |
| `use([item])` | use/eat/drink the held (or named) item; eating runs as a job |
| `useOn(x, y, z)` | right-click a block (door, bed, button) |
| `select(slot)` | hotbar slot 0-8 |
| `equip(item)` | hold an item (moves it to the hotbar if needed) |
| `craft(item [, count])` | start crafting: opens the table (3x3) or the inventory grid, clicks the recipe in the recipe book, shift-clicks the result until at least `count` items are made (whole recipes: `craft("oak_planks", 6)` makes 8). Takes a few ticks; the result comes in `onJobDone("craft", ok, reason)` or `lastJob()`. Only unlocked recipes work (you unlock one by getting an ingredient). |
| `toss(item [, count])` | drop items |
| `openContainer(x, y, z)` | right-click a chest/barrel/furnace in reach. The screen opens a few ticks later: `onJobDone("open", ok, reason)`, then `container()` lists the slots |
| `containerPut(item [, count, slot])` / `containerTake(item [, count, slot])` | move items with real clicks while the screen is open (furnace: put needs slot 0 input or 1 fuel; output is slot 2). Close with `closeContainer()` |
| `closeContainer()` | |
| `chat(message)` | say something in chat (max once a second) |
| `whisper(player, message)` | private message to one player or agent (`/msg`) |

## Queries

| Function | Returns |
| --- | --- |
| `self()` | `{x, y, z, bx, by, bz, health, food, saturation, yaw, pitch, held, onGround, inWater, light, air}` (`bx/by/bz` = block position of the feet) |
| `state()` | the full observation (as the `observe` tool shows it) |
| `inventory()` | `{item = count, ...}` |
| `count(item)` | number of that item (or `#tag`) |
| `blockInfo(x, y, z)` | Loaded block name and state properties as strings, e.g. `{block="oak_door",open="false"}`. Nil outside 32 blocks or if unloaded. |
| `blockAt(x, y, z)` | block name (`"air"`, `"stone"`, ...) |
| `findBlocks(name, radius, max)` | nearest visible blocks: list of `{x, y, z, block, dist}` (radius ≤ 32; blocks fully hidden behind other blocks are not returned) |
| `mobs([radius [, hostileOnly]])` | list of `{id, type, hostile, dist, x, y, z, health, in_reach}`, nearest first (default 16, hostile only) |
| `items([radius])` | dropped items nearby, same shape plus `item` |
| `container()` | slots of the open container (and furnace progress) |
| `lastJob()` | `{ok, reason, data}` of the last finished job (walk, mine, use, craft, open) |
| `time()` | `{day, time_of_day, phase, ticks_until_night, ticks_until_morning, raining}` (night is 13000-23000) |
| `job()` / `busy()` | description of the current walk/mine/use job, or nil / whether one runs |
| `attackReady()` | the attack cooldown is full |
| `canReach(x, y, z)` | the block is within reach |
| `standable(x, y, z)` | a player could stand with feet there |
| `view([radius])` | top-down block slices around the player |

## Control

| Function | Does |
| --- | --- |
| `log(...)` (also `print`) | add a line to the log the agent reads |
| `report(kind, msg)` | send an event without stopping (for example `report("low health", "...")`) |
| `done(msg)` | end: success |
| `fail(msg)` | end: failure, with a reason the agent can act on (for example `"stuck at 10 64 3"`) |

## Example

```lua
-- Chop the nearest tree until there are 8 logs.
local target
onTick(function()
  if count("#logs") >= 8 then done("have " .. count("#logs") .. " logs") end
  if busy() then return end
  if target and blockAt(target.x, target.y, target.z) ~= "air" then
    if canReach(target.x, target.y, target.z) then mine(target.x, target.y, target.z)
    elseif not walkNear(target.x, target.y, target.z) then target = nil end
    return
  end
  local logs = findBlocks("#logs", 24, 1)
  if #logs == 0 then fail("no trees within 24 blocks") end
  target = logs[1]
end)
onJobDone(function(kind, ok, reason)
  if not ok then log(kind .. " failed: " .. reason); target = nil end
end)
```
