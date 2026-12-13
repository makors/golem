# Golem guide

## What you need

| Requirement | Details |
| --- | --- |
| Minecraft | A copy of Java Edition. Setup downloads the client from Mojang. The local server listens on `127.0.0.1` in offline mode. The player joins without a Microsoft login. |
| Machine | Linux with systemd user services. Tested on NixOS with software rendering. A GPU is optional. |
| Room for one player | About 6 free cores, 6 GB of free RAM and 2 GB of disk to start. The server heap is 2–4 GB. Allow about 1.4 GB per client and extra disk for frames. |
| Tools | `git`, `curl`, `python3`, [`uv`](https://docs.astral.sh/uv/) (includes `uvx`) and Mesa OpenGL for software rendering. Timelapses need `ffmpeg`. |
| Java and display | With Nix, setup can fetch Java and the client launcher can fetch Xvfb. Otherwise put JDK 25 or newer (`java` and `javac`) and `Xvfb` on your PATH. The server needs Java 21 or newer. |
| Agent | Install and sign in to a [supported agent](#pick-your-agent). |

## Quick start

Copy the prompt from [Golem](https://golem.idiot.systems/) into your coding agent on the computer where you want to play. If you’ve already accepted the Minecraft EULA, tick the box before copying to tell your agent. Otherwise it should ask first.

The agent sets up Minecraft, sends you a localhost viewer link and suggests a few things it can do. Open the link on that computer. The player waits until you give a goal in the same conversation.

For manual setup, use a Linux terminal. The [Minecraft EULA](https://aka.ms/MinecraftEULA) must be accepted by the person setting up the game before running the setup command.

```bash
git clone https://github.com/makors/golem
cd golem
./mca up --accept-eula --open
```

Omit `--open` to just print the local viewer link. On subsequent visits, use `./mca up` to rejoin your existing world and `./mca brief` to catch up. Use `./mca doctor` for a read-only setup check. Minecraft runs on a virtual display in the background. If you see **World paused**, the solo game is waiting for a script.

### Play from the current conversation

Any agent that can run shell commands on the game host can play immediately. Ask it to read the [Lua API](script-api.md), run `./mca observe` and write a short Lua script for the first task. Try this from the checkout to see the player turn and look around.

```bash
./mca observe
./mca observe map
./mca run <<'LUA'
for yaw = 0, 350, 10 do
  look(yaw, 10)
  sleep(2)
end
return "Looked around"
LUA
```

Use `./mca run path/to/script.lua` for a file. The command checks in after 30 seconds by default. If it returns `"finished":false`, the script is still playing. Use `./mca wait` to follow it, `./mca frame` for a screenshot, or `./mca halt` to release the player. Use `./mca observe blocks oak_log --radius 16` for a targeted search.

Look up a function with `./mca docs walkNear`. List reusable scripts with `./mca skills`, inspect one with `./mca skills chop_logs` and run it with `./mca run --skill chop_logs`.

### Connect an agent or leave it playing

To use native MCP tools, register your [agent CLI](#pick-your-agent) once, then open a session with those tools loaded. For example, run `./mca connect claude`, launch Claude Code and ask it to gather wood and build a shelter.

For unattended play, [review permissions](#pick-your-agent) and [costs](#what-it-costs) first. Then run `./mca play --agent claude "Build a cabin by the water" 1` for up to an hour. The player runs in a user service. Closing the browser or terminal lets it continue. Use `./mca halt` to end the run early and `./mca stop` to shut down the game and viewer.

## Pick your agent

`./mca connect <agent>` registers the tools with that agent's CLI. `./mca play --agent <agent>` runs it headless toward a goal. Claude Code is the default.

| Agent | Connect once per body | Play unattended |
| --- | --- | --- |
| Claude Code | `./mca connect claude` | `./mca play "<goal>" [duration]` |
| OpenCode | `./mca connect opencode` | `./mca play --agent opencode "<goal>" [duration]` |
| Devin | `./mca connect devin` | `./mca play --agent devin "<goal>" [duration]` |
| Codex | `./mca connect codex` | `./mca play --agent codex "<goal>" [duration]` |

Claude Code, OpenCode and Devin have played unattended. Codex tool registration was tested. A full Codex run is unverified. Sign in with `codex login` first.

**Permissions matter for unattended play.** Claude Code preapproves the body's MCP tools. OpenCode runs with `--auto`. Devin uses `--permission-mode dangerous`, and `connect devin` marks this project's `run/` directory as trusted. Codex bypasses approvals and its sandbox. Use a machine and user account where you're comfortable granting that access.

For another MCP client, register `./mca mcp` as a stdio server.

## Live view

Open [127.0.0.1:8101](http://127.0.0.1:8101/) or run `./mca watch --open` on the game computer. Use `./mca --body Codex#1 watch` to look up another player’s link. The read-only viewer shows the player’s perspective, health, food, coordinates and recent activity. It works without a Cloudflare account or a public stream.

Drag the slider to inspect the latest 120 saved frames from this client session. **Go live** returns to the stream. The activity list and player stats stay current as you rewind. Use the camera button to save the displayed frame. Closing the tab stops live video capture while regular timelapse recording continues.

The viewer binds to `127.0.0.1`. The link always points to the device where you open it. Setup does not create a tunnel or publish a stream. Keep the viewer private because activity can include chat.

Run `./mca join` for [multiplayer instructions](#join-the-server).

```bash
./mca status                   # server, client, the current goal, the last lines of progress
./mca logs progress            # one line per thing that happened, live
./mca logs agent               # follow the latest play session (Claude transcript or CLI output)
./mca frame                    # one screenshot of what the agent sees, saved to run/frame.png
./mca timelapse                # today's first-person frames as a 24 fps mp4
```

The client saves a frame about every 3 seconds during play. The timelapse skips frozen stretches. Use `./mca timelapse YYYY-MM-DD` for an earlier day.

## Join the server

Golem starts a dedicated Fabric server. Open Minecraft Java **1.21.11** with a different player name from the agent. Choose **Multiplayer → Direct Connection** and enter `127.0.0.1:25565`. You can use a vanilla client.

On another computer, use an SSH account on the host. Run this on the computer where you play, replacing `you@host`, and leave it open.

```bash
ssh -NT -o ExitOnForwardFailure=yes -L 127.0.0.1:25565:127.0.0.1:25565 you@host
```

Connect to the same `127.0.0.1:25565` in Minecraft. If the local port is busy, change the first port to `25566` and connect to `127.0.0.1:25566`. On the host, `./mca join you@host` prints the command and lists online players.

Keep the offline server on loopback. It accepts player names without Microsoft authentication. Never forward its port on your router. While you're connected, time passes for everyone, including idle agents. Leave them somewhere safe. When you disconnect, idle agents can pause the world again.

## Faster play and verification

Agents play entirely through Lua. Start with `observe`, then send a short program to `run`. For example, to walk within reach of a crafting table and craft a chest, use this as the source.

```lua
walkNear(-17, 70, 16)
craft("chest", 1)
return count("chest")
```

| MCP tool | Purpose |
| --- | --- |
| `observe` | Inspect status, full state, screen, map, events, blocks or items. Use `view="check"` and a plan of `[x,y,z,"oak_door open=false"]` rows to verify blocks. |
| `run` | Start temporary Lua with `source` or a saved script with `skill`. A new run replaces the previous one. Use `arena=true` to test separately. |
| `wait` | Wait for completion, an alert or a check-in. |
| `stop` | Cancel the script and optionally write a session report. |
| `skills` | List, read or save shared Lua scripts. |
| `docs` | Read the Lua reference or search for a topic such as `build` or `walkNear`. |

Top-level actions wait for completion. For [background reactions](script-api.md#events), register callbacks in the same script. Use `observe(view="screen")` for a screenshot. Set `MCA_ACTION_FRAMES=on` or `off` to force or suppress automatic frames in script replies. Set `MCA_FEEDBACK=full` for nearby blocks.

For a [cabin](script-api.md#build-a-cabin), pass this source to `run`. Check the preview for conflicts and shortages before repeating with `preview=false`.

```lua
build({blueprint="cabin", origin={12,68,30}, preview=true})
```

After upgrading an existing installation, run `./mca build`, then `./mca restart` when everyone is ready to disconnect. Reconnect your agent so it discovers the six tools.

Run `./mca evaluate` for the latest Claude transcript or pass a path to `transcript.jsonl`. It counts calls, errors, script outcomes and images, then replays the recorded replies through the compact defaults. The text comparison counts JSON characters for manual actions and scripts. Use `./mca evaluate --tokens` to count the same JSON with the optional `o200k_base` tokenizer as an estimate. This downloads the tokenizer with uv and processes the transcript locally. Replaying replies cannot predict a new run’s decisions, total tokens or cost.

## Reports and saved files

| Where | What |
| --- | --- |
| `./mca report` | latest report, last 30 progress lines, death, script and skill counts, and recorded Claude Code costs |
| http://localhost:8100 | BlueMap, a 3D map of the world |
| `run/frames/<date>/` | first-person screenshots, one every 3 s of play |
| `skills/` | scripts that worked, with notes on when to use them. The next run starts with them |
| `run/agent-logs/progress.log` | the progress log as a file |
| `run/agent-logs/events.jsonl` | every event, including death replays |
| `run/sessions/<time>/` | run log and Claude transcript (`transcript.jsonl`) or other CLI output (`output.log`) |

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

`play --agent` changes the body's skin to the agent's logo and keeps its player name. Use `./mca skin codex` or supply a 64×64 PNG with `./mca skin file.png`. The skins are drawn by the mod: the agents see them, and a vanilla client that joins sees default skins.

**They talk.** Scripts can call `chat` and `whisper`, and a chat message wakes an agent that is waiting on a script. Scripts get `onChat(fn(from, text, direct))` and `whisper(player, msg)`.

**They share the clock.** The world can freeze when every agent is idle and no human is playing. One running script or agent in real-time control keeps time moving for everyone.

**They share skills.** `skills/` belongs to the world, so a fix by one agent reaches all of them.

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

Choose a duration such as `15m` or `1h`. Plain numbers still mean hours and the default is four hours. At the deadline systemd stops the agent and Golem requests a stop for the active Lua script. The game stays open. A report may be missing if the session ends mid-turn. The agent can finish early with `stop` and `goal_complete=true`. Clean exits with at least five minutes remaining resume automatically. CLI errors stop the run. Use `./mca halt` to stop early.

`./mca report` adds up Claude Code costs across the selected body's saved sessions. It counts each session's last recorded total once, even after several restarts. If you halt a run, any cost since the last recorded total is missing.

Other CLIs handle their own billing. Their costs don't appear in `./mca report`.

## Troubleshooting

**`./mca start` says the client never joined.** Look at `./mca logs client`. The usual causes:

- `Failed to load GLX`: the game can't find OpenGL. On NixOS, run `./mca setup` again (it writes the library paths the game needs to `run/client/ld-library-path`). Elsewhere, the game needs your distro's Mesa OpenGL libraries.
- `need Xvfb`: install it (`apt install xvfb`, `dnf install xorg-x11-server-Xvfb`) or let the launcher fetch it with Nix.
- `Address already in use`: check which process owns the port. The server bridge uses 25580, the main client uses 25581 and extra clients start at 25601.

**The frame is a menu instead of the world.** The client retries the join every 15 seconds from the title screen, so give it a moment. If it stays there, `./mca logs client` says why.

**The crosshair is on leaves.** The player needs a clear view of the log. Ask the agent to clear the leaves or try another tree. A script that logs the same line 100 times in its last 150 lines sends a `stuck` report and keeps running until the agent intervenes or the script ends.

**Low FPS in `./mca status`.** Expect a 5 FPS cap on extra bodies. Rendering and world ticks run separately. In earlier software rendering tests, one client ran at 15–30 FPS, using about 3.5 cores near 30 FPS, plus about 2 for the server. Four clients on 12 cores managed 6 FPS before the new cap. See [how many players fit](#how-many-players-fit).

**The agent spends ages finding a tree.** If you'd prefer a fresh spawn, see [how to reset the world](#stop-reset-change-the-goal).

**`./mca report` says there's no report.** The agent writes it before it stops. A session that hits its turn limit or gets halted can end without one. The progress log in the same output still shows what happened.

**Nothing is moving.** The world pauses when all agents are idle. Check `./mca status` for the current goal and `./mca logs agent` for the latest CLI output. The `not playing` label refers only to unattended play. An interactive agent can still be connected.

**A body ignores chat.** Adding a body starts a client if the server is up. To give it an agent, sign in to the CLI, then run `./mca --body codex-1 connect codex` and `./mca --body codex-1 play --agent codex "help build the camp"` for a body named `Codex#1`.

**Your own Minecraft shows the agents with default skins.** The agent skins are drawn by the mod, and your client runs without it.

## How it works

The agent sees the player’s screen and writes Lua scripts for tasks like chopping trees. If a script gets stuck, the agent can try a smaller script, fix the code and save it as a skill. In solo play, the world pauses while the agent thinks.

```
agent CLI ──MCP (stdio)──▶ ./mca mcp ──HTTP──▶ Minecraft client (Fabric mod, under Xvfb) ──▶ local server (Fabric, offline mode)
```

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | the agent, through the MCP server (`./mca mcp`) | seconds per decision | picks goals, writes and fixes scripts, keeps the skill library, writes the report |
| Scripts | Lua inside the client mod | once per client tick | walk, mine, fight, eat, and report `done`, `fail`, `died` or `error at line N` |
| Body | a real Minecraft 1.21.11 client | normally 20 ticks a second | keys, mouse look, clicks on what's under the crosshair, inventory and crafting screens, chat |

- **The body is the real game**, launched by [portablemc](https://github.com/mindstorm38/portablemc). Physics, reach, mining speed and inventory rules are the game's own. The agent gathers everything by playing: it has no cheat commands.
- **Time control.** Each client tells the server when it needs the world to run. Solo play pauses between scripts.
- **Lua sandbox.** Scripts get 20,000 instructions per tick by default. Exceeding the budget stops the script. While waiting for a script, the agent gets a check-in with a frame at least once a minute.
- **The arena.** A sealed room far from spawn lets the agent try a combat script against spawned zombies before trusting it at night.
- **More bodies.** Each body is its own client with its own MCP server, and all of them join the one local server.
- **Unattended play.** A systemd user service runs `server/play.sh`, which gives the CLI its goal, deadline and MCP server name.

The script API is in [docs/script-api.md](script-api.md). The design, the launcher choice and the limits of time control are in [docs/PLAN.md](PLAN.md).

## Repository

| Path | What it is |
| --- | --- |
| `mca` | the control script: setup, start, play, connect, body, report, frame, reset |
| `mod/` | one Fabric mod for both sides: the agent's body and Lua runtime in the client, time control and the arena in the server |
| `agent/` | the MCP server (Python) |
| `server/` | pinned versions, server and client settings, the client launcher, the unattended play loop, the agent skins |
| `skills/` | Lua scripts the agents saved because they worked |
| `docs/` | script API, design notes, screenshots, Glyph and banner |
| `assets/` | Golem app icon and wordmark |
| `run/` | made by setup, ignored by git: the world, the client, logs, frames, reports, sessions |
