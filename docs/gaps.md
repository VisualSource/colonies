# Remaining gaps from the mod

An inventory of what is still different from MineColonies, built on 2026-12-04 from four passes:
1. Every "Not done", "Not checked" and "do nothing" note in `docs/parity.md`.
2. The mod's huts (`docs/minecolonies/huts.md`), items (`ModItems`), blocks (`ModBlocks`) and commands (`core/commands`), checked against ours.
3. Every "Ours:" difference in `docs/parity.md`, sorted into ones we could close and ones a vanilla client forces.
4. The `shortcut:` comments in the code.

Size: **S** is under an hour or so, **M** is a day or less, **L** is more. Where: the entry in `docs/parity.md` (by name; line numbers moved as it grew).

Not listed: what is decided as not planned (quests, the scan tool, the mod's crops and foods, plate and pirate armour, the Santa hat, the adventure token, the Ancient Tome glinting only on raid nights), and differences that only exist because a vanilla client can't show something (custom blocks, screens, models).

## Missing features

| Gap | Where | Size |
|---|---|---|
| **Crafter recipes from data packs**: the mod reads `crafterrecipes` from data packs, so servers can add their own. Ours are written into the plugin (all the mod's with vanilla results are in) | Crafters | M |
| **Special crafting types** other than brewing (the mod's custom crafter types) | Crafters | M |
| **Research effects that do nothing yet**: Rails (citizens riding minecarts), Assistant Hammers, Knowledge of the End's chorus bread | Research | M each |
| **Research advancements** | Research | S |
| **Offline research catch-up** (University level 3+, from researcher "mana") | Research | M |
| **Waypoints**: citizens using them on long walks, and the block's item and recipe | Waypoint | M |
| **Raids**: sky raiders (off by default in the mod), waypoints from a path the raiders found, raiders coming back after they unload | Raids | M each |
| **Permissions**: the map and explosion actions, and denial messages to the owner | Permissions | S |
| **Colony map**: buildings with how full they are, citizens waiting for a reply | Colony map | M |
| **Supply camp**: the story screen before the first placement, free deployers in vanilla loot chests | Supply camp | S each |
| **Colony flag**: changing a pattern below the last one, copying another banner's patterns onto the item | Colony flag | S |
| **Stable**: the mod's horse pathing rules (gates, turning), getting off before ladders, the shield against projectiles with research | Stable | M |
| **Stable**: training llamas and camels too, and a player's own horses (ours takes only unowned horses) | Stable | S |
| **Sickness**: the citizen's other food interactions (feeding it, books for children, cactus) | Sickness and the Hospital | S |
| **Happiness**: "great food" (needs the mod's tier-3 foods, so blocked while foods are skipped) | Happiness | blocked |
| **Families**: parents and siblings aren't kept, so a new child's parents are two citizens at random and only housemates mourn | Citizens, Mourning | M |
| **Tool outlines while held**: the guard scepter's patrol points, the Hive Tool's hives | Guard scepter, Scepters | S each |

## Messages, sounds and statistics

All **S**:
- Composted dirt as an input (Composter's Hut).
- The off-to-bed sound, one of the mod's own voice sounds (Day/night routine).
- The alchemist's sounds (Alchemist).
- The plantation field block's window (Plantation field).
- Statistics pages: quarry, school, barracks, archery and combat academy, stable, hospital (Quarrier, School and Library, Barracks, Archery and Combat Academy, Stable, Sickness and the Hospital). The mod has a stats module on most huts; ours has none.

## Differences we could close

From the "Ours:" notes in parity.md. Each is a small rule where we picked something simpler.

| Ours now | The mod | Where | Size |
|---|---|---|---|
| A building's reach is a box from 5 below to 12 above the hut block | The blueprint's own box | Chunk claims (mob spawns) | M |
| Herders and academies look around the hut block | The whole building | Animal herders, Archery and Combat Academy | S (with the above) |
| The postbox matches items by type only | Compares item data | Postbox and stash | S |
| A stash's pickup comes after deliveries | Top priority | Postbox and stash | S |
| Plantation fields are assigned by switches in its settings | Players assign fields from a list | Plantation | M |
| A simpler stuck-raider schedule | Its escalating levels (written up in parity) | Raids | M |
| The decoration controller's level goes up when the build is done | With its blocks (looked at 2026-12-04: ours is a marker, not a block the builder places, so it has no step to tie to; left as is) | Decoration controller | S |
| Chunk-loading strictness counts huts | Counts buildings | Chunk claims | S |
| The teacher stands by the pupil | Sits | School and Library | S |

## Shortcuts in the code

The remaining `shortcut:` comments: state a restart loses, and performance limits.

| What | File | Size |
|---|---|---|
| Citizens' interaction answers (hidden lines, answered notifications) are forgotten over a restart | `citizen/Chat.java` | S |
| Contested building claims after a restart go by founding date | `colony/ClaimMap.java` | S |
| Raiders aren't saved, so a restart ends the raid (the mod respawns them) | `colony/Raids.java` | M |
| Florist compost on the ground isn't saved (the mod's isn't either) | `job/Florist.java` | S |
| Water and lava in tunnels are removed, not walled off | `job/Miner.java` | S |
| The Nether tree search reads up to 48 blocks a column | `job/Lumberjack.java` | S |
| Recipes aren't re-read on `/minecraft:reload` | `job/Crafter.java`, `job/Alchemist.java` | S |
| Crafting tasks can fill a crafter's inventory | `job/Crafter.java` | S |
| Research costs that overlap aren't counted together | `research/Studies.java` | S |
| Build Goggles draw at most 6000 ghost blocks | `build/Goggles.java` | S |
| Connection pathfinding runs on the main thread | `colony/Connections.java` | M |
| The fisherman's full search can read many blocks in a tick | `job/Fisherman.java` | S |
