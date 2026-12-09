# Remaining gaps from the mod

An inventory of what is still different from MineColonies, built on 2026-12-04 from four passes:
1. Every "Not done", "Not checked" and "do nothing" note in `docs/parity.md`.
2. The mod's huts (`docs/minecolonies/huts.md`), items (`ModItems`), blocks (`ModBlocks`) and commands (`core/commands`), checked against ours.
3. Every "Ours:" difference in `docs/parity.md`, sorted into ones we could close and ones a vanilla client forces.
4. The `shortcut:` comments in the code.

Size: **S** is under an hour or so, **M** is a day or less, **L** is more. Where: the entry in `docs/parity.md` (by name; line numbers moved as it grew).

Not listed: what is decided as not planned (quests, the scan tool, the mod's crops and foods, plate and pirate armour, the Santa hat, the adventure token, the Ancient Tome glinting only on raid nights, huts' statistics pages, the mod's own sounds such as the off-to-bed voice and the alchemist's, "great food", which needs the mod's foods, re-reading recipes on `/minecraft:reload` (restart after changing data-pack recipes), crafter recipes from data packs (ours are written into the plugin, all the mod's with vanilla results), the decoration controller's level going up with its blocks (ours is a marker the builder doesn't place, so it goes up when the build is done), saving florist compost on the ground (the mod doesn't either), the waypoint block's item (placed by a player it does nothing in the mod), a key to hide the build ghosts (a vanilla client has no custom key binds), the mod's patron flag patterns, the Chef's own recipes (all the mod's foods), and the Architect's Cutter crafting type (Domum Ornamentum's blocks, another mod's)), and differences that only exist because a vanilla client can't show something (custom blocks, screens, models).

## Missing features

Re-audited on 2026-12-08: five passes (gathering, crafting, military and raids, citizens, colony and player systems), each reading the mod's buildings, jobs, AIs, modules and config against `parity.md` and our code. The 2026-12-04 "none left" was wrong: `parity.md` still listed several of these as "No ...".

### Gathering

| Gap | Mod | Size |
|---|---|---|
| Miner levels: pick the level to work, move up a level when one is worked out, repair a level | `MinerLevelManagementModule`, `EntityAIStructureMiner.searchANodeToMine` | M |
| Farmer fields: automatic or manual assignment and a fields list (as the plantation's); a field needs a seed to be assigned | `BuildingFarmer.FarmerFieldsModule` | M |

### Crafting

| Gap | Mod | Size |
|---|---|---|
| Recipe improvement: a finished request may cut each reducible ingredient by one (chance up to 5%, by crafts and skill), and tells the colony | `AbstractCraftingBuildingModule.improveRecipe` | M |
| Idle crafters sit or stand at the blueprint's spots, or wander inside | `AbstractEntityAICrafting.idle` | S–M |
| Minimum stock on huts (up to 5 items a level; research adds more), not just the postbox | `MinimumStockModule` | M |
| Restaurant menu: up to 5 foods a level, served and kept; an empty menu blocks | `RestaurantMenuModule` | M |

### Military and raids

| Gap | Mod | Size |
|---|---|---|
| Hurt citizens call up to 3 guards within 300 blocks (guards within 30), who wake and attack | `EntityCitizen.callForHelp`, `AbstractEntityAIGuard.startHelpCitizen` | S–M |
| Pass-through raid: raiders crossing another colony's land make its citizens hide for 20 s | `AbstractEntityMinecoloniesRaider.onEnterChunk` | S–M |
| Raiders' own combat: archer range and rate, piercing, burning arrows at flyers, melee reach and rate, chase speed and give-up distance, swim speed | `RaiderRangedAI`, `RaiderMeleeAI`, `RaiderConstants` | M |
| Raiders roam a hut they reach for 30 s, and walk about their camp | `RaiderWalkAI.walk` | S–M |
| Every hostile mob attacks citizens and mercenaries (`mobattackcitizens`), not just those that hunt villagers | `EventHandler.onEntityAdded` | M |

### Citizens

| Gap | Mod | Size |
|---|---|---|
| Food by house level (level 3 up: nutrition at least the level + 1), food variety (the least recently eaten first), the better-food and raw-food lines; the cook serves only what a customer may eat | `FoodUtils.canEatLevel`, `getBestFoodForCitizen` | M |
| Citizens pick up items lying within 2 blocks | `CitizenItemUtils.pickupItems` | S–M |
| The citizen window: fulfil a request from the player's inventory; creative skill buttons | `RequestWindowCitizen`, `AdjustSkillCitizenMessage` | S–M |
| Diseases from data packs (ours: three fixed) | `DiseasesListener` | S–M |

### Colony and player systems

| Gap | Mod | Size |
|---|---|---|
| Colony event log (the last 100 builds, births, deaths...) and the statistics page | `eventhooks`, `WindowInfoPage`, `WindowStatsPage` | M |
| Custom ranks | `PermissionsMessage.AddRank` | M |
| Requests: fulfil from the player's inventory and cancel, from the request screen | `UpdateRequestStateMessage`, `TransferItemsRequestMessage` | M |
| Warehouse: sort (level 3 up), storage upgrades (up to 3), courier assignment by hand | `SortBuildingMessage`, `UpgradeWarehouseMessage`, `CourierAssignmentModule` | M |
| Couriers: pickup priority per hut and "pick up now"; several deliveries a trip; tasks by priority and age | `getPickUpPriority`, `ForcePickupMessage`, `JobDeliveryman.getCurrentTask` | M |
| Blueprint entities (item frames, armour stands, paintings) are built | `AbstractEntityAIStructure` SPAWN stage | M |
| The builder's frame stage before solids: only 102 of the mod's 9515 blueprints have frame tags; needs the converter to carry the `hframe`/`vframe` tags, rebuilt packs, and a frame iterator | `BUILD_FRAME`, `BlueprintFrameIterator` | M |
| Colony team colour on name tags; a name style per colony | `TeamColonyColorChangeMessage`, `ColonyNameStyleMessage` | S, M |
| Config: `maxtreesize` (400; ours 200), `foodmodifier`, `workersalwaysworkinrain`, `guardDamageMultiplier`, `guardhealthmult`, `mobattackcitizens`, `creativeresolve`, `allowinfinitesupplychests`, `nosupplyplacementrestrictions`, `allowotherdimcolonies`, `allowinfinitecolonies`, `canplayeruseallytownhallteleport`, `alwaysrendernametag`; fixed at the mod's defaults: `initialcitizenamount`, `maxcitizenpercolony`, the world-spawn distances, `diseasemodifier` | `ServerConfiguration` | M |

## Shortcuts in the code

The remaining `shortcut:` comments: state a restart loses, and performance limits.

| What | File | Size |
|---|---|---|
| Connection pathfinding runs on the main thread | `colony/Connections.java` | M |
