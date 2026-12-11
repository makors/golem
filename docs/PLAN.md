# Plan

This is the design for minecraft-agent, written for whoever (human or agent) picks this up with no other context. Nothing here is built yet. When a decision below changes, update this file in the same commit.

## Goal

An agent that plays a normal survival Minecraft Java world for hours without a human, so the user can leave it running and come back to a result: things built, progress made, and a short report of what worked and what did not.

Long-term goal ladder, in order:

1. Survive night 1
2. Stone tools
3. Iron tools
4. A base
5. A farm
6. The Nether
7. The End / Ender Dragon

## Constraints

- **Own server only.** Hypixel and other public servers ban bots. We run a server on this machine ("agency", a NixOS laptop meant for long-running agents).
- **The user owns Minecraft Java Edition.** A server needs no client license, but the user can join the world with their own client to watch.
- **Play by the real rules.** The agent can only do what a player can do: no `/give`, no teleporting, no creative mode in the survival world. Admin commands are for the harness (time control, arena setup), never for the agent's progress.
- **No Mineflayer.** It re-implements the client protocol, so its physics, reach and inventory rules drift from the real game. The agent instead controls a server-side fake player.

## Architecture

```
┌──────────────────────────┐   script + goal    ┌───────────────────────────────────────┐
│ agent/  (LLM loop)       │ ─────────────────▶ │ Fabric server                         │
│ Claude: plans, writes    │                    │  mod/                                 │
│ and fixes scripts        │ ◀───────────────── │   fake player (Carpet-style)          │
│ skills/ library          │  events, log,      │   script sandbox (GraalJS or LuaJ)    │
└──────────────────────────┘  observation,      │   event API, per-tick budget          │
            │                 death replay      │   /tick freeze|step|rate              │
            ▼                                   └───────────────────────────────────────┘
   progress log, report                                   │
                                                          ▼
                                             BlueMap, screenshots, timelapse
```

### Server and fake player

- A Fabric dedicated server on agency.
- The agent's body is a server-side fake player: a `ServerPlayerEntity` with no network client, the same technique as Carpet's `/player` command (`EntityPlayerMPFake`). It goes through the server's own movement, collision, reach, mining speed, damage and inventory code, so whatever works for it works for a real player.
- Either depend on Carpet and drive its fake player, or copy the technique into our own mod. Start with whichever is faster to get moving; see open questions.

### Time control

- `/tick freeze`, `/tick step <n>`, `/tick rate <r>` (vanilla since Java 1.20.3).
- The world runs at normal speed while a script is in control. It freezes only while the LLM is deciding, so a slow model call never gets the agent killed.
- `/tick rate` above 20 can speed up boring stretches (waiting for crops, smelting) if the server keeps up.

### Two layers

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | Claude, in `agent/` | Seconds to minutes per decision; game frozen meanwhile | Chooses the next goal, writes or picks a script, reads results, fixes scripts, maintains the skill library and the progress log |
| Scripts | Sandboxed code inside `mod/` | Every tick, 20/s | Moment-to-moment play: walking, looking, mining, fighting, placing, eating; reports back when done or in trouble |

The LLM never acts tick by tick. It writes a program, the program plays, and the LLM reads what happened.

## Script API (sketch)

Language is open (GraalJS or LuaJ). JS-flavored sketch:

```js
// Events
onTick(() => { ... })                    // every tick
onHurt((source, amount) => { ... })
onMobNear(radius, mob => { ... })        // fires when a mob enters radius
onInventoryFull(() => { ... })
onDeath(() => { ... })                   // last chance to log before the run ends

// Actions: only things a player can do, at player speed
moveTo(x, y, z)          // pathfinding toward a point; one step per tick
move(forward, strafe)    // raw input
jump(); sneak(on); sprint(on)
lookAt(x, y, z)
attack(entity)           // respects reach and attack cooldown
mine(x, y, z)            // holds left click until broken; real break time
place(x, y, z, face)     // from the held item
useItem()                // eat, drink, bow, bucket...
select(slot)
craft(recipeId, count)   // needs a crafting table in reach for 3x3 recipes

// Queries
self()            // position, health, food, xp, held item, effects
inventory()
blockAt(x, y, z)
nearbyEntities(r)
time()            // day time, so a script can head home at dusk

// Control
report(kind, msg)  // "done", "stuck", "low health", or anything else
log(msg)           // goes into the short log sent back to the LLM
stop()
```

Sandbox rules:

- No file, network, thread or Java class access. Only the API above.
- An instruction budget per tick. A script that exceeds it, loops forever or throws is stopped by the mod, and the error (with line number) goes back to the LLM.
- One script controls the player at a time. Scripts can call skills from the library.

## Feedback loop

1. **Observe.** The mod gives the LLM an observation: position, health, food, inventory, time of day, nearby blocks and entities, the current goal, recent events. The format is open (see below); it must be compact and text-first.
2. **Plan.** The world freezes. The LLM picks the next sub-goal on the ladder and writes a new script or chooses one from `skills/`.
3. **Run.** The world unfreezes and the script runs until it reports, errors, dies, or hits a time limit.
4. **Report.** The mod sends back an event (`done`, `stuck`, `low health`, `died`, `error at line N`), the script's log, and for a death, a replay of the last few seconds (positions, health, attackers, actions per tick).
5. **Fix or keep.** The LLM reads the result. A failed script gets a new version. A script that keeps working goes into `skills/` with a note on what it does and when it failed before (`fight_zombie`, `strip_mine`, `wheat_farm`). Skills improve over time; old versions are kept so regressions can be seen.

