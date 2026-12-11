<p align="center">
  <img src="docs/hero.png" alt="minecraft-agent" width="100%">
</p>

<p align="center">
  <b>Leave it running. Come back to a world.</b> Claude plays survival Minecraft on your own server while you're away.
</p>

<p align="center">
  <img alt="Minecraft" src="https://img.shields.io/badge/Minecraft-Java%201.21.11-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Client" src="https://img.shields.io/badge/client-Claude%20Code-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
  <img alt="Server" src="https://img.shields.io/badge/server-Fabric%20%2B%20Carpet-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d">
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

minecraft-agent gives Claude Code a player on a Minecraft server you run yourself. Claude writes small Lua scripts that play in real time, reads what happened, fixes them, and keeps the ones that work.

@@SHOW_TABLE@@

## What you need

| | |
| --- | --- |
| Minecraft | Java Edition, to join and watch (the server itself needs no account) |
| Machine | Linux with systemd. Nix gets Java for you; without Nix, install JDK 21 and JDK 25 |
| Claude | [Claude Code](https://claude.com/claude-code), logged in |
| Tools | `git`, `curl`, [`uv`](https://docs.astral.sh/uv/) |
| Room | 4 GB of free RAM (the server uses about 2.3 GB), 3 GB of disk |

## Quick start

```bash
git clone https://github.com/makors/minecraft-agent
cd minecraft-agent
./mca setup --accept-eula     # downloads the server, builds the mod; --accept-eula accepts Mojang's EULA
./mca start                   # server on port 25565, map on http://localhost:8100
claude mcp add --scope user minecraft-agent -- "$PWD/mca" mcp
```

Then start `claude` and give it a goal:

```
Use the minecraft-agent tools to play. Goal: survive the first night. Keep going without asking me.
```

To leave it running after you close the terminal:

```bash
./mca play "survive the first night, then get stone tools and build a shelter" 4    # 4 hours
```

## Watch it play

Join from your own Minecraft (Java 1.21.11) with **Multiplayer → Add Server → `<this machine's address>:25565`**. The player is called `Claude`. The port is open on the machine's Tailscale network and on localhost.

The world freezes whenever Claude is thinking and nobody controls the player, so you may arrive to a still world. It moves again as soon as a script runs.

## Come back

@@COME_BACK@@

| Where | What |
| --- | --- |
| `./mca report` | the last report Claude wrote, plus the progress log and counts |
| http://localhost:8100 | BlueMap: a 3D map of everything that was loaded |
| `skills/` | scripts that worked, with notes on when to use them |
| `./mca logs progress` | one line per thing that happened, live |
| `run/server/agent-logs/events.jsonl` | every event, including death replays |
| `run/sessions/<time>/transcript.jsonl` | the full Claude Code transcript of a `./mca play` run |

## Take the wheel

Claude has two ways to move the player: scripts, and single actions. Ask it in plain words, for example "take manual control and dig yourself out", or let it decide when a script gets stuck. It calls `take_control`, uses actions like `walk_to`, `mine_block`, `attack` and `craft`, then `release_control`, which resumes the paused script. Only one of them drives at a time.

In manual control the world is frozen and moves forward just enough for each action, so a slow answer never gets the player killed. Ask for `realtime` if you want the world to keep running.

You can play alongside it in the same world. Your own commands work as usual from the server console:

```bash
./mca cmd tick unfreeze        # run the world while Claude is idle
./mca cmd time set day
```

## Stop, reset, change the goal

```bash
./mca halt                     # stop Claude; the server stays up and the world freezes
./mca play "get iron tools" 2  # new goal (stop the old one first with ./mca halt)
./mca stop                     # stop the server too
./mca reset --yes              # delete the world (skills and reports stay)
./mca status
```

## What it costs

@@COST@@

## Troubleshooting

@@TROUBLE@@

## How it works

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | Claude Code, through the MCP server (`./mca mcp`) | seconds per decision, world frozen meanwhile | picks goals, writes and fixes scripts, keeps the skill library, writes the report |
| Scripts | Lua inside the server mod | every tick, 20 times a second | walks, mines, fights, eats, and reports `done`, `fail`, `died` or `error at line N` |

The player is a server-side fake player (the way Carpet does it), so it moves with the real game's physics, reach, mining speed and inventory rules. Scripts get a fixed number of instructions per tick and are stopped with a line number when they loop. A test arena far from spawn lets Claude try a combat script against spawned zombies first. The full script API is in [docs/script-api.md](docs/script-api.md); design notes are in [docs/PLAN.md](docs/PLAN.md).

## Repository

| Path | What it is |
| --- | --- |
| `mca` | the control script: setup, start, play, report, reset |
| `mod/` | Fabric mod: fake player control, Lua sandbox, manual actions, arena, progress log |
| `agent/` | MCP server for Claude Code (Python) |
| `server/` | pinned versions, server settings, the unattended play loop |
| `skills/` | Lua scripts Claude saved because they worked |
| `docs/` | script API, design notes, logo and banner |

<br>

<p align="center">
  <img src="docs/logo.svg" alt="minecraft-agent" width="40">
  <br>
  <sub>@@JOKE@@</sub>
</p>
