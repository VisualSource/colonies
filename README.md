# Colonies

Colonies is a Paper plugin that recreates the [MineColonies](https://github.com/ldtteam/minecolonies) mod on a server where players join with an unmodded vanilla client.

It is an experiment in how much of MineColonies a vanilla client can show. No client mods are needed; everything uses what vanilla Minecraft and Paper provide. That covers the colony itself, the citizens and their jobs, the huts and builders, requests and couriers, research, guards and raids.

## The approach

The aim is the mod's systems with the mod's numbers: its ranges, timers, level limits, item amounts and order of work. They are read from the mod's source and written as new code. Where something can't be done on a vanilla client, the closest vanilla stand-in takes its place, and [docs/parity.md](docs/parity.md) records the difference.

| The mod has | Colonies uses |
|---|---|
| Citizen entities with their own models and AI | Mannequins (player-shaped entities) with skins, moved by a hidden vanilla mob and a pathfinder of our own |
| Hut blocks, racks, barrels and fields | Vanilla chests, composters, hay bales and trapdoors, tagged and named for what they are |
| Blueprints and the build tool | The mod's blueprints converted into vanilla structure files in data packs. They are previewed with block displays and built block by block by builders |
| The mod's screens (hut menus, citizen info, research tree, request lists) | Paper's dialogs and chest menus |
| Custom items (scepters, scrolls, Build Tool, Ancient Tome) | Vanilla items with a tag and a `custom_model_data` string |
| Colony borders, construction tape, highlights | Block displays |
| Colony map | Vanilla maps |
| Raid and progress bars | Boss bars |
| Advancement tabs | Vanilla advancements, in the original style's data pack |
| Its enchantment (Raider's Bane) | A data pack enchantment |

The mod is used only as a reference; none of its code is copied. Its blueprints are the one thing converted and used, by [tools/convert_blueprints.py](tools/convert_blueprints.py).

## How far it has got

Of the 103 features listed in [docs/parity.md](docs/parity.md), 10 match the mod and 93 work with noted differences. Thirteen more are left out on purpose, such as quests and the scan tool. The list covers nearly every hut, including:
- the builder and the warehouse;
- farmers, miners and the quarrier;
- the crafters;
- the hospital, school, library and university;
- every guard type and the stable;
- the Nether Mine.

It also covers colony-wide systems:
- claims and permissions;
- happiness, sickness and children;
- visitors, raids and PvP;
- colony connections and chunk loading.

[docs/test-plan.md](docs/test-plan.md) is the in-game checklist.

## Installing

Colonies needs Paper 26.3.

1. Get `Colonies-<version>.jar` and the data packs from the [releases](../../releases). Put the jar in `plugins/`.
2. Put the data packs in `world/datapacks/`.
   - `minecp-original` is always needed. Other styles borrow huts from it, and it carries the Raider's Bane enchantment.
   - Then add the style packs you want: `medievaloak`, `medievalspruce`, `medievalbirch`, `medievaldarkoak` and `cavern`.
3. Start the server, then set options in `plugins/Colonies/config.yml`.

In game, craft a Supply Camp or Supply Ship and place it. Then place the Town Hall it comes with. The command is `/colonies`.

## The optional resource pack

Players don't need any resource pack. Without one, huts look like chests and the items keep their vanilla look. Each player can choose to use a pack that shows the mod's models instead.

The pack is built from the MineColonies jar (and Structurize jar) you have yourself:

```sh
python3 tools/build_resourcepack.py --minecolonies <minecolonies.jar> --structurize <structurize.jar>
```

It writes `build/minecp-resourcepack-<version>.zip`. The mod's art is "All Rights Reserved", so the pack is not in this repository or its releases. Keep the pack you build private.

The pack shows the mod's models for items in a plain vanilla client. Placed huts and storage racks are a different matter: they are chests in the world, and only a client mod can give a chest a new model. To see them as the mod's blocks, install one of these on your client:

- [OptiFine](https://optifine.net), or
- [Entity Model Features](https://modrinth.com/mod/entity-model-features) (EMF), on Fabric or NeoForge.

The pack converts the mod's hut and rack models into OptiFine CEM chest models. The plugin sends each hut chest's name to clients, and the pack picks the model by that name. Without either mod, huts stay plain chests.

If you use Better Block Entities, turn off its chest optimization. Otherwise the models show only while a chest is open.

## Building from source

```sh
./gradlew build        # the plugin jar: build/libs/Colonies-<version>.jar
./gradlew test         # unit tests
./gradlew runServer    # a local test server in run/
```

The data packs need the mod's source, for its blueprints, cloned at `minecolonies/`:

```sh
git clone --depth 1 -b version/main https://github.com/ldtteam/minecolonies.git minecolonies
./gradlew datapacks          # build/datapacks/minecp-<style>-<version>.zip
./gradlew installDatapacks   # also into run/world/datapacks/
```

Both data pack tasks need Python 3. Pushing a `v*.*.*` tag builds and publishes a release ([.github/workflows/release.yml](.github/workflows/release.yml)).

For working on the code, read [AGENTS.md](AGENTS.md) and [docs/minecolonies/](docs/minecolonies/), an index of the mod's source by hut and system.
