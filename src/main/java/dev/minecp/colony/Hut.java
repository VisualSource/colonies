package dev.minecp.colony;

import dev.minecp.job.ArcherTrainee;
import dev.minecp.job.Alchemist;
import dev.minecp.job.Beekeeper;
import dev.minecp.job.Enchanter;
import dev.minecp.job.Builder;
import dev.minecp.job.Composter;
import dev.minecp.job.Cook;
import dev.minecp.job.Courier;
import dev.minecp.job.CraftRules;
import dev.minecp.job.ConcreteMixer;
import dev.minecp.job.Crafter;
import dev.minecp.job.Crusher;
import dev.minecp.job.Farmer;
import dev.minecp.job.Fisherman;
import dev.minecp.job.Florist;
import dev.minecp.job.Healer;
import dev.minecp.job.Herder;
import dev.minecp.job.Guard;
import dev.minecp.job.Job;
import dev.minecp.job.KnightTrainee;
import dev.minecp.job.Lumberjack;
import dev.minecp.job.Mesh;
import dev.minecp.job.Miner;
import dev.minecp.job.NetherWorker;
import dev.minecp.job.Plantation;
import dev.minecp.job.PostBox;
import dev.minecp.job.Researcher;
import dev.minecp.job.Sifter;
import dev.minecp.job.Stash;
import dev.minecp.job.Student;
import dev.minecp.job.Teacher;
import dev.minecp.job.Undertaker;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.inventory.RecipeChoice;

import java.util.function.BiFunction;
import java.util.function.Supplier;

/** A colony building anchored on its hut block. Level 0 is just the block; level N means level N is built. */
public final class Hut {
    public static final int MAX_LEVEL = 5;

