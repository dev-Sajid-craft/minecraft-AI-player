# minecraft-AI-player
this project helps lonely player getting a friend to play minecraft

A server-side Fabric mod for **Minecraft Java 26.3** that adds AI players who keep playing even when no humans are online.

## Install
1. Set up a Fabric server for Minecraft 26.3 (Fabric Loader 0.19.5 or newer, Java 25).
2. Put [Fabric API](https://modrinth.com/mod/fabric-api) for 26.3 in the `mods` folder.
3. Put `minecraft-ai-player-1.0.0.jar` from [Releases](../../releases) in the `mods` folder.
4. Start the server and run `/ai spawn Alex` (operator or console).

Players joining the server do not need the mod.

## Commands
| Command | What it does |
|---|---|
| `/ai spawn <name>` | Add an AI player (3-16 letters, digits, `_`). A removed name gets its progress back. |
| `/ai remove <name>` | Remove an AI player |
| `/ai list` | All AI players and what they are doing |
| `/ai info <name>` | Health, food, position, inventory and statistics |
| `/ai pause` / `/ai resume` | Freeze or unfreeze all AI behaviour |
| `/ai reload` | Reload the config file |

## Config: `config/minecraft-ai-player.json`
Created on first start. `autoSpawn` lists names to spawn on every start. `keepServerAwake` stops vanilla's
"pause when empty" while AI players exist. Turn `allowBlockBreaking` or `allowBuilding` off to protect your world.

AI memory is saved in `<world>/ai_players/`; inventory and health are saved in normal player data.

## What the AI does
Explores, chops natural trees, crafts wood, stone and iron tools and iron armour, mines stone, coal and exposed
or nearby iron, hunts animals, harvests crops, eats, fights or flees from hostile mobs and attackers, builds a
small shelter at night when weak, smelts, goes back for items after dying, and avoids places where it died.

## Good to know
- AI players count as players: they use `max-players` slots and count towards the sleeping percentage.
  If night will not skip, lower the `players_sleeping_percentage` game rule.
- They only chop logs that look like part of a tree, but they do dig dirt, stone and sand.
- Crafting and smelting are handled by the mod (no crafting screen; one coal smelts up to eight items).
- They do not use beds, portals, bows, shields or boats, and do not chat.

## Build from source
`gradle build` with Gradle 9.6.0 and Java 25. The jar is written to `build/libs/`. The build also runs a headless game test.
