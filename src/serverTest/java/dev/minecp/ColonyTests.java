package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.ColonyStore;
import dev.minecp.colony.Flag;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Rank;
import dev.minecp.job.Job;
import dev.minecp.logistics.Requests;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** A colony from founding on: the paths every player goes through first. */
public final class ColonyTests {
    private ColonyTests() {}

    private static final int MINUTE = 20 * 60;

    static void advancements(Ctx t) {
        t.sync(() -> {
            check(Bukkit.getAdvancement(new NamespacedKey(MineCP.NAMESPACE, "minecolonies/root")) != null, "the MineColonies tab's root is loaded");
            int ours = 0;
            for (var it = Bukkit.advancementIterator(); it.hasNext(); )
                if (it.next().getKey().getNamespace().equals(MineCP.NAMESPACE)) ours++;
            equal(61, ours, "advancements from the plugin's data pack");
            check(io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT)
                    .get(new NamespacedKey(MineCP.NAMESPACE, "raiders_bane")) != null, "Raider's Bane from the plugin's data pack");
        });
    }

    /** /colonies, registered in code (paper-plugin.yml has no commands section): the console gets the usage line. */
    static void command(Ctx t) {
        t.sync(() -> {
            check(Bukkit.getCommandMap().getCommand("colonies") != null, "/colonies is registered");
            check(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "colonies"), "/colonies runs");
        });
    }

    static void found(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            equal(c, t.plugin.claims.colonyAt(t.origin), "the colony claims the land at its town hall");
            equal(Hut.Type.TOWN_HALL, c.townHall().type, "its first hut");
        });
        // the mod's 4 starting citizens, one a minute after the first half minute (town hall at level 0)
        t.await("4 citizens to move in", 6 * MINUTE, () -> c.colonists.size() >= 4);
        t.sync(() -> check(c.colonists.stream().allMatch(x -> x.location().distance(t.origin) < 64), "the citizens are near the town hall"));
    }

    static void saveRoundTrip(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            t.place(c, Hut.Type.BUILDER, 16, 0);
            String first = saved(c);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(first);
            Colony loaded = ColonyStore.load(c.id, yaml);
            check(loaded != null, "the save loads");
            equal(first, saved(loaded), "the colony saved again after loading");
            return null;
        });
    }

    /** The colony's save, but the time it was saved and the chunks it holds (only saved while it is in the claim map, as a loaded colony is by its first save). */
    private static String saved(Colony c) {
        YamlConfiguration yaml = new YamlConfiguration();
        ColonyStore.save(c, yaml);
        yaml.set("last-online", null);
        yaml.set("claims-held", null);
        return yaml.saveToString();
    }

    static void protection(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        Player stranger = t.sync(() -> t.player("Stranger"));
        Block chest = t.at(5, 0, 5);
        t.sync(() -> {
            chest.setType(Material.CHEST);
            check(!opens(stranger, chest), "a stranger can't open a chest on colony land");
            check(c.permissions.refusals().stream().anyMatch(r -> r.player().equals(stranger.getUniqueId())), "the refusal is listed for the town hall");
            c.permissions.setRank(stranger.getUniqueId(), stranger.getName(), Rank.FRIEND);
            check(!opens(stranger, chest), "nor can a friend (the mod's default ranks)");
            c.permissions.setRank(stranger.getUniqueId(), stranger.getName(), Rank.OFFICER);
            check(opens(stranger, chest), "an officer can");
        });
    }

    /**
     * The mod's default ranks on colony land (checkEventCancelation): placing and breaking blocks, opening a door, tossing
     * an item, hurting a citizen and stripping a log, for a neutral player, a friend, an officer and a hostile one.
     */
    @SuppressWarnings("removal") // the damage event's constructors are all marked so; a real hit is fired the same way
    static void ranks(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to stand in the world", 2 * MINUTE, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        Player p = t.sync(() -> t.player("Visitor"));
        Block door = t.at(6, 0, 4), stone = t.at(6, 0, 6), air = t.at(6, 0, 8);
        t.sync(() -> {
            door.setType(Material.OAK_DOOR);
            stone.setType(Material.STONE);
            var x = c.colonists.getFirst();
            var body = x.living();
            //                         place  break  door   toss   hit a citizen  strip a log (RIGHTCLICK_BLOCK)
            Object[][] table = {{Rank.NEUTRAL, false, false, true, false, false, false},
                                {Rank.FRIEND, false, false, true, true, true, true},
                                {Rank.OFFICER, true, true, true, true, true, true},
                                {Rank.HOSTILE, false, false, false, false, false, false}};
            Block log = t.at(6, 0, 10);
            log.setType(Material.OAK_LOG);
            for (Object[] row : table) {
                Rank r = (Rank) row[0];
                c.permissions.setRank(p.getUniqueId(), p.getName(), r);
                var place = new org.bukkit.event.block.BlockPlaceEvent(air, air.getState(), stone, new ItemStack(Material.DIRT), p, true, EquipmentSlot.HAND);
                Bukkit.getPluginManager().callEvent(place);
                equal(row[1], !place.isCancelled(), r + " places a block");
                var broken = new org.bukkit.event.block.BlockBreakEvent(stone, p);
                Bukkit.getPluginManager().callEvent(broken);
                equal(row[2], !broken.isCancelled(), r + " breaks a block");
                equal(row[3], opens(p, door), r + " opens a door");
                var dropped = t.world.dropItem(t.at(6, 0, 2).getLocation(), new ItemStack(Material.DIRT));
                var toss = new org.bukkit.event.player.PlayerDropItemEvent(p, dropped);
                Bukkit.getPluginManager().callEvent(toss);
                dropped.remove();
                equal(row[4], !toss.isCancelled(), r + " tosses an item");
                var hit = new org.bukkit.event.entity.EntityDamageByEntityEvent(p, body, org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                        org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).withDirectEntity(p).withCausingEntity(p).build(), 0.2 * (java.util.Arrays.asList(table).indexOf(row) + 1)); // each bigger (within the hurt cooldown only what it adds counts), none over 1 (HURT_CITIZEN)
                double before = x.health;
                Bukkit.getPluginManager().callEvent(hit); // the citizen's own health takes a hit that gets through (Health.hurt)
                equal(row[5], x.health < before, r + " hurts a citizen");
                x.health = before;
                var strip = new org.bukkit.event.entity.EntityChangeBlockEvent(p, log, Material.STRIPPED_OAK_LOG.createBlockData()); // what Paper fires for an axe on a log
                Bukkit.getPluginManager().callEvent(strip);
                equal(row[6], !strip.isCancelled(), r + " strips a log");
            }
        });
    }

    /** Whether right-clicking the block would use it: our listeners decide, as for a real player. */
    private static boolean opens(Player p, Block b) {
        var e = new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, null, b, BlockFace.UP, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(e);
        return e.useInteractedBlock() != Event.Result.DENY;
    }

    /** The colony's colour: its citizens' name tags take it (their scoreboard team's colour), and it is saved; white to start. */
    static void colour(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to stand in the world", 2 * MINUTE, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        t.sync(() -> {
            var board = org.bukkit.Bukkit.getScoreboardManager().getMainScoreboard();
            var body = c.colonists.getFirst().living();
            equal(net.kyori.adventure.text.format.NamedTextColor.WHITE, board.getEntityTeam(body).color(), "white to start, as the mod's");
            c.colour(net.kyori.adventure.text.format.NamedTextColor.DARK_AQUA);
            equal(net.kyori.adventure.text.format.NamedTextColor.DARK_AQUA, board.getEntityTeam(body).color(), "the name tag takes the colony's colour");
            check(board.getEntityTeam(body).getOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE) == org.bukkit.scoreboard.Team.OptionStatus.NEVER, "still no pushing");
            YamlConfiguration yaml = new YamlConfiguration();
            ColonyStore.save(c, yaml);
            equal(net.kyori.adventure.text.format.NamedTextColor.DARK_AQUA, ColonyStore.load(c.id, yaml).colour, "saved");
            c.colour(net.kyori.adventure.text.format.NamedTextColor.WHITE); // the loaded copy's citizens took the colour too: back for the other tests
            return null;
        });
    }

    /** The event log: a citizen moving in and one dying (with its cause) are logged with the day; the last 100 kept; saved. */
    static void events(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            var first = c.events.peekFirst();
            check(first != null && first.what().equals("Citizen Spawned") && first.who().equals(c.colonists.getFirst().name), "moving in is logged: " + c.events);
            var x = c.colonists.getFirst();
            c.health.kill(x);
            var last = c.events.peekLast();
            equal("Citizen was killed by a command", last.what(), "a death, with its cause");
            equal(x.name, last.who(), "whose");
            equal(c.day, last.day(), "the colony day");
            for (int i = 0; i < Colony.MAX_EVENTS + 5; i++) c.event("Building Built", "Test " + i, c.hall());
            equal(Colony.MAX_EVENTS, c.events.size(), "the last 100 kept");
            equal("Test 5", c.events.peekFirst().who(), "the oldest gone first");
            YamlConfiguration yaml = new YamlConfiguration();
            ColonyStore.save(c, yaml);
            equal(List.copyOf(c.events), List.copyOf(ColonyStore.load(c.id, yaml).events), "saved");
            return null;
        });
    }

    static void builderBuildsHut(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        Hut hut = t.sync(() -> {
            Hut h = t.place(c, Hut.Type.BUILDER, 16, 0);
            equal(null, c.requestUpgrade(h, t.plugin.claims), "the build is queued");
            return h;
        });
        t.await("a builder to be hired", MINUTE, () -> c.builders().stream().anyMatch(b -> c.worker(b) != null));
        // a player keeps the hut's chest stocked with what the builder asks for; a game day is 20 minutes
        t.await("the Builder's Hut to reach level 1", 3 * 20 * MINUTE, () -> hut.level >= 1, () -> supply(c, hut));
    }

    /** Puts what the hut's workers wait for (asked of nobody: put it in the hut's chest) into its chest, as a player would. */
    public static void supply(Colony c, Hut hut) {
        for (Job j : c.jobsAt(hut))
            for (Requests.Request r : c.requests.of(j)) {
                if (r.state != Requests.State.WAITING) continue;
                Material m = matching(r);
                if (m == null) throw new AssertionError("no item fits the request for " + r.label());
                int left = r.amount();
                while (left > 0) {
                    int n = Math.min(left, m.getMaxStackSize());
                    if (!c.storage(hut).addItem(new ItemStack(m, n)).isEmpty()) return; // full: next time
                    left -= n;
                }
            }
    }

    private static Material matching(Requests.Request r) {
        for (Material m : Material.values())
            if (m.isItem() && !m.isAir() && !m.name().startsWith("LEGACY_") && r.test().test(new ItemStack(m))) return m;
        return null;
    }

    /**
     * A hut or gate placement that spawn protection or another plugin undoes (canBuild false) registers nothing; the
     * same placement allowed does (so the test sees the real path).
     */
    static void refusedPlacement(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Player p = t.player("Placer");
            c.permissions.setRank(p.getUniqueId(), p.getName(), Rank.OFFICER);
            for (boolean build : new boolean[]{false, true}) {
                Block hutAt = t.at(12, 0, build ? 4 : 0);
                ItemStack hut = t.plugin.items.hutItem(Hut.Type.POST_BOX);
                p.getInventory().setItemInMainHand(hut);
                var replaced = hutAt.getState();
                hutAt.setType(Hut.Type.POST_BOX.block);
                Bukkit.getPluginManager().callEvent(new org.bukkit.event.block.BlockPlaceEvent(hutAt, replaced, hutAt.getRelative(0, -1, 0), hut, p, build, EquipmentSlot.HAND));
                equal(build, c.hutAt(hutAt) != null, "a hut registered with canBuild " + build);

                Block gateAt = t.at(16, 0, build ? 4 : 0);
                ItemStack gate = Gates.Kind.IRON.item().asQuantity(4);
                p.getInventory().setItemInMainHand(gate);
                replaced = gateAt.getState();
                gateAt.setType(Gates.Kind.IRON.block);
                Bukkit.getPluginManager().callEvent(new org.bukkit.event.block.BlockPlaceEvent(gateAt, replaced, gateAt.getRelative(0, -1, 0), gate, p, build, EquipmentSlot.HAND));
                equal(build, Gates.kind(gateAt) != null, "a gate registered with canBuild " + build);
            }
            return null;
        });
    }

    /** A non-member's plain right-click on a hut never opens the chest behind it, whatever it holds (a buff scroll skipped the hut menu). */
    static void hutChestWithItem(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut builder = t.place(c, Hut.Type.BUILDER, 10, 0);
            Player p = t.player("Thief");
            for (ItemStack held : List.of(Scrolls.item(Scrolls.Kind.BUFF, 1), new ItemStack(Material.STICK))) {
                p.getInventory().setItemInMainHand(held);
                var e = new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, held, builder.block, BlockFace.UP, EquipmentSlot.HAND);
                Bukkit.getPluginManager().callEvent(e);
                equal(Event.Result.DENY, e.useInteractedBlock(), "the hut's chest stays shut, holding " + held.getType());
            }
            return null;
        });
    }

    /**
     * Rapid clicks on a colony banner's result (real click packets): the double-clicks among them craft nothing, yet Paper
     * fires a craft event for them, which gave the Build Tool back each time and so made more of it.
     */
    static void buildToolKeptOnce(Ctx t) {
        Player p = t.sync(() -> {
            Player pl = t.player("Crafter");
            pl.openWorkbench(t.origin, true);
            var grid = (org.bukkit.inventory.CraftingInventory) pl.getOpenInventory().getTopInventory();
            ItemStack[] m = new ItemStack[9];
            m[1] = new ItemStack(Material.WHITE_WOOL, 4);
            m[4] = new ItemStack(Material.WHITE_WOOL, 4);
            m[7] = t.plugin.items.buildTool();
            grid.setMatrix(m);
            return pl;
        });
        var sp = ((org.bukkit.craftbukkit.entity.CraftPlayer) p).getHandle();
        java.util.function.Consumer<net.minecraft.world.inventory.ContainerInput> click = input -> sp.connection.handleContainerClick(
                new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(sp.containerMenu.containerId, sp.containerMenu.getStateId(),
                        (short) 0, (byte) 0, input, it.unimi.dsi.fastutil.ints.Int2ObjectMaps.emptyMap(), net.minecraft.network.HashedStack.EMPTY));
        t.sync(() -> {
            var grid = (org.bukkit.inventory.CraftingInventory) p.getOpenInventory().getTopInventory();
            check(Flag.is(grid.getResult()), "a colony banner in the result slot, before clicking (result " + grid.getResult() + ")");
            sp.valid = true; // Paper drops clicks from a player not in a world, which a fake player never is
            click.accept(net.minecraft.world.inventory.ContainerInput.PICKUP); // crafts one: a banner on the cursor
        });
        t.ticks(2);
        t.sync(() -> {
            check(Flag.is(p.getItemOnCursor()), "the first click crafted a colony banner");
            for (int i = 0; i < 5; i++) click.accept(net.minecraft.world.inventory.ContainerInput.PICKUP_ALL); // double-clicks
        });
        t.ticks(2);
        t.sync(() -> {
            sp.valid = false;
            int tools = 0;
            for (ItemStack it : p.getOpenInventory().getTopInventory().getContents()) if (t.plugin.items.isBuildTool(it)) tools += it.getAmount();
            for (ItemStack it : p.getInventory().getContents()) if (t.plugin.items.isBuildTool(it)) tools += it.getAmount();
            equal(1, tools, "Build Tools after one craft and five double-clicks");
        });
    }
}
