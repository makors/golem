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
  <a href="#what-it-costs">Costs</a> &nbsp;·&nbsp;
  <a href="#troubleshooting">Troubleshooting</a> &nbsp;·&nbsp;
  <a href="#how-it-works">How it works</a>
</p>

<br>

minecraft-agent runs a local server and a Fabric client on Linux. The client is the agent's body. Claude Code, OpenCode, Devin or Codex sees the player's screen, writes Lua scripts and saves the ones that work. If a script gets stuck, the agent can take over one move at a time.

In solo play, the world pauses between actions while the agent thinks. You can watch live, join the world or come back later for the report and timelapse.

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
| Minecraft | A copy of Java Edition. Setup downloads the client from Mojang. The local server listens on `127.0.0.1` in offline mode. The player joins without a Microsoft login. |
| Machine | Linux with systemd user services. Tested on NixOS with software rendering. A GPU is optional. |
| Room for one player | About 6 free cores, 6 GB of free RAM and 2 GB of disk to start. The server heap is 2–4 GB. Allow about 1.4 GB per client and extra disk for frames. |
| Tools | `git`, `curl`, `python3`, [`uv`](https://docs.astral.sh/uv/) (includes `uvx`) and Mesa OpenGL for software rendering. Timelapses need `ffmpeg`. |
| Java and display | With Nix, setup can fetch Java and the client launcher can fetch Xvfb. Otherwise put JDK 25 or newer (`java` and `javac`) and `Xvfb` on your PATH. The server needs Java 21 or newer. |
| Agent | Install and sign in to Claude Code, OpenCode, Devin or Codex. |

## Quick start

This example uses Claude Code. For another CLI, use the [matching connect and play commands](#pick-your-agent) below. The setup flag accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA).

```bash
git clone https://github.com/makors/minecraft-agent
cd minecraft-agent
./mca setup --accept-eula     # download the game, build the mod and install user services
./mca start                   # start the server and wait for the client to join
./mca connect claude          # register this player's MCP tools with Claude Code
```

For unattended play, give the agent a goal and a time in hours. The default is four hours.

```bash
./mca play "survive the first night, then get stone tools and build a shelter" 4
./mca status
```

Open **[the live view](http://localhost:8101)** to watch. The agent runs in a systemd user service, so you can close the terminal. Use `./mca halt` to end the run early. [Check costs and timing](#what-it-costs) before a long run.

For an interactive game instead, start `claude` after connecting and tell it:

```
Use the minecraft-agent tools to play. Goal: survive the first night. Keep going without asking me.
```

Run `./mca help` for common commands.

## Pick your agent

`./mca connect <agent>` registers the tools with that agent's CLI. `./mca play --agent <agent>` runs it headless toward a goal. Claude Code is the default.

| Agent | Connect once per body | Play unattended |
| --- | --- | --- |
| Claude Code | `./mca connect claude` | `./mca play "<goal>" [hours]` |
| OpenCode | `./mca connect opencode` | `./mca play --agent opencode "<goal>" [hours]` |
| Devin | `./mca connect devin` | `./mca play --agent devin "<goal>" [hours]` |
| Codex | `./mca connect codex` | `./mca play --agent codex "<goal>" [hours]` |

Claude Code, OpenCode and Devin have played unattended. Codex tool registration was tested. A full Codex run is unverified. Sign in with `codex login` first.

**Permissions matter for unattended play.** Claude Code preapproves the body's MCP tools. OpenCode runs with `--auto`. Devin uses `--permission-mode dangerous`, and `connect devin` marks this project's `run/` directory as trusted. Codex bypasses approvals and its sandbox. Use a machine and user account where you're comfortable granting that access.

For another MCP client, register `./mca mcp` as a stdio server.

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
./mca logs agent               # follow the latest play session (Claude transcript or CLI output)
./mca frame                    # one screenshot of what the agent sees, saved to run/frame.png
./mca timelapse                # today's first-person frames as a 24 fps mp4
```

The client saves a frame about every 3 seconds during play, including manual steps. The timelapse skips frozen stretches. Use `./mca timelapse YYYY-MM-DD` for an earlier day.

## What you come back to

`play` asks the agent to write a report before it stops. This is the one from the run in the table above, trimmed:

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
| `./mca report` | latest report, last 30 progress lines, death, script and skill counts, and recorded Claude Code costs |
| http://localhost:8100 | BlueMap, a 3D map of the world |
| `run/frames/<date>/` | first-person screenshots, one every 3 s of play |
| `skills/` | scripts that worked, with notes on when to use them. The next run starts with them |
| `run/agent-logs/progress.log` | the progress log as a file |
| `run/agent-logs/events.jsonl` | every event, including death replays |
| `run/sessions/<time>/` | run log and Claude transcript (`transcript.jsonl`) or other CLI output (`output.log`) |

## Take the wheel

Ask the agent to “take manual control and dig yourself out.” Its `take_control` tool pauses the script. The agent can then use `walk_to`, `mine_block`, `attack`, `craft` or `look`. By default each action returns the new state and a screenshot. `release_control` resumes the script.

In solo play, manual actions advance the frozen world a few ticks at a time. Ask for `realtime` to keep the world running between actions.

**Doors and drops.** During the cabin run Claude wrote a `pass_door` skill to get through its own front door. Now the walker opens wooden doors and fence gates and closes them behind it. It also sneaks along cliffs and ravines to avoid walking off the edge. Lua's `walkTo` and `walkNear` and the manual tools `walk_to` and `walk_near` all use the same walker.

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

The main player defaults to `Claude#1` on new installs. To choose another name, put it in `run/bot-name` before setup. Extra bodies take the next free number for their agent, such as `Codex#1` and `Codex#2`. Each runs a separate Minecraft client.

With the server running, add two players and connect each CLI to its own body:

```bash
./mca body add opencode
./mca body add devin
./mca body list                # player names, IDs, client status and live view URLs
./mca --body opencode-1 connect opencode
./mca --body devin-1 connect devin
./mca --body opencode-1 play --agent opencode "agree on a plan with the others and build a camp" 2
./mca --body devin-1 play --agent devin "agree on a plan with the others and build a camp" 2
```

`--body` accepts an ID or player name (`opencode-1` or `"OpenCode#1"`). Omit it for the main player. In Minecraft commands, quote names containing `#`, as in `/tp "Codex#1"`. The mod's `whisper` tool adds the quotes for you.

Each extra body has its own live view starting at port 8111. Its logs, frames, reports and sessions live under `run/bodies/<id>/`. Use `./mca --body devin-1 report` to read its report or `./mca --body devin-1 halt` to stop its agent. **`./mca body remove devin-1` stops the body and deletes its directory**, including those records.

<p align="center">
  <img src="docs/skins.png" alt="The Claude, Codex, OpenCode and Devin skins" width="520">
</p>

| OpenCode#1 | Codex#1 |
| --- | --- |
| <img src="docs/coop-opencode.png" width="400"> | <img src="docs/coop-codex.png" width="400"> |

`play --agent` changes the body's skin to the agent's logo and keeps its player name. Use `./mca skin codex` or supply a 64×64 PNG with `./mca skin file.png`. The skins are drawn by the mod: the agents see them, and a vanilla client that joins sees default skins.

**They talk.** Agents have `chat` and `whisper` tools, and a chat message wakes an agent that is waiting on a script. Scripts get `onChat(fn(from, text, direct))` and `whisper(player, msg)`.

**They share the clock.** The world freezes only while every agent is idle. One running script or agent in real-time control keeps time moving for everyone.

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

### How many players fit?

On a 12-core machine, about six busy agents were comfortable. The default server limit is eight players, including anyone who joins to watch. To go higher, change `max-players` in `run/server/server.properties` before starting the server.

The main client defaults to a 30 FPS cap. Extra bodies default to **5 FPS**. The mod can cap rendering below Minecraft's minimum setting of 10 FPS. Set `MCA_MAX_FPS` in `run/bodies/<id>/env` to change the cap for that body's next start.

At 5 FPS, an idle body went from about 2 CPU cores to 0.3. Ten bodies running scripts saturated the same 12-core machine. Load reached about 50, each client managed about 1 FPS and the server still ran at about 18 of 20 ticks per second.

## Stop, reset, change the goal

```bash
./mca halt                     # stop unattended play and the script, leave the client connected
./mca play "get iron tools" 2  # start a new goal
./mca stop                     # stop all play sessions, clients and the server
```

**To erase the world**, run `./mca reset --yes`. It stops everything and deletes the world, map, agent logs, goals and saved frames for all bodies. It keeps skills, reports, sessions and timelapse videos. Run `./mca start` to make a new world.

## What it costs

The game and map run locally. Agent costs depend on your CLI, model and plan. Claude Code reported these costs for two runs on Claude Opus 5.5.

| Run | Time | Cost | Per hour |
| --- | --- | --- | --- |
| survive the first night | 37 min | $4.67 | about $7.50 |
| build a starter base | 3 h | $42.50 | about $14 |

**A run can go past its target time.** If the CLI exits with at least five minutes left, `play` resumes the session with “keep playing.” With less than five minutes left it skips the restart. The deadline won't interrupt a running CLI. Use `./mca halt` to stop it.

`./mca report` adds up Claude Code costs across the selected body's saved sessions. It counts each session's last recorded total once, even after several restarts. If you halt a run, any cost since the last recorded total is missing.

Other CLIs handle their own billing. Their costs don't appear in `./mca report`. OpenCode played on its default free model.

## Troubleshooting

**`./mca start` says the client never joined.** Look at `./mca logs client`. The usual causes:

- `Failed to load GLX`: the game can't find OpenGL. On NixOS, run `./mca setup` again (it writes the library paths the game needs to `run/client/ld-library-path`). Elsewhere, the game needs your distro's Mesa OpenGL libraries.
- `need Xvfb`: install it (`apt install xvfb`, `dnf install xorg-x11-server-Xvfb`) or let the launcher fetch it with Nix.
- `Address already in use`: check which process owns the port. The server bridge uses 25580, the main client uses 25581 and extra clients start at 25601.

**The frame is a menu instead of the world.** The client retries the join every 15 seconds from the title screen, so give it a moment. If it stays there, `./mca logs client` says why.

**The crosshair is on leaves.** The player needs a clear view of the log. Ask the agent to clear the leaves or try another tree. A script that logs the same line 100 times in its last 150 lines sends a `stuck` report and keeps running until the agent intervenes or the script ends.

**Low FPS in `./mca status`.** Expect a 5 FPS cap on extra bodies. Rendering and world ticks run separately. In earlier software rendering tests, one client ran at 15–30 FPS, using about 3.5 cores near 30 FPS, plus about 2 for the server. Four clients on 12 cores managed 6 FPS before the new cap. See [how many players fit](#how-many-players-fit).

**The agent spends ages finding a tree.** In one desert spawn Claude swam 800 blocks for wood. If you'd prefer a fresh spawn, see [how to reset the world](#stop-reset-change-the-goal).

**`./mca report` says there's no report.** The agent writes it before it stops. A session that hits its turn limit or gets halted can end without one. The progress log in the same output still shows what happened.

**Nothing is moving.** The world pauses when all agents are idle. Check `./mca status` for the current goal and `./mca logs agent` for the latest CLI output. The `not playing` label refers only to unattended play. An interactive agent can still be connected.

**A body ignores chat.** Adding a body starts a client if the server is up. To give it an agent, sign in to the CLI, then run `./mca --body codex-1 connect codex` and `./mca --body codex-1 play --agent codex "help build the camp"` for a body named `Codex#1`.

**Your own Minecraft shows the agents with default skins.** The agent skins are drawn by the mod, and your client runs without it.

## How it works

```
agent CLI ──MCP (stdio)──▶ ./mca mcp ──HTTP──▶ Minecraft client (Fabric mod, under Xvfb) ──▶ local server (Fabric, offline mode)
```

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | the agent, through the MCP server (`./mca mcp`) | seconds per decision | picks goals, writes and fixes scripts, keeps the skill library, writes the report |
| Scripts | Lua inside the client mod | once per client tick | walk, mine, fight, eat, and report `done`, `fail`, `died` or `error at line N` |
| Body | a real Minecraft 1.21.11 client | normally 20 ticks a second | keys, mouse look, clicks on what's under the crosshair, inventory and crafting screens, chat |

- **The body is the real game**, launched by [portablemc](https://github.com/mindstorm38/portablemc). Physics, reach, mining speed and inventory rules are the game's own. The agent gathers everything by playing: it has no cheat commands.
- **Time control.** Each client tells the server when it needs the world to run. When all clients request a freeze, manual actions can still advance the clock in small steps.
- **Lua sandbox.** Scripts get 20,000 instructions per tick by default. Exceeding the budget stops the script. While waiting for a script, the agent gets a check-in with a frame at least once a minute.
- **The arena.** A sealed room far from spawn lets the agent try a combat script against spawned zombies before trusting it at night.
- **More bodies.** Each body is its own client with its own MCP server, and all of them join the one local server.
- **Unattended play.** A systemd user service runs `server/play.sh`, which gives the CLI its goal, deadline and MCP server name.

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