    /**
     * Everything about one kind of hut. Adding a hut is a line here plus, for a worker hut, its {@link Job} class
     * (and its name in the usage line in Commands).
     */
    public enum Type {
        TOWN_HALL("Town Hall", Material.BELL, "fundamentals/townhall", "townhall", "Place to found a colony",
                null, true), // its recipe has the Build Tool in the middle (Items)
        BUILDER("Builder's Hut", Material.CHEST, "fundamentals/builder", "builderhut", "Its chest holds building materials",
                () -> new RecipeChoice.MaterialChoice(Tag.WOODEN_DOORS), "Builder", Builder::new, false), // any number, as in the mod
        HOUSE("House", Material.CHEST, "fundamentals/residence", "house", "Room for more citizens",
                () -> new RecipeChoice.MaterialChoice(Material.TORCH), false),
        LUMBERJACK("Lumberjack's Hut", Material.CHEST, "fundamentals/lumberjack", "lumberjack", "A citizen cuts and replants trees nearby",
                () -> new RecipeChoice.MaterialChoice(Material.WOODEN_AXE), "Lumberjack", Lumberjack::new, false),
        FARMER("Farmer's Hut", Material.CHEST, "agriculture/horticulture/farmer", "farmer", "A citizen works the colony's fields",
                () -> new RecipeChoice.MaterialChoice(Material.WOODEN_HOE), "Farmer", Farmer::new, false),
        COOK("Cook's Hut", Material.CHEST, "fundamentals/cook", "cook", "A restaurant: its cook cooks and serves food",
                () -> new RecipeChoice.MaterialChoice(Material.APPLE), "Cook", Cook::new, false),
        WAREHOUSE("Warehouse", Material.CHEST, "craftsmanship/storage/warehouse", "warehouse", "The colony's store, which couriers work from",
                () -> new RecipeChoice.MaterialChoice(Material.CHEST), true),
        COURIER("Courier's Hut", Material.CHEST, "craftsmanship/storage/deliveryman", "courier", "A courier carries goods between the warehouse and huts",
                () -> new RecipeChoice.MaterialChoice(Material.LEATHER_BOOTS), "Courier", Courier::new, false),
        MINER("Miner's Hut", Material.CHEST, "fundamentals/miner", "miner", "A citizen digs a mine below the hut",
                () -> new RecipeChoice.MaterialChoice(Material.WOODEN_PICKAXE), "Miner", Miner::new, false),
        // The crafters: middle rows from the mod's recipes.
        SAWMILL("Sawmill", Material.CHEST, "craftsmanship/carpentry/sawmill", "sawmill", "A carpenter crafts the wooden things the colony needs",
                () -> new RecipeChoice.MaterialChoice(Material.WOODEN_AXE), () -> new RecipeChoice.MaterialChoice(Material.WOODEN_AXE), "Carpenter",
                (h, c) -> new Crafter(h, c, CraftRules.SAWMILL, "things made mostly of wood"), false),
        STONEMASON("Stonemason's Hut", Material.CHEST, "craftsmanship/masonry/stonemason", "stonemason", "A stonemason crafts stone blocks, stairs, slabs and walls",
                () -> new RecipeChoice.MaterialChoice(Material.STONE_BRICKS), () -> new RecipeChoice.MaterialChoice(Material.STONE_BRICKS), "Stonemason",
                (h, c) -> {
                    Crafter s = Mesh.FLINT.teachTo(new Crafter(h, c, CraftRules.STONEMASON, "stone and brick blocks, stairs, slabs and walls"));
                    // the mod's crafterrecipes/stonemason/end_stone, with Knowledge of the End
                    s.learn(Crafter.own("stonemason_end_stone", Material.END_STONE, 8, java.util.Map.of(Material.SANDSTONE, 8, Material.ENDER_PEARL, 1)), 1,
                            st -> st.effect(dev.minecp.research.Effects.END_KNOWLEDGE) > 0);
                    // and the rest of crafterrecipes/stonemason: one cobblestone (stone bricks) and one sand or shard
                    s.builtIn.put(Crafter.own("stonemason_sandstone", Material.SANDSTONE, 1, java.util.Map.of(Material.COBBLESTONE, 1, Material.SAND, 1)), 1);
                    s.builtIn.put(Crafter.own("stonemason_red_sandstone", Material.RED_SANDSTONE, 1, java.util.Map.of(Material.COBBLESTONE, 1, Material.RED_SAND, 1)), 1);
                    s.builtIn.put(Crafter.own("stonemason_prismarine", Material.PRISMARINE, 1, java.util.Map.of(Material.COBBLESTONE, 1, Material.PRISMARINE_SHARD, 1)), 1);
                    s.builtIn.put(Crafter.own("stonemason_prismarine_bricks", Material.PRISMARINE_BRICKS, 1, java.util.Map.of(Material.STONE_BRICKS, 1, Material.PRISMARINE_SHARD, 1)), 1);
                    return s;
                }, false),
        STONE_SMELTERY("Stone Smeltery", Material.CHEST, "craftsmanship/masonry/stonesmeltery", "stonesmeltery", "A stone smelter fires stone, bricks and terracotta",
                () -> new RecipeChoice.MaterialChoice(Material.FURNACE), () -> new RecipeChoice.MaterialChoice(Material.STONE_BRICKS), "Stone Smelter",
                (h, c) -> new Crafter(h, c, CraftRules.STONE_SMELTERY, "stone, smooth stone, bricks, terracotta and charcoal in a furnace", Crafter.Kind.FURNACE), false),
        BLACKSMITH("Blacksmith's Hut", Material.CHEST, "craftsmanship/metallurgy/blacksmith", "blacksmith", "A blacksmith makes tools, weapons and armor",
                () -> new RecipeChoice.MaterialChoice(Material.IRON_INGOT), () -> new RecipeChoice.MaterialChoice(Material.IRON_INGOT), "Blacksmith",
                (h, c) -> hammers(netherite(Mesh.IRON.teachTo(new Crafter(h, c, CraftRules.BLACKSMITH, "tools, weapons, armor and things of metal (nothing with leather)")))), false),
        SMELTERY("Smeltery", Material.CHEST, "craftsmanship/metallurgy/smeltery", "smeltery", "A smelter turns the miner's ores into ingots",
                () -> new RecipeChoice.MaterialChoice(Material.IRON_INGOT), null, "Smelter",
                (h, c) -> new Crafter(h, c, CraftRules.SMELTERY, "ingots from ores", Crafter.Kind.ORES), false),
        MECHANIC("Mechanic's Hut", Material.CHEST, "craftsmanship/metallurgy/mechanic", "mechanic", "A mechanic makes torches, lanterns, rails and redstone things",
                () -> new RecipeChoice.MaterialChoice(Material.REDSTONE_BLOCK), null, "Mechanic",
                (h, c) -> mechanic(Mesh.DIAMOND.teachTo(new Crafter(h, c, CraftRules.MECHANIC, "torches, lanterns, rails, redstone parts, storage blocks and gates"))), false),
        // Unlocked by research; the mod's recipes: planks, the Build Tool on top, and string, a red dye or glass in the middle
        FLETCHER("Fletcher's Hut", Material.CHEST, "craftsmanship/carpentry/fletcher", "fletcher", "A fletcher makes arrows, string, leather armor and wool things",
                () -> new RecipeChoice.MaterialChoice(Material.STRING), "Fletcher", Type::fletcher, false),
        DYER("Dyer's Hut", Material.CHEST, "craftsmanship/luxury/dyer", "dyer", "A dyer makes dyes and dyes things",
                () -> new RecipeChoice.MaterialChoice(Material.RED_DYE), "Dyer", Type::dyer, false),
        GLASSBLOWER("Glassblower's Hut", Material.CHEST, "craftsmanship/luxury/glassblower", "glassblower", "A glassblower smelts glass and makes glass things",
                () -> new RecipeChoice.MaterialChoice(Material.GLASS), "Glassblower",
                (h, c) -> new Crafter(h, c, CraftRules.GLASSBLOWER, "glass from sand, and things made of glass (no dyes)", Crafter.Kind.BOTH), false),
        // Unlocked by research; the mod's recipes: an iron ingot between cobblestone, or white concrete powder, under the Build Tool
        CRUSHER("Crusher", Material.CHEST, "craftsmanship/masonry/crusher", "crusher", "A crusher grinds cobblestone, gravel, sand and bones",
                () -> new RecipeChoice.MaterialChoice(Material.IRON_INGOT), () -> new RecipeChoice.MaterialChoice(Material.COBBLESTONE), "Crusher",
                Crusher::new, false),
        // Unlocked by research; the mod's recipe: three string across the middle
        SIFTER("Sifter", Material.CHEST, "craftsmanship/masonry/sifter", "sifter", "A sifter sifts dirt, gravel, sand and soul sand for what is in them",
                () -> new RecipeChoice.MaterialChoice(Material.STRING), () -> new RecipeChoice.MaterialChoice(Material.STRING), "Sifter",
                Sifter::new, false),
        CONCRETE_MIXER("Concrete Mixer", Material.CHEST, "craftsmanship/luxury/concretemixer", "concretemixer", "A concrete mixer makes concrete powder and concrete",
                () -> new RecipeChoice.MaterialChoice(Material.WHITE_CONCRETE_POWDER), "Concrete Mixer", ConcreteMixer::new, false),
        // Unlocked by research; the mod's recipe: a brewing stand in the middle
        ALCHEMIST("Alchemist Tower", Material.CHEST, "craftsmanship/luxury/alchemist", "alchemist", "An alchemist brews potions, grows nether wart and cuts mistletoe",
                () -> new RecipeChoice.MaterialChoice(Material.BREWING_STAND), "Alchemist", Alchemist::new, false),
        // The mod's recipe: an enchanting table in the middle; no research needed
        ENCHANTER("Enchanter's Tower", Material.CHEST, "mystic/enchanter", "enchanter", "An enchanter studies other workers and turns ancient tomes into enchanted books",
                () -> new RecipeChoice.MaterialChoice(Material.ENCHANTING_TABLE), "Enchanter", Enchanter::new, false),
        // Unlocked by research (Open the Nether); the mod's recipe: obsidian in the middle
        NETHER_WORKER("Nether Mine", Material.CHEST, "mystic/netherworker", "netherworker", "A nether miner makes trips to the Nether",
                () -> new RecipeChoice.MaterialChoice(Material.OBSIDIAN), "Nether Miner", NetherWorker::new, false),
        // Houses 4 citizens from level 1 (the mod's TavernLivingBuildingModule) and hosts visitors (Visitors); the mod's recipe: a barrel
        TAVERN("Tavern", Material.CHEST, "fundamentals/tavern", "tavern", "Houses 4 citizens; visitors stay here and can be recruited",
                () -> new RecipeChoice.MaterialChoice(Material.BARREL), false),
        BAKER("Bakery", Material.CHEST, "craftsmanship/luxury/baker", "baker", "A baker bakes bread, cookies, pumpkin pie and cake",
                () -> new RecipeChoice.MaterialChoice(Material.WHEAT), "Baker", Type::baker, false),
        // The mod's recipe: a smoker in the middle; no research needed. Its structure is the mod's "cookery"
        KITCHEN("Chef's Kitchen", Material.CHEST, "craftsmanship/luxury/cookery", "kitchen", "A chef cooks food on demand",
                () -> new RecipeChoice.MaterialChoice(Material.SMOKER), "Chef",
                (h, c) -> new Crafter(h, c, CraftRules.KITCHEN, "food: cooked in its furnaces or crafted (not bread, cake, cookies or pie)", Crafter.Kind.BOTH), false),
        // Unlocked by research; the mod's recipe: a cactus in the middle
        PLANTATION("Plantation", Material.CHEST, "agriculture/horticulture/plantation", "plantation", "A planter works plantation fields: sugar cane, cactus, kelp, vines and more",
                () -> new RecipeChoice.MaterialChoice(Material.CACTUS), "Planter", Plantation::new, false),
        // Unlocked by research; the mod's recipe has its barrel block in the middle: a vanilla composter here
        COMPOSTER("Composter's Hut", Material.CHEST, "agriculture/horticulture/composter", "composter", "A composter turns plants and food into compost",
                () -> new RecipeChoice.MaterialChoice(Material.COMPOSTER), "Composter", Composter::new, false),
        // Unlocked by research (Flower Power); the mod's recipe: a poppy in the middle
        FLORIST("Flower Shop", Material.CHEST, "agriculture/horticulture/florist", "florist", "A florist grows flowers on composted dirt",
                () -> new RecipeChoice.MaterialChoice(Material.POPPY), "Florist", Florist::new, false),
        // Fisherman and herders: the mod's recipe middles (a rod, an egg, beef, shears, a porkchop, a rabbit)
        FISHERMAN("Fisherman's Hut", Material.CHEST, "agriculture/husbandry/fisherman", "fisherman", "A fisherman fishes in ponds nearby",
                () -> new RecipeChoice.MaterialChoice(Material.FISHING_ROD), "Fisherman", Fisherman::new, false),
        // The mod's recipe: a beehive in the middle
        BEEKEEPER("Beekeeper's Hut", Material.CHEST, "agriculture/husbandry/beekeeper", "beekeeper", "A beekeeper takes honey from its hives and breeds bees",
                () -> new RecipeChoice.MaterialChoice(Material.BEEHIVE), "Beekeeper", Beekeeper::new, false),
        CHICKEN_HERDER("Chicken Farmer's Hut", Material.CHEST, "agriculture/husbandry/chickenherder", "chickenherder",
                "A chicken herder breeds and butchers the chickens in its building",
                () -> new RecipeChoice.MaterialChoice(Material.EGG), "Chicken Herder", (h, c) -> new Herder(h, c, Herder.Kind.CHICKEN), false),
        COWBOY("Cowhand's Hut", Material.CHEST, "agriculture/husbandry/cowboy", "cowboy", "A cowhand breeds, milks and butchers the cows in its building",
                () -> new RecipeChoice.MaterialChoice(Material.BEEF), "Cowhand", (h, c) -> new Herder(h, c, Herder.Kind.COW), false),
        SHEPHERD("Shepherd's Hut", Material.CHEST, "agriculture/husbandry/shepherd", "shepherd", "A shepherd breeds, shears and butchers the sheep in its building",
                () -> new RecipeChoice.MaterialChoice(Material.SHEARS), "Shepherd", (h, c) -> new Herder(h, c, Herder.Kind.SHEEP), false),
        SWINEHERD("Swineherd's Hut", Material.CHEST, "agriculture/husbandry/swineherder", "swineherder", "A swineherd breeds and butchers the pigs in its building",
                () -> new RecipeChoice.MaterialChoice(Material.PORKCHOP), "Swineherd", (h, c) -> new Herder(h, c, Herder.Kind.PIG), false),
        RABBIT_HUTCH("Rabbit Hutch", Material.CHEST, "agriculture/husbandry/rabbithutch", "rabbithutch", "A rabbit herder breeds and butchers the rabbits in its building",
                () -> new RecipeChoice.MaterialChoice(Material.RABBIT), "Rabbit Herder", (h, c) -> new Herder(h, c, Herder.Kind.RABBIT), false),
        // Unlocked by research in the mod (ours: no research); its recipe is stone around a bone
        GRAVEYARD("Graveyard", Material.CHEST, "mystic/graveyard", "graveyard", "An undertaker buries the colony's dead, and may bring one back",
                () -> new RecipeChoice.MaterialChoice(Material.BONE), () -> new RecipeChoice.MaterialChoice(Material.STONE), "Undertaker",
                Undertaker::new, false),
        // Unlocked by research (Ambition); no worker; the mod's recipe: a diamond in the middle
        MYSTICAL_SITE("Mystical Site", Material.CHEST, "mystic/mysticalsite", "mysticalsite", "Its level makes citizens happier and helps the undertaker bring the dead back",
                () -> new RecipeChoice.MaterialChoice(Material.DIAMOND), false),
        // The mod's quarries: one level, no research; recipes with an iron or diamond pickaxe over a barrel (Items). Their pit
        // (the shaft blueprint) is dug by a quarrier hired at a Miner's Hut and assigned here; nobody works at the quarry
        // itself, and couriers take what is put in its chest (a stash's job). Only the original style has them (FALLBACK_STYLE)
        SIMPLE_QUARRY("Simple Quarry", Material.CHEST, "infrastructure/mineshafts/simplequarry", "simplequarry",
                "A quarrier from a Miner's Hut digs out a pit a chunk across below it", () -> new RecipeChoice.MaterialChoice(Material.IRON_PICKAXE),
                null, null, Stash::new, false),
        MEDIUM_QUARRY("Medium Quarry", Material.CHEST, "infrastructure/mineshafts/mediumquarry", "mediumquarry",
                "A quarrier from a Miner's Hut digs out a pit two chunks across below it", () -> new RecipeChoice.MaterialChoice(Material.DIAMOND_PICKAXE),
                null, null, Stash::new, false),
        // Unlocked by research; the mod's recipe: a carrot in the middle
        HOSPITAL("Hospital", Material.CHEST, "fundamentals/hospital", "hospital", "A healer cures the colony's sick and heals the hurt",
                () -> new RecipeChoice.MaterialChoice(Material.CARROT), "Healer", Healer::new, false),
        GUARD_TOWER("Guard Tower", Material.CHEST, "military/guardtower", "guardtower", "A guard (knight or ranger) patrols the colony and fights monsters",
                () -> new RecipeChoice.MaterialChoice(Material.BOW), "Guard", Guard::new, false),
        // Unlocked by Mounted Combat; the mod's recipe: a golden apple in the middle. Cavalry (one a level) and a stablemaster
        // (Colony.addJob); only the original style has it (FALLBACK_STYLE)
        STABLE("Stable", Material.CHEST, "military/stable", "stable", "Cavalry ride out from here; a stablemaster keeps their horses",
                () -> new RecipeChoice.MaterialChoice(Material.GOLDEN_APPLE), "Cavalry", Guard::new, false),
        // No research; the mod's recipe: an iron sword and a bow beside planks (Items). Two guards that each hold a spot;
        // colony connections start at it (Connections)
        GATE_HOUSE("Gatehouse", Material.CHEST, "military/gatehouse", "gatehouse", "Two guards stand watch at its gate; visitors arrive there",
                () -> new RecipeChoice.MaterialChoice(Tag.PLANKS), "Guard", Guard::new, false),
        // Unlocked by research; the mod's recipes: three bows or three iron swords across the middle
        ARCHERY("Archery", Material.CHEST, "military/archery", "archery", "Archers live and train here until a guard hut hires them",
                () -> new RecipeChoice.MaterialChoice(Material.BOW), () -> new RecipeChoice.MaterialChoice(Material.BOW), "Archer in Training",
                ArcherTrainee::new, false),
        COMBAT_ACADEMY("Combat Academy", Material.CHEST, "military/combatacademy", "combatacademy", "Knights live and train here until a guard hut hires them",
                () -> new RecipeChoice.MaterialChoice(Material.IRON_SWORD), () -> new RecipeChoice.MaterialChoice(Material.IRON_SWORD), "Knight in Training",
                KnightTrainee::new, false),
        // Unlocked by research; the mod's recipe: an iron block in the middle. Its blueprint holds its towers' hut blocks.
        BARRACKS("Barracks", Material.CHEST, "military/barracks", "barracks", "Its towers house the colony's guards, one per tower level",
                () -> new RecipeChoice.MaterialChoice(Material.IRON_BLOCK), false),
        // Comes with a barracks (no recipe, as in the mod): as many guards as its level, never above the barracks' level
        BARRACKS_TOWER("Barracks Tower", Material.CHEST, "military/barrackstower", "barrackstower", "Part of a barracks: one guard per level",
                null, "Guard", Guard::new, false),
        // Unlocked by research; the mod's recipes: a feather in the middle and below it, a book in the middle
        SCHOOL("School", Material.CHEST, "education/school", "school", "A teacher teaches the colony's children, who learn from paper",
                () -> new RecipeChoice.MaterialChoice(Material.FEATHER), "Teacher", Teacher::new, false),
        LIBRARY("Library", Material.CHEST, "education/library", "library", "Citizens study here with paper and books, growing their intelligence",
                () -> new RecipeChoice.MaterialChoice(Material.BOOK), "Student", Student::new, false),
        // The mod's research building; its recipe is its own (books under the Build Tool: Items)
        UNIVERSITY("University", Material.CHEST, "education/university", "university", "A researcher studies here: research unlocks huts and improvements",
                null, "Researcher", Researcher::new, false),
        // MineColonies' scarecrow: marks a farm plot, never built or upgraded; its own recipe (Items)
        FIELD("Field", Material.HAY_BLOCK, null, "field", "Marks a farm plot; right-click it to pick the crop and size",
                null, false),
        // MineColonies' postbox and stash: blocks, never built; nobody works there. Recipes: a row of three chests, or
        // two with planks between; plain chests (the mod's chests tag), never huts or racks, which are chests too
        POST_BOX("Postbox", Material.CHEST, null, "postbox", "Order items from the warehouse; couriers bring them here",
                Type::plainChests, Type::plainChests, null, PostBox::new, false),
        STASH("Stash", Material.CHEST, null, "stash", "Couriers take what you put in here to the warehouse",
                () -> new RecipeChoice.MaterialChoice(Tag.PLANKS), Type::plainChests, null, Stash::new, false);