### Arena

A separate test world (or a far-away walled area) where the harness spawns mobs and the agent tests a combat script before trusting it in the real world. Admin commands are allowed here, since nothing done in the arena counts as progress.

### Coming back

What the user sees after hours away:

- **BlueMap**: a 3D web map of the world, served locally.
- **Screenshots and a timelapse**: periodic captures (from BlueMap renders or a spectator client).
- **Progress log**: one line per significant event, in `agent/` output.
- **Report**: short, plain text. What it built, what failed, what it learned, which skills changed.

## Build order

Each step has a "done" test. Do not start a step before the previous one is done.

### 1. Fabric server + fake player + `/tick`

- Java and a Fabric server running on agency, set up the NixOS way (see `/etc/nixos/AGENTS.md` before changing the system).
- A fake player can be spawned and moved, from the server console.
- `/tick freeze`, `/tick step` and `/tick rate` work.

**Done when:** from a shell script, you can start the server, spawn the fake player, make it walk ten blocks and break a block, freeze the world, step 20 ticks, and the user can join with their own client and watch it happen.

### 2. Mod with script sandbox and a small event API

- A Fabric mod in `mod/` that loads a script, runs it every tick in the sandbox, and exposes a first slice of the API: `onTick`, `onHurt`, `onMobNear`, `moveTo`, `lookAt`, `attack`, `mine`, `self`, `report`, `log`.
- Per-tick instruction budget; bad scripts are stopped and their error reported.
- A way for an outside process to send a script and receive events (socket, HTTP, or files; pick the simplest).

**Done when:** a hand-written script makes the fake player find and kill a zombie, and reports `done`; a script with an infinite loop is stopped without hurting the server and reports `error at line N`.

### 3. LLM loop: one script, run, read, fix

- `agent/` sends an observation and a goal to Claude, gets a script back, runs it, reads the result, and asks for a fix when it fails.
- First goal: "kill zombies and survive the night."

**Done when:** starting from a fresh spawn at dusk, the loop runs unattended until morning, and the agent is alive at sunrise, or the log shows it died, read the replay, and wrote a changed script for the next night.

### After that

Skill library, arena, death replays, BlueMap, timelapse, report, then climb the goal ladder.

## Decisions (made while building)

- **Minecraft 1.21.11, Fabric 0.20.1, Carpet 1.4.194, Fabric API 0.141.7, BlueMap 5.16.** 26.x existed, but 1.21.11 is the last version with Mojang mappings in Loom's usual setup and has matching builds of every mod we use. Pinned with checksums in `server/versions.env`.
- **LuaJ, not GraalJS.** LuaJ is one 1 MB pure-Java jar that loads cleanly inside Fabric's class loader; GraalJS is ~30 MB of polyglot jars with class-loader and native-image concerns. LuaJ gives an exact instruction budget through its debug hook (we count every 100 instructions and throw a `java.lang.Error`, which `pcall` cannot catch), and its sandbox is just "don't load io/os/luajava, remove load/require/debug". Claude writes Lua well. Coroutines are not offered (LuaJ runs them on Java threads, and Minecraft code must stay on the server thread), so scripts are event handlers with state in variables.
- **Carpet's fake player** (`EntityPlayerMPFake`) is the body; its action pack does look/move/jump. Mining, attacking, placing, using and crafting are implemented in our mod on top of the real `ServerPlayerGameMode`/`Player` methods, with reach and line-of-sight checks, so the server's own rules apply.
- **One controller at a time** (`none` / `script` / `manual`). Manual actions are rejected unless Claude called `take_control`; taking control pauses (or stops) the script; `release_control` resumes it. Starting a script ends manual control.
- **Time:** the world is frozen whenever nobody controls the player, runs in real time while a script runs, and in manual control is frozen and stepped per action (`frozen_step`, default) or keeps running (`realtime`).
- **Claude Code is the client.** The interface is an MCP server (`./mca mcp`, Python, `mcp` SDK 2.x) that talks to the mod's HTTP bridge on 127.0.0.1:25580. No API key needed beyond the user's Claude Code login. `./mca play` runs Claude Code headless (`claude -p ... --continue`) in a user service for unattended runs.
- **Arena:** a sealed, lit stone room at x=30000 z=30000 in the same world, with a separate test fake player; the main player is made invulnerable while the arena runs because the world has to run too.
- **Observation:** JSON state (position, vitals, time, inventory, mobs, visible block types with counts and nearest positions) plus a top-down ASCII map on request. Only blocks with an exposed face are reported (no x-ray).

## Open questions

- Memory per script: the instruction budget stops runaway loops, but a script can still allocate a lot of memory within its budget. `string.rep` is capped; large tables are not.
- Hostile-mob perception ignores line of sight (a player would hear them, mostly).
- Better building tools (place a list of blocks) would help shelters.
