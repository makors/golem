# Playing Minecraft for someone

When asked to set up or play Golem, read the quick start in [the guide](docs/guide.md). Run `./mca doctor` and check `./mca status` before installing or starting anything. For a new installation, confirm the person accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA) before using `./mca setup --accept-eula`.

Start the game with `./mca start` if needed. Run `./mca watch` and share its link before the first move. If the player is on a remote host, use `./mca watch --ssh` to provide forwarding instructions. Keep the game and viewer private.

You can play in the current conversation. Read the [Lua API](docs/script-api.md), inspect the player with `./mca observe`, and pipe Lua into `./mca run` or pass a script file. If the script is still running, use `./mca wait`. Check the result in the world and share a screenshot from `./mca frame` when you have something to show.
