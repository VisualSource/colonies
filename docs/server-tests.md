# Server tests

`./gradlew serverTest` checks MineCP on a real Paper server, so a Minecraft update can be tested without playing through it.

## What it does

1. Builds the original and medievaloak data packs (it needs the MineColonies checkout, as `./gradlew datapacks` does).
2. Packs the plugin with the tests in it into `build/server-test-jar/Colonies-servertest.jar`. The real jar in `build/libs` isn't touched, so a running `runServer` is safe.
3. Starts a Paper server in `build/server-test` with a fresh flat world (deleted each run), no monsters, and the packs installed.
4. The test plugin, `dev.minecp.ServerTests`, is MineCP itself plus the scenarios. As a subclass of `MineCP`, in the same jar, its tests can use package-private code. Once MineCP has started, it raises the tick rate as high as the server can go, then runs each scenario in turn. Waits are in game ticks, so a build that takes a game day passes in seconds.
5. Writes `build/server-test/server-tests.txt` and stops the server. The task prints it and fails if any scenario failed. Details are in `build/server-test/logs/latest.log` (search for `[test]`).

Options:
- `-Ponly=nms` runs the scenarios whose names contain `nms` (case-sensitive). If none matches, the task fails.
- `-Pregolden` makes the golden save scenario write `src/serverTest/resources/golden-colony.yml` from the current save code instead of checking against it. Use it only for a deliberate change to the save format, and review the file's diff.
- The task stops the server after 30 minutes if the tests never finish, for example when MineCP fails to start.
- To test another Minecraft version, change `minecraftVersion` in the `serverTest` task (and the dev bundle, if the API changed).

A run takes about two minutes, most of it server startup. After an edit to `build.gradle.kts`, the packs are rebuilt once (several minutes).

## The scenarios

