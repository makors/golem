<p align="center">
  <img src="docs/hero.png" alt="minecraft-agent" width="100%">
</p>

<p align="center">
  <b>Leave it running. Come back to a world.</b> Claude plays survival Minecraft in a real game client on your own machine while you're away.
</p>

<p align="center">
  <img alt="Minecraft" src="https://img.shields.io/badge/Minecraft-Java%201.21.11-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Driver" src="https://img.shields.io/badge/driver-Claude%20Code-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Body" src="https://img.shields.io/badge/body-real%20Fabric%20client-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Scripts" src="https://img.shields.io/badge/scripts-Lua-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> &nbsp;·&nbsp;
  <a href="#watch-it-play">Watch</a> &nbsp;·&nbsp;
  <a href="#come-back">Come back</a> &nbsp;·&nbsp;
  <a href="#take-the-wheel">Take the wheel</a> &nbsp;·&nbsp;
  <a href="#troubleshooting">Troubleshooting</a>
</p>

<br>

minecraft-agent runs a Minecraft server and a real Minecraft client on your Linux box and hands the client to Claude Code. Claude sees what the player sees, writes small Lua scripts that play in real time, reads what happened, fixes them, and keeps the ones that work.

Its first unattended night in a fresh world, straight from the frames it saved:

| Day 1, 08:30 | Day 1, 14:00 | Day 1, 18:30 | Day 2, 10:15 |
| --- | --- | --- | --- |
| <img src="docs/play-stone.jpg" width="200"> | <img src="docs/play-died.jpg" width="200"> | <img src="docs/play-dusk.jpg" width="200"> | <img src="docs/play-base.jpg" width="200"> |
| logs, a table, a pickaxe, then a stone tunnel | a mining script followed coal into a lake and drowned | started over, dug a stone room, sealed in at dusk | survived the night, hunted sheep, cooked mutton, made a bed |

## What you need