        private static RecipeChoice plainChests() {
            return RecipeChoice.exactChoice(new org.bukkit.inventory.ItemStack(Material.CHEST), new org.bukkit.inventory.ItemStack(Material.TRAPPED_CHEST));
        }

        public final String title;
        public final Material block;
        public final String path;     // structure path inside a style pack, + level; null for blocks that aren't buildings
        final String command;  // /colonies give <command> gives an admin its item
        public final String lore;     // on its item
        public final Supplier<RecipeChoice> centre; // the middle of its recipe (planks around, Build Tool on top); null: none or special
        public final String worker;   // the job's name ("Cook"), null for huts without a worker
        final BiFunction<Hut, Colony, Job> job; // makes its job; null for huts without one (the postbox and stash have one but no worker)
        public final boolean unique;  // one per colony
        public final Supplier<RecipeChoice> sides; // either side of the centre in its recipe; null: planks

        Type(String title, Material block, String path, String command, String lore, Supplier<RecipeChoice> centre,
             String worker, BiFunction<Hut, Colony, Job> job, boolean unique) {
            this(title, block, path, command, lore, centre, null, worker, job, unique);
        }

        Type(String title, Material block, String path, String command, String lore, Supplier<RecipeChoice> centre,
             Supplier<RecipeChoice> sides, String worker, BiFunction<Hut, Colony, Job> job, boolean unique) {
            this.sides = sides;
            this.title = title;
            this.block = block;
            this.path = path;
            this.command = command;
            this.lore = lore;
            this.centre = centre;
            this.worker = worker;
            this.job = job;
            this.unique = unique;
        }

