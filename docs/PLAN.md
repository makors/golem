# Golem design notes

The design of Golem, for whoever (human or agent) picks this up with no other context. When a decision here changes, update this file in the same commit.

## Goal

An agent that plays a normal survival Minecraft Java world for hours without a human, so the user can leave it running and come back to a result: things built, progress made, and a short report of what worked and what did not.

Goal ladder: survive night 1, stone tools, iron tools, a base, a farm, the Nether, the End.

North star: a speedrun. Once it can beat the game at all, the measure becomes game ticks from spawn to the dragon kill (in-game time: the world is frozen while Claude thinks, the same way paused time doesn't count in IGT-timed runs), reported with real hours, pauses and cost. Planning is Claude's job (routes, when to enter the Nether); execution is the Lua skills' job (portal builds, blaze and dragon fights at full game speed), so getting faster means sharper skills. Next to build: splits from advancements (Stone Age, Acquire Hardware, We Need to Go Deeper, A Terrible Fortress, Into Fire, Eye Spy, The End?, Free the End) recorded as game ticks per run, shown in `./mca report` next to the best run, so Claude can see which skill costs the most time. Practice on a set seed first, then random seeds.

## Constraints

- **Own server only.** Public servers ban bots. The server runs on this machine, bound to 127.0.0.1.
- **The body is a real Minecraft Java client.** The agent sees the client's first-person view and acts with what a player has: movement keys, mouse look, left and right click on whatever is under the crosshair, hotbar keys, clicks in inventory, crafting and container screens, chat.
- **Play by the real rules.** No `/give`, no teleporting, no creative. Admin power is only for the harness (time control, the arena), never for progress.
- **No Mineflayer.** It re-implements the client protocol, so physics, reach and inventory rules drift from the real game. We run the real client instead.
- **Accounts.** Development and the default setup use an offline-mode server on localhost with an offline client (no Microsoft login, no credentials anywhere). Logging the client in with the user's Microsoft account (online mode) is possible with portablemc's `--auth`, but only with the user's explicit go-ahead; it is not wired into `./mca` yet.

## Architecture

```
Claude Code ──MCP (stdio)──▶ ./mca mcp  (agent/, Python)
                                │  HTTP 127.0.0.1:25581            HTTP 127.0.0.1:25580
                                ▼                                    ▼
          ┌────────────────────────────────────┐   game   ┌──────────────────────────────────┐
          │ Minecraft client (Fabric 1.21.11)  │ protocol │ Fabric server (offline, local)   │
          │  under Xvfb, launched by portablemc│ ───────▶ │  mod (server side):              │
          │  mod (client side):                │          │   time control for the agent's   │
          │   ClientBot: keys, mouse, clicks   │ ◀─────── │   player (freeze/step packets)   │
          │   Lua scripts, jobs, pathfinder    │          │   arena tests with a fake player │
          │   frames (/frame), timelapse       │          │  Carpet (fake player), BlueMap   │
          └────────────────────────────────────┘          └──────────────────────────────────┘
                     │                                                 │
            run/agent-logs (progress), run/frames            BlueMap http://localhost:8100
```

One mod jar (`mod/`) runs on both sides. Shared code: the `Bot` base (who controls the body, the running script, jobs, replay buffer), the Lua sandbox, the pathfinder, observation. `ClientBot` is the real body. `FakeBot` (a Carpet fake player) is kept only for arena tests: no rendering, fast, away from the real world. `MCA_BODY=fake` on the server still runs a fake-player body without a client, for headless experiments.

### The body: how actions map to the client

| Action | What the client does |
| --- | --- |
| walk, move, jump, sneak, sprint | `AgentInput` replaces `KeyboardInput` on the local player, so movement is real client input and real client physics |
| look | sets yaw/pitch like the mouse does |
| attack | aims at the entity, re-picks the crosshair, `MultiPlayerGameMode.attack` only if the crosshair is on that entity |
| mine | crosshair on the block, `startDestroyBlock` then `continueDestroyBlock` every tick (holding left click) |
| place, use on block | crosshair on the face, `useItemOn` with that hit (right click) |
| use item (eat) | `useItem` and hold right click until done (a mixin keeps vanilla from releasing it, since no key is physically down) |
| craft | open the crafting table (or use the inventory grid), click the recipe in the recipe book (`handlePlaceRecipe`), shift-click the result |
| containers | right-click to open, then real slot clicks: shift-click, or pick up and place one at a time for exact counts |
| select, equip, drop | hotbar key; swap into the hotbar like pressing a number key over the item; throw from the slot |
| chat | `sendChat` |

### Time control

`/tick freeze` stops the world but not players: a frozen client would keep walking and sending moves. The design:

- The client mod asks the server mod to freeze, unfreeze or step with a small custom packet (`minecraft-agent:time`). The server only accepts it from the agent's own player, so the agent needs no op rights and no commands.
- The client holds its own player whenever the world is frozen and not stepping (a mixin cancels `LocalPlayer.tick`): no movement, no input, no packets.
- A step of N ticks: the server runs N ticks and tells the client; the client's tick-rate manager counts the same N, and the player ticks exactly while it does. So stepping moves the world and the player together.
- Policy: frozen while nobody controls the player (the model is thinking), running while a script runs, and in manual control either frozen and stepped per action (`frozen_step`, default) or running (`realtime`).

Limits (measured or known):
- Server and client are not in lock-step within a step. Both run at 20 ticks/s, the client starts its N ticks when the server's step message arrives (same machine, a few ms), so the player and the mobs can be off by about a tick. Nothing in testing depended on that.
- Rendering does not freeze: the frozen frame keeps being drawn (it just does not change).
- The client still runs its own non-player bits while frozen (particles, animations of the hand).

### Observation

- First-person frames from the client framebuffer (640x360 by default, HUD included), returned with every manual action and by `see`.
- Exact state as JSON: position, health, food, time, inventory and hotbar, what the crosshair is on, nearby mobs, visible block types (only blocks with an exposed face: no x-ray).
- Extra views kept from the first design: the top-down ASCII map (`view_map`), `find_blocks`, BlueMap.

### Headless client

- The client runs under Xvfb (`server/client.sh` starts one unless `MCA_DISPLAY` points at a real display, e.g. a virtual desktop you can watch).
- No GPU needed: Mesa's llvmpipe gives OpenGL 4.6 core, which 1.21.11 needs. On agency (12 cores, no usable GPU: the NVIDIA kernel module and driver do not match until a reboot) the client renders 640x360 at 27 to 30 FPS (capped at 30), using about 3.5 cores; the game ticks at 20/s regardless of FPS. The server uses about 2 cores while the world runs.
- Client options come from `server/client-options.txt` (render distance 6, fast graphics, no clouds, no sound, no onboarding screens).

### Launcher: portablemc

We use portablemc (5.0.6, `uvx portablemc`), not HeadlessMC or Prism:
- It is one command that installs and launches Fabric for a given game and loader version, offline by default, with a Microsoft login available later (`--auth`), and it needs nothing installed besides `uv`, which the agent already uses.
- It installs the whole client (about 650 MB) in seconds and verifies every file's hash.
- Prism's CLI can only launch an instance that was set up in its GUI (Qt), which does not fit a headless setup script.
- HeadlessMC would work too (and can run without rendering), but we want rendering for the first-person view, and it adds a second Java launcher process to manage.

## Two ways to act, one body

| | Who | Speed | When |
| --- | --- | --- | --- |
| Scripts | Lua in the client mod, every tick | 20/s, world running | anything longer than a few actions, anything that must react to mobs |
| Manual control | Claude, one tool call per action | world frozen and stepped per action | one-off tasks, debugging a stuck script, emergencies |

Exactly one controller owns the body (`none`, `script`, `manual`). Taking control pauses (or stops) the script; releasing it resumes the script. When nobody controls the body, the first manual action takes control implicitly.

Lua sandbox (LuaJ): no io, os, require, load, debug or Java access; an instruction budget per tick (20,000; 200,000 for the top level) enforced by a debug hook that throws an `Error` that `pcall` cannot catch; `string.rep` is capped. A script that logs the same line 100 times out of its last 150 lines produces a `stuck` report, which wakes Claude.

## Feedback loop and skills

Claude plans with the world frozen, writes or picks a script (`skills/`), runs it, reads the result (done, fail, error with line, budget, died with a replay of the last 10 seconds), fixes it, and saves scripts that work with a description. Combat scripts are tested in the arena first: a sealed, lit room at x=30000 z=30000 with a headless test player and spawned mobs; the real player is made invulnerable while the arena runs.

## Coming back

- `./mca report`: the last session report Claude wrote, the progress log tail, deaths, scripts run, skills.
- `run/agent-logs/progress.log`: one human line per event (`[day 2 21:40] DIED: Claude was shot by Skeleton at ...`).
- BlueMap at http://localhost:8100.
- `./mca frame`: what the agent sees now. `run/frames/<date>/`: a first-person frame every 3 s of play (scripts and manual steps; not while the world is frozen); `./mca timelapse` makes an mp4.

## Build order and status

1. Fabric server + fake player + `/tick`, as a service. **Done.**
2. Mod with the Lua sandbox, event API, per-tick budget; a script fights a zombie; a runaway loop is stopped and reported. **Done** (on the fake player first, then again on the real client).
3. Claude Code loop (MCP + `./mca play`): write a script, run, read, fix, save skills; survive night 1 in a fresh world. **Done on the fake-player body** (playtest 1: no deaths, 5 skills saved). On the real client: see below.
4. Come-back features: BlueMap, progress log, report, POV frames and timelapse. **Built.**
5. Real client as the body (this design). **Built and tested by hand:** joining, frozen-step movement, mining, crafting 2x2 and 3x3 through the recipe book, placing, fighting, death and respawn, scripts, budget kills, frames through MCP.
6. Playtests on the real client: stuck script, manual takeover and hand-back; unattended night 1 with `./mca play`.

## Decisions

- **Minecraft 1.21.11, Fabric 0.20.1, Fabric API 0.141.7, Carpet 1.4.194, BlueMap 5.16.** 26.x existed, but 1.21.11 is the last version with Mojang mappings in Loom's usual setup and has builds of every mod we use. Pinned with checksums in `server/versions.env`. Loom needs JDK 25 to build; the game runs on Java 21.
- **LuaJ, not GraalJS.** One 1 MB pure-Java jar that loads cleanly in Fabric's class loader; an exact instruction budget through the debug hook; a sandbox that is "don't load these libraries". GraalJS is about 30 MB of polyglot jars with class-loader concerns. No coroutines (LuaJ runs them on threads; game code must stay on the game thread), so scripts are event handlers with state in variables.
- **Claude Code is the client.** The interface is an MCP server (`./mca mcp`). No API key beyond the user's Claude Code login. `./mca play` runs Claude Code headless (`claude -p ... --continue`) in a user service.
- **Offline mode on 127.0.0.1** so no account or credential is needed and nothing is exposed.

## Open questions

- Memory per script: the budget stops loops, but a script can still build large tables.
- Hostile-mob perception ignores line of sight (a player would hear them).
- Building helpers (place a list of blocks) would make shelters faster.
- Online mode with the user's account, so the user can join from their own machine with their own client (needs their go-ahead and a decision on exposing the port beyond localhost).
