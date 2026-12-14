package dev.minecp.menu;

import dev.minecp.MineCP;
import dev.minecp.citizen.Skills.Skill;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Food;
import dev.minecp.colony.Action;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Happiness;
import dev.minecp.colony.Visitors;
import dev.minecp.colony.GuardPost;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Permissions;
import dev.minecp.colony.Rank;
import dev.minecp.colony.Settings;
import dev.minecp.job.Builder;
import dev.minecp.job.Courier;
import dev.minecp.job.Crafter;
import dev.minecp.job.Farmer;
import dev.minecp.job.Job;
import dev.minecp.job.PostBox;
import dev.minecp.logistics.Requests;
import dev.minecp.logistics.Warehouse;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.block.Container;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import org.bukkit.Particle;
import org.bukkit.block.Block;

/** Dialog screens (vanilla client, Minecraft 1.21.6+) for the colony's huts. */
public final class Menus {
    private final MineCP plugin;

    private final ResearchMenus research;
    private final ConnectionMenus connections;

    public Menus(MineCP plugin) {
        this.plugin = plugin;
        this.research = new ResearchMenus(plugin, this);
        this.connections = new ConnectionMenus(plugin, this);
    }

    /** Where one can travel from a gatehouse: all a player who may not open its hut menu sees of it. */
    public void travel(Player p, Colony c, Hut gate) {
        connections.travel(p, c, gate);
    }