        /** A hut without a worker. */
        Type(String title, Material block, String path, String command, String lore, Supplier<RecipeChoice> centre, boolean unique) {
            this(title, block, path, command, lore, centre, null, null, unique);
        }

        /**
         * The baker knows the mod's own recipes for vanilla bread (level 1), cookies (2), pumpkin pie (3) and cake (4), as
         * the vanilla crafting recipes: the mod's doughs and batters, baked in a furnace, are its own items. It also fills
         * bottles with water (the mod's large bottles).
         */
        private static Job baker(Hut h, Colony c) {
            Crafter b = new Crafter(h, c, CraftRules.BAKER, "bread, cookies, pumpkin pie, cake, and other things made from wheat");
            vanilla(b, "bread", 1);
            vanilla(b, "cookie", 2);
            vanilla(b, "pumpkin_pie", 3);
            vanilla(b, "cake", 4);
            b.builtIn.put(Crafter.own("baker_water_bottle", Alchemist.waterBottle(), java.util.Map.of(Material.GLASS_BOTTLE, 1)), 3); // no water needed
            return b;
        }

        /** A vanilla recipe a crafter knows from a hut level, unless a data pack removed it. */
        private static void vanilla(Crafter c, String recipe, int level) {
            var r = org.bukkit.Bukkit.getRecipe(org.bukkit.NamespacedKey.minecraft(recipe));
            if (r != null) c.builtIn.put(r, level);
        }

