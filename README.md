<!-- Hero image goes here once there is a world worth showing (BlueMap render or timelapse still). -->

<h1 align="center">minecraft-agent</h1>

<p align="center">
  <b>Leave it running. Come back to a world.</b> An LLM that plays survival Minecraft for hours, on its own server.
</p>

<p align="center">
  <a href="#status"><img alt="Status" src="https://img.shields.io/badge/status-early%2C%20nothing%20works%20yet-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d"></a>
  <a href="https://www.minecraft.net/en-us/store/minecraft-java-bedrock-edition-pc"><img alt="Minecraft" src="https://img.shields.io/badge/Minecraft-Java%20Edition-2a2a2d?style=flat-square&labelColor=171718&color=2a2a2d"></a>
</p>

<p align="center">
  <a href="#status">Status</a> &nbsp;·&nbsp;
  <a href="#how-it-works">How it works</a> &nbsp;·&nbsp;
  <a href="#why-not-mineflayer">Why not Mineflayer</a> &nbsp;·&nbsp;
  <a href="#run">Run</a> &nbsp;·&nbsp;
  <a href="docs/PLAN.md">Plan</a>
</p>

<br>

minecraft-agent is Claude playing a regular Minecraft Java world as a server-side fake player, writing its own scripts, dying, and fixing them.

| You leave it with | You come back to |
| --- | --- |
| "Survive the first night." | A dirt hut, a stack of rotten flesh, and a `survive_night` script on version 4. |
| "Get iron tools." | A strip mine, a furnace, iron tools, and a note on why version 2 of `strip_mine` fell into lava. |
| "Build a base and a farm." | A walled base on the map, a wheat farm, and a report: what it built, what failed, what it learned. |

<sub>These are the goal, not results. Nothing above has happened yet.</sub>

## Status

Early. There is a plan and no code. The first step is a Fabric server with a fake player.

```
[ ] 1. Fabric server + fake player + /tick
[ ] 2. Mod: script sandbox + event API
[ ] 3. LLM loop: write a script, run it, read the result, fix it
```

## How it works

Two layers. The slow one thinks; the fast one plays.

| Layer | Who | Speed | Job |
| --- | --- | --- | --- |
| Planner | Claude | Seconds per decision, game frozen meanwhile | Picks the next goal, writes and fixes scripts, keeps the skill library |
| Scripts | Sandboxed JS or Lua inside the server mod | Every tick (20/s) | Moves, looks, mines, fights, places; reports `done`, `stuck`, `died`, `error at line N` |

```js
onMobNear(8, mob => { if (mob.type === "zombie") attack(mob) })
onHurt(() => { if (health() < 6) report("low health") })
```

## Why not Mineflayer

Mineflayer re-implements the client protocol, so its physics and rules drift from the real game. Here the agent is a server-side fake player (the way Carpet does it): real physics, real reach, real inventory rules. `/tick freeze` stops the world while Claude thinks, so slow decisions do not get it killed.

## Run

Setup comes with step 1. For now there is nothing to run.

```bash
# coming with step 1: Fabric server + fake player
```

## Repository

| Path | What it is |
| --- | --- |
| `docs/PLAN.md` | The design, build order, and open questions. Start here. |
| `server/` | *(planned)* Fabric server config, world, and NixOS setup |
| `mod/` | *(planned)* Fabric mod: fake player, script sandbox, event API |
| `agent/` | *(planned)* The LLM loop: observe, write a script, run it, read the result |
| `skills/` | *(planned)* Scripts that worked, e.g. `fight_zombie`, `strip_mine`, `wheat_farm` |
| `assets/` | Icon |

<br>

<p align="center">
  <img src="assets/icon.svg" alt="minecraft-agent" width="40">
  <br>
  <sub>The agent will die to creepers. It is writing a script about it.</sub>
</p>
