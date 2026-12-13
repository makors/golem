# Playing Minecraft for someone

When asked to set up or play Golem, read the quick start in [the guide](docs/guide.md). Run `./mca doctor` and check `./mca status` before installing or starting anything. If the person has already told you they accepted the [Minecraft EULA](https://aka.ms/MinecraftEULA), run `./mca up --accept-eula` to set up and start the game. Otherwise ask before accepting on a new installation. Allow several minutes for downloads and world generation. Handle setup yourself.

For an existing installation run `./mca up`. Run `./mca watch` and verify the viewer works. Share only the `http://127.0.0.1:…/` link it prints. The link opens on the computer running Minecraft. Do not publish the viewer, set up forwarding or send a remote URL.

For setup alone, lead with the link, then briefly explain what you can do in this world. Give two or three examples, such as scouting a river, building a house or planting a farm. Ask what to do first and end the turn. Leave the player idle. Do not run a demo, move, start a script or launch unattended play. If the person asks you to wait, wait even if they mention a possible project.

Once the person gives you a gameplay goal, use `./mca brief` to catch up and work toward it in this conversation.

You can play in the current conversation. Use `./mca docs <topic>` to search the [Lua API](docs/script-api.md) and `./mca skills` to see saved scripts, inspect the player with `./mca observe`, and pipe Lua into `./mca run` or pass a script file. If the script is still running, use `./mca wait`. Check the result in the world and share a screenshot from `./mca frame` when you have something to show.
