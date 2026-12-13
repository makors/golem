# Playing Minecraft for someone

When asked to set up or play Golem, read the quick start in [the guide](docs/guide.md). Run `./mca doctor` and check `./mca status` before installing or starting anything. If the person has already told you they accepted the [Minecraft EULA](https://aka.ms/MinecraftEULA), run `./mca up --accept-eula` to set up and start the game. Otherwise ask before accepting on a new installation. Allow several minutes for downloads and world generation. Handle setup yourself.

For an existing installation run `./mca up` and `./mca brief`. Run `./mca watch` and share its link before the first move. If the player is on a remote host, use `./mca watch --ssh` to provide forwarding instructions. Keep the game and viewer private. Continue playing toward the requested goal in this conversation once you share the link.

You can play in the current conversation. Use `./mca docs <topic>` to search the [Lua API](docs/script-api.md) and `./mca skills` to see saved scripts, inspect the player with `./mca observe`, and pipe Lua into `./mca run` or pass a script file. If the script is still running, use `./mca wait`. Check the result in the world and share a screenshot from `./mca frame` when you have something to show.
