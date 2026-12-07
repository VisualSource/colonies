# Upgrading to Minecraft / Paper 26.4

Tested on 2026-12-07 against Paper `26.4-rc-2` build 48 (alpha) and its dev bundle `26.4-rc-2.build.48-alpha`, in a copy of the project.

## Changes to make when switching

1. `build.gradle.kts`:
   - `paperweight.paperDevBundle("26.3.build.253-stable")` → the 26.4 dev bundle (`26.4.build.<n>-stable` once Paper publishes a stable build)
   - `minecraftVersion("26.3")` → `minecraftVersion("26.4")`
2. `src/main/java/dev/minecp/Scrolls.java`, in `item()`: the consumable's sound takes a `Sound` in 26.4, not a key. `Sound.create` doesn't exist in 26.3, so this waits for the switch.
   ```java
   // 26.3
   .sound(Key.key("minecraft:intentionally_empty"))
   // 26.4
   .sound(org.bukkit.Sound.create(Key.key("minecraft:intentionally_empty"), null))
   ```
   `Sound.INTENTIONALLY_EMPTY` is gone in 26.4. The inline sound event points at that id, which has no sound file, so the scroll stays silent.

That was the only compile error.

## What was checked

- **Compile**: `Nms.java` and `ChestNames.java` (the server internals) compile unchanged.
- **Unit tests**: all 105 pass.
- **Deprecations**: no new ones in 26.4. The ones that were there are fixed (see below).
- **Live server**: a Paper 26.4-rc-2 server loaded the plugin. A temporary self-test called every `Nms` method, and all passed:
  - `drops`: iron ore with an iron pickaxe gives raw iron
  - `reshape`: two fences next to each other join
  - `brewsFrom`: brewing recipes find their input bottles
  - `keepActive` and `hurtByMobWithin`
  - `drive`: the mob moves to the target
  - `halt` and `jump`
  - `sleep` and `wake`: a mob lies in a bed and gets up
- **Data packs**: 26.4 uses data pack version 129. A pack declaring only 121 (26.3), as `tools/convert_blueprints.py` writes (`DATA_FORMAT`), still loads and runs on 26.4 without a warning. Raise `DATA_FORMAT` to `[129, 0]` when switching anyway, then rebuild the packs (`./gradlew datapacks`).

## Not checked on 26.4

- `ChestNames.send` at runtime: it needs a player online. It compiles.
- A whole colony: players, citizens walking, building with the structure packs, raids.
- With nobody online, 26.4 doesn't tick mobs in an unloaded area (the self-test had to force-load its chunk). This is the same as 26.3, which also has no spawn chunks, but it is worth a look while testing raids.

## How to re-run the check

1. Copy `src`, `gradle`, `gradlew`, `settings.gradle.kts`, `build.gradle.kts` and `tools` to a scratch folder.
2. Make the changes above there. Run `./gradlew compileJava test`.
3. Pack `build/classes/java/main` and `build/resources/main` into a jar.
4. Put the jar in a scratch Paper 26.4 server, with `eula=true` and `online-mode=false`.
5. Run a temporary self-test class behind `-Dminecp.selftest=true`.

Never build the real jar (`build` or `jar`) for this.

## Deprecated calls fixed on 26.3 (2026-12-07)

These were fixed ahead of the switch, so 26.3 and 26.4 both build without deprecation warnings. `build.gradle.kts` now compiles with `-Xlint:deprecation`, so new ones show up.

| Was | Now |
|---|---|
| `teleport(to, TeleportFlag.EntityState.RETAIN_PASSENGERS)` | `teleport(to)`: Paper keeps passengers by default since 1.21.10 |
| `GameRule.DO_MOB_LOOT` | `GameRules.MOB_DROPS` |
| `new RecipeChoice.ExactChoice(item)` | `RecipeChoice.exactChoice(item)` |
| `RecipeChoice.getItemStack()` | `CraftRules.sample(choice)`: the first item it takes |
| `LivingEntity.setRemoveWhenFarAway(false)` | `Mob.setPersistenceRequired(true)` |
| `Entity.isInvulnerable()` | `isMarkedInvulnerable()`: the flag `setInvulnerable` sets |
| `HumanEntity.openWorkbench(null, true)` | `MenuType.CRAFTING.builder().checkReachable(false).build(p)` |
| `Material.isInteractable()` | kept in `Protection.interactable`, warning suppressed: Paper deprecated it without a replacement. Look for one on each Paper update |
| `Bukkit.getUnsafe().loadAdvancement` | gone: the advancements are files in the original style's data pack (`src/main/datapack/data/minecp/advancement`) |