| | |
| --- | --- |
| Minecraft | A copy of Minecraft Java Edition that you own. Setup downloads the real game client from Mojang for the agent's body. Nothing checks your purchase: the agent plays offline on a server bound to localhost, so it never logs in with your Microsoft account and stores no credentials. Owning the game is on you, the same as for any offline launcher |
| Machine | Linux with systemd and about 6 free cores. Built and tested on NixOS; other distros should work but haven't been tried. No GPU needed: the agent's client renders in software at 10 to 30 FPS, and the game still runs at full speed. With Nix, setup fetches Java and Xvfb itself; without it, install JDK 21, JDK 25 and `Xvfb` |
| Claude | [Claude Code](https://claude.com/claude-code), logged in. That's the only account |
| Tools | `git`, `curl`, [`uv`](https://docs.astral.sh/uv/), and `ffmpeg` for timelapses |
| Room | About 6 GB of free RAM (server 2 to 4 GB, client 1.3 GB) and 2 GB of disk |

## Quick start

```bash
git clone https://github.com/makors/minecraft-agent
cd minecraft-agent
./mca setup --accept-eula     # server, the agent's client, the mod; --accept-eula accepts Mojang's EULA
./mca start                   # server, then the client joins as "Claude" (about a minute)
claude mcp add --scope user minecraft-agent -- "$PWD/mca" mcp
```

If you added it before from another copy, `claude mcp remove --scope user minecraft-agent` first; `add` won't overwrite it.

Then start `claude` and give it a goal:

```
Use the minecraft-agent tools to play. Goal: survive the first night. Keep going without asking me.
```

To leave it running after you close the terminal:

```bash
./mca play "survive the first night, then get stone tools and build a shelter" 4    # 4 hours
```

## Watch it play

Open **http://localhost:8101** for the live view: Claude's screen as it plays, what it's doing, and the progress log as it's written. It's one tiny page with an MJPEG stream, so it opens anywhere and costs nothing while nobody watches.

From another computer, tunnel it over SSH (the page only listens on localhost):

```bash
ssh -L 8101:localhost:8101 you@the-box     # then open http://localhost:8101
```

Or join the same world from your own Minecraft on that machine: **Multiplayer → Direct Connection → `localhost`**.

```bash
./mca frame                    # one screenshot of what Claude sees, saved to run/frame.png
./mca timelapse                # today's first-person frames as an mp4 (one frame every 3 s of play, frozen thinking time left out)
```

The world freezes while Claude thinks, so the picture may sit still for a bit. It moves again as soon as a script runs.

## Come back

Claude writes a report before it stops. This is the one from the run in the table above, trimmed:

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
| `./mca report` | the last report Claude wrote, plus the progress log and counts |
| http://localhost:8100 | BlueMap: a 3D map of everything that was loaded |
| `run/frames/<date>/` | first-person screenshots, one every 3 s of play |
| `skills/` | scripts that worked, with notes on when to use them |
| `./mca logs progress` | one line per thing that happened, live |
| `./mca logs claude` | what Claude is saying and which tools it calls, live, during `./mca play` |
| `run/agent-logs/events.jsonl` | every event, including death replays |
| `run/sessions/<time>/` | the full Claude Code transcript of a `./mca play` run |

## Take the wheel

Claude has two ways to move the player: Lua scripts, and single actions like `walk_to`, `mine`, `attack`, `craft` and `look`. Every single action returns the new state and a screenshot. Ask in plain words ("take manual control and dig yourself out"), or let Claude decide when a script gets stuck. Taking control pauses the running script; `release_control` resumes it. Only one of them drives at a time.

In manual control the world is frozen and moves forward just enough for each action, so a slow answer never gets the player killed. Ask for `realtime` if you want the world to keep running.

From a playtest, where a deliberately naive log script got stuck:

```
[day 1 07:09] report from naive_logs: stuck  mine failed: line of sight blocked: the crosshair is on oak_leaves at 87, 72, -7
[day 1 07:11] control -> manual (manual control taken)
              ...cleared three leaf blocks, mined 4 logs, crafted a table and a wooden pickaxe...
[day 1 07:58] control -> script (script naive_logs2 resumed)
```

## Stop, reset, change the goal

```bash
./mca halt                     # stop Claude; the server and client stay up and the world freezes
./mca play "get iron tools" 2  # new goal (stop the old one first with ./mca halt)
./mca stop                     # stop the server and the client
./mca reset --yes              # new world: deletes the world, map, progress log and frames; keeps skills, reports and sessions
./mca status
```

## What it costs

Claude Code bills it like any other session on your login. The run above took 37 minutes, 139 turns and **$4.67** on Claude Opus 5.5, as reported by Claude Code. That's two in-game nights, or roughly $7.50 an hour of unattended play.

`./mca play` keeps Claude going until the hours you give it run out (when one session ends, it starts the next with "keep playing"), so the hours times about $7.50 is your budget. `./mca report` adds up what each finished session cost; a session you cut off with `./mca halt` isn't counted. `./mca halt` stops it any time.

Everything else is free: the server, the client and the map all run on your machine.

## Troubleshooting

**`./mca start` says the client never joined.** Look at `./mca logs client`. The usual causes:

- `Failed to load GLX`: the game can't find OpenGL. On NixOS, run `./mca setup` again (it writes the library paths the game needs to `run/client/ld-library-path`). Elsewhere, the game needs your distro's Mesa OpenGL libraries.
- `need Xvfb`: install it (`apt install xvfb`, `dnf install xorg-x11-server-Xvfb`), or install Nix and setup fetches it.
- `could not start the bridge: Address already in use`: another copy is running. `./mca stop`, then check nothing else holds ports 25580 or 25581.

**The frame is a menu instead of the world.** The client retries the join every 15 seconds from the title screen, so give it a moment. If it stays there, `./mca logs client` says why.

**Claude says the crosshair is on leaves.** That's the game: you can't mine a log through leaves, and neither can Claude. Its scripts clear leaves or pick another tree; if one keeps failing, you get a `stuck` report in the log and Claude takes over by hand.

**Low FPS in `./mca status`.** 15 to 30 FPS in software rendering is normal and doesn't slow the game: the world still ticks 20 times a second. What matters is free CPU: the client uses about 3.5 cores and the server about 2.

**Claude spends ages finding a tree.** The spawn decides a lot: one test world started in a desert and Claude swam 800 blocks for wood. If the first minutes look like that, `./mca halt`, `./mca reset --yes`, `./mca start` gives you a new world.

**`./mca report` says there's no report.** Claude writes it before it stops. A session that hits Claude Code's turn limit or gets halted can end without one; the progress log in the same output still shows what happened.

**Nothing is moving.** The world freezes whenever nobody drives the player, which is what you want while Claude thinks. `./mca status` shows `claude: playing: <goal>` while `./mca play` runs; if it says `not playing`, the session ended (see `./mca logs claude`).

## How it works

```
Claude Code ──MCP──▶ ./mca mcp ──HTTP──▶ Minecraft client (Fabric mod, under Xvfb) ──▶ local server (Fabric, offline mode)
```

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | Claude Code, through the MCP server (`./mca mcp`) | seconds per decision, world frozen meanwhile | picks goals, writes and fixes scripts, keeps the skill library, writes the report |
| Scripts | Lua inside the client mod | every tick, 20 times a second | walk, mine, fight, eat, and report `done`, `fail`, `died` or `error at line N` |
| Body | a real Minecraft 1.21.11 client | 20 ticks a second | keys, mouse look, clicks on what's under the crosshair, inventory and crafting screens |

The client is the real game, launched by [portablemc](https://github.com/mindstorm38/portablemc), so physics, reach, mining speed and inventory rules are the game's own. Nothing gets spawned or teleported. Scripts get a fixed number of instructions per tick and are stopped with a line number when they loop. A test arena far from spawn lets Claude try a combat script against spawned zombies first. The script API is in [docs/script-api.md](docs/script-api.md); the design, the launcher choice and the limits of time control are in [docs/PLAN.md](docs/PLAN.md).

## Repository

| Path | What it is |
| --- | --- |
| `mca` | the control script: setup, start, play, report, frame, reset |
| `mod/` | one Fabric mod for both sides: the agent's body and Lua runtime in the client, time control and the arena in the server |
| `agent/` | MCP server for Claude Code (Python) |
| `server/` | pinned versions, server and client settings, the client launcher, the unattended play loop |
| `skills/` | Lua scripts Claude saved because they worked |
| `docs/` | script API, design notes, logo and banner |

<br>

<p align="center">
  <img src="docs/logo.svg" alt="minecraft-agent" width="40">
  <br>
  <sub>No villagers were harmed. Several sheep were.</sub>
</p>
