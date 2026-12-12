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

This example uses Claude Code. For another CLI, use the [matching connect and play commands](#pick-your-agent) below. The setup flag accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA).

```bash
git clone https://github.com/makors/golem
cd golem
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
Use your Minecraft tools to gather wood, build a shelter and survive the first night.
```

Run `./mca help` for common commands. Golem keeps the original `minecraft-agent` identifier for MCP tools and systemd services.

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

## Live view

Open **http://localhost:8101** for the live view: the agent's screen as it plays, what it's doing, and the progress log as it's written. It's one small page with an MJPEG stream.

The page listens on localhost. From another computer, tunnel it over SSH:

```bash
ssh -L 8101:localhost:8101 you@the-box     # then open http://localhost:8101
```

Run `./mca join` for [multiplayer instructions](#join-the-server).

```bash
./mca status                   # server, client, the current goal, the last lines of progress
./mca logs progress            # one line per thing that happened, live
./mca logs agent               # follow the latest play session (Claude transcript or CLI output)
./mca frame                    # one screenshot of what the agent sees, saved to run/frame.png
./mca timelapse                # today's first-person frames as a 24 fps mp4
```

The client saves a frame about every 3 seconds during play, including manual steps. The timelapse skips frozen stretches. Use `./mca timelapse YYYY-MM-DD` for an earlier day.

## Join the server

Golem starts a dedicated Fabric server. Open Minecraft Java **1.21.11** with a different player name from the agent. Choose **Multiplayer → Direct Connection** and enter `127.0.0.1:25565`. You can use a vanilla client.

On another computer, use an SSH account on the host. Run this on the computer where you play, replacing `you@host`, and leave it open.

```bash
ssh -NT -o ExitOnForwardFailure=yes -L 127.0.0.1:25565:127.0.0.1:25565 you@host
```

Connect to the same `127.0.0.1:25565` in Minecraft. If the local port is busy, change the first port to `25566` and connect to `127.0.0.1:25566`. On the host, `./mca join you@host` prints the command and lists online players.

Keep the offline server on loopback. It accepts player names without Microsoft authentication. Never forward its port on your router. While you're connected, time passes for everyone, including idle agents. Leave them somewhere safe. When you disconnect, idle agents can pause the world again.

## Faster play and verification

For a [cabin](script-api.md#build-a-cabin), call the MCP tool `build` with a northwest floor position. Start with a preview.

```json
{"origin":[12,68,30],"preview":true,"materials":{"walls":"oak_planks","roof":"spruce_stairs"}}
```

Clear conflicts and stock materials, then repeat with `preview` set to `false`. Supply optional chest and crafting table coordinates to fetch and craft materials. The same call resumes unfinished work.

For a few predictable actions, send one `act_sequence` call. For example, walk within reach of a crafting table, then craft a chest.

```json
{"steps":[{"action":"walk_near","x":-17,"y":70,"z":16},{"action":"craft","item":"chest","count":1}]}
```

The tool checks all 1–12 steps before starting. It stops on a failed job, chat, damage or other warnings. Earlier actions stay applied. Use Lua for loops, branching and reactions that need to run every tick.

Use `check_blocks` to compare a plan with the world in a single snapshot. This example checks a closed door, a window and an empty space.

```json
{"plan":[[-16,70,19,"oak_door open=false"],[-19,71,15,"glass"],[-16,72,19,"air"]]}
```

Provide up to 256 rows. Enclosed, unloaded or distant positions beyond 32 blocks are unknown and don't count as matches. Use `see` for appearance and `observe` for the full inventory and surroundings.

Routine manual actions return inventory changes. Script results keep the inventory. Screenshots are automatic for look actions, script check-ins, failed jobs and danger. Set `MCA_ACTION_FRAMES=on` or `off` in the MCP process to force or suppress automatic images. Explicit `see` always requests one. Set `MCA_FEEDBACK=full` to keep nearby blocks and full inventory in individual action responses. Restart the MCP connection after changing settings.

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

## Take the wheel

Ask the agent to “take manual control and dig yourself out.” Its `take_control` tool pauses the script. The agent can then use `walk_to`, `mine_block`, `attack`, `craft` or `look`. Actions return [compact feedback](#faster-play-and-verification). `release_control` resumes the script.

In solo play, manual actions advance the frozen world a few ticks at a time. Ask for `realtime` to keep the world running between actions.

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

**They talk.** Agents have `chat` and `whisper` tools, and a chat message wakes an agent that is waiting on a script. Scripts get `onChat(fn(from, text, direct))` and `whisper(player, msg)`.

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

**A run can go past its target time.** After verifying the goal, the agent can call `write_report` with `goal_complete=true` to prevent another restart. Otherwise, if the CLI exits with at least five minutes left, `play` resumes the session with “keep playing.” With less than five minutes left it skips the restart. The deadline won't interrupt a running CLI. Use `./mca halt` to stop it.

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

The agent sees the player’s screen and writes Lua scripts for tasks like chopping trees. If a script gets stuck, the agent can take over one move at a time, fix the code and save it as a skill. In solo play, the world pauses while the agent thinks.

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
