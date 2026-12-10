package dev.minecp;

import dev.minecp.colony.Action;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;

import java.util.logging.Logger;

/**
 * The mod's advancement tabs (its {@code data/minecolonies/advancements}): the same tree, triggers and vanilla icons,
 * in our words. Each has one impossible criterion that MineCP awards when the thing happens, to every online player
 * the colony sends its messages to (RECEIVE_MESSAGES), as the mod does. They are in the plugin's own data pack
 * ({@code src/main/resources/datapack/data/minecp/advancement}).
 */
public final class Advancements {
    private static final String PRODUCTION = "production/root", MILITARY = "military/root";
    /** The mod's post_and_stash: placing a postbox and placing a stash, its criteria "postbox" and "stash". */
    static final String POST_AND_STASH = "production/post_and_stash";

    /** The advancement for a hut finished at a level, as the mod's complete_build_request triggers; null if none. */
    static String forBuild(Hut.Type type, int level) {
        String id = switch (type) {
            case TOWN_HALL -> level == 1 ? "minecolonies/build_town_hall" : level == 5 ? "minecolonies/build_town_hall_5" : null;
            case BUILDER -> level == 1 ? "minecolonies/build_builder" : level == 2 ? "minecolonies/build_builder_2" : null;
            case HOUSE -> level == 1 ? "minecolonies/build_citizen" : null;
            case GUARD_TOWER -> level == 1 ? "minecolonies/build_guard_tower|" + MILITARY : null; // the military tab's root too
            case LUMBERJACK -> level == 1 ? "production/build_lumberjack" : null;
            case FARMER -> level == 1 ? "production/build_farmer" : null;
            case MINER -> level == 1 ? "production/build_miner" : null;
            case COOK -> level == 1 ? "production/build_cook" : null;
            case BAKER -> level == 1 ? "production/build_baker" : null;
            case FISHERMAN -> level == 1 ? "production/build_fisherman" : null;
            case COMPOSTER -> level == 1 ? "production/build_composter" : null;
            case FLORIST -> level == 1 ? "production/build_florist" : null;
            case LIBRARY -> level == 1 ? "production/build_library" : null;
            case ENCHANTER -> level == 1 ? "production/build_enchanter" : null;
            case TAVERN -> level == 1 ? "minecolonies/build_tavern" : null;
            case MYSTICAL_SITE -> level == 1 ? "minecolonies/build_mysticalsite" : level == 5 ? "minecolonies/build_mysticalsite_5" : null;
            case WAREHOUSE -> level == 1 ? "production/build_warehouse" : null;
            case COURIER -> level == 1 ? "production/build_delivery_person" : null;
            case SAWMILL -> level == 1 ? "production/build_sawmill" : null;
            case STONEMASON -> level == 1 ? "production/build_stonemason" : null;
            case STONE_SMELTERY -> level == 1 ? "production/build_stone_smeltery" : null;
            case BLACKSMITH -> level == 1 ? "production/build_blacksmith" : null;
            case CRUSHER -> level == 1 ? "production/build_crusher" : null;
            case SIFTER -> level == 1 ? "production/build_sifter" : null;
            case ARCHERY -> level == 1 ? "military/build_archery" : null;
            case COMBAT_ACADEMY -> level == 1 ? "military/build_combat_academy" : null;
            case BARRACKS -> level == 1 ? "military/build_barracks" : null;
            case BARRACKS_TOWER -> level == 1 ? "military/build_barracks_tower" : null;
            case SMELTERY -> level == 1 ? "production/build_smeltery" : level == 3 ? "production/build_smeltery_3" : level == 5 ? "production/build_smeltery_5" : null;
            default -> null;
        };
        return type == Hut.Type.BUILDER && level == 1 ? id + "|" + PRODUCTION : id; // the production tab's root too
    }

