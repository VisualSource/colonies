package dev.minecp;

import org.bukkit.Bukkit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The plugin as the server tests load it (./gradlew serverTest): MineCP itself, then every scenario in {@link #TESTS}
 * one after another on a test thread, each in its own corner of the world. Writes server-tests.txt ("PASS name" or
 * "FAIL name: why" a line) in the server folder and stops the server.
 */
public final class ServerTests extends MineCP {
    /** A scenario: its name and what it does. */
    record Test(String name, Scenario run) {}

    interface Scenario {
        void run(Ctx t) throws Exception;
    }

    private static final List<Test> TESTS = List.of(
            new Test("nms: drops", dev.minecp.citizen.NmsTests::drops),
            new Test("nms: reshape", dev.minecp.citizen.NmsTests::reshape),
            new Test("nms: brewsFrom", dev.minecp.citizen.NmsTests::brewsFrom),
            new Test("nms: drive", dev.minecp.citizen.NmsTests::drive),
            new Test("nms: sleep and wake", dev.minecp.citizen.NmsTests::sleep),
            new Test("rails: a citizen rides a minecart", dev.minecp.citizen.RailTests::ride),
            new Test("route: a sign link's way search, off the main thread", dev.minecp.citizen.RouteTests::connects),
            new Test("nether: a mob's loot with no one's kill", dev.minecp.job.NetherTests::loot),
            new Test("citizens: the ! rides over its head", dev.minecp.citizen.CitizenTests::headIcon),
            new Test("riding: a cavalry horse takes the gate, not the door", dev.minecp.citizen.RidingTests::gate),
            new Test("riding: a teleport too narrow for the horse leaves it behind", dev.minecp.citizen.RidingTests::narrowTeleport),
            new Test("raid path: out from the colony through a gap", dev.minecp.citizen.RaidPathTests::outward),
            new Test("farmer harvests ripe potatoes", FarmerTests::potatoes),
            new Test("farmer: who works which field", FarmerTests::fieldClaims),
            new Test("miner: the level it works, and its repairs", dev.minecp.job.MinerTests::levels),
            new Test("requests: give from the inventory, and cancel", RequestTests::giveAndCancel),
            new Test("requests: a far hut's saved order waits, by hut", RequestTests::savedOrderWaits),
            new Test("requests leave an unloaded hut's chunk unloaded", ChunkLoadTests::requestsLeaveChunksUnloaded),
            new Test("raids: a land raid lands at its path's end, waypoints saved", RaidTests::land),
            new Test("raids: sky raiders bring a pirate ship over the void", RaidTests::sky),
            new Test("guard: a cavalry shield stops arrows and blasts", GuardTests::cavalryShield),
            new Test("military: a hurt citizen calls the guards", dev.minecp.job.MilitaryTests::callForHelp),
            new Test("military: hostile mobs hunt citizens", dev.minecp.job.MilitaryTests::huntCitizens),
            new Test("raids: raiders fight as the mod's", RaidTests::fight),
            new Test("raids: norse shieldmaidens are frostbites that fight as the mod's", RaidTests::norseFight),
            new Test("raids: raiders crossing a colony make it hide", RaidTests::passThrough),
            new Test("the plugin's data pack loads: advancements, Raider's Bane", ColonyTests::advancements),
            new Test("/colonies is registered", ColonyTests::command),
            new Test("config: where a colony may be founded", ConfigTests::founding),
            new Test("config: guard health, mobs hunting citizens, name tags", ConfigTests::citizens),
            new Test("config: the lumberjack's largest tree", dev.minecp.job.LumberjackTests::treeSize),
            new Test("lumberjack: a tree against a hut leaves the hut", dev.minecp.job.LumberjackTests::treeBesideHut),
            new Test("citizens: food by house level and variety", dev.minecp.citizen.CitizenTests::food),
            new Test("citizens pick up items nearby", dev.minecp.citizen.CitizenTests::pickUp),
            new Test("citizens: hurt cooldown, fire doesn't hit every tick", dev.minecp.citizen.CitizenTests::hurtCooldown),
            new Test("citizens: to bed at night, up at dawn", dev.minecp.citizen.CitizenTests::night),
            new Test("citizens: a death, its grave, and the undertaker", dev.minecp.citizen.CitizenTests::grave),
            new Test("diseases load from the data pack", dev.minecp.citizen.CitizenTests::diseases),
            new Test("crafting: minimum stock on a hut", dev.minecp.job.CraftingTests::minimumStock),
            new Test("crafting: the restaurant menu", dev.minecp.job.CraftingTests::menu),
            new Test("crafting: recipe improvement", dev.minecp.job.CraftingTests::improve),
            new Test("couriers: which task comes first, several deliveries a trip", dev.minecp.job.CourierTests::choice),
            new Test("couriers: the warehouse's list, saved and converted", dev.minecp.job.CourierTests::list),
            new Test("couriers: a postbox order delivered from the warehouse", dev.minecp.job.CourierTests::delivery),
            new Test("warehouse: storage upgrades let placed racks count", dev.minecp.job.CourierTests::storage),
            new Test("warehouse: sort", dev.minecp.job.CourierTests::sort),
            new Test("found a colony: citizens move in", ColonyTests::found),
            new Test("save and load give the same colony", ColonyTests::saveRoundTrip),
            new Test("save: a full colony saves as the golden file", dev.minecp.colony.GoldenSaveTests::golden),
            new Test("a 1.3.0 save loads, converted", dev.minecp.job.OldSaveTests::v130),
            new Test("protection: who may open a chest on colony land", ColonyTests::protection),
            new Test("protection: what each rank may do on colony land", ColonyTests::ranks),
            new Test("protection: a refused hut or gate placement registers nothing", ColonyTests::refusedPlacement),
            new Test("protection: a held item doesn't open a hut's chest", ColonyTests::hutChestWithItem),
            new Test("items: rapid clicks don't copy the Build Tool", ColonyTests::buildToolKeptOnce),
            new Test("colony colour on name tags, saved", ColonyTests::colour),
            new Test("colony event log", ColonyTests::events),
            new Test("builder builds its hut", ColonyTests::builderBuildsHut),
            new Test("blueprint entities: pasted, and placed by the builder", dev.minecp.build.PieceTests::pieces),
            new Test("assistant hammer places a builder's block", dev.minecp.build.HammerTests::placesForBuilder),
            new Test("workers: the fisherman catches fish", dev.minecp.job.WorkerTests::fisherman),
            new Test("workers: the alchemist brews potions", dev.minecp.job.WorkerTests::alchemist),
            new Test("workers: the enchanter makes an enchanted book", dev.minecp.job.WorkerTests::enchanter),
            new Test("workers: the beekeeper takes honeycomb", dev.minecp.job.WorkerTests::beekeeper),
            new Test("workers: the concrete mixer makes concrete powder", dev.minecp.job.WorkerTests::concreteMixer),
            new Test("workers: the crusher crushes its daily gravel", dev.minecp.job.WorkerTests::crusher),
            new Test("workers: the florist cuts flowers and composts", dev.minecp.job.WorkerTests::florist),
            new Test("workers: the healer cures a patient", dev.minecp.job.WorkerTests::healer),
            new Test("workers: the teacher teaches a child", dev.minecp.job.WorkerTests::teacher),
            new Test("workers: the composter fills and empties its barrel", dev.minecp.job.WorkerTests::composter),
            new Test("workers: each hut's item lists take what they should", dev.minecp.job.WorkerTests::itemLists),
            new Test("systems: a sick citizen uses its cures", dev.minecp.colony.SicknessTests::cure),
            new Test("systems: the sick pass it on", dev.minecp.colony.SicknessTests::spread),
            new Test("systems: namesakes told apart in families, mourning and graves", dev.minecp.colony.FamilyTests::namesakes),
            new Test("systems: a tavern visitor recruited", dev.minecp.colony.VisitorTests::recruit),
            new Test("systems: mercenaries hired", dev.minecp.colony.MercenaryTests::hire),
            new Test("systems: a gate opens, closes and comes down whole", GateTests::gate),
            new Test("systems: /colonies commands, operators and others", CommandTests::commands));

    /** Game ticks a second while testing: as fast as the server can go, so waits in game time pass quickly. */
    private static final float TICK_RATE = 1000;

    @Override
    public void onEnable() {
        super.onEnable();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            Bukkit.getServerTickManager().setTickRate(TICK_RATE);
            Thread runner = new Thread(this::runAll, "Server tests");
            runner.setDaemon(true);
            runner.start();
        }, 20L);
    }

    private void runAll() {
        List<String> lines = new ArrayList<>();
        String only = System.getProperty("minecp.servertest.only", ""); // run just the tests whose names contain this
        int n = 0;
        for (Test test : TESTS) {
            if (!test.name.contains(only)) continue;
            Ctx t = new Ctx(this, ++n);
            long start = System.currentTimeMillis();
            String line;
            try {
                getLogger().info("[test] " + test.name);
                t.prepare();
                test.run.run(t);
                line = "PASS " + test.name;
            } catch (Throwable e) {
                getLogger().log(java.util.logging.Level.SEVERE, "[test] " + test.name + " failed", e);
                line = "FAIL " + test.name + ": " + (e instanceof AssertionError ? e.getMessage() : e);
            } finally {
                try {
                    t.cleanUp();
                } catch (Throwable e) {
                    getLogger().log(java.util.logging.Level.WARNING, "[test] cleaning up after " + test.name + " failed", e);
                }
            }
            line += " (" + (System.currentTimeMillis() - start) / 1000 + " s, " + t.ticks() + " ticks)";
            getLogger().info("[test] " + line);
            lines.add(line);
        }
        try {
            Files.write(Path.of("server-tests.txt"), lines);
        } catch (IOException e) {
            getLogger().severe("[test] couldn't write server-tests.txt: " + e);
        }
        Bukkit.getScheduler().runTask(this, Bukkit::shutdown);
    }
}
