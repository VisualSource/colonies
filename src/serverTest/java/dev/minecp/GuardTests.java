package dev.minecp;

import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.Guard;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageType;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** Guards' research-given defences. */
final class GuardTests {
    private GuardTests() {}

    /** Shield Usage: a cavalry guard carrying a shield takes nothing from arrows or blasts, at a little hunger each (the mod's JobCavalry.ignoresDamage). */
    static void cavalryShield(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut stable = t.place(c, Hut.Type.STABLE, 16, 0);
            Guard g = new Guard(stable, c);
            Colonist w = new Colonist(UUID.randomUUID(), "Rider", 0, t.at(4, 0, 4).getLocation());
            check(g.reaching(10, DamageType.ARROW, null, w) > 0, "no research, no shield: an arrow hurts");
            YamlConfiguration research = new YamlConfiguration();
            research.set("combat|avoidance", -1); // Shield Usage, finished
            c.research.load(research);
            YamlConfiguration saved = new YamlConfiguration();
            saved.set("shield", java.util.Base64.getEncoder().encodeToString(new ItemStack(Material.SHIELD).serializeAsBytes()));
            g.load(saved, c);
            w.takeEffort();
            check(g.reaching(10, DamageType.ARROW, null, w) == 0, "an arrow does nothing");
            check(g.reaching(10, DamageType.EXPLOSION, null, w) == 0, "a blast does nothing");
            check(w.takeEffort() > 0, "each costs it a little hunger");
            check(g.reaching(10, DamageType.MOB_ATTACK, null, w) > 0, "a blow still hurts");
            return null;
        });
    }
}