        /**
         * The mechanic's built-in recipes (the mod's crafterrecipes/mechanic): a wooden gate from 5 oak logs, an iron gate
         * from 5 iron nuggets; copper scraped one stage back with an axe; from level 3, lanterns (3 iron nuggets, a glass
         * bottle and a torch or soul torch) and 16 rails from 5 sticks and 2 iron ingots.
         */
        private static Crafter mechanic(Crafter c) {
            c.learn(Crafter.own("gate_wood", dev.minecp.Gates.Kind.WOOD.item(), java.util.Map.of(Material.OAK_LOG, 5)), 1, s -> true);
            c.learn(Crafter.own("gate_iron", dev.minecp.Gates.Kind.IRON.item(), java.util.Map.of(Material.IRON_NUGGET, 5)), 1, s -> true);
            Material[][] scrape = {{Material.EXPOSED_COPPER, Material.COPPER_BLOCK}, {Material.WEATHERED_COPPER, Material.EXPOSED_COPPER},
                    {Material.OXIDIZED_COPPER, Material.WEATHERED_COPPER}, {Material.EXPOSED_CUT_COPPER, Material.CUT_COPPER},
                    {Material.WEATHERED_CUT_COPPER, Material.EXPOSED_CUT_COPPER}, {Material.OXIDIZED_CUT_COPPER, Material.WEATHERED_CUT_COPPER}};
            for (Material[] s : scrape)
                c.learn(Crafter.own("mechanic_deoxidize_" + s[0].name().toLowerCase(), s[1], 1, java.util.Map.of(s[0], 1)), 1, dev.minecp.job.Tool.AXE);
            c.builtIn.put(Crafter.own("mechanic_lantern", Material.LANTERN, 1, java.util.Map.of(Material.IRON_NUGGET, 3, Material.GLASS_BOTTLE, 1, Material.TORCH, 1)), 3);
            c.builtIn.put(Crafter.own("mechanic_soul_lantern", Material.SOUL_LANTERN, 1, java.util.Map.of(Material.IRON_NUGGET, 3, Material.GLASS_BOTTLE, 1, Material.SOUL_TORCH, 1)), 3);
            c.builtIn.put(Crafter.own("mechanic_rails", Material.RAIL, 16, java.util.Map.of(Material.STICK, 5, Material.IRON_INGOT, 2)), 3);
            return c;
        }

        /** The Assistant Hammers (the mod's crafterrecipes/blacksmith): 5 iron ingots or diamonds and a stick, with the research. */
        private static Crafter hammers(Crafter c) {
            for (var t : java.util.List.of(java.util.Map.entry(dev.minecp.build.Hammers.Tier.IRON, Material.IRON_INGOT),
                    java.util.Map.entry(dev.minecp.build.Hammers.Tier.DIAMOND, Material.DIAMOND)))
                c.learn(Crafter.own("blacksmith_assistanthammer_" + t.getKey().name().toLowerCase(), dev.minecp.build.Hammers.item(t.getKey()),
                        java.util.Map.of(t.getValue(), 5, Material.STICK, 1)), 1, s -> s.effect(dev.minecp.research.Effects.ASSISTANT_HAMMER) > 0);
            return c;
        }

        /**
         * The blacksmith's netherite gear (the mod's crafterrecipes/blacksmith), from level 4: the diamond piece, a
         * netherite upgrade template (given back), a netherite ingot, 7 diamonds and a netherrack.
         */
        private static Crafter netherite(Crafter c) {
            for (String piece : java.util.List.of("AXE", "PICKAXE", "SHOVEL", "HOE", "SWORD", "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS")) {
                var r = Crafter.own("blacksmith_netherite_" + piece.toLowerCase(), Material.valueOf("NETHERITE_" + piece), 1,
                        java.util.Map.of(Material.valueOf("DIAMOND_" + piece), 1, Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1,
                                Material.NETHERITE_INGOT, 1, Material.DIAMOND, 7, Material.NETHERRACK, 1));
                c.builtIn.put(r, 4);
                c.givesBack(r, new org.bukkit.inventory.ItemStack(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE));
            }
            return c;
        }