    /** The menu of any hut: level and upgrade, plus what that kind of hut shows. */
    public void hut(Player p, Colony c, Hut h) {
        if (h.type == Hut.Type.BUILDER && !p.getPersistentDataContainer().has(GUIDE_READ)) { guide(p, c, h); return; }
        List<DialogBody> body = new ArrayList<>();
        if (h.type == Hut.Type.TOWN_HALL) body.add(text(Component.text(c.name, NamedTextColor.GOLD)));
        if (h.type.isBuilding()) body.add(text(Component.text((h.level == 0 ? "Not built yet (level 0)" : "Level " + h.level + " of " + h.type.maxLevel()
                + (h.deconstructed ? ", taken down" : "")) + ", " + h.style + " style", NamedTextColor.GOLD)));
        Hut.WorkOrder up = c.upgradeOf(h);
        Builder b = up == null ? null : c.builders().stream().filter(x -> x.work == up).findFirst().orElse(null);
        if (b != null) {
            int total = b.order.steps.size(), left = (int) b.order.upcoming().stream().filter(s -> !s.done()).count();
            body.add(text(Component.text((up.remove() ? "Taking it down" : up.repair() ? "Repairing" : "Building level " + up.level()) + ": " + (100 * (total - left) / Math.max(total, 1))
                    + "% (" + left + " blocks left)")));
        } else if (up != null)
            body.add(text(Component.text(up.what() + " is queued for a builder (#"
                    + (c.workOrders.indexOf(up) + 1) + ").")));

        switch (h.type) {
            case TOWN_HALL -> {
                body.add(text(Component.text("Citizens: " + c.colonists.size() + ", beds for " + c.capacity()
                        + " (houses and taverns; children are born and visitors join only while there is room)", NamedTextColor.GOLD)));
                body.add(text(Component.text(String.format("Happiness: %.1f of 10", c.happiness.overall()))));
                long hungry = c.colonists.stream().filter(x -> x.saturation < Food.LOW_SATURATION).count();
                long homeless = c.colonists.stream().filter(x -> x.home == null).count();
                if (hungry > 0 || homeless > 0) body.add(text(Component.text(
                        (hungry > 0 ? hungry + " hungry" : "") + (hungry > 0 && homeless > 0 ? ", " : "")
                        + (homeless > 0 ? homeless + " homeless" : ""), NamedTextColor.YELLOW)));
                List<String> waiting = new ArrayList<>(c.workOrders.stream().map(w -> w.hut().type.title + (w.remove() ? " (take down)" : w.repair() ? " (repair)" : " " + w.level())).toList());
                c.decorations.forEach(d -> waiting.add(d.name()));
                if (!waiting.isEmpty()) body.add(text(Component.text("Waiting for the builder: " + String.join(", ", waiting), NamedTextColor.GRAY)));
            }
            case FIELD -> { field(p, c, h); return; }
            case WAREHOUSE -> {
                body.add(text(Component.text(h.level == 0 ? "Couriers work from the warehouse once level 1 is built."
                        : "Stores the colony's goods in its chests. Couriers bring huts what they need from here, and take "
                        + "what huts don't need (logs, harvest, leftovers) here.", NamedTextColor.GRAY)));
                Warehouse wh = c.warehouse();
                if (wh != null && wh.hut == h) {
                    var slots = wh.slots();
                    body.add(text(Component.text(wh.containers().size() + " chests, " + slots.used() + " of " + slots.total() + " slots used.",
                            slots.used() >= slots.total() ? NamedTextColor.RED : NamedTextColor.WHITE)));
                    if (h.storageUpgrades > 0) body.add(text(Component.text("Storage upgrades: " + h.storageUpgrades + " of " + Warehouse.MAX_UPGRADES
                            + ". Racks you place inside the warehouse count, up to " + wh.racksAllowed() + " (" + wh.racksCounted() + " now).", NamedTextColor.GRAY)));
                }
                long couriers = c.jobs.stream().filter(j -> j instanceof Courier && c.worker(j) != null).count();
                body.add(text(Component.text("Couriers: " + couriers + (couriers == 0 ? " (build a Courier's Hut)" : "")
                        + (wh != null && wh.hut == h ? ", " + wh.couriersWorking() + " of " + wh.maxCouriers() + " working from here" : ""))));
                if (h.level >= 1 && h.level < Warehouse.SORT_LEVEL)
                    body.add(text(Component.text("Sorting its chests comes at level " + Warehouse.SORT_LEVEL + ".", NamedTextColor.GRAY)));
            }
            case BARRACKS -> {
                var towers = c.towers(h);
                body.add(text(Component.text(h.level == 0 ? "Its towers come with each level once it is built."
                        : "Towers: " + towers.size() + " (" + String.join(", ", towers.stream().map(t -> "level " + t.level).toList())
                        + "). Each houses a guard per level; build and upgrade them from their own hut blocks, up to the barracks' level.", NamedTextColor.GRAY)));
                body.add(text(Component.text("During a raid, 5 gold ingots in its chest pay spies, who mark every raider.", NamedTextColor.GRAY)));
                if (h.level >= 3) { // the mod's BUILDING_LEVEL_FOR_LIST
                    var spawns = c.raids.lastSpawns(h.block.getLocation());
                    if (!spawns.isEmpty()) body.add(text(Component.text((c.raids.underway() ? "This raid's" : "The last raid's")
                            + " raiders came from: " + String.join("; ", spawns) + ".")));
                }
            }
            case HOUSE -> {
                var residents = c.residents(h);
                body.add(text(Component.text("Residents: " + residents.size() + " of " + h.type.rooms(h.level), NamedTextColor.GOLD)));
                for (Colonist x : residents) body.add(text(Component.text(x.name + (x.child ? " (child)" : ""))));
            }
            case TAVERN -> { // its lists have pages of their own
                body.add(text(Component.text("Residents: " + c.residents(h).size() + " of " + h.type.rooms(h.level), NamedTextColor.GOLD)));
                body.add(text(Component.text(h.level == 0 ? "Visitors come once level 1 is built." : "Visitors: " + guests(c, h).size() + " of " + 3 * h.level, NamedTextColor.GOLD)));
            }
            default -> {}
        }
        List<Job> jobs = c.jobsAt(h); // a barracks tower has a guard a level
        Job job = jobs.isEmpty() ? null : jobs.getFirst();
        if (job != null) { // every worker hut: who works it and what it is doing, then what that job shows
            boolean mine = h.type == Hut.Type.MINER; // a miner or a quarrier: only the one hired shows, or one line for neither
            boolean anyone = jobs.stream().anyMatch(o -> c.worker(o) != null);
            for (Job j : jobs) {
                Colonist worker = c.worker(j);
                if (mine && worker == null && (anyone || j != jobs.getFirst())) continue;
                String who = jobs.size() > 1 && !(mine && worker == null) ? j.title() + ": " : "";
                if (h.type.worker != null) body.add(text(Component.text(who + (worker == null ? "No " + (mine ? "miner or quarrier" : h.type.worker.toLowerCase())
                        +  (h.level < 1 && !(j instanceof Builder) ? " until level 1 is built." : ": every citizen has a job.")
                        : worker.name + " — " + worker.status()))));
                if (j.note != null) body.add(text(Component.text(j.note, NamedTextColor.YELLOW)));
            }
            job.info(c).forEach(line -> body.add(text(line)));
        }

        List<ActionButton> buttons = new ArrayList<>();
        for (Job j : jobs) if (!c.requests.of(j).isEmpty()) { // a list of its own: the builder can wait for dozens of things
            Colonist worker = c.worker(j);
            String whose = jobs.size() > 1 && worker != null ? ": " + worker.name : "";
            buttons.add(button("Requests" + whose + " (" + c.requests.of(j).size() + ")", p, c, h, player -> requests(player, c, h, j)));
        }
        if (h.type.isBuilding() && up == null && h.level < h.type.maxLevel())
            buttons.add(order(h.level == 0 ? "Build level 1" : "Upgrade to level " + (h.level + 1), p, c, h, () -> c.requestUpgrade(h, plugin.claims)));
        if (h.type.isBuilding() && up == null && h.level > 0)
            buttons.add(order(h.deconstructed ? "Build level " + h.level : "Repair building", p, c, h, () -> c.requestRepair(h)));
        if (h.type.removable() && up == null && h.level > 0 && !h.deconstructed)
            buttons.add(order("Remove building", p, c, h, () -> c.requestRemoval(h)));
        if (c.pickUpProblem(h) == null) // the mod's: not built yet, or taken down
            buttons.add(button("Pick up building", p, c, h, Action.MANAGE_HUTS, player -> {
                String problem = plugin.pickUp(player, c, h);
                if (problem != null) { player.sendMessage(Component.text(problem, NamedTextColor.RED)); hut(player, c, h); }
                else { player.sendMessage(Component.text("Picked up the " + h.type.title + ": place it where it should stand.", NamedTextColor.GREEN)); } // the dialog closes after a click
            }));
        if (up != null)
            buttons.add(button(up.remove() ? "Cancel removal" : up.repair() ? "Cancel repair" : "Cancel upgrade", p, c, h, Action.MANAGE_HUTS, player -> {
                c.cancelUpgrade(h);
                plugin.save(c);
                hut(player, c, h);
            }));
        if (job != null && job.materials() != null) buttons.add(button("Materials needed", p, c, h, player -> {
            var missing = job.materials(); // null once the work ended while the menu was open
            materials(player, c, h, missing == null ? Map.of() : missing);
        }));
        if (h.type == Hut.Type.BARRACKS && h.level >= 3 && c.raids.spiesForHire()) // the mod's spies window, from level 3
            buttons.add(button("Hire spies (5 gold ingots)", p, c, h, player -> {
                String why = c.raids.hireSpies(player);
                if (why != null) player.sendMessage(Component.text(why, NamedTextColor.RED));
                hut(player, c, h);
            }));
        if (h.type == Hut.Type.UNIVERSITY && h.level > 0) buttons.add(button("Research", p, c, h, player -> research.branches(player, c, h)));
        if (job instanceof dev.minecp.job.Composter cp && h.level > 0)
            buttons.add(button("Compost list (" + cp.list.size() + ")", p, c, h, player -> itemList(player, c, h, "compost list",
                    "It asks for these and composts them. How much one fills a barrel of 64: rich foods, podzol and composted dirt 8, most plants and foods 4, "
                            + "seeds, saplings and poor foods 2.", cp.list, i -> dev.minecp.job.Compost.strength(i) > 0,
                    dev.minecp.job.Compost::label, "doesn't compost.")));
        java.util.Set<Material> fuel = job instanceof dev.minecp.job.Cook ck ? ck.fuel
                : job instanceof dev.minecp.job.Crafter cr && cr.smelts ? cr.fuel : null;
        if (fuel != null && h.level > 0) // the mod's fuel list (ITEMLIST_FUEL): coal and charcoal to start
            buttons.add(button("Fuel list (" + fuel.size() + ")", p, c, h, player -> itemList(player, c, h, "fuel list",
                    "What it burns in its furnaces, and asks couriers for. Other fuel in its chest goes to the warehouse.",
                    fuel, dev.minecp.job.Furnaces::burns, Job::name, "doesn't burn in a furnace.")));
        if (job instanceof dev.minecp.job.Crafter cr && cr.oreSmelter && h.level > 0) // the mod's itemlist_ore
            buttons.add(button("Ore list (" + cr.noOre.size() + " left out)", p, c, h, player -> itemList(player, c, h, "ores left out",
                    "Ores it won't smelt or ask couriers for. It smelts every other ore.", cr.noOre,
                    i -> dev.minecp.job.CraftRules.isOre(i.getType()), Job::name, "isn't an ore.")));
        if (job instanceof dev.minecp.job.Lumberjack lj && h.level > 0) // the mod's itemlist_sapling
            buttons.add(button("Sapling list (" + lj.noCut.size() + " not cut)", p, c, h, player -> itemList(player, c, h, "trees not cut",
                    "Trees it leaves standing, by their sapling (or fungus, mushroom or propagule). It cuts every other kind, and keeps no saplings of these.",
                    lj.noCut, i -> dev.minecp.job.Lumberjack.isSapling(i.getType()), Job::name, "isn't something a tree grows from.")));
        if (job instanceof dev.minecp.job.Beekeeper bk && h.level > 0)
            buttons.add(button("Flower list (" + bk.flowers.size() + ")", p, c, h, player -> itemList(player, c, h, "flower list",
                    "It asks for these and feeds them to its bees to breed them.", bk.flowers, i -> dev.minecp.job.Beekeeper.flower(i.getType()), Job::name,
                    "isn't a flower bees breed with.")));
        if (job instanceof dev.minecp.job.Florist fl && h.level > 0)
            buttons.add(button("Flower list (" + fl.excluded.size() + " left out)", p, c, h, player -> itemList(player, c, h, "flowers left out",
                    "Flowers it won't grow. It grows the rest of what its level allows: poppies and dandelions at level 1, small flowers at 2, "
                            + "all from 3. It may leave out " + (h.level <= 1 ? "none" : h.level >= 5 ? "any" : "up to " + dev.minecp.job.Florist.mostExcluded(h.level)) + " at this level.",
                    fl.excluded, i -> dev.minecp.job.Florist.allowed(h.level).contains(i.getType()) && fl.excluded.size() < dev.minecp.job.Florist.mostExcluded(h.level),
                    Job::name, "can't be left out: it isn't one it grows at this level, or no more can be left out here.")));
        if (job instanceof dev.minecp.job.Cook cook && h.level > 0)
            buttons.add(button("Menu (" + cook.menu.size() + " of " + cook.mostFoods() + ")", p, c, h, player -> itemList(player, c, h, "menu",
                    "The foods it serves and keeps: a stack a hut level of each, or what they are cooked from. Citizens only eat what their house level allows "
                            + "(from level 3, food worth at least the level + 1), so a menu with better food serves better houses.", cook.menu,
                    i -> Food.isMeal(new ItemStack(i.getType())) && Food.forLevel(new ItemStack(i.getType()), h.level - 1) && cook.menu.size() < cook.mostFoods(), // the mod offers food for its level - 1
                    Job::name, "can't be added: it isn't food citizens eat, it is too poor for this level (from level 4, worth at least the level), or the menu is full.")));
        if (job instanceof dev.minecp.job.NetherWorker nw && h.level > 0) {
            buttons.add(button("Food for the trips (" + nw.menu.size() + " of " + nw.mostFoods() + ")", p, c, h, player -> itemList(player, c, h, "food for the trips",
                    "It asks for a stack of each and takes 16 along to the Nether, where it eats them to keep healing.", nw.menu,
                    i -> Food.isMeal(new ItemStack(i.getType())) && nw.menu.size() < nw.mostFoods(), Job::name, "can't be added: it isn't food it eats, or the list is full at this level.")));
            if (c.research.effect(dev.minecp.research.Effects.NETHER_LOG) > 0)
                buttons.add(button("Expedition log", p, c, h, player -> Dialogs.show(player, h.type.title + ": expedition log",
                        nw.expedition().stream().map(Menus::text).toList(), List.of(), List.of(button("Back", player, c, h, q -> hut(q, c, h))), 1)));
        }
        if (job instanceof PostBox pb) buttons.add(button("Order items", p, c, h, Action.MANAGE_HUTS, player -> order(player, c, h, pb)));
        if (job != null && Settings.has(h.type, Settings.PICKUP_PRIORITY) && h.level > 0) // the mod's "Request Pickup Now"
            buttons.add(button("Request pickup now", p, c, h, Action.MANAGE_HUTS, player -> player.sendMessage(Courier.pickupNow(job)
                    ? Component.text("A courier will come along and do a pickup shortly!")
                    : Component.text("Unable to comply, pickup already in progress!", NamedTextColor.RED))));
        Warehouse store = c.warehouse();
        if (store != null && store.hut == h) {
            buttons.add(button("Couriers (" + store.couriersWorking() + " of " + store.maxCouriers() + ")",
                    p, c, h, player -> couriers(player, c, h)));
            if (h.level >= h.type.maxLevel() && h.storageUpgrades < Warehouse.MAX_UPGRADES) // the mod's storage upgrade
                buttons.add(button("Storage upgrade (" + h.storageUpgrades + " of " + Warehouse.MAX_UPGRADES + "): 1 emerald block", p, c, h, Action.MANAGE_HUTS, player -> {
                    if (h.storageUpgrades >= Warehouse.MAX_UPGRADES || h.level < h.type.maxLevel()) return;
                    if (player.getGameMode() != org.bukkit.GameMode.CREATIVE) {
                        if (!player.getInventory().containsAtLeast(new ItemStack(Material.EMERALD_BLOCK), 1)) {
                            player.sendMessage(Component.text("It takes an emerald block.", NamedTextColor.RED));
                            return;
                        }
                        player.getInventory().removeItem(new ItemStack(Material.EMERALD_BLOCK));
                    }
                    h.storageUpgrades++;
                    plugin.save(c);
                    player.sendMessage(Component.text("Storage upgraded: the warehouse now takes " + store.racksAllowed()
                            + " racks you place inside it (" + store.racksCounted() + " counted so far)."));
                    hut(player, c, h);
                }));
            if (h.level >= Warehouse.SORT_LEVEL) buttons.add(button("Sort", p, c, h, Action.MANAGE_HUTS, player -> { // the mod's SortBuildingMessage
                if (c.warehouse() == null || c.warehouse().hut != h || h.level < Warehouse.SORT_LEVEL) return;
                c.warehouse().sort();
                player.sendMessage(Component.text("Warehouse stock sorted!"));
            }));
        }
        if (job != null && job.keepsStock() && (job.mostStocked() > 0 || !job.stock.isEmpty()))
            buttons.add(button("Minimum stock (" + job.stock.size() + " of " + job.mostStocked() + ")", p, c, h, player -> stock(player, c, h, job)));
        if (job instanceof Crafter cr && h.level > 0 && cr.taught) { // the Smeltery, Crusher and Concrete Mixer know their own recipes
            buttons.add(button("Recipes (" + cr.recipes.size() + " of " + cr.maxRecipes() + ")", p, c, h, player -> recipes(player, c, h, cr)));
            if (cr.crafts) buttons.add(button(cr.smelts ? "Teach a crafting recipe" : "Teach a recipe", p, c, h, Action.MANAGE_HUTS,
                    player -> plugin.teaching.start(player, c, cr)));
            if (cr.brews) buttons.add(button("Teach a recipe", p, c, h, player -> teachBrewing(player, c, h, cr, Material.POTION)));
            if (cr.smelts) buttons.add(button(cr.crafts ? "Teach a furnace recipe" : "Teach a recipe", p, c, h, Action.MANAGE_HUTS,
                    player -> teachSmelting(player, c, h, cr)));
        }
        if (h.post != null && h.level > 0 && h.type != Hut.Type.GATE_HOUSE) { // a gatehouse's guards hold their own spots
            GuardPost.Task task = h.post.task();
            if (task == GuardPost.Task.GUARD || task == GuardPost.Task.PATROL && h.setting(Settings.PATROL_MODE).equals("MANUAL"))
                buttons.add(button(task == GuardPost.Task.GUARD ? "Set the spot to guard" : "Set patrol points", p, c, h, Action.MANAGE_HUTS, player -> plugin.guardTools.giveScepter(player, h)));
            if (task == GuardPost.Task.FOLLOW && !p.getUniqueId().equals(h.post.followed())) buttons.add(button("Follow me", p, c, h, Action.MANAGE_HUTS, player -> {
                h.post.follow(player);
                plugin.save(c);
                hut(player, c, h);
            }));
        }
        if (h.post != null && h.level > 0) // the mod's hostile list, on every guard hut
            buttons.add(button("Monsters to ignore (" + h.post.ignored.size() + ")", p, c, h, player -> hostileList(player, c, h)));
        if (h.type == Hut.Type.MINER && h.level > 0) buttons.add(button("Guards", p, c, h, player -> mineGuards(player, c, h)));
        if (h.type == Hut.Type.LUMBERJACK && h.level > 0) // the mod's "forester zone" button
            buttons.add(button("Forest Tool", p, c, h, Action.MANAGE_HUTS, player -> plugin.scepters.give(player, dev.minecp.Scepters.Kind.FOREST, c, h)));
        if (h.type == Hut.Type.BEEKEEPER && h.level > 0)
            buttons.add(button("Hive Tool", p, c, h, Action.MANAGE_HUTS, player -> plugin.scepters.give(player, dev.minecp.Scepters.Kind.HIVE, c, h)));
        if (h.type.isQuarry() && h.level > 0) buttons.add(button("Quarrier", p, c, h, player -> quarriers(player, c, h)));
        if (job instanceof dev.minecp.job.Enchanter en && h.level > 0)
            buttons.add(button("Gather targets (" + en.targets.size() + ")", p, c, h, player -> gatherTargets(player, c, h, en)));
        if (h.hiring != Settings.Hiring.LOCKED && Settings.hires(h.type) && !c.fillsItself(h)) { // the mod's hire and assign windows: players choose
            java.util.Set<String> offered = new java.util.HashSet<>(); // one Hire button for the first open job (a Mine: one for a miner, one for a quarrier; a Stable: a stablemaster, cavalry)
            boolean twoJobs = h.type == Hut.Type.MINER || h.type == Hut.Type.STABLE; // its jobs hired apart
            for (Job j : jobs) {
                Colonist worker = c.worker(j);
                if (worker != null) {
                    if (!j.away()) buttons.add(button("Fire " + worker.name, p, c, h, Action.MANAGE_HUTS, player -> { // not on a trip, as the mod
                        if (c.worker(j) != null && !j.away()) c.fire(j);
                        plugin.save(c);
                        hut(player, c, h);
                    }));
                } else if (c.canHire(j) && offered.add(twoJobs ? j.title() : "")) {
                    buttons.add(button("Hire a " + (twoJobs ? j.title() : h.type.worker).toLowerCase(), p, c, h, player -> hire(player, c, h, j)));
                }
            }
            if (h.type == Hut.Type.HOUSE) { // the tavern's are on its Residents page
                if (c.residents(h).size() < h.type.rooms(h.level)) buttons.add(button("Move someone in", p, c, h, player -> moveIn(player, c, h)));
                for (Colonist x : c.residents(h)) if (!away(c, x)) buttons.add(button("Move out " + x.name, p, c, h, Action.MANAGE_HUTS, player -> {
                    if (x.home == h && !away(c, x)) c.moveOut(x);
                    plugin.save(c);
                    hut(player, c, h);
                }));
            }
        }
        if (h.type == Hut.Type.TAVERN) {
            buttons.add(button("Residents (" + c.residents(h).size() + "/" + h.type.rooms(h.level) + ")", p, c, h, player -> residents(player, c, h)));
            if (h.level > 0) buttons.add(button("Visitors (" + guests(c, h).size() + "/" + 3 * h.level + ")", p, c, h, player -> visitors(player, c, h)));
        }
        if (Settings.hires(h.type) || !Settings.of(h.type).isEmpty())
            buttons.add(button("Settings", p, c, h, player -> settings(player, c, h)));
        if (h.type == Hut.Type.BUILDER) buttons.add(button("Work orders (" + (c.workOrders.size() + c.decorations.size()) + ")", p, c, h, player -> workOrders(player, c, h)));
        if (h.type == Hut.Type.PLANTATION && h.level > 0) buttons.add(button("Fields (" + c.plantFields.size() + ")", p, c, h, player -> plantFields(player, c, h)));
        if (h.type == Hut.Type.FARMER && h.level > 0) buttons.add(button("Fields (" + c.fields().size() + ")", p, c, h, player -> farmFields(player, c, h)));
        if (h.type == Hut.Type.MINER && h.level > 0 && c.jobAt(h) instanceof dev.minecp.job.Miner m)
            buttons.add(button("Levels (" + m.levelInfo().size() + ")", p, c, h, player -> minerLevels(player, c, h)));
        if (h.type == Hut.Type.GATE_HOUSE && h.level > 0) buttons.add(button("Travel", p, c, h, player -> travel(player, c, h)));
        if (h.type == Hut.Type.TOWN_HALL) {
            buttons.add(button("Alliances", p, c, h, player -> connections.alliances(player, c, h)));
            buttons.add(button("Citizens", p, c, h, player -> citizens(player, c, h)));
            buttons.add(button("Events", p, c, h, player -> events(player, c, h, -1)));
            buttons.add(button("Requests (" + c.requests.all().size() + ")", p, c, h, player -> requests(player, c, h, null)));
            if (c.permissions.has(p, Action.EDIT_PERMISSIONS)) buttons.add(button("Permissions", p, c, h, player -> permissions(player, c, h)));
            if (c.permissions.has(p, Action.MANAGE_HUTS)) buttons.add(button("Style: " + c.style, p, c, h, player -> styles(player, c, h)));
            if (c.permissions.has(p, Action.MANAGE_HUTS)) buttons.add(button("Rename colony", p, c, h, player -> rename(player, c, h)));
            if (c.permissions.has(p, Action.MANAGE_HUTS)) buttons.add(button("Colour: " + choiceLabel(c.colour.toString()), p, c, h, player -> colours(player, c, h)));
            if (h.level >= 1 && c.permissions.has(p, Action.MANAGE_HUTS)) buttons.add(button("Flag", p, c, h, Action.MANAGE_HUTS, player -> plugin.flags.design(player, c, h)));
            if (h.level >= 1 && c.permissions.has(p, Action.MANAGE_HUTS)) // the mod's Town Hall mercenary window
                buttons.add(button("Hire mercenaries", p, c, h, Action.MANAGE_HUTS, player -> {
                    String why = c.mercenaries.hire();
                    if (why != null) player.sendMessage(Component.text(why, NamedTextColor.RED));
                }));
            int builds = c.decorations.size() + (int) c.builders().stream().filter(x -> x.decoration != null).count();
            if (builds > 0) buttons.add(button("Builds (" + builds + ")", p, c, h, player -> builds(player, c, h)));
        }
        if (c.permissions.has(p, Action.MANAGE_HUTS)) {
            List<Colonist> people = recallable(c, h);
            if (!people.isEmpty()) // the mod's RecallCitizenMessage: its citizens teleported to the hut
                buttons.add(button("Recall " + (people.size() == 1 ? people.getFirst().name : people.size() + " citizens"), p, c, h, Action.MANAGE_HUTS, player -> {
                    for (Colonist x : recallable(c, h)) x.teleportNear(h.block);
                }));
            if (h.type != Hut.Type.TOWN_HALL) buttons.add(button("Rename hut", p, c, h, player -> renameHut(player, c, h)));
        }
        if (h.block.getState(false) instanceof Container && c.permissions.has(p, Action.OPEN_CONTAINER))
            buttons.add(button("Open storage", p, c, h, Action.OPEN_CONTAINER, player -> {
                if (h.block.getState(false) instanceof Container ct) player.openInventory(ct.getInventory());
            }));
        Dialogs.show(p, h.title(), body, List.of(), buttons, 1);
    }

