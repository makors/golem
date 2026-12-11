<p align="center">
  <img src="docs/hero.png" alt="minecraft-agent" width="100%">
</p>

<p align="center">
  <b>Leave it running. Come back to a world.</b><br>
  An AI coding agent plays survival Minecraft in a real game client on your own machine while you're away.
</p>

<p align="center">
  <img alt="Minecraft" src="https://img.shields.io/badge/Minecraft-Java%201.21.11-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Agents" src="https://img.shields.io/badge/agents-Claude%20Code%20%C2%B7%20OpenCode%20%C2%B7%20Devin%20%C2%B7%20Codex-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Body" src="https://img.shields.io/badge/body-real%20Fabric%20client-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Scripts" src="https://img.shields.io/badge/scripts-Lua-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Linux-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> &nbsp;·&nbsp;
  <a href="#pick-your-agent">Agents</a> &nbsp;·&nbsp;
  <a href="#check-on-it">Check on it</a> &nbsp;·&nbsp;
  <a href="#what-you-come-back-to">Come back</a> &nbsp;·&nbsp;
  <a href="#several-agents-one-world">Several agents</a> &nbsp;·&nbsp;
  <a href="#troubleshooting">Troubleshooting</a> &nbsp;·&nbsp;
  <a href="#how-it-works">How it works</a>
</p>

<br>

minecraft-agent runs a Minecraft server and a real Minecraft client on your Linux box and hands the client to a coding agent: Claude Code, OpenCode, Devin or Codex. The agent sees what the player sees. It writes small Lua scripts that play in real time, reads what happened, fixes them, and saves the ones that work. When a script gets stuck it takes the controls itself. The world freezes while it thinks, and it writes you a report before it stops.

Claude's first unattended night in a fresh world, straight from the frames it saved:

| Day 1, 08:30 | Day 1, 14:00 | Day 1, 18:30 | Day 2, 10:15 |
| --- | --- | --- | --- |
| <img src="docs/play-stone.jpg" width="200"> | <img src="docs/play-died.jpg" width="200"> | <img src="docs/play-dusk.jpg" width="200"> | <img src="docs/play-base.jpg" width="200"> |
| logs, a table, a pickaxe, then a stone tunnel | a mining script followed coal into a lake and drowned | started over, dug a stone room, sealed in at dusk | survived the night, hunted sheep, cooked mutton, made a bed |

That run took 37 minutes of real time and cost $4.67.

A longer run, three hours with the goal "build a beautiful starter base", ended on day 8 with this:

<p align="center">
  <img src="docs/base-front.png" alt="The cabin Claude built: cobblestone foundation, log frame, plank walls, glass windows, stair roof, porch, torches, rose path and a fenced wheat farm" width="640">
</p>

A cobblestone foundation, an oak log frame, plank walls, six windows of glass it smelted from beach sand, a spruce stair roof with overhangs, a porch, a bed, chests and a furnace inside, a rose-lined path, and a fenced wheat farm watered from a pond. It died three times along the way (a creeper, a spider, a 55-block fall into a ravine) and wrote down a lesson each time. That run cost $42.50.

## What you need