        /** The fletcher's built-in recipes (the mod's crafterrecipes/fletcher): flint from gravel, string from wool. */
        private static Job fletcher(Hut h, Colony c) {
            Crafter f = Mesh.STRING.teachTo(new Crafter(h, c, CraftRules.FLETCHER, "arrows, string, leather armor, and things made with string, wool, leather or leaves (no dyes)"));
            f.builtIn.put(Crafter.own("fletcher_flint", Material.FLINT, 1, java.util.Map.of(Material.GRAVEL, 3)), 1);
            f.builtIn.put(Crafter.own("fletcher_string", Material.STRING, 4, java.util.Map.of(Material.WHITE_WOOL, 1)), 1);
            return f;
        }

        /**
         * The dyer's built-in recipes (the mod's crafterrecipes/dyer): red sand, black dye from charcoal (level 2), dark
         * prismarine (3). Undyeing wool is vanilla's recipe, taught like any other, as the mod's since it dropped its own.
         */
        private static Job dyer(Hut h, Colony c) {
            Crafter d = new Crafter(h, c, CraftRules.DYER, "dyes, and dyed things (no concrete powder)", Crafter.Kind.BOTH);
            d.builtIn.put(Crafter.own("dyer_red_sand", Material.RED_SAND, 4, java.util.Map.of(Material.SAND, 4, Material.RED_DYE, 1)), 1);
            d.builtIn.put(Crafter.own("dyer_black_dye", Material.BLACK_DYE, 1, java.util.Map.of(Material.CHARCOAL, 1)), 2);
            d.builtIn.put(Crafter.own("dyer_dark_prismarine", Material.DARK_PRISMARINE, 4, java.util.Map.of(Material.PRISMARINE, 4, Material.BLACK_DYE, 1)), 3);
            return d;
        }

        /** Chunks claimed around the hut's chunk at this level (the mod's getClaimRadius). */
        int claimRadius(int level) {
            return switch (this) {
                case TOWN_HALL -> new int[]{0, 1, 1, 2, 3, 5}[level];
                case GUARD_TOWER -> new int[]{0, 2, 3, 3, 4, 5}[level]; // BuildingGuardTower.getClaimRadius
                case GATE_HOUSE -> new int[]{0, 1, 1, 2}[Math.min(level, 3)]; // BuildingGateHouse.getClaimRadius
                case FIELD, BARRACKS_TOWER -> 0; // the barracks' depends on its towers (Colony.claimRadius)
                default -> level == 0 ? 0 : level <= 3 ? 1 : 2;
            };
        }

        /** Its highest level: the mod's building max level (the tavern stops at 3). */
        public int maxLevel() {
            return isQuarry() ? 1 : this == TAVERN || this == GATE_HOUSE ? 3 : MAX_LEVEL;
        }

        /** Citizens it houses at {@code level}: a house one per level, the tavern 4 (the mod's LivingBuildingModule). */
        public int rooms(int level) {
            if (level < 1) return 0;
            return this == HOUSE ? level : this == TAVERN ? 4 : 0;
        }

        /** The guard-hut level its guards count as (the mod's getBuildingLevelEquivalent): a gatehouse's 1, 2, 3 as 1, 3, 5. */
        public int guardLevel(int level) {
            return this == GATE_HOUSE ? new int[]{0, 1, 3, 5}[Math.clamp(level, 0, 3)] : level;
        }

        /** Its workers are guards (the mod's AbstractBuildingGuards). */
        boolean guards() {
            return this == GUARD_TOWER || this == BARRACKS_TOWER || this == GATE_HOUSE || this == STABLE;
        }

        /** Its workers live there instead of in a house (the mod's WorkAtHomeBuildingModule). */
        boolean housesWorkers() {
            return guards() || this == ARCHERY || this == COMBAT_ACADEMY;
        }

        /** A house or the tavern: citizens live there. */
        public boolean isHome() {
            return this == HOUSE || this == TAVERN;
        }

        public boolean isBuilding() {
            return path != null;
        }

        /** Whether a removal work order can take it down; the Town Hall and Builder's Hut go only by breaking the hut block, a barracks tower with its barracks. */
        public boolean removable() {
            return isBuilding() && this != TOWN_HALL && this != BUILDER && this != BARRACKS_TOWER;
        }

        /** How many work here at {@code level}: a barracks tower's guards or a university's researchers, one per level (the mod's); one elsewhere. */
        int workers(int level) {
            return this == GATE_HOUSE ? 2 : this == STABLE ? level : this == BARRACKS_TOWER || this == ARCHERY || this == COMBAT_ACADEMY || this == UNIVERSITY ? level : this == LIBRARY ? 2 * level : 1; // the mod's: a library's students 2 a level
        }

        /** Where some styles keep a hut instead: medieval birch's enchanter, cavern's gatehouse. */
        private static final java.util.Map<Type, String> OTHER_PATHS = java.util.Map.of(
                ENCHANTER, "craftsmanship/luxury/enchanter", GATE_HOUSE, "military/gatehouses/atlasgatehouse");

        /** The style whose buildings any style lacking one borrows: the quarries pack (build.gradle.kts) is made from it. */
        public static final String FALLBACK_STYLE = "original";

        /** "style/file" if that structure exists, else the original style's if that does (the mod falls back too), else "style/file". */
        public static String orFallback(String style, String file) {
            String own = style + "/" + file, borrowed = FALLBACK_STYLE + "/" + file;
            return !dev.minecp.build.BuildOrder.exists(own) && dev.minecp.build.BuildOrder.exists(borrowed) ? borrowed : own;
        }

        /** The simple and medium quarries. */
        public boolean isQuarry() {
            return this == SIMPLE_QUARRY || this == MEDIUM_QUARRY;
        }

        private static final java.util.Map<String, String> RESOLVED = new java.util.concurrent.ConcurrentHashMap<>();