    private static final org.bukkit.NamespacedKey GUIDE_READ = new org.bukkit.NamespacedKey(dev.minecp.MineCP.NAMESPACE, "hut_guide");

    /**
     * The hut guide (the mod's WindowHutGuide): shown on opening a Builder's Hut until the player has read it once;
     * "Understood" awards "Read the Guide" and opens the hut. Ours: our own words about our menus.
     */
    private void guide(Player p, Colony c, Hut h) {
        List<DialogBody> body = List.of(
                text(Component.text("How huts work", NamedTextColor.GOLD)),
                text(Component.text("Each hut's menu shows its level and what its worker is doing, with buttons for what it offers: "
                        + "building or upgrading it, its settings, lists, recipes and storage. Some huts have more pages behind their buttons.")),
                text(Component.text("A builder builds and upgrades huts with the materials it is brought: couriers fetch them from the warehouse, "
                        + "or put them in the Builder's Hut chest yourself.")),
                text(Component.text("Workers take their tools and materials from their hut's chest and the racks in its building, "
                        + "and put what they make there. Right-click a citizen to open its own menu.")));
        Dialogs.show(p, "Hut guide", body, List.of(), List.of(button("Understood", p, c, h, player -> {
            player.getPersistentDataContainer().set(GUIDE_READ, org.bukkit.persistence.PersistentDataType.BOOLEAN, true);
            dev.minecp.Advancements.award(player, "minecolonies/check_out_guide");
            hut(player, c, h);
        })), 1);
    }

    /** A hut's citizens: its workers, or a house's residents. */
    private static List<Colonist> recallable(Colony c, Hut h) {
        List<Colonist> out = new ArrayList<>(c.residents(h));
        for (dev.minecp.job.Job j : c.jobs) if (j.hut == h && c.worker(j) != null && !out.contains(c.worker(j))) out.add(c.worker(j));
        return out;
    }

    private static final int HUT_NAME_LENGTH = 15; // the mod's WindowHutNameEntry MAX_NAME_LENGTH

    /** The mod's hut name entry (MANAGE_HUTS): a name for the hut, shown as its menu's title; empty gives back its own. */
    private void renameHut(Player p, Colony c, Hut h) {
        List<DialogInput> inputs = List.of(DialogInput.text("name", Component.text("Hut name")).initial(h.customName == null ? "" : h.customName)
                .maxLength(HUT_NAME_LENGTH).width(250).build());
        List<ActionButton> buttons = List.of(button("Rename", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            String name = view.getText("name");
            name = name == null ? "" : name.strip();
            h.customName = name.isEmpty() ? null : name.substring(0, Math.min(name.length(), HUT_NAME_LENGTH));
            plugin.save(c);
            hut(player, c, h);
        }), button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Rename " + h.title(), List.of(text(Component.text("A name for this " + h.type.title + ", or nothing for its own."))), inputs, buttons, 1);
    }