| Scenario | Checks |
|---|---|
| nms: drops, reshape, brewsFrom, drive, sleep and wake | Every call in `citizen/Nms.java` |
| route: a sign link's way search, off the main thread | Route.connects, on another thread over chunk copies: a way over open ground, none into a closed stone box, and one through a gap in it |
| nether: a mob's loot with no one's kill | The nether worker's spoils roll a zombified piglin's loot table through Paper's LootContext keys, and it drops rotten flesh |
| rails: a citizen rides a minecart | With the Rails research, a citizen walking 30 blocks of rails rides a cart, faster than walking, and leaves no cart behind |
| citizens: the ! rides over its head | A citizen with something to say has one "!" display riding its body, over its head; it stays on as the citizen walks and is teleported, and goes once the line is answered |
| riding: a cavalry horse takes the gate, not the door | A citizen on a horse rides past a wall through its double fence gate, not the door straight ahead, stays mounted and never teleports |
| riding: a teleport too narrow for the horse leaves it behind | A mounted citizen teleported into a one-wide gap between walls gets off and goes alone; the horse stays where it stood, unhurt (a horse taken along suffocated in the wall) |
| guard: a cavalry shield stops arrows and blasts | With Shield Usage and a shield, an arrow and a blast do a cavalry guard no harm and cost it hunger; a blow still hurts |
| military: a hurt citizen calls the guards | A hurt guard's 30-block call doesn't reach a guard 45 blocks off, a citizen's 300-block call does and it attacks; a second call within 5 s does nothing |
| military: hostile mobs hunt citizens | A skeleton gets the hunt goal and targets a citizen's legs |
| raids: raiders fight as the mod's | A raider has no vanilla attack goal left; a melee raider beside its target strikes it |
| raids: norse shieldmaidens are frostbites that fight as the mod's | A Norse raid's shieldmaiden is a frostbite with no vanilla attack goal left (no ice balls), and strikes a villager beside it |
| raids: raiders crossing a colony make it hide | A raider teleported onto another colony's land has that colony hide within 3 s, with no raid of its own |
| raid path: out from the colony through a gap | The raiders' spawn path from a hut gets out past a wall through its only gap |
| requests leave an unloaded hut's chunk unloaded | A colony's once-a-second requests refresh doesn't load the chunk of a hut that isn't loaded |
| farmer: who works which field | An automatic farmer takes the fields with a crop, one per hut level; in manual mode only those assigned, first; a field with no crop or another farmer's can't be assigned; a removed field is no longer assigned |
| miner: the level it works, and its repairs | A new mine works its deepest level; a chosen level is worked; a level with no open tunnels sends it up; the chosen level and queued repairs are saved; an old save works the deepest |
| requests: give from the inventory, and cancel | Give moves carried logs, not the off hand's, into the postbox and the request drops to what is missing; into a full chest, what doesn't fit comes back; Cancel removes a postbox order |
| requests: a far hut's saved order waits, by hut | A crafter order saved for a hut in an unloaded chunk survives 20 refreshes and a save, and still names the same huts after an earlier hut is removed |
| farmer harvests ripe potatoes | A farmer with no potatoes left to plant moves its field on and harvests the ripe ones |
| raids: a land raid lands at its path's end, waypoints saved | A barbarian raid on flat ground lands 50 blocks or more from the town hall, with waypoints, which a save and load keep |
| raids: sky raiders bring a pirate ship over the void | Over the void, no raid comes without `raids.sky-raiders`; with it, pirates come with their ship in the air |
| assistant hammer places a builder's block | A stranger and a player without the item place nothing; an officer with the item places the builder's next block, uses one item and wears the hammer by 1 |
| the plugin's data pack loads: advancements, Raider's Bane | All 61 advancements and the enchantment come from the plugin's own data pack (the original style pack has none) |
| /colonies is registered | The command, registered in code since `paper-plugin.yml` has no commands section, runs from the console |
| config: where a colony may be founded | `colonies:` min and max distance from spawn and other dimensions each refuse a spot, with their message |
| config: guard health, mobs hunting citizens, name tags | `guard-health-multiplier` scales a guard's health; with `mobs-attack-citizens` off a skeleton gets no hunt goal; with `always-show-names` off a citizen's name shows only when looked at |
| config: the lumberjack's largest tree | 6 logs under natural leaves are a tree, but not with `max-tree-size` 5 |
| lumberjack: a tree against a hut leaves the hut | A trunk beside a built house takes the log beam inside it only when no colony is given; with the colony it stops at the wall |
| citizens: hurt cooldown, fire doesn't hit every tick | A second hit within half a second does only what it adds over the first; a citizen standing in fire for 2 s keeps most of its health |
| citizens: food by house level and variety | What a citizen may eat at house levels 2, 4 and 5; good food not eaten lately first, then the one eaten longest ago; when it leaves its own food for the restaurant's |
| citizens: to bed at night, up at dawn | At night a citizen walks to its pasted house and lies in one of its beds; in the morning it gets up |
| citizens: a death, its grave, and the undertaker | A killed citizen is gone and logged, its grave holds what it carried; a pasted graveyard's undertaker with a stone shovel digs it up and brings the items to its hut |
| citizens pick up items nearby | A citizen standing still picks up emeralds dropped a block away |
| diseases load from the data pack | The plugin's own pack's three diseases are read, not the code's fallback |
| crafting: minimum stock on a hut | A builder's hut keeps 5 items at level 1, asks for a stack at a time, keeps them from couriers, saves them; the Cook's Hut has none |
| crafting: the restaurant menu | An empty menu asks for no food; a menu item is asked for, with its raw food, and kept; food off the menu isn't; the menu is saved |
| couriers: which task comes first, several deliveries a trip | Of two huts with surplus the higher pickup priority comes first; "Request pickup now" on an open pickup is refused but makes it due today, so it comes first; with none open it is taken once; a courier with adaptability 10 takes both of a postbox's deliveries on one trip |
| couriers: the warehouse's list, saved and converted | With manual hiring no courier joins on its own; a Courier's Hut on the list with no worker takes no place; the list survives a save and load, and a save without it puts the couriers with a worker on it |
| couriers: a postbox order delivered from the warehouse | A hired courier carries 10 stone from the warehouse to a postbox order; the request is then gone |
| warehouse: sort | Cobblestone and bread in the warehouse chest come out merged into full stacks, building blocks before food |
| warehouse: storage upgrades let placed racks count | A level 5 warehouse, racks placed by the colony's owner (the real place event): without upgrades one inside isn't storage, and counts once an upgrade is bought; one upgrade allows a row of 9 for each blueprint rack as racks of 27, no more; one outside isn't the warehouse's; upgrades and added racks survive a save and load |
| crafting: recipe improvement | Oak stairs take one plank fewer each time; an iron block and the dyer's recipes never improve; it is saved |
| found a colony: citizens move in | The claim, the town hall, the 4 starting citizens |
| save and load give the same colony | Saving, loading and saving again gives the same file (but the save time and held claims) |
| save: a full colony saves as the golden file | A colony with every section the save writes, built from fixed values, saves exactly as `golden-colony.yml` (but the save time); loaded and saved again, it gives the same file |
| systems: namesakes told apart in families, mourning and graves | A mother and her namesake die and are mourned; the mother is brought back under her own id, her child's mother and her unpaired partner's partner again, and only the namesake is still mourned |
| a 1.3.0 save loads, converted | A save turned into 1.3.0's form loads: a disease by its enum name, a plantation's switched-off kind made manual mode, a restaurant's menu from its chest, the map permissions at their defaults; the plantation's assigned fields are in a save made before it works |
| protection: who may open a chest on colony land | A stranger and a friend are refused and the refusal is listed; an officer is allowed (the fake player) |
| protection: what each rank may do on colony land | Placing and breaking blocks, opening a door, tossing an item, hurting a citizen and stripping a log, for a neutral, friendly, officer and hostile player, as the mod's default ranks |
| protection: a refused hut or gate placement registers nothing | A postbox and an iron gate placed with `canBuild` false aren't registered; the same placements allowed are |
| protection: a held item doesn't open a hut's chest | A neutral player's plain right-click on a Builder's Hut holding a Buff Scroll or a stick is denied the chest |
| items: rapid clicks don't copy the Build Tool | Real click packets on a workbench: one colony banner crafted, then five double-clicks on the result (which craft nothing) leave exactly one Build Tool |
| colony colour on name tags, saved | A citizen's body is on the white team to start; the colony's colour moves it to that colour's team, which still doesn't push; the colour survives a save and load |
| colony event log | A starting citizen moving in is logged; a death is logged with its cause, the citizen's name and the colony day; only the last 100 are kept, the oldest dropped first; the log survives a save and load |
| builder builds its hut | A builder is hired and builds the Builder's Hut to level 1; the test fills its requests as a player would |
| blueprint entities: pasted, and placed by the builder | An original-style house pasted turned, then mirrored and turned the other way: its armour stands, paintings and item frame where they go, frames facing the turned way with their item, stands with their gear, all still up 10 s later; a painting costs a painting; a builder puts them back from its requests, the frame holding the plain item it was paid |
| workers: the fisherman catches fish | With a rod in its chest, a fisherman finds a 5 by 5, 2 deep pond near its hut and catches a fish |
| workers: the alchemist brews potions | Taught the awkward potion, a postbox order for 3 is brewed in its pasted building's stands from water bottles, nether wart and blaze powder |
| workers: the enchanter makes an enchanted book | With mana enough, a level 5 enchanter turns an ancient tome into a book with one enchantment from its level's table |
| workers: the beekeeper takes honeycomb | With shears, it takes 3 honeycomb from a full linked hive, which is then empty |
| workers: the concrete mixer makes concrete powder | 4 sand, 4 gravel and a white dye become 8 white concrete powder for a postbox order |
| workers: the crusher crushes its daily gravel | Its daily mode crushes cobblestone 2 into 1 gravel, stopping at its daily limit of 2 |
| workers: the florist cuts flowers and composts | It cuts a poppy on its building's composted dirt with its shears and puts compost on every spot |
| workers: the healer cures a patient | A citizen sick with influenza goes to the pasted hospital, the healer brings it a carrot and a potato from its chest, and it gets well |
| workers: the teacher teaches a child | A child sits in the pasted school and its intelligence grows |
| workers: the composter fills and empties its barrel | Wheat into the barrel, compost out into the chest once it is ready |
| workers: each hut's item lists take what they should | The lists each hut menu shows (compost, fuel, menu, ores, saplings, flowers, nether food): the right number at level 1, each taking a valid item and refusing bedrock (the florist at level 3: below that it may leave no flowers out) |
| systems: a sick citizen uses its cures | A citizen with influenza and its cures uses one of each and is well, then immune |
| systems: the sick pass it on | Two citizens touching: the healthy one catches the other's disease |
| systems: a tavern visitor recruited | A visitor arrives at 10000 ticks; one item short isn't enough; paying takes the price and it joins (or runs off) |
| systems: mercenaries hired | Not before the town hall is built; a tenth of the citizens + 3 and a leader; not again for 40 minutes |
| systems: a gate opens, closes and comes down whole | A 3 by 3 iron gate found from any block, hardness 90, opens but for its top row, closes, and is removed whole |
| systems: /colonies commands, operators and others | `give`, `canSpawnRaiders` and `setAbandoned` refused to a player, done for an operator, with `citizens spawnNew` |