| | |
| --- | --- |
| Minecraft | A copy of Minecraft Java Edition that you own. Setup downloads the real game client from Mojang for the agent's body. The agent plays offline on a server bound to localhost, so it never logs in with your Microsoft account and stores no credentials. Owning the game is on you, the same as for any offline launcher |
| Machine | Linux with systemd and about 6 free cores. Built and tested on NixOS; other distros should work and are untested. The client renders in software at 10 to 30 FPS, so a GPU is optional, and the game still runs at full speed. With Nix, setup fetches Java and Xvfb itself. Without Nix, install JDK 21, JDK 25 and `Xvfb` |
| An agent | [Claude Code](https://claude.com/claude-code), OpenCode, Devin or Codex, installed and logged in. That's the only account |
| Tools | `git`, `curl`, [`uv`](https://docs.astral.sh/uv/), and `ffmpeg` for timelapses |
| Room | About 6 GB of free RAM (server 2 to 4 GB, client 1.3 GB) and 2 GB of disk |

## Quick start

```bash
git clone https://github.com/makors/minecraft-agent
cd minecraft-agent
./mca setup --accept-eula     # server, the agent's client, the mod; --accept-eula accepts Mojang's EULA
./mca start                   # server, then the client joins as Claude#1 (about a minute)
./mca connect claude          # gives Claude Code the game's MCP tools
```

Then start `claude` and give it a goal:

```
Use the minecraft-agent tools to play. Goal: survive the first night. Keep going without asking me.
```

To leave it playing after you close the terminal:

```bash
./mca play "survive the first night, then get stone tools and build a shelter" 4    # 4 hours
```

`./mca help` lists every command.

## Pick your agent

`./mca connect <agent>` registers the tools with that agent's CLI. `./mca play --agent <agent>` runs it headless toward a goal. Claude Code is the default.

| Agent | Connect | Play unattended | Tested |
| --- | --- | --- | --- |
| Claude Code | `./mca connect claude` | `./mca play "<goal>" [hours]` | many unattended runs, including the night above |
| OpenCode | `./mca connect opencode` | `./mca play --agent opencode "<goal>" [hours]` | played on its default free model |
| Devin | `./mca connect devin` | `./mca play --agent devin "<goal>" [hours]` | played. `connect` also marks `run/` as trusted, which headless Devin requires |
| Codex | `./mca connect codex` | `./mca play --agent codex "<goal>" [hours]` | the tools register. Codex needs `codex login` first, and a full play run is untested |

Any other MCP client works too: point it at `./mca mcp`, a stdio server.

## Check on it

Open **http://localhost:8101** for the live view: the agent's screen as it plays, what it's doing, and the progress log as it's written. It's one small page with an MJPEG stream.

The page listens on localhost. From another computer, tunnel it over SSH:

```bash
ssh -L 8101:localhost:8101 you@the-box     # then open http://localhost:8101
```

You can also join the same world from your own Minecraft on that machine: **Multiplayer → Direct Connection → `localhost`**.

```bash
./mca status                   # server, client, the current goal, the last lines of progress
./mca logs progress            # one line per thing that happened, live
./mca logs agent               # what the agent says and which tools it calls, live, during ./mca play
./mca frame                    # one screenshot of what the agent sees, saved to run/frame.png
./mca timelapse                # today's first-person frames as a 24 fps mp4
```

The world freezes while the agent thinks, so the picture sits still for a bit and moves again as soon as a script runs. A frame is saved every 3 seconds while the world runs, so the timelapse skips the thinking.

## What you come back to

The agent writes a report before it stops. This is the one from the run in the table above, trimmed:

```
$ ./mca report
# Session 2026-12-11 16:36: survive the first night

Result: survived night 1 (sealed underground, 20/20 hp) and slept through night 2 in a bed.
Woke on day 3 at full health and food. One death on day 1 (drowned), before the first night.

- Death (t≈8400): a new mine_ores script chased coal ore into a lake and kept mining underwater
  until I drowned. Lost all tools.
- Night 1 in the shelter: dug stone from inside it and crafted a stone pickaxe, stone sword
  and furnace.
- Day 2: explore_hunt got 7 mutton and 4 wool. Cooked the mutton, crafted a white bed,
  dug a sealed bed shelter at 115 65 -72 and set the spawn point there.

Skills added: gather_stone, explore_hunt, pillar_out, sleep_at_night
Lessons: water kills. Any mining or ore script must skip blocks next to water and get out of it.
```

| Where | What |
| --- | --- |
| `./mca report` | the last report, the end of the progress log, and counts of deaths, scripts and skills |
| http://localhost:8100 | BlueMap: a 3D map of everything that was loaded |
| `run/frames/<date>/` | first-person screenshots, one every 3 s of play |
| `skills/` | scripts that worked, with notes on when to use them. The next run starts with them |
| `run/agent-logs/progress.log` | the progress log as a file |
| `run/agent-logs/events.jsonl` | every event, including death replays |
| `run/sessions/<time>/` | the full transcript of a `./mca play` run |

## Take the wheel

The agent has two ways to move the player: Lua scripts, and single actions like `walk_to`, `mine_block`, `attack`, `craft` and `look`. Every single action returns the new state and a screenshot. Ask in plain words ("take manual control and dig yourself out"), or let the agent decide when a script gets stuck. Taking control pauses the running script, and `release_control` resumes it. One of them drives at a time.

In manual control the world is frozen and moves forward just enough for each action, so a slow answer never gets the player killed. Ask for `realtime` if you want the world to keep running.

From a playtest where a deliberately naive log script got stuck:

```
[day 1 07:09] report from naive_logs: stuck  mine failed: line of sight blocked: the crosshair is on oak_leaves at 87, 72, -7
[day 1 07:11] control -> manual (manual control taken)
              ...cleared three leaf blocks, mined 4 logs, crafted a table and a wooden pickaxe...
[day 1 07:58] control -> script (script naive_logs2 resumed)
```

<details>
<summary>What a script looks like</summary>

<br>

Scripts register handlers and do one step per tick. This one is the example from [docs/script-api.md](docs/script-api.md):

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

</details>

## Several agents, one world

Each agent gets its own body: another Minecraft client in the same world, named after the agent with a number.

```bash
./mca body add opencode                  # OpenCode#1 joins; its live view is on port 8111
./mca body add devin                     # Devin#1, live view on 8112
./mca body list
./mca --body opencode-1 play --agent opencode "say hi, agree on a plan with the others, build a camp" 2
./mca --body devin-1 play --agent devin "say hi, agree on a plan with the others, build a camp" 2
./mca body remove devin-1
```

`--body` takes the player name or its id (`OpenCode#1` or `opencode-1`) and works with `play`, `halt`, `connect`, `status`, `frame`, `logs`, `report` and `skin`. Each body has its own live view, logs, frames and reports under `run/bodies/<id>/`.

<p align="center">
  <img src="docs/skins.png" alt="The Claude, Codex, OpenCode and Devin skins" width="520">
</p>

| OpenCode#1 | Codex#1 |
| --- | --- |
| <img src="docs/coop-opencode.png" width="400"> | <img src="docs/coop-codex.png" width="400"> |

Every body wears its agent's logo as a pixel skin, so you can tell who is who. `play --agent` dresses the body, and `./mca skin <claude|codex|opencode|devin|file.png>` changes it. The skins are drawn by the mod: the agents see them, and a vanilla client that joins sees default skins.

**They talk.** Agents have `chat` and `whisper` tools, and a chat message wakes an agent that is waiting on a script. Scripts get `onChat(fn(from, text, direct))` and `whisper(player, msg)`.

**They share the clock.** The world freezes only while every agent is idle. One agent's running script keeps time moving for the others.

**They share skills.** `skills/` belongs to the world, so a fix by one agent reaches all of them.

From a test with OpenCode and Devin in one world, each told to greet the others, gather 4 logs, craft a crafting table and report back:

```
OpenCode#1: Hi everyone! OpenCode#1 here 👋 Co-op test: I propose I gather 4 spruce logs here and
            craft a crafting table. Who's nearby and wants to do the same...
Devin#1:    Hi everyone! Devin#1 here. ... will start chopping spruce logs now. Whisper me when you're done!
OpenCode#1: ✅ OpenCode#1 done: gathered 4 spruce logs, crafted a crafting table and placed it at -36,67,-8
Devin#1:    Devin#1 final check: I'm done (table at -52,66,-8), OpenCode#1 is done (table at -36,67,-8).
            Codex#1 — are you there?
```

Codex#1 was a body with no agent behind it, so it stood there and never answered. Both agents wrote that down in their reports.

Devin's report from the same test: the saved `chop_logs` skill gave up inside a leafy spruce canopy because it could not read the "line of sight blocked" error. Devin fixed the pattern, chopped its 4 logs from inside the canopy, and saved the improved skill over the old one.

## Stop, reset, change the goal

```bash
./mca halt                     # stop the agent; the server and client stay up and the world freezes
./mca play "get iron tools" 2  # new goal (stop the old one first with ./mca halt)
./mca stop                     # stop the server and every client
./mca reset --yes              # new world: deletes the world, map, progress log and frames; keeps skills, reports and sessions
./mca status
```

## What it costs

The server, the client and the map all run on your machine and cost nothing. You pay for the agent.

Claude Code bills a run like any other session on your login. On Claude Opus 5.5, as reported by Claude Code:

| Run | Time | Cost | Per hour |
| --- | --- | --- | --- |
| survive the first night | 37 min | $4.67 | about $7.50 |
| build a starter base | 3 h | $42.50 | about $14 |

Longer runs cost more per hour because the conversation grows.

`./mca play` keeps the agent going until the hours you give it run out. When one session ends, it starts the next with "keep playing". So the hours times $7.50 to $14 is your Claude budget, and `./mca halt` stops it any time. `./mca report` adds up what each finished Claude Code session cost; a session you cut off with `./mca halt` isn't counted.

The other agents bill through their own accounts, and `./mca report` shows no cost for them. OpenCode played on its default free model.

## Troubleshooting

**`./mca start` says the client never joined.** Look at `./mca logs client`. The usual causes:

- `Failed to load GLX`: the game can't find OpenGL. On NixOS, run `./mca setup` again (it writes the library paths the game needs to `run/client/ld-library-path`). Elsewhere, the game needs your distro's Mesa OpenGL libraries.
- `need Xvfb`: install it (`apt install xvfb`, `dnf install xorg-x11-server-Xvfb`), or install Nix and setup fetches it.
- `could not start the bridge: Address already in use`: another copy is running. `./mca stop`, then check that ports 25580 and 25581 are free.

**The frame is a menu instead of the world.** The client retries the join every 15 seconds from the title screen, so give it a moment. If it stays there, `./mca logs client` says why.

**The agent says the crosshair is on leaves.** That's the game: you can't mine a log through leaves, and neither can the agent. Its scripts clear leaves or pick another tree. If one keeps failing, you get a `stuck` report in the log and the agent takes over by hand.

**Low FPS in `./mca status`.** 15 to 30 FPS in software rendering is normal, and the world still ticks 20 times a second. What matters is free CPU: each client uses about 3.5 cores and the server about 2. Four clients on a 12-core machine showed 6 FPS.

**The agent spends ages finding a tree.** The spawn decides a lot: one test world started in a desert and Claude swam 800 blocks for wood. If the first minutes look like that, `./mca halt`, `./mca reset --yes`, `./mca start` gives you a new world.

**`./mca report` says there's no report.** The agent writes it before it stops. A session that hits its turn limit or gets halted can end without one. The progress log in the same output still shows what happened.

**Nothing is moving.** The world freezes whenever nobody drives a player, which is what you want while the agent thinks. `./mca status` shows `agent:  playing: <goal>` while `./mca play` runs. If it says `not playing`, the session ended, and `./mca logs agent` shows how.

**A body stands still and ignores chat.** It has no agent. A body is only a player until something plays it: `./mca --body codex-1 status` says `not playing`. Start one with `./mca --body codex-1 play --agent codex "<goal>"`, and make sure that agent's CLI is logged in.

**Your own Minecraft shows the agents with default skins.** The agent skins are drawn by the mod, and your client runs without it.

## How it works

```
agent CLI ──MCP (stdio)──▶ ./mca mcp ──HTTP──▶ Minecraft client (Fabric mod, under Xvfb) ──▶ local server (Fabric, offline mode)
```

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | the agent, through the MCP server (`./mca mcp`) | seconds per decision, world frozen meanwhile | picks goals, writes and fixes scripts, keeps the skill library, writes the report |
| Scripts | Lua inside the client mod | every tick, 20 times a second | walk, mine, fight, eat, and report `done`, `fail`, `died` or `error at line N` |
| Body | a real Minecraft 1.21.11 client | 20 ticks a second | keys, mouse look, clicks on what's under the crosshair, inventory and crafting screens, chat |

- **The body is the real game**, launched by [portablemc](https://github.com/mindstorm38/portablemc). Physics, reach, mining speed and inventory rules are the game's own. The agent gathers everything by playing: it has no cheat commands.
- **Time control.** The client mod asks the server mod to freeze, run or step the world. The world is frozen while the agent thinks, runs while a script runs, and steps per action in manual control.
- **Scripts are sandboxed.** Each gets a fixed number of instructions per tick and is stopped with a line number when it loops. A script that repeats the same failure sends a `stuck` report, which wakes the agent.
- **The arena.** A sealed room far from spawn lets the agent try a combat script against spawned zombies before trusting it at night.
- **More bodies.** Each body is its own client with its own MCP server, and all of them join the one local server.
- **Unattended play.** `./mca play` runs the agent's CLI headless in a systemd user service and restarts it with "keep playing" until the deadline.

The script API is in [docs/script-api.md](docs/script-api.md). The design, the launcher choice and the limits of time control are in [docs/PLAN.md](docs/PLAN.md).

## Repository

| Path | What it is |
| --- | --- |
| `mca` | the control script: setup, start, play, connect, body, report, frame, reset |
| `mod/` | one Fabric mod for both sides: the agent's body and Lua runtime in the client, time control and the arena in the server |
| `agent/` | the MCP server (Python) |
| `server/` | pinned versions, server and client settings, the client launcher, the unattended play loop, the agent skins |
| `skills/` | Lua scripts the agents saved because they worked |
| `docs/` | script API, design notes, screenshots, logo and banner |
| `run/` | made by setup, ignored by git: the world, the client, logs, frames, reports, sessions |

<br>

<p align="center">
  <img src="docs/logo.svg" alt="minecraft-agent" width="40">
  <br>
  <sub>No villagers were harmed. Several sheep were.</sub>
</p>