    /**
     * A hut's settings (the mod's Settings tab): its hiring mode and its own settings, saved together (MANAGE_HUTS).
     * A block setting takes the block in the player's hand from its own button, as the mod's block picker offers blocks.
     */
    void settings(Player p, Colony c, Hut h) {
        boolean home = h.type.isHome();
        List<DialogBody> body = new ArrayList<>();
        List<DialogInput> inputs = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        if (Settings.hires(h.type)) {
            List<SingleOptionDialogInput.OptionEntry> modes = new ArrayList<>();
            for (Settings.Hiring m : Settings.modes(h.type))
                modes.add(SingleOptionDialogInput.OptionEntry.create(m.name(), Component.text(m.label), m == h.hiring));
            inputs.add(DialogInput.singleOption("hiring", Component.text(home ? "Who lives here" : "Who works here"), modes).width(250).build());
            body.add(text(Component.text("Automatic: the colony " + (home ? "moves the homeless in" : "hires") + ". Manual: you choose, with the "
                    + (home ? "Move in / Move out" : h.type == Hut.Type.WAREHOUSE ? "Add / Remove (Couriers page)" : "Hire / Fire") + " buttons. Default follows the Town Hall" + (home ? ". Locked: nobody moves in or out, not even babies." : "."), NamedTextColor.GRAY)));
        }
        for (Settings.Setting s : Settings.of(h.type)) switch (s.kind()) {
            case BOOL -> inputs.add(DialogInput.bool(s.key(), Component.text(s.label())).initial(h.on(s.key())).build());
            case INT -> inputs.add(DialogInput.text(s.key(), Component.text(s.label() + " (" + s.min() + " to " + s.max() + ")"))
                    .initial(h.setting(s.key())).width(250).build());
            case CHOICE -> {
                List<SingleOptionDialogInput.OptionEntry> options = new ArrayList<>();
                for (String o : s.options()) if (Settings.unlocked(o, c) || o.equals(h.setting(s.key())))
                    options.add(SingleOptionDialogInput.OptionEntry.create(o, Component.text(choiceLabel(o)), o.equals(h.setting(s.key()))));
                inputs.add(DialogInput.singleOption(s.key(), Component.text(s.label()), options).width(250).build());
            }
            case BLOCK -> {
                body.add(text(Component.text(s.label() + ": " + Job.name(h.block(s.key())))));
                buttons.add(button("Use held block: " + s.label().toLowerCase(), p, c, h, Action.MANAGE_HUTS, player -> {
                    Material held = player.getInventory().getItemInMainHand().getType();
                    if (!held.isBlock() || !held.isSolid()) player.sendMessage(Component.text("Hold a solid block to use it.", NamedTextColor.RED));
                    else { h.set(s.key(), held.name()); plugin.save(c); }
                    settings(player, c, h);
                }));
            }
        }
        buttons.addFirst(button("Save", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            String mode = view.getText("hiring");
            // from the client: only a mode this hut offers
            if (mode != null) for (Settings.Hiring m : Settings.modes(h.type)) if (m.name().equals(mode)) h.hiring = m;
            for (Settings.Setting s : Settings.of(h.type)) switch (s.kind()) {
                case BOOL -> { Boolean on = view.getBoolean(s.key()); if (on != null) h.set(s.key(), on.toString()); }
                case INT -> {
                    Integer n = number(player, s.label(), view.getText(s.key()), s.min(), s.max());
                    if (n != null) h.set(s.key(), String.valueOf(n));
                    else player.sendMessage(Component.text("Kept " + h.setting(s.key()) + ".", NamedTextColor.RED));
                }
                case CHOICE -> {
                    String o = view.getText(s.key());
                    if (!s.options().contains(o) || !Settings.unlocked(o, c) && !o.equals(h.setting(s.key()))) continue;
                    if (s.key().equals(Settings.GUARD_TASK) && o.equals("FOLLOW") && h.post.task() != GuardPost.Task.FOLLOW) h.post.follow(player); // whoever told them to
                    h.set(s.key(), o);
                }
                case BLOCK -> {}
            }
            c.hiringChanged(); // a hiring mode or the Town Hall's switches may now fill huts and homes
            plugin.save(c);
            hut(player, c, h);
        }));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, h.type.title + " settings", body, inputs, buttons, 1);
    }

    /** The huts the enchanter studies (the mod's Gather Targets tab): any built worker hut but an enchanter's, none at first. */
    private void gatherTargets(Player p, Colony c, Hut h, dev.minecp.job.Enchanter en) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Hut x : c.huts) {
            if (!dev.minecp.job.Enchanter.canStudy(x, c)) continue;
            boolean on = en.targets.contains(x);
            String names = workers(c, x);
            buttons.add(button((on ? "Stop studying " : "Study ") + x.type.title + (names.isEmpty() ? "" : " (" + names + ")"), p, c, h, Action.MANAGE_HUTS, player -> {
                if (!en.targets.remove(x)) en.targets.add(x);
                plugin.save(c);
                gatherTargets(player, c, h, en);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Gather targets", List.of(text(Component.text("While its mana is short of 10 per hut level, the enchanter studies these huts, "
                + "each once a day, with a book from its hut: +1 mana each time."))), List.of(), buttons, 1);
    }

    /**
     * The quarriers to assign to this quarry (the mod's quarry window): hired at Miner's Huts; one a quarry, and one taken
     * from another quarry leaves it. Without a choice a quarry takes any quarrier without one.
     */
    private void quarriers(Player p, Colony c, Hut h) {
        List<ActionButton> buttons = new ArrayList<>();
        String here = null;
        for (Job j : c.jobs) {
            if (!(j instanceof dev.minecp.job.Quarrier q) || c.worker(q) == null) continue;
            Hut at = q.quarry();
            String name = c.worker(q).name;
            if (at == h) { here = name; continue; } // no Unassign: a quarrier without a quarry takes a free one, this one again
            buttons.add(button("Assign " + name + (at != null ? " (from another quarry)" : ""), p, c, h, Action.MANAGE_HUTS, player -> {
                q.assign(h);
                plugin.save(c);
                quarriers(player, c, h);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        String text = h.dugOut ? "This quarry is dug out." : here != null ? here + " digs this quarry."
                : buttons.size() == 1 ? "No quarriers: hire one at a Miner's Hut (in place of its miner)." : "Nobody digs this quarry yet.";
        Dialogs.show(p, h.type.title + ": quarrier", List.of(text(Component.text(text))), List.of(), buttons, 1);
    }

    /** The guard huts whose task is to patrol a mine, to assign to this one (the mod's miner guard window): 1 to 3 of them by its level. */
    private void mineGuards(Player p, Colony c, Hut h) {
        List<Hut> posts = c.huts.stream().filter(x -> x.post != null && x.level > 0 && x.post.task() == GuardPost.Task.PATROL_MINE).toList();
        int here = GuardPost.mineGuards(h, c).size(), most = GuardPost.mostMineGuards(h.level);
        List<ActionButton> buttons = new ArrayList<>();
        for (Hut x : posts) {
            Hut mine = x.post.mine(c);
            if (mine != null && mine != h || mine == null && here >= most) continue;
            String names = workers(c, x);
            buttons.add(button((mine == h ? "Unassign " : "Assign ") + (names.isEmpty() ? x.type.title + " (no guards)" : names), p, c, h, Action.MANAGE_HUTS, player -> {
                if (mine == h) x.post.leaveMine();
                else x.post.assignMine(h, c);
                plugin.save(c);
                mineGuards(player, c, h);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Mine guards", List.of(text(Component.text(posts.isEmpty() ? "No guard hut has the task to patrol a mine: set it in a guard hut's settings."
                : here + " of " + most + " guard huts patrol this mine."))), List.of(), buttons, 1);
    }

    /** The names of those who work at a hut. */
    private static String workers(Colony c, Hut h) {
        return String.join(", ", c.workersAt(h).stream().map(w -> w.name).toList());
    }

    /** The guard huts a rally banner calls, those gone too, and whether it does now (the mod's banner window). */
    public void rallyBanner(Player p, ItemStack banner) {
        List<ActionButton> buttons = new ArrayList<>();
        List<DialogBody> body = new ArrayList<>();
        List<Block> huts = plugin.items.bannerHuts(banner);
        boolean active = plugin.items.rallying(banner);
        body.add(text(Component.text(huts.isEmpty() ? "Right-click guard huts with the banner to add them." : (active ? "Rallying" : "Not rallying")
                + ". Right-click a guard hut to add or remove it; sneak and right-click to rally or stop.")));
        if (!huts.isEmpty()) buttons.add(bannerButton(active ? "Dismiss" : "Rally", p, plugin.guardTools::toggle));
        for (Block b : huts) {
            Colony c = plugin.colonyAt(b);
            Hut h = c == null ? null : c.hutAt(b);
            String where = " at " + b.getX() + " " + b.getY() + " " + b.getZ();
            if (h == null || h.post == null) body.add(text(Component.text("Gone: the guard hut" + where, NamedTextColor.RED)));
            else {
                String guards = workers(c, h);
                body.add(text(Component.text(h.type.title + where + ": " + (guards.isEmpty() ? "no guards" : guards))));
            }
            buttons.add(bannerButton("Remove the one" + where, p, (player, held) -> {
                plugin.guardTools.remove(player, held, b);
                rallyBanner(player, held);
            }));
        }
        Dialogs.show(p, "Rally Banner", body, List.of(), buttons, 1);
    }

    /** A button for the rally banner in the player's hand. */
    private ActionButton bannerButton(String label, Player shownTo, BiConsumer<Player, ItemStack> action) {
        return Dialogs.button(plugin, label, 200, shownTo, () -> true, (player, view) -> {
            ItemStack held = player.getInventory().getItemInMainHand();
            if (plugin.items.isRallyBanner(held)) action.accept(player, held);
        });
    }

    /** Manual hiring: the colony's adults, the jobless first; hiring one moves it from its old job. */
    private void hire(Player p, Colony c, Hut h, Job job) {
        List<Colonist> adults = new ArrayList<>(c.colonists.stream().filter(x -> !x.child && !away(c, x)).toList());
        adults.sort(java.util.Comparator.comparing((Colonist x) -> c.jobOf(x) != null).thenComparing(x -> x.name));
        List<ActionButton> buttons = new ArrayList<>();
        for (Colonist x : adults) {
            Job now = c.jobOf(x);
            buttons.add(button(x.name + " — " + (now == null ? "jobless" : now.hut.type.worker), p, c, h, Action.MANAGE_HUTS, player -> {
                if (!c.fillsItself(h) && c.colonists.contains(x) && !away(c, x) && c.worker(job) == null && c.canHire(job)) c.hire(job, x);
                plugin.save(c);
                hut(player, c, h);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Hire a " + h.type.worker.toLowerCase(), List.of(text(Component.text(adults.isEmpty() ? "No adults in the colony yet."
                : "Hiring someone with a job leaves that hut without a worker."))), List.of(), buttons, 1);
    }

    /** On a trip to the Nether: not to be fired, hired away or moved out (the mod's travelling citizens). */
    private static boolean away(Colony c, Colonist x) {
        Job job = c.jobOf(x);
        return job != null && job.away();
    }

    /** Manual housing: citizens living elsewhere or nowhere, the homeless first. */
    private static List<Visitors.Visitor> guests(Colony c, Hut tavern) {
        return c.visitors.list.stream().filter(v -> v.tavern == tavern).toList();
    }

    private static final java.util.LinkedHashMap<String, Integer> INTERVALS = new java.util.LinkedHashMap<>(); // the mod's: days back, -1 all
    static {
        INTERVALS.put("All time", -1);
        INTERVALS.put("Since yesterday", 1);
        INTERVALS.put("Last week", 7);
        INTERVALS.put("Last 100 days", 100);
    }

    /**
     * The colony's event log (the Town Hall's Info page in the mod): its last 100 builds, births, deaths, citizens grown
     * up and new citizens, with the colony day and where, newest first (ours: the mod lists them oldest first); since
     * {@code days} days ago, or all.
     */
    private void events(Player p, Colony c, Hut h, int days) {
        List<DialogBody> body = new ArrayList<>();
        List<Colony.Event> shown = new ArrayList<>(c.events);
        java.util.Collections.reverse(shown);
        shown.removeIf(e -> days >= 0 && e.day() < c.day - days);
        if (shown.isEmpty()) body.add(text(Component.text("Nothing yet.", NamedTextColor.GRAY)));
        for (Colony.Event e : shown)
            body.add(text(Component.text("Day " + e.day() + ": ", NamedTextColor.GRAY).append(Component.text(e.what() + ", " + e.who()))
                    .append(Component.text(" (" + e.at().getX() + " " + e.at().getY() + " " + e.at().getZ() + ")", NamedTextColor.GRAY))));
        List<ActionButton> buttons = new ArrayList<>();
        INTERVALS.forEach((label, d) -> buttons.add(button((d == days ? "> " : "") + label, p, c, h, player -> events(player, c, h, d))));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Colony events", body, List.of(), buttons, 2);
    }

    /** The colony's colour (the mod's team colour in the Town Hall, MANAGE_HUTS): its citizens' name tags and glow, its border for members. */
    private void colours(Player p, Colony c, Hut h) {
        List<ActionButton> buttons = new ArrayList<>();
        for (NamedTextColor colour : NamedTextColor.NAMES.values())
            buttons.add(button(choiceLabel(colour.toString()), p, c, h, Action.MANAGE_HUTS, player -> {
                c.colour(colour);
                plugin.save(c);
                hut(player, c, h);
            }));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Colony colour", List.of(text(Component.text("Citizens' name tags take it, and members see the colony's border in it.", NamedTextColor.GRAY))),
                List.of(), buttons, 2);
    }

    /**
     * The warehouse's couriers (the mod's CourierAssignmentModule window): which Courier's Huts work from it, at most
     * {@link Warehouse#COURIERS_PER_LEVEL} a level; the rest wait. Players add and remove them (MANAGE_HUTS); with the warehouse filling itself (its hiring
     * mode), free couriers also join on their own.
     */
    private void couriers(Player p, Colony c, Hut h) {
        Warehouse wh = c.warehouse();
        if (wh == null || wh.hut != h) { hut(p, c, h); return; }
        int max = wh.maxCouriers();
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Couriers working from here: " + wh.couriersWorking() + " of " + max + " (" + Warehouse.COURIERS_PER_LEVEL + " a level). "
                + (c.fillsItself(h) ? "Free couriers join on their own (hiring mode in Settings)." : "Only those added here work (hiring mode: manual)."), NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        for (Job j : c.jobs) {
            if (!(j instanceof Courier)) continue;
            Colonist w = c.worker(j);
            String who = (w == null ? "nobody yet" : w.name) + " (" + j.hut.title() + ")";
            int at = c.warehouseCouriers.indexOf(j.hut);
            if (at >= 0) buttons.add(button("Remove " + who + (wh.takesCourier(j.hut) ? "" : " — waiting"), p, c, h, Action.MANAGE_HUTS, player -> {
                c.warehouseCouriers.remove(j.hut);
                plugin.save(c);
                couriers(player, c, h);
            }));
            else if (wh.couriersWorking() < max) buttons.add(button("Add " + who, p, c, h, Action.MANAGE_HUTS, player -> {
                if (!c.warehouseCouriers.contains(j.hut) && wh.couriersWorking() < max && c.huts.contains(j.hut)) c.warehouseCouriers.add(j.hut);
                plugin.save(c);
                couriers(player, c, h);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Couriers", body, List.of(), buttons, 1);
    }

    /** A tavern's residents, and moving them in and out when players choose (as a house's menu does). */
    private void residents(Player p, Colony c, Hut h) {
        var residents = c.residents(h);
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Residents: " + residents.size() + " of " + h.type.rooms(h.level), NamedTextColor.GOLD)));
        for (Colonist x : residents) body.add(text(Component.text(x.name + (x.child ? " (child)" : ""))));
        List<ActionButton> buttons = new ArrayList<>();
        if (h.hiring != Settings.Hiring.LOCKED && Settings.hires(h.type) && !c.fillsItself(h)) {
            if (residents.size() < h.type.rooms(h.level)) buttons.add(button("Move someone in", p, c, h, player -> moveIn(player, c, h)));
            for (Colonist x : residents) if (!away(c, x)) buttons.add(button("Move out " + x.name, p, c, h, Action.MANAGE_HUTS, player -> {
                if (x.home == h && !away(c, x)) c.moveOut(x);
                plugin.save(c);
                residents(player, c, h);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Residents", body, List.of(), buttons, 1);
    }

    /** A tavern's visitors and what each asks to join. */
    private void visitors(Player p, Colony c, Hut h) {
        var guests = guests(c, h);
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Visitors: " + guests.size() + " of " + 3 * h.level + ". Right-click one to recruit it.", NamedTextColor.GOLD)));
        for (var v : guests) body.add(text(Component.text(v.colonist.name + " — asks " + v.count + " × " + Job.name(v.item))));
        Dialogs.show(p, "Visitors", body, List.of(), List.of(button("Back", p, c, h, player -> hut(player, c, h))), 1);
    }

    private void moveIn(Player p, Colony c, Hut h) {
        List<Colonist> others = new ArrayList<>(c.colonists.stream().filter(x -> x.home != h && !c.livesAtWork(x)).toList());
        others.sort(java.util.Comparator.comparing((Colonist x) -> x.home != null).thenComparing(x -> x.name));
        List<ActionButton> buttons = new ArrayList<>();
        for (Colonist x : others)
            buttons.add(button(x.name + (x.child ? " (child)" : "") + " — " + (x.home == null ? "homeless" : x.home.type.title), p, c, h, Action.MANAGE_HUTS, player -> {
                if (!c.fillsItself(h) && h.hiring != Settings.Hiring.LOCKED && c.colonists.contains(x) && !c.moveInto(h, x))
                    player.sendMessage(Component.text("No room left.", NamedTextColor.RED));
                plugin.save(c);
                hut(player, c, h);
            }));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Move someone in", List.of(text(Component.text(others.isEmpty() ? "Everyone already lives here."
                : "Moving someone in frees their old bed."))), List.of(), buttons, 1);
    }

    /**
     * The builds without a hut ordered with the build tool (the mod's work order list): the one under way and those
     * waiting, each with a Cancel button (MANAGE_HUTS). Huts' upgrades are cancelled from their own menus.
     */
    void builds(Player p, Colony c, Hut townHall) {
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        for (Builder b : c.builders()) {
            Colony.Decoration d = b.decoration;
            if (d == null) continue;
            Colonist worker = c.worker(b);
            body.add(text(Component.text("Being built" + (worker == null ? "" : " by " + worker.name) + ": " + d.name(), NamedTextColor.GOLD)));
            buttons.add(button("Cancel " + d.name(), p, c, townHall, Action.MANAGE_HUTS, player -> {
                c.cancelDecoration(d);
                plugin.save(c);
                builds(player, c, townHall);
            }));
        }
        for (Colony.Decoration d : List.copyOf(c.decorations)) {
            var at = d.origin();
            body.add(text(Component.text(d.name() + " at " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ())));
            buttons.add(button("Cancel " + d.name(), p, c, townHall, Action.MANAGE_HUTS, player -> {
                c.cancelDecoration(d);
                plugin.save(c);
                builds(player, c, townHall);
            }));
        }
        if (body.isEmpty()) body.add(text(Component.text("No builds ordered.", NamedTextColor.GRAY)));
        buttons.add(button("Back", p, c, townHall, player -> hut(player, c, townHall)));
        Dialogs.show(p, "Builds", body, List.of(), buttons, 1);
    }

    /**
     * The colony's work orders, as builders take them (the mod's builder work order window): hut upgrades and
     * removals first, then builds, each moved up or down (MANAGE_HUTS). In manual mode this hut's builder takes only those assigned to it here (MANAGE_HUTS);
     * one assigned to another Builder's Hut can be taken over.
     */
    void workOrders(Player p, Colony c, Hut builderHut) {
        Builder self = c.builderAt(builderHut);
        boolean manual = self != null && Colony.manual(self);
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        body.add(text(Component.text(manual ? "Manual: this builder takes only the work orders assigned to it here."
                : "Automatic: this builder takes every work order in turn that it may (within 100 blocks and its hut's level; switch to manual in its Settings).", NamedTextColor.GRAY)));
        List<Object> orders = new ArrayList<>(c.workOrders);
        orders.addAll(c.decorations);
        for (Object o : orders) {
            String what = o instanceof Hut.WorkOrder w ? w.hut().type.title + ": " + w.what().toLowerCase()
                    : ((Colony.Decoration) o).name() + " at " + ((Colony.Decoration) o).origin().getBlockX() + " " + ((Colony.Decoration) o).origin().getBlockY()
                      + " " + ((Colony.Decoration) o).origin().getBlockZ();
            Hut to = c.claimed.get(o);
            boolean mine = to == builderHut;
            String note = mine ? " (assigned here)" : to != null ? " (assigned to the Builder's Hut at " + to.block.getX() + " " + to.block.getY() + " " + to.block.getZ() + ")" : "";
            body.add(text(Component.text(what + note, mine ? NamedTextColor.GREEN : to != null ? NamedTextColor.GRAY : NamedTextColor.WHITE)));
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) (List<?>) (o instanceof Hut.WorkOrder ? c.workOrders : c.decorations);
            for (int step : new int[] {-1, 1}) { // the mod's work order priority (WorkOrderChangeMessage): builders take them in this order
                int at = list.indexOf(o);
                if (at + step < 0 || at + step >= list.size()) continue;
                buttons.add(button((step < 0 ? "Move up " : "Move down ") + what, p, c, builderHut, Action.MANAGE_HUTS, player -> {
                    int now = list.indexOf(o);
                    if (now >= 0 && now + step >= 0 && now + step < list.size()) java.util.Collections.swap(list, now, now + step);
                    plugin.save(c);
                    workOrders(player, c, builderHut);
                }));
            }
            if (manual) buttons.add(button((mine ? "Unassign " : "Assign ") + what, p, c, builderHut, Action.MANAGE_HUTS, player -> {
                if (c.claimed.get(o) == builderHut) c.claimed.remove(o);
                else if (c.workOrders.contains(o) || c.decorations.contains(o)) c.claimed.put(o, builderHut);
                plugin.save(c);
                workOrders(player, c, builderHut);
            }));
        }
        if (orders.isEmpty()) body.add(text(Component.text("No work orders.", NamedTextColor.GRAY)));
        buttons.add(button("Back", p, c, builderHut, player -> hut(player, c, builderHut)));
        Dialogs.show(p, "Work orders", body, List.of(), buttons, 1);
    }

    /**
     * The colony's plantation fields (the mod's plantation fields window): who works each, and in manual mode Assign and
     * Free buttons (MANAGE_HUTS), with the mod's reasons a field can't be assigned.
     */
    void plantFields(Player p, Colony c, Hut h) {
        if (!(c.jobsAt(h).stream().filter(j -> j instanceof dev.minecp.job.Plantation).findFirst().orElse(null) instanceof dev.minecp.job.Plantation self)) return;
        boolean manual = self.manual();
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        body.add(text(Component.text(manual ? "Manual: it works its building's own plots and the fields assigned here."
                : "Automatic: it takes free fields on its own (switch to manual in its Settings to choose).", NamedTextColor.GRAY)));
        for (Colony.PlantField f : c.plantFields) {
            Block b = f.block();
            String what = dev.minecp.job.Job.name(f.kind().item()) + " field at " + b.getX() + " " + b.getY() + " " + b.getZ();
            dev.minecp.job.Plantation by = self.workedBy(f);
            boolean mine = self.assigned(f);
            String problem = mine ? null : self.assignProblem(f);
            String note = by == self ? " (worked here)" : by != null ? " (worked by the plantation at " + by.hut.block.getX() + " " + by.hut.block.getY() + " " + by.hut.block.getZ() + ")"
                    : mine ? " (assigned here, but it has no room or research for it)" : manual && problem != null ? " (" + problem + ")" : "";
            body.add(text(Component.text(what + note, by == self ? NamedTextColor.GREEN : by != null ? NamedTextColor.GRAY : NamedTextColor.WHITE)));
            if (manual && (mine || problem == null)) buttons.add(button((mine ? "Free " : "Assign ") + what, p, c, h, Action.MANAGE_HUTS, player -> {
                if (self.assigned(f) || self.assignProblem(f) == null) self.toggle(f);
                plugin.save(c);
                plantFields(player, c, h);
            }));
        }
        if (c.plantFields.isEmpty()) body.add(text(Component.text("No plantation fields yet (Build Tool: Agriculture, Fields).", NamedTextColor.GRAY)));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Plantation fields", body, List.of(), buttons, 1);
    }

    /**
     * The colony's farm fields (the mod's farmer fields window): who works each, and in manual mode Assign and Free
     * buttons (MANAGE_HUTS), with the mod's reasons a field can't be assigned.
     */
    void farmFields(Player p, Colony c, Hut h) {
        if (!(c.jobAt(h) instanceof Farmer self)) return;
        boolean manual = self.manual();
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        body.add(text(Component.text(manual ? "Manual: it works the fields assigned here, one per hut level."
                : "Automatic: it takes free fields with a crop chosen on its own, one per hut level (switch to manual in its Settings to choose).", NamedTextColor.GRAY)));
        List<Hut> fields = c.fields();
        for (Hut f : fields) {
            Block b = f.block;
            String what = (f.seed == null ? "Field" : dev.minecp.job.Job.name(Farmer.produce(f.seed)) + " field") + " at " + b.getX() + " " + b.getY() + " " + b.getZ();
            Job by = c.farmerOf(f);
            boolean mine = self.assigned(f);
            String problem = mine ? null : self.assignProblem(f);
            String note = by == self ? " (worked here)" : by != null ? " (worked by the Farmer's Hut at " + by.hut.block.getX() + " " + by.hut.block.getY() + " " + by.hut.block.getZ() + ")"
                    : mine ? " (assigned here, but it has no room for it)" : problem != null && (manual || f.seed == null) ? " (" + problem + ")" : "";
            body.add(text(Component.text(what + note, by == self ? NamedTextColor.GREEN : by != null ? NamedTextColor.GRAY : NamedTextColor.WHITE)));
            if (manual && (mine || problem == null)) buttons.add(button((mine ? "Free " : "Assign ") + what, p, c, h, Action.MANAGE_HUTS, player -> {
                if (self.assigned(f) || self.assignProblem(f) == null) self.toggle(f);
                plugin.save(c);
                farmFields(player, c, h);
            }));
        }
        if (fields.isEmpty()) body.add(text(Component.text("No fields yet: place a Field and choose its crop.", NamedTextColor.GRAY)));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Farm fields", body, List.of(), buttons, 1);
    }

    /**
     * A Miner's Hut's mine levels (the mod's miner levels window): each level's height and tunnels dug, which one it
     * works, and Work here and Repair buttons (MANAGE_HUTS).
     */
    void minerLevels(Player p, Colony c, Hut h) {
        if (!(c.jobAt(h) instanceof dev.minecp.job.Miner m)) return;
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        body.add(text(Component.text("It tunnels on one level at a time: a new level when it is built, and the one above when a level has no tunnels left to dig. "
                + "Repair rebuilds a level's structure around the shaft before its other work.", NamedTextColor.GRAY)));
        List<dev.minecp.job.Miner.LevelInfo> levels = m.levelInfo();
        for (int i = 0; i < levels.size(); i++) {
            var l = levels.get(i);
            int index = i;
            String name = "level " + (i + 1);
            body.add(text(Component.text("Level " + (i + 1) + ": y " + l.y() + ", " + l.dug() + " tunnels" + (l.current() ? " (working here)" : "")
                    + (l.repairing() ? " (repair waiting)" : ""), l.current() ? NamedTextColor.GREEN : NamedTextColor.WHITE)));
            if (!l.current()) buttons.add(button("Work " + name, p, c, h, Action.MANAGE_HUTS, player -> {
                m.setLevel(index);
                plugin.save(c);
                minerLevels(player, c, h);
            }));
            if (!l.repairing()) buttons.add(button("Repair " + name, p, c, h, Action.MANAGE_HUTS, player -> {
                m.repairLevel(index);
                plugin.save(c);
                minerLevels(player, c, h);
            }));
        }
        if (levels.isEmpty()) body.add(text(Component.text("No mine levels yet: the miner builds one every 6 blocks down its shaft.", NamedTextColor.GRAY)));
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Mine levels", body, List.of(), buttons, 1);
    }

    /** The colony's default style (the mod's town hall setting): every installed style, one button each. */
    void styles(Player p, Colony c, Hut townHall) {
        List<ActionButton> buttons = new ArrayList<>();
        for (String style : Colony.styles())
            buttons.add(button((style.equals(c.style) ? "▶ " : "") + style, p, c, townHall, Action.MANAGE_HUTS, player -> {
                c.style = style;
                plugin.save(c);
                hut(player, c, townHall);
            }));
        buttons.add(button("Back", p, c, townHall, player -> hut(player, c, townHall)));
        Dialogs.show(p, "Style", List.of(text(Component.text("The default style: the build tool opens in it, and huts placed by hand are built in it. Each hut keeps the style it was placed in.",
                NamedTextColor.GRAY))), List.of(), buttons, 1);
    }

    private static final String[] SIDES = {"North", "East", "South", "West"};

    /** A field's menu, like the mod's scarecrow screen: the crop to plant and how far the field reaches each way. */
    void field(Player p, Colony c, Hut h) {
        outline(p, h);
        List<DialogBody> body = new ArrayList<>();
        Job farmer = c.farmerOf(h);
        Colonist worker = farmer == null ? null : c.worker(farmer);
        body.add(text(farmer == null
                ? Component.text(h.seed == null ? "No farmer works this field: choose a crop first." : "No farmer has room for this field: a Farmer's Hut works one field per level, "
                        + "and one in manual mode only those assigned in its Fields list.", NamedTextColor.YELLOW)
                : Component.text("Worked by " + (worker == null ? "nobody yet (no free citizen)" : worker.name) + ".")));
        int[] plots = Farmer.plots(h);
        body.add(text(Component.text(plots[0] + " of " + plots[1] + " plots can be farmed (grass, dirt or farmland with room above, up to 5 blocks above or below this block's level).",
                plots[0] == 0 ? NamedTextColor.RED : NamedTextColor.WHITE)));
        body.add(text(Component.text("The field is the ground around this block, shown with particles. Seeds to plant go in the "
                + "Farmer's Hut chest. Water nearby makes crops grow faster.", NamedTextColor.GRAY)));

        Material seed = Farmer.seedOf(h);
        List<SingleOptionDialogInput.OptionEntry> crops = new ArrayList<>();
        crops.add(SingleOptionDialogInput.OptionEntry.create("none", Component.text("Nothing"), seed == null));
        for (Material s : List.of(Material.WHEAT_SEEDS, Material.CARROT, Material.POTATO, Material.BEETROOT_SEEDS,
                Material.PUMPKIN_SEEDS, Material.MELON_SEEDS))
            crops.add(SingleOptionDialogInput.OptionEntry.create(s.name(), Component.translatable(Farmer.produce(s).translationKey()), s == seed));
        List<DialogInput> inputs = new ArrayList<>();
        inputs.add(DialogInput.singleOption("crop", Component.text("Crop"), crops).width(200).build());
        for (int i = 0; i < 4; i++)
            inputs.add(DialogInput.numberRange(SIDES[i].toLowerCase(), Component.text(SIDES[i]), 1, Farmer.MAX_SIDES - 3)
                    .step(1f).initial((float) h.extent[i]).width(200).build());

        List<ActionButton> buttons = List.of(button("Save", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            String crop = view.getText("crop");
            Material chosen = crop == null ? null : Material.matchMaterial(crop);
            h.seed = chosen != null && Farmer.CROPS.containsKey(chosen) ? chosen : null; // a modified client can send any name
            int[] sides = h.extent.clone();
            for (int i = 0; i < 4; i++) {
                Float v = view.getFloat(SIDES[i].toLowerCase());
                if (v != null) sides[i] = Math.clamp(Math.round(v), 1, Farmer.MAX_SIDES - 3);
            }
            if (java.util.Arrays.stream(sides).sum() <= Farmer.MAX_SIDES) System.arraycopy(sides, 0, h.extent, 0, 4);
            else player.sendMessage(Component.text("The four sides together can be at most " + Farmer.MAX_SIDES + " blocks: the size wasn't changed.", NamedTextColor.RED));
            plugin.save(c);
            field(player, c, h);
        }));
        Dialogs.show(p, "Field", body, inputs, buttons, 1);
    }

    /** Shows the field's edge to the player with particles for a few seconds. */
    private void outline(Player p, Hut field) {
        int[] e = field.extent;
        Block b = field.block;
        // Points along the outer edges of the border plots, each at its plot's ground (fields follow the terrain).
        List<org.bukkit.Location> points = new ArrayList<>();
        for (int dx = -e[3]; dx <= e[1]; dx++) for (int dz = -e[0]; dz <= e[2]; dz++) {
            boolean w = dx == -e[3], east = dx == e[1], n = dz == -e[0], s = dz == e[2];
            if (!(w || east || n || s)) continue;
            Block ground = Farmer.plot(field, dx, dz);
            double y = (ground == null ? b.getY() - 1 : ground.getY()) + 1.1;
            double x = b.getX() + dx, z = b.getZ() + dz;
            for (double t = 0; t < 1; t += 0.5) {
                if (n) points.add(new org.bukkit.Location(b.getWorld(), x + t, y, z));
                if (s) points.add(new org.bukkit.Location(b.getWorld(), x + t, y, z + 1));
                if (w) points.add(new org.bukkit.Location(b.getWorld(), x, y, z + t));
                if (east) points.add(new org.bukkit.Location(b.getWorld(), x + 1, y, z + t));
            }
        }
        int[] runs = {0};
        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            if (++runs[0] > 8 || !p.isOnline()) { task.cancel(); return; }
            for (var at : points) p.spawnParticle(Particle.HAPPY_VILLAGER, at, 1, 0, 0, 0, 0);
        }, 0, 10);
    }

    /**
     * Every citizen with what it is doing, its home, food and happiness, from the town hall menu; first the colony's
     * happiness and each factor averaged over its citizens (the mod's town hall citizen page).
     */
    void citizens(Player p, Colony c, Hut townHall) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Citizens: " + c.colonists.size() + ", beds for " + c.capacity(), NamedTextColor.GOLD)));
        body.add(text(Component.text(String.format("Happiness: %.1f of 10", c.happiness.overall()), NamedTextColor.GOLD)));
        Map<String, double[]> sums = new java.util.LinkedHashMap<>(); // factor name -> {total, count}
        for (Colonist x : c.colonists)
            for (Happiness.Factor f : c.happiness.factors(x)) {
                double[] t = sums.computeIfAbsent(f.name(), k -> new double[2]);
                t[0] += f.value();
                t[1]++;
            }
        sums.forEach((name, t) -> { if (t[0] / t[1] != 1) body.add(text(factor(name, t[0] / t[1]))); });
        for (Colonist x : c.colonists) {
            String food = x.saturation <= 0 ? ", starving" : x.saturation < Food.LOW_SATURATION ? ", hungry" : "";
            body.add(text(Component.text(x.name + (x.child ? " (child)" : "") + " — " + x.status() + (x.home == null ? ", homeless" : "") + food
                    + " (health " + (int) Math.ceil(x.health) + "/" + (int) c.health.max(x)
                    + ", food " + (int) Math.ceil(x.saturation) + "/" + (int) Food.MAX_SATURATION
                    + String.format(", happiness %.1f", c.happiness.of(x)) + ")")));
            if (x.hungerNote != null && x.saturation < Food.LOW_SATURATION)
                body.add(text(Component.text("   " + x.hungerNote, NamedTextColor.YELLOW)));
        }
        List<ActionButton> buttons = List.of(button("Back", p, c, townHall, player -> hut(player, c, townHall)));
        Dialogs.show(p, "Citizens", body, List.of(), buttons, 1);
    }

    /** "Food: 0.50 (unhappy)": the mod's faces as words: above 1 happy, above 0.75 unsatisfied, else unhappy. */
    private static Component factor(String name, double value) {
        String mood = value > 1 ? "happy" : value > 0.75 ? "unsatisfied" : "unhappy";
        return Component.text(String.format("   %s: %.2f (%s)", name, value, mood),
                value > 1 ? NamedTextColor.GREEN : value > 0.75 ? NamedTextColor.YELLOW : NamedTextColor.RED);
    }

    /**
     * Right-click: what it has to say, the most urgent line first, with the mod's four answers (its WindowInteraction);
     * each answer hides that line and shows the next (chit-chat only first, as the mod skips it after), and "Skip the
     * chit-chat" or the last line leads to its menu.
     */
    public void talk(Player p, Colony c, Colonist x) {
        talk(p, c, x, true);
    }

    private void talk(Player p, Colony c, Colonist x, boolean first) {
        long now = x.location().getWorld().getGameTime();
        List<dev.minecp.citizen.Chat.Line> lines = new ArrayList<>(x.chat.visible(now));
        if (!first) lines.removeIf(l -> l.priority == dev.minecp.citizen.Chat.Priority.CHITCHAT);
        if (lines.isEmpty()) { citizen(p, c, x); return; }
        var line = lines.getFirst();
        List<ActionButton> buttons = new ArrayList<>();
        for (var a : dev.minecp.citizen.Chat.Answer.values())
            buttons.add(citizenButton(p, c, x, a.label, player -> {
                long t = x.location().getWorld().getGameTime();
                x.chat.answer(line.text, a, t);
                x.heard(t);
                if (a == dev.minecp.citizen.Chat.Answer.SKIP) citizen(player, c, x);
                else talk(player, c, x, false);
            }));
        Dialogs.show(p, x.name, List.of(text(Component.text(x.name + ": " + line.text))), List.of(), buttons, 1);
    }

    /** A citizen's own menu, on right-click (the mod's citizen window: status, health, food, happiness, its job's requests). */
    public void citizen(Player p, Colony c, Colonist x) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text(x.name + (x.child ? " (child)" : "") + " — " + x.status(), NamedTextColor.GOLD)));
        Job job = c.jobOf(x);
        body.add(text(Component.text("Job: " + (job == null ? (x.child ? "none until grown up" : "none") : job.hut.type.worker
                + " at the " + job.hut.type.title))));
        body.add(text(Component.text("Home: " + (x.home == null ? "none" : x.home.type.title))));
        body.add(text(Component.text("Health " + (int) Math.ceil(x.health) + "/" + (int) c.health.max(x)
                + ", food " + (int) Math.ceil(x.saturation) + "/" + (int) Food.MAX_SATURATION)));
        if (x.hungerNote != null && x.saturation < Food.LOW_SATURATION) body.add(text(Component.text(x.hungerNote, NamedTextColor.YELLOW)));
        if (x.disease != null) body.add(text(Component.text("Sick with " + x.disease.label + ": it gets well with " + x.disease.cureLabel()
                + " in its inventory" + (c.sickness.hospital(x) == null ? " (no Hospital to see to it)." : "; the Hospital's healer brings them."), NamedTextColor.RED)));
        body.add(text(Component.text(String.format("Happiness: %.1f of 10", c.happiness.of(x)), NamedTextColor.GOLD)));
        skills(body, x, job == null ? null : job.skills());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(citizenButton(p, c, x, "Happiness", player -> happiness(player, c, x)));
        buttons.add(citizenButton(p, c, x, "Family", player -> family(player, c, x)));
        int requests = job == null ? 0 : c.requests.of(job).size();
        if (requests > 0) buttons.add(citizenButton(p, c, x, "Requests (" + requests + ")", player -> requests(player, c, x)));
        // the mod's citizen inventory (OpenInventoryMessage: MANAGE_HUTS): give it cures, food or anything else
        buttons.add(citizenButton(p, c, x, "Inventory", player -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            player.openInventory(x.inventory(c.inventorySlots()));
        }));
        if (p.getGameMode() == org.bukkit.GameMode.CREATIVE) buttons.add(citizenButton(p, c, x, "Adjust skills", player -> adjustSkills(player, c, x)));
        Dialogs.show(p, x.name, body, List.of(), buttons, 1);
    }

    /** The mod's creative skill buttons (AdjustSkillCitizenMessage: creative mode and MANAGE_HUTS): a level up or down, 1 to 99. */
    private void adjustSkills(Player p, Colony c, Colonist x) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Skill s : Skill.values()) for (int by : new int[]{1, -1})
            buttons.add(citizenButton(p, c, x, (by > 0 ? "+ " : "− ") + s.label() + " (" + x.skills.level(s) + ")", player -> {
                if (player.getGameMode() != org.bukkit.GameMode.CREATIVE) return;
                if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
                x.skills.shift(s, by);
                plugin.save(c);
                adjustSkills(player, c, x);
            }));
        buttons.add(citizenButton(p, c, x, "Back", player -> citizen(player, c, x)));
        Dialogs.show(p, x.name + ": skills", List.of(text(Component.text("Creative mode only.", NamedTextColor.GRAY))), List.of(), buttons, 2);
    }

    /** A citizen's happiness and each factor of it (the mod's citizen window happiness tab). */
    private void happiness(Player p, Colony c, Colonist x) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text(String.format("Happiness: %.1f of 10", c.happiness.of(x)), NamedTextColor.GOLD)));
        for (Happiness.Factor f : c.happiness.factors(x)) body.add(text(factor(f.name(), f.value())));
        Dialogs.show(p, x.name + ": happiness", body, List.of(), List.of(citizenButton(p, c, x, "Back", player -> citizen(player, c, x))), 1);
    }

    /** Its partner, parents, children and siblings (the mod's family window); those who died show by name only as parents. */
    private void family(Player p, Colony c, Colonist x) {
        List<DialogBody> body = new ArrayList<>();
        java.util.function.Function<java.util.Collection<UUID>, String> names = ids -> {
            List<String> out = c.colonists.stream().filter(o -> ids.contains(o.id)).map(o -> o.name).toList();
            return out.isEmpty() ? "none" : String.join(", ", out);
        };
        var f = x.family;
        body.add(text(Component.text("Partner: " + (f.partner == null ? "none" : names.apply(List.of(f.partner))))));
        List<String> parents = java.util.Arrays.stream(f.parents).filter(n -> !n.isEmpty()).toList();
        body.add(text(Component.text("Parents: " + (parents.isEmpty() ? "unknown" : String.join(", ", parents)))));
        body.add(text(Component.text("Children: " + names.apply(f.children))));
        body.add(text(Component.text("Siblings: " + names.apply(f.siblings))));
        Dialogs.show(p, x.name + ": family", body, List.of(), List.of(citizenButton(p, c, x, "Back", player -> citizen(player, c, x))), 1);
    }

    /** What its job is waiting for (the mod's citizen window requests tab). */
    private void requests(Player p, Colony c, Colonist x) {
        List<DialogBody> body = new ArrayList<>();
        Job job = c.jobOf(x);
        List<Requests.Request> open = job == null ? List.of() : c.requests.of(job);
        if (open.isEmpty()) body.add(text(Component.text("Nothing requested.")));
        for (Requests.Request r : open) body.add(text(request(r, false)));
        List<ActionButton> buttons = new ArrayList<>();
        if (!open.isEmpty()) buttons.add(citizenButton(p, c, x, "Give or cancel…", player -> requestActions(player, c, x.name + ": give or cancel",
                () -> c.jobOf(x) == null ? List.of() : c.requests.of(c.jobOf(x)), true, back -> requests(back, c, x))));
        buttons.add(citizenButton(p, c, x, "Back", player -> citizen(player, c, x)));
        Dialogs.show(p, x.name + ": requests", body, List.of(), buttons, 1);
    }

    /** A button on a citizen's menus, valid while it is still a citizen. */
    private ActionButton citizenButton(Player p, Colony c, Colonist x, String label, java.util.function.Consumer<Player> then) {
        return Dialogs.button(plugin, label, 200, p, () -> c.colonists.contains(x), (player, view) -> then.accept(player));
    }

    /**
     * Its skills (the mod's citizen window skill tab): its job's two first, with how far each is to its next level,
     * then the rest.
     */
    private static void skills(List<DialogBody> body, Colonist x, Skill[] work) {
        var all = java.util.EnumSet.allOf(Skill.class);
        if (work != null) {
            for (int i = 0; i < 2; i++) {
                var s = work[i];
                body.add(text(Component.text((i == 0 ? "Main skill: " : "Second skill: ") + s.label() + " " + x.skills.level(s)
                        + String.format(" (%d%% to the next level)", (int) (100 * x.skills.progress(s))), NamedTextColor.AQUA)));
                all.remove(s);
            }
        }
        body.add(text(Component.text((work == null ? "Skills: " : "Other skills: ")
                + String.join(", ", all.stream().map(s -> s.label() + " " + x.skills.level(s)).toList()), NamedTextColor.GRAY)));
    }

    /** A visitor's offer to join, on right-click (the mod's recruitment interaction). */
    public void visitor(Player p, Colony c, Visitors.Visitor v) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text(v.colonist.name + " is staying at the " + v.tavern.type.title + " and would join "
                + c.name + " for:", NamedTextColor.GOLD)));
        ItemStack price = new ItemStack(v.item, v.count);
        body.add(DialogBody.item(price).description(DialogBody.plainMessage(Component.text(v.count + " × ")
                .append(price.effectiveName()), 250)).showTooltip(true).build());
        skills(body, v.colonist, null); // the mod's recruit window shows its skills
        if (!c.hasRoom())
            body.add(text(Component.text("There is no room in the colony: build or upgrade a house or tavern first.", NamedTextColor.RED)));
        List<ActionButton> buttons = List.of(Dialogs.button(plugin, "Recruit", 200, p, () -> c.visitors.list.contains(v), (player, view) -> {
            if (!c.permissions.has(player, Action.ACCESS_HUTS)) { refuse(player, c, Action.ACCESS_HUTS); return; }
            player.sendMessage(Component.text(c.visitors.recruit(player, v)));
            plugin.save(c);
        }));
        Dialogs.show(p, "Visitor", body, List.of(), buttons, 1);
    }

    /**
     * The clipboard: requests no citizen can fill, waiting for a player, nearest hut first (the mod's clipboard window).
     * Minimum stock is left out unless shown with its button, which the clipboard remembers. Each can be cancelled, as the
     * mod's: a hut asks again for what it still needs, a postbox order is gone.
     */
    public void clipboard(Player p, Colony c) {
        boolean all = plugin.items.showsAll(p.getInventory().getItemInMainHand());
        List<DialogBody> body = new ArrayList<>();
        var at = p.getLocation();
        var waiting = c.requests.all().stream().filter(r -> r.state == Requests.State.WAITING && (all || !Job.isStock(r)))
                .sorted(java.util.Comparator.comparingDouble(r -> r.job.hut.block.getWorld() == at.getWorld()
                        ? r.job.hut.block.getLocation().distanceSquared(at) : Double.MAX_VALUE)).toList();
        if (waiting.isEmpty()) body.add(text(Component.text("Nothing is waiting for a player.", NamedTextColor.GREEN)));
        for (Requests.Request r : waiting) body.add(text(request(r, true)));
        body.add(text(Component.text("Fill a request by putting the items in that hut's chest.", NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(Dialogs.button(plugin, all ? "Hide minimum stock" : "Show minimum stock too", 200, p, () -> true, (player, view) -> {
            ItemStack held = player.getInventory().getItemInMainHand();
            if (plugin.items.isClipboard(held)) plugin.items.showAll(held, !all);
            clipboard(player, c);
        }));
        if (!waiting.isEmpty()) buttons.add(Dialogs.button(plugin, "Cancel a request…", 200, p, () -> true, (player, view) -> // the mod's clipboard cancels, but doesn't fill
                requestActions(player, c, "Clipboard: cancel", () -> c.requests.all().stream().filter(waiting::contains).toList(), false, back -> clipboard(back, c))));
        Dialogs.show(p, "Clipboard: " + c.name, body, List.of(), buttons, 1);
    }

    /**
     * The resource scroll: what the builder's work still uses, what it has (carried or in its hut), what the player
     * carries and what the warehouse holds (the mod keeps a snapshot from clicking the warehouse; ours reads it live).
     * Sorted as the mod's: what is supplied first, then what the player has enough of, then what is short.
     */
    public void resourceScroll(Player p, Colony c, Block builderHut) {
        List<DialogBody> body = new ArrayList<>();
        Hut h = builderHut == null ? null : c.hutAt(builderHut);
        Builder b = h == null ? null : c.builderAt(h);
        Map<ItemStack, int[]> list = b == null ? Map.of() : b.resources();
        if (b == null) body.add(text(Component.text("That Builder's Hut is gone: right-click a Builder's Hut to link the scroll again.", NamedTextColor.RED)));
        else {
            Colonist worker = c.worker(b);
            body.add(text(Component.text((worker == null ? "No builder" : worker.name) + ": "
                    + (b.work != null ? b.work.hut().type.title + " — " + b.work.what().toLowerCase()
                    : b.order != null ? b.order.structure : "no work"), NamedTextColor.GOLD)));
        }
        record Row(ItemStack item, int needed, int available, int yours, int rank) {}
        List<Row> rows = new ArrayList<>();
        long need = 0, have = 0;
        for (var e : list.entrySet()) {
            int needed = e.getValue()[0], available = e.getValue()[1];
            int yours = p.getGameMode() == org.bukkit.GameMode.CREATIVE ? needed : Builder.count(p.getInventory(), e.getKey());
            need += needed;
            have += Math.min(available, needed);
            rows.add(new Row(e.getKey(), needed, available, yours, available >= needed ? 0 : yours >= needed - available ? 1 : yours > 0 ? 2 : 3));
        }
        if (b != null) body.add(text(Component.text(list.isEmpty() ? "Nothing more is needed." : "Supplied " + (100 * have / Math.max(1, need)) + "%")));
        rows.sort(java.util.Comparator.comparingInt(Row::rank).thenComparing(r -> Job.name(r.item().getType())));
        NamedTextColor[] colors = {NamedTextColor.GRAY, NamedTextColor.DARK_GREEN, NamedTextColor.GOLD, NamedTextColor.RED};
        Warehouse wh = c.warehouse();
        for (Row r : rows) {
            String extra = "  (you: " + r.yours() + (wh == null ? "" : ", warehouse: " + wh.count(r.item()::isSimilar)) + ")";
            body.add(DialogBody.item(r.item()).description(DialogBody.plainMessage(Component.text(r.available() + " / " + r.needed() + " ",
                    colors[r.rank()]).append(r.item().effectiveName()).append(Component.text(extra)), 250)).showTooltip(true).build());
        }
        Dialogs.show(p, "Resource Scroll", body, List.of(), List.of(), 1);
    }

    /** What a hut's current work still needs that is not in its chest, with item icons. */
    void materials(Player p, Colony c, Hut h, Map<ItemStack, Integer> missing) {
        List<DialogBody> body = new ArrayList<>();
        if (missing.isEmpty()) body.add(text(Component.text("Nothing: all materials are in the hut.", NamedTextColor.GREEN)));
        missing.entrySet().stream().sorted(Map.Entry.<ItemStack, Integer>comparingByValue().reversed())
                .forEach(e -> body.add(DialogBody.item(e.getKey())
                        .description(DialogBody.plainMessage(Component.text(e.getValue() + " × ")
                                .append(e.getKey().effectiveName()), 250))
                        .showTooltip(true).build()));
        List<ActionButton> buttons = List.of(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Materials needed", body, List.of(), buttons, 1);
    }

    /** "Builder's Hut: 40 × oak planks — being crafted at the Sawmill"; waiting ones stand out. */
    private static Component request(Requests.Request r, boolean withHut) {
        return Component.text((withHut ? r.job.hut.type.title + ": " : "Waiting for ") + r.amount() + " × " + r.label() + " — " + r.stateText(),
                r.state == Requests.State.WAITING ? NamedTextColor.YELLOW : NamedTextColor.GRAY);
    }

    /**
     * The open requests of one hut's job, or of the whole colony ({@code job} null, from the town hall: the mod's request
     * list; the clipboard comes later). Back returns to {@code from}.
     */
    void requests(Player p, Colony c, Hut from, Job job) {
        List<DialogBody> body = new ArrayList<>();
        var list = job == null ? c.requests.all() : c.requests.of(job);
        if (list.isEmpty()) body.add(text(Component.text(job == null ? "No hut is waiting for anything." : "Nothing is needed now.", NamedTextColor.GREEN)));
        for (Requests.Request r : list) body.add(text(request(r, job == null)));
        body.add(text(Component.text("Fill a request with Give, from what you carry, or by putting the items in " + (job == null ? "that hut's" : "the hut's") + " chest.", NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        if (!list.isEmpty()) buttons.add(button("Give or cancel…", p, c, from, player -> requestActions(player, c, (job == null ? "Requests" : from.type.title) + ": give or cancel",
                () -> job == null ? c.requests.all() : c.requests.of(job), true, back -> requests(back, c, from, job))));
        buttons.add(button("Back", p, c, from, player -> hut(player, c, from)));
        Dialogs.show(p, job == null ? "Requests" : from.type.title + ": requests", body, List.of(), buttons, 1);
    }

    /**
     * A request list's Give and Cancel buttons on a screen of their own, so the list itself stays short (a dialog can't lay
     * them out beside each request). Shown again after each press, from {@code open} as it is then; Back goes to the list.
     */
    private void requestActions(Player p, Colony c, String title, java.util.function.Supplier<List<Requests.Request>> open, boolean give, Consumer<Player> back) {
        List<Requests.Request> list = open.get();
        List<ActionButton> buttons = new ArrayList<>();
        for (Requests.Request r : list) requestButtons(buttons, p, c, r, give, player -> requestActions(player, c, title, open, give, back));
        buttons.add(Dialogs.button(plugin, "Back", 200, p, () -> true, (player, view) -> back.accept(player)));
        List<DialogBody> body = List.of(text(Component.text(list.isEmpty() ? "Nothing left to give or cancel."
                : give ? "Give fills a request from what you carry; it shows only when you have some." : "Cancel one, and its hut asks again if it still needs it.", NamedTextColor.GRAY)));
        Dialogs.show(p, title, body, List.of(), buttons, 1);
    }

    /**
     * A request's buttons (MANAGE_HUTS, as the mod's messages): Give, the mod's fulfil, from what the player carries into
     * the hut's chest, shown while the player has something that fills it; and Cancel, after which its hut asks again
     * if it still needs it (a postbox order is gone).
     */
    private void requestButtons(List<ActionButton> buttons, Player p, Colony c, Requests.Request r, boolean give, Consumer<Player> reopen) {
        String what = r.label() + (c.requests.all().stream().filter(o -> o.label().equals(r.label())).count() > 1 ? " (" + r.job.hut.type.title + ")" : "");
        if (give && Requests.canGive(p, r)) buttons.add(button("Give " + what, p, c, r.job.hut, Action.MANAGE_HUTS, player -> {
            String why = c.requests.give(r, player);
            if (why != null) player.sendMessage(Component.text(why, NamedTextColor.YELLOW));
            dev.minecp.Advancements.award(player, "minecolonies/fulfill_request"); // the mod's click_gui_button trigger: on pressing fulfil
            plugin.save(c);
            reopen.accept(player);
        }));
        buttons.add(button("Cancel " + what, p, c, r.job.hut, Action.MANAGE_HUTS, player -> {
            if (c.requests.all().contains(r)) c.requests.cancel(r);
            plugin.save(c);
            reopen.accept(player);
        }));
    }

    /**
     * The postbox's order screen (the mod's postbox window): an item by name, or the one in hand when left blank, how many
     * (the mod's default: a stack), and whether to take what the warehouse has; its open orders, each with Cancel.
     */
    void order(Player p, Colony c, Hut h, PostBox pb) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Couriers bring orders from the warehouse, or crafters make them, into the postbox's chest.", NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Order", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            ItemStack item = itemFrom(player, view.getText("item"));
            Integer n = item == null ? null : number(player, "How many", view.getText("amount"), 1, PostBox.MAX_ORDER);
            if (n != null) {
                pb.order(item, n, Boolean.TRUE.equals(view.getBoolean("partial")));
                plugin.save(c);
            }
            order(player, c, h, pb);
        }));
        for (PostBox.Order o : List.copyOf(pb.orders)) {
            String label = PostBox.label(o.item);
            var r = c.requests.of(pb).stream().filter(x -> x.label().equals(label)).findFirst();
            body.add(text(Component.text(o.amount + " × " + label + r.map(x -> " — " + x.stateText()).orElse(""))));
            buttons.add(button("Cancel " + o.amount + " × " + label, p, c, h, Action.MANAGE_HUTS, player -> {
                pb.cancel(o);
                plugin.save(c);
                order(player, c, h, pb);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        List<DialogInput> inputs = List.of(
                DialogInput.text("item", Component.text("Item, like oak_log (blank: the one in your hand)")).width(250).build(),
                DialogInput.text("amount", Component.text("How many (1 to " + PostBox.MAX_ORDER + ")")).initial("64").width(250).build(),
                DialogInput.bool("partial", Component.text("Deliver what the warehouse has (else wait for all of it)")).initial(false).build());
        Dialogs.show(p, h.type.title + ": order", body, inputs, buttons, 1);
    }

    /** A hut's minimum stock (the mod's MinimumStockModule): up to 5 items a level (the postbox 5), each kept at a number of stacks. */
    void stock(Player p, Colony c, Hut h, Job job) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Couriers keep these in the hut, a stack at a time.", NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Keep in stock", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            ItemStack item = itemFrom(player, view.getText("item"));
            Integer n = item == null ? null : number(player, "Stacks", view.getText("stacks"), 1, 27); // a chest's worth (ours)
            if (n != null) {
                if (job.keepStocked(item, n)) plugin.save(c);
                else player.sendMessage(Component.text("The " + h.type.title + " keeps at most " + job.mostStocked() + " items in stock at this level.", NamedTextColor.RED));
            }
            stock(player, c, h, job);
        }));
        for (Job.Stock s : List.copyOf(job.stock)) {
            body.add(text(Component.text(s.stacks() + (s.stacks() == 1 ? " stack of " : " stacks of ") + PostBox.label(s.item()))));
            buttons.add(button("Stop stocking " + PostBox.label(s.item()), p, c, h, Action.MANAGE_HUTS, player -> {
                job.stopStocking(s);
                plugin.save(c);
                stock(player, c, h, job);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        List<DialogInput> inputs = List.of(
                DialogInput.text("item", Component.text("Item, like torch (blank: the one in your hand)")).width(250).build(),
                DialogInput.text("stacks", Component.text("Stacks to keep (1 to 27)")).initial("1").width(250).build());
        Dialogs.show(p, h.type.title + ": minimum stock", body, inputs, buttons, 1);
    }

    /** A guard hut's hostile list (the mod's EntityListModule HOSTILE_LIST): monsters its guards leave alone. MANAGE_HUTS to change. */
    private void hostileList(Player p, Colony c, Hut h) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Its guards fight every monster except these. Raiders are always fought.", NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Add", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            String typed = view.getText("mob").trim().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
            org.bukkit.NamespacedKey key = typed.isEmpty() ? null : org.bukkit.NamespacedKey.fromString(typed);
            org.bukkit.entity.EntityType t = key == null ? null : org.bukkit.Registry.ENTITY_TYPE.get(key);
            if (t == null || !GuardPost.monster(t)) player.sendMessage(Component.text("\"" + typed + "\" isn't a monster.", NamedTextColor.RED));
            else if (h.post.ignored.add(t)) plugin.save(c);
            hostileList(player, c, h);
        }));
        for (org.bukkit.entity.EntityType t : List.copyOf(h.post.ignored)) {
            String name = t.getKey().getKey().replace('_', ' ');
            body.add(text(Component.text(name)));
            buttons.add(button("Fight " + name + " again", p, c, h, Action.MANAGE_HUTS, player -> {
                h.post.ignored.remove(t);
                plugin.save(c);
                hostileList(player, c, h);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        List<DialogInput> inputs = List.of(DialogInput.text("mob", Component.text("Monster, like creeper")).width(250).build());
        Dialogs.show(p, h.type.title + ": monsters to ignore", body, inputs, buttons, 1);
    }

    /**
     * A hut's item list (the mod's ItemListModule: the composter's compostables, the beekeeper's flowers): add by name
     * or the item in hand, if {@code fits} allows it, or take off (MANAGE_HUTS).
     */
    void itemList(Player p, Colony c, Hut h, String title, String hint, java.util.Set<Material> list,
                  java.util.function.Predicate<ItemStack> fits, java.util.function.Function<Material, String> label, String refused) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text(hint, NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Add", p, c, h, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            ItemStack item = itemFrom(player, view.getText("item"));
            if (item != null && !fits.test(item)) player.sendMessage(Component.text(PostBox.label(item) + " " + refused, NamedTextColor.RED));
            else if (item != null && list.add(item.getType())) plugin.save(c);
            itemList(player, c, h, title, hint, list, fits, label, refused);
        }));
        for (Material m : List.copyOf(list)) {
            body.add(text(Component.text(label.apply(m))));
            buttons.add(button("Take off " + label.apply(m), p, c, h, Action.MANAGE_HUTS, player -> {
                list.remove(m);
                plugin.save(c);
                itemList(player, c, h, title, hint, list, fits, label, refused);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        List<DialogInput> inputs = List.of(DialogInput.text("item", Component.text("Item, like poppy (blank: the one in your hand)")).width(250).build());
        Dialogs.show(p, h.type.title + ": " + title, body, inputs, buttons, 1);
    }

    /**
     * The item named (a vanilla item id, "minecraft:" optional), or the one in hand if blank, as an order takes it
     * (PostBox.orderable: a worn or renamed one in hand orders a plain one; which enchanted book or potion is kept). Deliveries match by type and data, wear ignored; says why if none.
     */
    private static ItemStack itemFrom(Player p, String typed) {
        String name = typed == null ? "" : typed.trim();
        if (name.isEmpty()) {
            ItemStack held = p.getInventory().getItemInMainHand();
            if (!held.isEmpty()) return PostBox.orderable(held);
            p.sendMessage(Component.text("Name an item, or hold the one you want.", NamedTextColor.RED));
            return null;
        }
        Material m = Material.matchMaterial(name);
        if (m != null && m.isItem() && !m.isAir()) return new ItemStack(m);
        p.sendMessage(Component.text("No item called \"" + name + "\".", NamedTextColor.RED));
        return null;
    }

    /** A whole number typed in a menu's {@code field}, from {@code min} to {@code max}; says so and gives null if not. */
    private static Integer number(Player p, String field, String typed, int min, int max) {
        try {
            int n = Integer.parseInt(typed == null ? "" : typed.trim());
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException ignored) {}
        p.sendMessage(Component.text(field + ": a whole number from " + min + " to " + max + ", please.", NamedTextColor.RED));
        return null;
    }

    /** A crafter's taught recipes, each with buttons to move it up or down and to forget it. */
    void recipes(Player p, Colony c, Hut h, Crafter cr) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text(cr.recipes.size() + " of " + cr.maxRecipes() + " recipes. The " + h.type.worker.toLowerCase()
                + " makes " + cr.makes + ".", NamedTextColor.GOLD)));
        List<ActionButton> buttons = new ArrayList<>();
        List<org.bukkit.NamespacedKey> keys = List.copyOf(cr.recipes);
        for (int i = 0; i < keys.size(); i++) {
            var key = keys.get(i);
            ItemStack result = Crafter.resultOf(key);
            if (result == null) continue;
            body.add(DialogBody.item(result).description(DialogBody.plainMessage(Component.text(result.getAmount() + " × ")
                    .append(result.effectiveName()), 250)).showTooltip(true).build());
            for (int step : new int[] {-1, 1}) { // the mod's switchOrder: where several recipes make a request, the first is used
                int to = i + step;
                if (to < 0 || to >= keys.size()) continue;
                buttons.add(button((step < 0 ? "Move up " : "Move down ") + PostBox.label(result), p, c, h, Action.MANAGE_HUTS, player -> {
                    int at = cr.recipes.indexOf(key);
                    if (at >= 0 && at + step >= 0 && at + step < cr.recipes.size()) java.util.Collections.swap(cr.recipes, at, at + step);
                    plugin.save(c);
                    recipes(player, c, h, cr);
                }));
            }
            buttons.add(button("Forget " + PostBox.label(result), p, c, h, Action.MANAGE_HUTS, player -> {
                cr.recipes.remove(key);
                plugin.save(c);
                recipes(player, c, h, cr);
            }));
        }
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Recipes", body, List.of(), buttons, 1);
    }

    /**
     * The furnace recipes a smelter can still learn, one button each (the mod teaches them in a furnace screen; a
     * furnace window can't show a recipe's result without smelting it, so this lists them).
     */
    void teachSmelting(Player p, Colony c, Hut h, Crafter cr) {
        List<ActionButton> buttons = new ArrayList<>();
        for (var r : cr.teachable()) {
            if (!(r instanceof org.bukkit.inventory.CookingRecipe<?> cooking)) continue; // a crafter that also crafts: table recipes are taught at a table
            var in = dev.minecp.job.CraftRules.sample(cooking.getInputChoice());
            String label = Job.name(in.getType()) + " → " + Job.name(r.getResult().getType());
            buttons.add(teachButton(label, p, c, h, cr, r, player -> teachSmelting(player, c, h, cr)));
        }
        showTeach(p, c, h, cr, buttons, 2);
    }

    /** Teaches {@code r}, then shows the list again. */
    private ActionButton teachButton(String label, Player p, Colony c, Hut h, Crafter cr, org.bukkit.inventory.Recipe r, Consumer<Player> again) {
        return button(label, p, c, h, Action.MANAGE_HUTS, player -> {
            String problem = cr.teach(r);
            if (problem != null) player.sendMessage(Component.text(problem, NamedTextColor.RED));
            else plugin.save(c);
            again.accept(player);
        });
    }

    private void showTeach(Player p, Colony c, Hut h, Crafter cr, List<ActionButton> buttons, int columns) {
        buttons.add(button("Back", p, c, h, player -> hut(player, c, h)));
        Dialogs.show(p, "Teach a recipe", List.of(text(Component.text(cr.recipes.size() + " of " + cr.maxRecipes()
                + " recipes. Click one for the " + h.type.worker.toLowerCase() + " to learn.", NamedTextColor.GOLD))), List.of(), buttons, columns);
    }

    /** The brewing recipes it can still learn that start from this kind of bottle, one button each, and buttons for the other kinds (ours: the mod shows a brewing stand). */
    void teachBrewing(Player p, Colony c, Hut h, Crafter cr, Material bottle) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Material other : List.of(Material.POTION, Material.SPLASH_POTION, Material.LINGERING_POTION))
            if (other != bottle) buttons.add(button("From a " + Job.name(other) + "…", p, c, h, player -> teachBrewing(player, c, h, cr, other)));
        for (var r : cr.teachable()) {
            ItemStack in = r instanceof org.bukkit.inventory.BrewingRecipe b ? dev.minecp.job.Alchemist.input(b) : null;
            if (in == null || in.getType() != bottle) continue;
            String label = PostBox.label(in) + " + " + Job.name(dev.minecp.job.CraftRules.sample(((org.bukkit.inventory.BrewingRecipe) r).getIngredient()).getType()) + " → " + PostBox.label(r.getResult());
            buttons.add(teachButton(label, p, c, h, cr, r, player -> teachBrewing(player, c, h, cr, bottle)));
        }
        showTeach(p, c, h, cr, buttons, 1);
    }

    private static DialogBody text(Component c) {
        return Dialogs.text(c);
    }

    // ---- permissions --------------------------------------------------------------------------------------

    /** The colony's free blocks and spots (the mod's lists on its permissions page), each with a Remove button. */
    private void freeToUse(Player p, Colony c, Hut townHall) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Material m : List.copyOf(c.freeBlocks))
            buttons.add(button("Remove block " + Job.name(m), p, c, townHall, Action.EDIT_PERMISSIONS, player -> {
                c.freeBlocks.remove(m);
                plugin.save(c);
                freeToUse(player, c, townHall);
            }));
        for (org.bukkit.block.Block b : List.copyOf(c.freePositions))
            buttons.add(button("Remove location " + b.getX() + " " + b.getY() + " " + b.getZ(), p, c, townHall, Action.EDIT_PERMISSIONS, player -> {
                c.freePositions.remove(b);
                plugin.save(c);
                freeToUse(player, c, townHall);
            }));
        buttons.add(button("Back", p, c, townHall, player -> permissions(player, c, townHall)));
        Dialogs.show(p, "Free to use", List.of(text(Component.text("Anyone but the hostile may use these blocks here, or the blocks at these spots, "
                + "whatever their rank may do (not break them). Add more with the Permission Tool.", NamedTextColor.GRAY))), List.of(), buttons, 1);
    }

    /** The colony's members and their ranks, from the town hall menu (needs EDIT_PERMISSIONS). */
    void permissions(Player p, Colony c, Hut townHall) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(Component.text("Owner: " + c.ownerName(), NamedTextColor.GOLD)));
        var members = c.permissions.members();
        if (members.isEmpty()) body.add(text(Component.text("No other members. Everyone else is Neutral.", NamedTextColor.GRAY)));
        List<ActionButton> buttons = new ArrayList<>();
        members.forEach((id, m) -> buttons.add(button(m.name() + " — " + m.rank().title(), p, c, townHall, Action.EDIT_PERMISSIONS,
                player -> member(player, c, townHall, id, m))));
        buttons.add(button("Add a player", p, c, townHall, Action.EDIT_PERMISSIONS, player -> addMember(player, c, townHall)));
        buttons.add(button("What each rank may do", p, c, townHall, Action.EDIT_PERMISSIONS, player -> ranks(player, c, townHall)));
        buttons.add(button("Permission Tool", p, c, townHall, Action.EDIT_PERMISSIONS, player -> plugin.scepters.give(player, dev.minecp.Scepters.Kind.PERMISSION, c, townHall)));
        buttons.add(button("Free to use (" + (c.freeBlocks.size() + c.freePositions.size()) + ")", p, c, townHall, Action.EDIT_PERMISSIONS, player -> freeToUse(player, c, townHall)));
        buttons.add(button("Refused (" + c.permissions.refusals().size() + ")", p, c, townHall, Action.EDIT_PERMISSIONS, player -> refusals(player, c, townHall)));
        buttons.add(button("Back", p, c, townHall, player -> hut(player, c, townHall)));
        Dialogs.show(p, "Permissions", body, List.of(), buttons, 1);
    }

    /** The mod's permission events: who was refused what and where, newest first, until a restart. */
    private void refusals(Player p, Colony c, Hut townHall) {
        List<DialogBody> body = new ArrayList<>();
        var all = c.permissions.refusals();
        if (all.isEmpty()) body.add(text(Component.text("Nobody has been refused anything here.", NamedTextColor.GRAY)));
        for (var r : all) body.add(text(Component.text(r.name() + ": " + (r.action() == null ? "explosion" : r.action().label.toLowerCase())
                + " at " + r.at().getX() + " " + r.at().getY() + " " + r.at().getZ())));
        Dialogs.show(p, "Refused", body, List.of(), List.of(button("Back", p, c, townHall, player -> permissions(player, c, townHall))), 1);
    }

    private static final List<Rank> MEMBER_RANKS = List.of(Rank.OFFICER, Rank.FRIEND, Rank.HOSTILE);

    private void member(Player p, Colony c, Hut townHall, java.util.UUID id, Permissions.Member m) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Rank r : MEMBER_RANKS) if (r != m.rank())
            buttons.add(button("Make " + r.title(), p, c, townHall, Action.EDIT_PERMISSIONS, player -> setRank(player, c, townHall, id, m.name(), r)));
        buttons.add(button("Remove (Neutral)", p, c, townHall, Action.EDIT_PERMISSIONS, player -> setRank(player, c, townHall, id, m.name(), Rank.NEUTRAL)));
        buttons.add(button("Back", p, c, townHall, player -> permissions(player, c, townHall)));
        Dialogs.show(p, m.name(), List.of(text(Component.text(m.name() + " is " + m.rank().title() + " in " + c.name + "."))), List.of(), buttons, 1);
    }

    private void setRank(Player p, Colony c, Hut townHall, java.util.UUID id, String name, Rank r) {
        c.permissions.setRank(id, name, r);
        plugin.save(c);
        permissions(p, c, townHall);
    }

    private static final int NAME_LENGTH = 25; // the mod's TownHallRenameMessage MAX_NAME_LENGTH

    /** The mod's town hall name entry: a new name for the colony (MANAGE_HUTS; longer than 25, cut to 24, as the mod's). */
    private void rename(Player p, Colony c, Hut townHall) {
        List<DialogInput> inputs = List.of(DialogInput.text("name", Component.text("Colony name")).initial(c.name).maxLength(NAME_LENGTH).width(250).build());
        List<ActionButton> buttons = List.of(button("Rename", p, c, townHall, (player, view) -> {
            if (!c.permissions.has(player, Action.MANAGE_HUTS)) { refuse(player, c, Action.MANAGE_HUTS); return; }
            String name = Colony.typedName(view.getText("name"), NAME_LENGTH, NAME_LENGTH - 1);
            if (name == null) { player.sendMessage(Component.text("Give the colony a name.", NamedTextColor.RED)); return; }
            String was = c.name;
            c.name = name;
            plugin.save(c);
            c.tell(player.getName() + " renamed " + was + " to " + name + ".");
            hut(player, c, townHall);
        }), button("Back", p, c, townHall, player -> hut(player, c, townHall)));
        Dialogs.show(p, "Rename colony", List.of(text(Component.text("A new name for " + c.name + "."))), inputs, buttons, 1);
    }

    /** Adds a player who has been on the server, by name, at a rank. */
    private void addMember(Player p, Colony c, Hut townHall) {
        List<SingleOptionDialogInput.OptionEntry> ranks = new ArrayList<>();
        for (Rank r : MEMBER_RANKS) ranks.add(SingleOptionDialogInput.OptionEntry.create(r.name(), Component.text(r.title()), r == Rank.FRIEND));
        List<DialogInput> inputs = List.of(DialogInput.text("name", Component.text("Player name")).width(200).build(),
                DialogInput.singleOption("rank", Component.text("Rank"), ranks).width(200).build());
        List<ActionButton> buttons = List.of(button("Add", p, c, townHall, (player, view) -> {
            if (!c.permissions.has(player, Action.EDIT_PERMISSIONS)) { refuse(player, c, Action.EDIT_PERMISSIONS); return; }
            String name = view.getText("name") == null ? "" : view.getText("name").trim();
            Rank r = Rank.FRIEND;
            for (Rank m : MEMBER_RANKS) if (m.name().equals(view.getText("rank"))) r = m;
            String problem = c.permissions.add(name, r);
            if (problem != null) player.sendMessage(Component.text(problem, NamedTextColor.RED));
            else plugin.save(c);
            permissions(player, c, townHall);
        }), button("Back", p, c, townHall, player -> permissions(player, c, townHall)));
        Dialogs.show(p, "Add a player", List.of(text(Component.text("They join " + c.name + " at this rank."))), inputs, buttons, 1);
    }

    private void ranks(Player p, Colony c, Hut townHall) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Rank r : Rank.values()) if (r != Rank.OWNER)
            buttons.add(button(r.title(), p, c, townHall, Action.EDIT_PERMISSIONS, player -> rankActions(player, c, townHall, r)));
        buttons.add(button("Back", p, c, townHall, player -> permissions(player, c, townHall)));
        Dialogs.show(p, "Ranks", List.of(text(Component.text("Neutral is everyone who isn't a member. Pick a rank to change what it may do inside "
                + c.name + "'s border.", NamedTextColor.GRAY))), List.of(), buttons, 1);
    }

    private void rankActions(Player p, Colony c, Hut townHall, Rank r) {
        List<Action> shown = new ArrayList<>(List.of(Action.values()));
        if (r == Rank.NEUTRAL) shown.removeAll(List.of(Action.EDIT_PERMISSIONS, Action.TELEPORT_TO_COLONY)); // never theirs, as in the mod
        List<DialogInput> inputs = new ArrayList<>();
        for (Action a : shown) inputs.add(DialogInput.bool(a.name().toLowerCase(), Component.text(a.label)).initial(c.permissions.has(r, a)).build());
        List<ActionButton> buttons = List.of(button("Save", p, c, townHall, (player, view) -> {
            if (!c.permissions.has(player, Action.EDIT_PERMISSIONS)) { refuse(player, c, Action.EDIT_PERMISSIONS); return; }
            boolean own = c.permissions.rank(player.getUniqueId()) == r;
            for (Action a : shown) {
                Boolean on = view.getBoolean(a.name().toLowerCase());
                if (on == null || own && a == Action.EDIT_PERMISSIONS && !on) continue; // as the mod: no taking your own away
                c.permissions.allow(r, a, on);
            }
            plugin.save(c);
            ranks(player, c, townHall);
        }), button("Back", p, c, townHall, player -> ranks(player, c, townHall)));
        Dialogs.show(p, r.title(), List.of(text(Component.text("What a " + r.title() + " may do inside " + c.name + "'s border."))), inputs, buttons, 1);
    }

    static void refuse(Player p, Colony c, Action a) {
        p.sendMessage(Component.text("You can't " + a.label.toLowerCase() + " in " + c.name + ".", NamedTextColor.RED));
    }

    /** A button that queues builder's work (MANAGE_HUTS): says why not, if it can't, and shows the hut menu again. */
    private ActionButton order(String label, Player shownTo, Colony c, Hut h, java.util.function.Supplier<String> queue) {
        return button(label, shownTo, c, h, Action.MANAGE_HUTS, player -> {
            String problem = queue.get();
            if (problem != null) player.sendMessage(Component.text(problem, NamedTextColor.RED));
            plugin.save(c);
            hut(player, c, h);
        });
    }

    /** A button that also needs {@code need} when clicked: ranks can change while the menu is open. */
    private ActionButton button(String label, Player shownTo, Colony c, Hut h, Action need, Consumer<Player> action) {
        return button(label, shownTo, c, h, player -> {
            if (c.permissions.has(player, need)) action.accept(player);
            else refuse(player, c, need);
        });
    }

    /** A button that runs only while the hut still exists (it may be removed while the menu is open). */
    private ActionButton button(String label, Player shownTo, Colony c, Hut h, Consumer<Player> action) {
        return button(label, shownTo, c, h, (player, view) -> action.accept(player));
    }

    private ActionButton button(String label, Player shownTo, Colony c, Hut h, BiConsumer<Player, DialogResponseView> action) {
        return Dialogs.button(plugin, label, 200, shownTo, () -> c.huts.contains(h), action);
    }

    /** An item's name, or a word option's ("RANGER": "Ranger"). */
    private static String choiceLabel(String option) {
        Material m = Material.matchMaterial(option);
        return m != null ? Job.name(m) : option.charAt(0) + option.substring(1).toLowerCase().replace('_', ' ');
    }
}