## Writing one

Add a static method taking a `Ctx` (in `ColonyTests`, or a new class in the package whose code it needs), and list it in `ServerTests.TESTS`.

`Ctx` gives:
- **Its own spot:** `origin`, `at(dx, dy, dz)`. The spot is 4096 blocks from the others, with the chunks around it kept loaded and ticking.
- **The main thread:** `sync(...)`. A scenario runs on a test thread, so touch the world only inside `sync`.
- **Waiting:** `ticks(n)`, and `await(what, timeout, condition[, meanwhile])`, which checks every 10 ticks.
- **Checks:** `check(ok, what)` and `equal(expected, actual, what)`.
- **Setup:**
  - `found(owner)` founds a colony at the spot.
  - `place(colony, type, dx, dz)` places a hut by hand. To give it its building without a builder (its beds, burial spots, racks), set its level and `paste()` its `built()`, then put its hut block back (see `CitizenTests.night`).
  - `spawned(entity)` marks an entity to remove afterwards.
  - `player(name)` makes a fake player.
- **Cleanup:** colonies founded through `Ctx` are deleted afterwards.

To try a config.yml setting, set `Config.current = Config.with("raids:\n  sky-raiders: true")` (the shipped config with that on top, clamped as on a server) and put the old `Config.current` back in `finally` (see `RaidTests.sky`).

`ColonyTests.supply(colony, hut)` puts what a hut's workers are waiting for into its chest, as a player would.

### The fake player

`FakePlayer` is a server-side player built from server internals, never connected. Bukkit events made with it, such as a `PlayerInteractEvent` passed to `callEvent`, go through our listeners as a real player's would. Messages to it go nowhere.

It isn't online (not in `Bukkit.getOnlinePlayers()`), and nothing reaches a client. So it can't test what a player sees: menus, dialogs, maps, particles. Like `Nms`, it uses server internals and may need a fix after a Minecraft update.

## Still manual

Anything a client shows: how menus, dialogs, previews and map markers look, sounds, and whether citizens move naturally. Check those in game.
