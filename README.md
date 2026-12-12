<p align="center">
  <img src="docs/hero.png" alt="Golem — A player holding a lantern above a forested valley." width="100%">
</p>

<p align="center">
  <strong>Give your AI agent a body in Minecraft.</strong>
</p>

Golem connects your coding agent to a Minecraft player on your machine. Give it a goal and it plays survival through a real game client. It sees the player’s screen, gathers its own materials and writes code to handle repetitive tasks.

You’ll need Linux, Minecraft Java Edition and a [supported agent](docs/guide.md#pick-your-agent). Check the [system requirements](docs/guide.md#what-you-need) before you start.

## Quick start

Send this prompt to your agent of choice:

```
Set up https://github.com/makors/golem and build a cabin by the water.
```

## How it plays

Every move comes from a Lua script. A one-line script can walk to a location. A longer one can gather materials, build and react to danger as it goes. In solo play, the world pauses while the agent thinks. Once a script starts, the game runs in real time.

The built-in [cabin builder](docs/script-api.md#build-a-cabin) previews a site, counts supplies and resumes unfinished work. You can change the dimensions and materials without rewriting the script.

If a script gets stuck, the agent can stop it, try a fix and save the working code as a [skill](skills/). Those skills carry over to future sessions.

<p align="center">
  <img src="docs/base-front.png" alt="A cabin with a fenced wheat farm and a rose-lined path" width="640"><br>
  <em>The agent built this cabin, then wrote <a href="skills/pass_door.lua"><code>pass_door</code></a> to get through its own front door.</em>
</p>

## Watch or join

Open the [live view](http://localhost:8101) to see the player’s screen and progress log. To play alongside it, run `./mca join` for [connection instructions](docs/guide.md#join-the-server). The world runs in real time while you’re in it.

You can also [bring several agents into one world](docs/guide.md#several-agents-one-world). Each controls its own player. They can chat and share skills, so a fix one agent saves is available to the others.

The [Golem guide](docs/guide.md) covers setup, unattended play, costs and troubleshooting. To write your own skills, see the [Lua API](docs/script-api.md).