        /**
         * Its building at {@code level} in a style: the structure at its path, or else in a "default" folder beside it
         * (the cavern style keeps each hut in default, alternative and megahall folders); or where a style keeps it apart
         * ({@link #OTHER_PATHS}).
         */
        public String structure(String style, int level) {
            String plain = style + "/" + path + level;
            return RESOLVED.computeIfAbsent(plain, k -> {
                if (dev.minecp.build.BuildOrder.exists(plain)) return plain;
                int slash = path.lastIndexOf('/');
                String nested = style + "/" + path.substring(0, slash + 1) + "default/" + path.substring(slash + 1) + level;
                if (dev.minecp.build.BuildOrder.exists(nested)) return nested;
                String other = OTHER_PATHS.get(this); // a style that keeps it elsewhere
                if (other != null && dev.minecp.build.BuildOrder.exists(style + "/" + other + level)) return style + "/" + other + level;
                return orFallback(style, path + level);
            });
        }

        /** The mod's building id ("residence"), the last part of its structure path; null for blocks that aren't buildings. */
        public String modId() {
            return path == null ? null : path.substring(path.lastIndexOf('/') + 1);
        }

        /** The names /colonies give takes for each hut's item (admins). */
        public static java.util.List<String> commands() {
            return java.util.Arrays.stream(values()).map(t -> t.command).toList();
        }

        public static Type byCommand(String command) {
            for (Type t : values()) if (t.command.equals(command)) return t;
            return null;
        }
    }

    /**
     * Builder's work on a hut, waiting or under way: an upgrade to {@code level}, or ({@code remove}) taking down the
     * building at {@code level}, the one standing (the mod's removal work order).
     */
    public record WorkOrder(Hut hut, int level, boolean remove) {
        public WorkOrder(Hut hut, int level) {
            this(hut, level, false);
        }

        /** A repair: its level now built again (the mod's REPAIR work order). */
        public boolean repair() {
            return !remove && level == hut.level;
        }

        /** "Level 2", "Repairing", "Building again" or "Taking it down", for the menus. */
        public String what() {
            return remove ? "Taking it down" : repair() ? (hut.deconstructed ? "Building again" : "Repairing") : "Level " + level;
        }
    }

    /**
     * How a hut block was put down: its building's turn (null: from the block's facing) and mirror, chosen with the build
     * tool; its version ({@link #blueprint}, null: the usual one); the style it was placed in (null: by hand, the
     * colony's); a picked-up hut's level, which it keeps, taken down (the mod's TAG_OTHER_LEVEL), else 0.
     */
    public record Placing(StructureRotation rotation, boolean mirror, String blueprint, String style, int level) {
        /** By hand: turned as the block faces, in the colony's style. */
        public static Placing byHand(int level) {
            return new Placing(null, false, null, null, level);
        }

        /** As text, "style;rotation;mirror;blueprint;level" (empty: none), to keep on a block. */
        public String saved() {
            return String.join(";", style == null ? "" : style, rotation == null ? "" : rotation.name(), String.valueOf(mirror),
                    blueprint == null ? "" : blueprint, String.valueOf(level));
        }

