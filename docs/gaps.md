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
| The lumberjack never grows the mushrooms and fungi it replants (vanilla needs bone meal for those); it doesn't turn netherrack into nylium to plant a fungus | `BuildingLumberjack.bonemealFungi`, `placeSaplings` | S–M |
| Wart blocks never drop their fungus (4%) | `EntityAIWorkLumberjack.increaseBlockDrops` | S |
| Lumberjack: search 50 blocks, +5 a failed search up to 150, 400 ticks' wait; ours 16 + 8 a level, 200 ticks (no note) | `EntityAIWorkLumberjack.walkToTree` | S |
| Lumberjack gathers saplings in its zone when out of trees (zone restriction on) | `gathering2` | S |
| Lumberjack walks faster with Focus (and the courier and healer with theirs) | `JobLumberjack.onLevelUp` | S |
| Miner levels: pick the level to work, move up a level when one is worked out, repair a level | `MinerLevelManagementModule`, `EntityAIStructureMiner.searchANodeToMine` | M |
| Farmer fields: automatic or manual assignment and a fields list (as the plantation's); a field needs a seed to be assigned | `BuildingFarmer.FarmerFieldsModule` | M |
| Farm field size: the four sides together up to 20, each at least 1; ours each side up to 5 | `FarmField.MAX_RANGE` | S |
| Workers don't eat what they work with: farmer (its seeds, wheat), swineherd and rabbit hutch (carrots), beekeeper (honey bottles), cowhand and shepherd (wheat), baker (wheat, its task's ingredients and result) | each building's `canEat` | S |
| Recipe mode on the farmer, lumberjack and miner too | `FARMER_SETTINGS`, `FORESTER_SETTINGS`, miner settings | S |
| A pond with flowing water is second-rate: the fisherman complains and looks for another | `Pond.checkPond`, `messagesuboptimalpond` | S |
| Trips to the hut: the farmer after 64 actions, the miner after level x 64 (ours by items carried); stems planted by skipping beside a planted one | `getActionsDoneUntilDumping`, `prevPos` | S |

### Crafting

| Gap | Mod | Size |
|---|---|---|
| Recipe improvement: a finished request may cut each reducible ingredient by one (chance up to 5%, by crafts and skill), and tells the colony | `AbstractCraftingBuildingModule.improveRecipe` | M |
| Smeltery ore list: ores it mustn't smelt or ask for | `ITEMLIST_ORE`, `EntityAIWorkSmelter` | S |
| The Bakery learns recipes only from level 3 | `BuildingBaker.CraftingModule.getSupportedCraftingTypes` | S |
| The Fletcher works in the rain | `FLETCHER_WORK` | S |
| Recipe order: move recipes up and down (priority mode takes the first) | `switchOrder` | S |
| Idle crafters sit or stand at the blueprint's spots, or wander inside | `AbstractEntityAICrafting.idle` | S–M |
| A request goes to the nearest crafter that can make it; smelting doesn't fill a plain food request | `AbstractCraftingRequestResolver.getSuitabilityMetric` | S |
| Minimum stock on huts (up to 5 items a level; research adds more), not just the postbox | `MinimumStockModule` | M |
| Restaurant menu: up to 5 foods a level, served and kept; an empty menu blocks | `RestaurantMenuModule` | M |
| Customers sit at the restaurant's seats while they wait; guards fetch food at night; they stop waiting at saturation 10 | `EntityAIEatTask`, `BuildingCook.getNextSittingPosition` | S |
| The cook feeds managers in the building who are hungry | `EntityAIWorkCook.serveFoodToPlayer` | S |
| "Poor restaurant" line, and the cook keeps level squared x 9 stacks of food (ours 32) | `EntityAIWorkCook`, `reachedMaxToKeep` | S |
| The smeltery keeps up to 10 tools, weapons or armour | `STUFF_TO_KEEP` | S |

### Military and raids

| Gap | Mod | Size |
|---|---|---|
| Hurt citizens call up to 3 guards within 300 blocks (guards within 30), who wake and attack | `EntityCitizen.callForHelp`, `AbstractEntityAIGuard.startHelpCitizen` | S–M |
| Pass-through raid: raiders crossing another colony's land make its citizens hide for 20 s | `AbstractEntityMinecoloniesRaider.onEnterChunk` | S–M |
| Raiders' own combat: archer range and rate, piercing, burning arrows at flyers, melee reach and rate, chase speed and give-up distance, swim speed | `RaiderRangedAI`, `RaiderMeleeAI`, `RaiderConstants` | M |
| Raiders also go for villagers, iron golems and mercenaries | `raider_targets` tag | S |
| Raiders roam a hut they reach for 30 s, and walk about their camp | `RaiderWalkAI.walk` | S–M |
| Every hostile mob attacks citizens and mercenaries (`mobattackcitizens`), not just those that hunt villagers | `EventHandler.onEntityAdded` | M |
| Knights use Fire Aspect and the enchantment damage bonus | `MeleeCombatAI.doAttack` | S |
| Guards move faster in combat with their skill and level | `getCombatMovementSpeed` | S |
| Guards and couriers get hungry 1.2 times as fast | `getSaturationFactor` | S |
| Barracks: hire spies by paying 5 gold from the player; list the last raid's spawn points from level 3 | `WindowsBarracksSpies`, `WindowBarracksBuilding` | S |
| Raiders and mercenaries can't use portals | `changeDimension` | S |
| A planned raid that is too small is dropped, not kept for the night the colony is big enough | `RaidManager.onNightFall` | S |

