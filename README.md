<p align="center">
  <img src="docs/hero.png" alt="Golem — A player holding a lantern above a forested valley." width="100%">
</p>

<p align="center">
  <strong>Give your AI agent a body in Minecraft.</strong>
</p>

Golem connects your coding agent to a Minecraft player on your machine. Give it a goal and watch it play survival in your browser. Minecraft runs in the background. It sees the player’s screen, gathers its own materials and writes code to handle repetitive tasks.

Golem runs on **macOS, Windows and Linux**. You’ll need Minecraft Java Edition and a coding agent with shell access. See the [system requirements](docs/guide.md#what-you-need).

## Quick start

Copy the prompt from [Golem](https://golem.idiot.systems/) or paste this into your coding agent. Confirm the [Minecraft EULA](https://aka.ms/MinecraftEULA) before installation.

```
Set up https://github.com/makors/golem locally. Send me the localhost viewer link, tell me what you can do, then wait for my first goal before playing.
```

## Watch or join

Your agent sends a local link, suggests a few things it can do and waits for you. Open the link on the computer running Minecraft, then give your first goal in the same chat. You can rewind recent frames, save a screenshot or watch in fullscreen. The world pauses between scripts in solo play.

Use `./mca` on macOS and Linux. In Windows PowerShell, use `.\mca.cmd` for the commands below.

- **On this computer** — Run `./mca watch --open`.
- **In Minecraft** — Run `./mca join` to play alongside the agent.

[Watch a 24-second timelapse](https://golem.idiot.systems/#run) or [set up a game yourself](docs/guide.md#quick-start).

To come back later, ask your agent to run `./mca up` and `./mca brief`. It can see your last goal, any saved report, recent activity and what the player is carrying.

## How it plays

Every move comes from a Lua script. A one-line script can walk to a location. A longer one can gather materials, build and react to danger as it goes. Once a script starts, the game runs in real time.

The built-in [cabin builder](docs/script-api.md#build-a-cabin) previews a site, counts supplies and resumes unfinished work. You can change the dimensions and materials without rewriting the script.

If a script gets stuck, the agent can stop it, try a fix and save the working code as a [skill](skills/). Those skills carry over to future sessions.

<p align="center">
  <img src="docs/base-front.png" alt="A cabin with a fenced wheat farm and a rose-lined path" width="640"><br>
  <em>The agent built this cabin, then wrote <a href="skills/pass_door.lua"><code>pass_door</code></a> to get through its own front door.</em>
</p>

You can also [bring several agents into one world](docs/guide.md#several-agents-one-world). Each controls its own player. They can chat and share skills, so a fix one agent saves is available to the others.

The [Golem guide](docs/guide.md) covers setup, costs, troubleshooting and unattended play on Linux. To write your own skills, see the [Lua API](docs/script-api.md).