    /**
     * Checks they are there, from the plugin's own data pack (see {@link Bootstrap}). Before 1.4.0 MineCP added them at
     * startup, and Bukkit kept copies in the world's "bukkit" data pack: those are deleted, so the pack's are the only ones from the next start.
     */
    static void check(Logger log) {
        var old = Bukkit.getWorldContainer().toPath().resolve(Bukkit.getWorlds().getFirst().getName()).resolve("datapacks/bukkit/data/minecp/advancement");
        if (java.nio.file.Files.isDirectory(old)) {
            try (var files = java.nio.file.Files.walk(old)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
            } catch (java.io.IOException ex) {
                log.warning("Couldn't delete the old advancements in " + old + ": " + ex.getMessage());
            }
        }
        if (Bukkit.getAdvancement(key("minecolonies/root")) == null)
            log.warning("The plugin's own data pack didn't load (see the startup log): no advancements will be awarded, and Raider's Bane and the diseases are missing.");
    }

    private static NamespacedKey key(String id) {
        return new NamespacedKey(MineCP.NAMESPACE, id);
    }

    /** Awards these ("a|b" for several) to one player. */
    public static void award(Player p, String ids) {
        for (String id : ids.split("\\|")) {
            Advancement a = Bukkit.getAdvancement(key(id));
            if (a != null && !p.getAdvancementProgress(a).isDone()) p.getAdvancementProgress(a).awardCriteria("done");
        }
    }

    /** Awards one criterion of an advancement to one player. */
    static void award(Player p, String id, String criterion) {
        Advancement a = Bukkit.getAdvancement(key(id));
        if (a != null) p.getAdvancementProgress(a).awardCriteria(criterion);
    }

    /** A colony's milestones, turned into advancements for its members. */
    static Colony.Milestones forColony(Colony c) {
        return new Colony.Milestones() {
            @Override
            public void queued(Hut.Type type, int level) {
                if (type == Hut.Type.BUILDER && level == 1) award(c, "minecolonies/start_builder");
            }

            @Override
            public void built(Hut.Type type, int level) {
                award(c, forBuild(type, level));
                var herders = java.util.EnumSet.of(Hut.Type.CHICKEN_HERDER, Hut.Type.COWBOY, Hut.Type.SHEPHERD, Hut.Type.SWINEHERD, Hut.Type.RABBIT_HUTCH);
                if (herders.contains(type) && herders.stream().allMatch(t -> c.huts.stream().anyMatch(h -> h.type == t && h.level >= 1)))
                    award(c, "production/build_all_herders");
                if (type == Hut.Type.BARRACKS_TOWER && level == Hut.MAX_LEVEL && c.huts.stream().anyMatch(b -> b.type == Hut.Type.BARRACKS
                        && !c.towers(b).isEmpty() && c.towers(b).stream().allMatch(t -> t.level == Hut.MAX_LEVEL)))
                    award(c, "military/build_all_barracks_towers"); // the mod's all_barracks_towers
            }

            @Override
            public void population(int citizens) {
                for (int t : new int[]{5, 10, 25, 50, 75}) if (citizens >= t) award(c, "minecolonies/colony_population_" + t);
            }

            @Override
            public void guards(int guards) {
                for (int t : new int[]{8, 30, 80}) if (guards >= t) award(c, "military/army_" + t);
            }

            @Override
            public void deepMine() {
                award(c, "production/deep_mine");
            }

            @Override
            public void maxFields() {
                award(c, "production/max_fields");
            }

            @Override
            public void ate() {
                award(c, "minecolonies/citizen_eat_food_first");
            }

            @Override
            public void buried() {
                award(c, "minecolonies/citizen_bury");
            }

            @Override
            public void resurrected() {
                award(c, "minecolonies/citizen_resurrect");
            }

            @Override
            public void totem() {
                award(c, "minecolonies/undertaker_totem");
            }

            @Override
            public void taught(Material result) {
                if (result == Material.TORCH) award(c, "minecolonies/building_add_recipe_torch");
                else if (Tag.WOODEN_DOORS.isTagged(result)) award(c, "minecolonies/building_add_recipe_door");
            }
        };
    }

    /** Awards them to every online player the colony sends its messages to. */
    static void award(Colony c, String ids) {
        if (ids == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) if (c.permissions.has(p, Action.RECEIVE_MESSAGES)) award(p, ids);
    }
}