### Citizens

| Gap | Mod | Size |
|---|---|---|
| Food by house level (level 3 up: nutrition at least the level + 1), food variety (the least recently eaten first), the better-food and raw-food lines; the cook serves only what a customer may eat | `FoodUtils.canEatLevel`, `getBestFoodForCitizen` | M |
| Idle-at-job happiness (a worker stuck without a tool), with its lines | `CitizenHappinessHandler` | S |
| The social factor counts sick citizens too | `getSocialModifier` | S |
| Lines: raid ("hide"), mourning, no guard building near work or home, a pupil with no carpet | `CitizenAI`, `CitizenData.onGoSleep` | S |
| Citizens pick up items lying within 2 blocks | `CitizenItemUtils.pickupItems` | S–M |
| Citizens look at players and each other | `LookAtEntityGoal` | S |
| Children follow someone or visit a hut now and then | `EntityAICitizenChild` | S |
| The citizen window: fulfil a request from the player's inventory; creative skill buttons | `RequestWindowCitizen`, `AdjustSkillCitizenMessage` | S–M |
| Sleeping particles (a vanilla stand-in) | `EntityAISleep.sleep` | S |
| Diseases from data packs (ours: three fixed) | `DiseasesListener` | S–M |

### Colony and player systems

| Gap | Mod | Size |
|---|---|---|
| Colony event log (the last 100 builds, births, deaths...) and the statistics page | `eventhooks`, `WindowInfoPage`, `WindowStatsPage` | M |
| Custom ranks | `PermissionsMessage.AddRank` | M |
| Requests: fulfil from the player's inventory and cancel, from the request screen | `UpdateRequestStateMessage`, `TransferItemsRequestMessage` | M |
| Warehouse: sort (level 3 up), storage upgrades (up to 3), courier assignment by hand | `SortBuildingMessage`, `UpgradeWarehouseMessage`, `CourierAssignmentModule` | M |
| Couriers: pickup priority per hut and "pick up now"; several deliveries a trip; tasks by priority and age | `getPickUpPriority`, `ForcePickupMessage`, `JobDeliveryman.getCurrentTask` | M |
| Work order priority (move up and down) | `WorkOrderChangeMessage` | S |
| Builders at level 4 clear monsters from what they build, once a day | `EntityAIStructureBuilder.killMobs` | S |
| Blueprint entities (item frames, armour stands, paintings) are built | `AbstractEntityAIStructure` SPAWN stage | M |
| The builder's frame stage before solids | `BUILD_FRAME` | S |
| Recall a citizen to its hut; rename a hut | `RecallCitizenMessage`, `HutRenameMessage` | S |
| Colony team colour on name tags; a name style per colony | `TeamColonyColorChangeMessage`, `ColonyNameStyleMessage` | S, M |
| The hut guide | `WindowHutGuide` | S |
| Config: `maxtreesize` (400; ours 200), `foodmodifier`, `workersalwaysworkinrain`, `guardDamageMultiplier`, `guardhealthmult`, `mobattackcitizens`, `creativeresolve`, `allowinfinitesupplychests`, `nosupplyplacementrestrictions`, `allowotherdimcolonies`, `allowinfinitecolonies`, `canplayeruseallytownhallteleport`, `alwaysrendernametag`; fixed at the mod's defaults: `initialcitizenamount`, `maxcitizenpercolony`, the world-spawn distances, `diseasemodifier` | `ServerConfiguration` | M |

### `parity.md` text to fix

- Crafting: the Chef's Kitchen has a recipe-mode setting the mod's doesn't. The smeltery filling ingot requests is ours: the mod's only smelts the ore it is given. Both need an "Ours:" note.
- Farmer: the code calls its field size "as in the mod"; it isn't (see above). Fisherman: "flowing water counts" is ours.
- "The mod has no sleeping particles" is wrong.
- Research: "happiness drives nothing yet" is stale (it sets starting skills and caps skills). `Happiness.java`'s class comment lists sickness, the mystical site and raids as missing; only idle-at-job is.
- "No calling guards for help" (sick citizens) reads as the mod's; it is a gap.
- Builder: "No move work order" isn't a gap (this mod version has none). "Only built huts have recipes/blocks so far" is stale: all huts are in.

## Shortcuts in the code

The remaining `shortcut:` comments: state a restart loses, and performance limits.

| What | File | Size |
|---|---|---|
| Connection pathfinding runs on the main thread | `colony/Connections.java` | M |