        /** Read back from {@link #saved()}; null if it isn't that. */
        public static Placing fromSaved(String text) {
            String[] p = text.split(";", -1);
            if (p.length != 5) return null;
            try {
                return new Placing(p[1].isEmpty() ? null : StructureRotation.valueOf(p[1]), Boolean.parseBoolean(p[2]),
                        p[3].isEmpty() ? null : p[3], p[0].isEmpty() ? null : p[0], Integer.parseInt(p[4]));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /** Takes what its placing chose: its building's turn and mirror, its version, and its style (by hand: as it has). */
    void place(Placing how) {
        rotation = how.rotation();
        mirror = how.mirror();
        blueprint = how.blueprint();
        if (how.style() != null) style = how.style();
    }

    public final Type type;
    public final Block block;
    public int level;
    /** Its building was taken down (the mod's deconstructed): it keeps its level, to build again or pick up and move. Saved. */
    public boolean deconstructed;
    // How the building is turned and mirrored, chosen with the build tool; rotation null: from the hut block's facing.
    public StructureRotation rotation;
    public boolean mirror;
    // Quarries only: dug out (the mod's QuarryModule.isFinished); saved. Its quarrier then moves on.
    public boolean dugOut;
    int[] footprint;          // minX, maxX+1, minZ, maxZ+1 of the building at footprintLevel, for the particle tape
    int footprintLevel = -1;
    final java.util.List<org.bukkit.entity.BlockDisplay> tape = new java.util.ArrayList<>(); // shown while waiting for the builder
    int[] builtBox;           // the box its building covers as it stands, for claims (Colony.footprint)
    String builtBoxOf;        // the builtStyle and level builtBox was read for
    // Fields only, set in the field's menu: the seed to plant (null: none chosen) and how far the soil reaches.
    public Material seed;
    public final int[] extent = {5, 5, 5, 5}; // north, east, south, west: the mod's 5 each; each at least 1, together at most Farmer.MAX_SIDES (older fields keep theirs)
    public int stage;            // what the farmer does here next: till, plant, harvest (Farmer.Kind order)
    public int workedDay = -1;   // colony day the farmer last worked it (one action a day, as in the mod)
    public Hut barracks;         // a barracks tower's barracks; saved
    public int storageUpgrades;  // the warehouse's (Warehouse.MAX_UPGRADES); saved
    public final java.util.List<org.bukkit.block.Block> addedRacks = new java.util.ArrayList<>(); // racks players placed in the warehouse with its upgrades; saved
    public final GuardPost post; // a guard hut's, else null

    Hut(Type type, Block block, int level) {
        this.type = type;
        this.block = block;
        this.level = level;
        post = type.guards() ? new GuardPost(this) : null;
    }

    /** Its saved fields (Keys). Its type, level and block are also read before, by ColonyStore, to make it. */
    void keys(Keys io) {
        io.string("type", type.name());
        level = io.integer("level", level);
        if (!io.reading()) ColonyStore.putLocation(io.section(), "block", block.getLocation()); // read before, to make it
        rotation = io.enumOf("rotation", StructureRotation.class, rotation, null);
        mirror = io.bool("mirror", mirror);
        blueprint = io.string("blueprint", blueprint, null);
        customName = io.string("name", customName, null); // absent before 1.4.0: none
        builtStyle = io.string("built_style", builtStyle, null);
        style = io.string("style", style, null); // absent in older saves: ColonyStore fills it in
        deconstructed = io.bool("deconstructed", deconstructed, false);
        io.hut("barracks", barracks, h -> barracks = h);
        hiring = io.enumOf("hiring", Settings.Hiring.class, hiring, Settings.Hiring.DEFAULT);
        io.map("settings", settings);
        if (post != null) io.section("post", post::save, post::load);
        dugOut = io.bool("dug-out", dugOut, false);
        storageUpgrades = io.integer("storage-upgrades", storageUpgrades, 0); // none before 1.4.0
        io.spots("added-racks", addedRacks, true);
        if (type == Type.FIELD) {
            seed = io.material("seed", seed, null);
            java.util.List<Integer> saved = io.integers("extent", java.util.Arrays.stream(extent).boxed().toList());
            for (int k = 0; k < Math.min(4, saved.size()); k++) extent[k] = saved.get(k);
            stage = io.integer("stage", stage);
            workedDay = io.integer("worked-day", workedDay);
        }
    }

    /**
     * The version placed with the build tool (the mod's blueprint path), its path without the level, like
     * "fundamentals/altbuilder"; null: the usual one. Saved.
     */
    public String blueprint;

    /** A name players gave it (the mod's custom building name, HutRenameMessage), or null. Saved. */
    public String customName;

    /** Its name in menus: the custom one, else its type's. */
    public String title() {
        return customName != null ? customName : type.title;
    }

    /**
     * The style its building stands in: the style of the build or upgrade that last finished (a colony's style change
     * leaves standing buildings as they are), null before level 1. Saved. Its blocks, spots and outline come from it.
     */
    public String builtStyle;

    /**
     * The style its building comes from: the one it was placed in with the build tool (by hand: the colony's, a barracks
     * tower its barracks'), as the mod's building keeps its structure pack. Its upgrades are built in it. Saved.
     */
    public String style = Colony.DEFAULT_STYLE;

    /** Its hiring mode (Settings.hires): who works or lives here, chosen by the colony or by players. Saved. */
    public Settings.Hiring hiring = Settings.Hiring.DEFAULT;
    final java.util.Map<String, String> settings = new java.util.HashMap<>(); // changed settings only (Settings.of); saved

    /** A setting's value, its default if unchanged. */
    public String setting(String key) {
        String v = settings.get(key);
        return v != null ? v : Settings.initial(type, key);
    }

    public boolean on(String key) {
        return Boolean.parseBoolean(setting(key));
    }

    public int number(String key) {
        return Integer.parseInt(setting(key));
    }

    public Material block(String key) {
        return Material.valueOf(setting(key));
    }

    /** Removes a setting an older version saved that is no longer offered. @return its saved value, or null. */
    public String dropOld(String key) {
        return settings.remove(key);
    }

    /** Sets a setting (checked against its kind by the menu). */
    public void set(String key, String value) {
        if (Settings.initial(type, key).equals(value)) settings.remove(key);
        else settings.put(key, value);
    }

    /** Its building at {@code level} as placed here (turned and mirrored as it is), or null below level 1 or without the structure. */
    public dev.minecp.build.BuildOrder built(String style, int level) {
        return level < 1 ? null : dev.minecp.build.BuildOrder.create(structure(style, level), block.getLocation(), rotation, mirror, block);
    }

    /** Its building as it stands: its level now, in the style it was built in. Each call reads the whole structure: callers keep what they need of it, by level. */
    public dev.minecp.build.BuildOrder built() {
        return built(builtStyle, level);
    }

    private String placedOf; // the style and level placed() was read for (its builtStyle and level)
    private java.util.List<dev.minecp.build.BuildOrder.Step> placed = java.util.List.of();

    /**
     * Its building's blocks of the kinds the mod registers as its builder places them (registerBlockPosition): storage
     * racks, bed heads, furnaces and smokers, bookshelves and water, from its blueprint at its level now (the same
     * spots the builder filled), read once per level; none before level 1. Callers check each is still there: like
     * the mod's, one a player adds counts only where the blueprint has one.
     */
    public java.util.List<dev.minecp.build.BuildOrder.Step> placed() {
        String key = builtStyle + "/" + level;
        if (!key.equals(placedOf)) {
            var o = built();
            placed = o == null ? java.util.List.of() : o.steps.stream().filter(s -> s.rack() || registered(s.data())).toList();
            placedOf = key;
        }
        return placed;
    }

    private static boolean registered(org.bukkit.block.data.BlockData d) {
        Material m = d.getMaterial();
        return m == Material.FURNACE || m == Material.SMOKER || m == Material.BOOKSHELF || m == Material.WATER
                || Tag.BEDS.isTagged(m) && d instanceof org.bukkit.block.data.type.Bed b && b.getPart() == org.bukkit.block.data.type.Bed.Part.HEAD;
    }

    private String spotsOf; // the style and level workSpots was read for
    private java.util.Map<Block, String> spots = java.util.Map.of();

    /** Its building's spots with this blueprint tag (the converter's work spots) as it stands; none before level 1. */
    public java.util.List<Block> workSpots(String tag) {
        String key = builtStyle + "/" + level;
        if (!key.equals(spotsOf)) {
            var o = built();
            spots = o == null ? java.util.Map.of() : java.util.Map.copyOf(o.workSpots);
            spotsOf = key;
        }
        return spots.entrySet().stream().filter(e -> e.getValue().equals(tag)).map(java.util.Map.Entry::getKey).toList();
    }

    /** Its building at {@code level}: the version it was placed as, else (or where a style lacks that version) the usual one. */
    public String structure(String style, int level) {
        if (blueprint != null && dev.minecp.build.BuildOrder.exists(style + "/" + blueprint + level)) return style + "/" + blueprint + level;
        return type.structure(style, level);
    }
}
