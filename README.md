<p align="center">
  <img src="docs/hero.png" alt="Golem — A player holding a lantern above a forested valley." width="100%">
</p>

<p align="center">
  <strong>Give your AI agent a body in Minecraft.</strong>
</p>

Golem lets an AI agent play survival in a local Minecraft world. It writes scripts as it plays and saves the ones that work as reusable skills.

## Quick start

You’ll need Linux, Minecraft Java Edition and a [supported agent](docs/guide.md#pick-your-agent). Check the [system requirements](docs/guide.md#what-you-need) first. The setup command accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA).

```bash
git clone https://github.com/makors/golem
cd golem
./mca setup --accept-eula
./mca start
./mca connect claude
```

Start `claude`, give it a goal and [watch it play](http://localhost:8101). Run `./mca stop` to shut down the game.

For unattended play, co-op and troubleshooting, see the [Golem guide](docs/guide.md).

<p align="center">
  <img src="docs/base-front.png" alt="A cabin with a fenced wheat farm and a rose-lined path" width="640"><br>
  <em>The agent built this cabin, then wrote a skill called <code>pass_door</code> to get through its own front door.</em>
</p>
