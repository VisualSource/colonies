package dev.minecp.colony;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Family;
import org.bukkit.Location;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Citizens go by id, not name: namesakes are told apart in families, mourning and graves. */
public final class FamilyTests {
    private FamilyTests() {}

    /**
     * A child's mother and her namesake both die and are mourned; the undertaker brings the mother back: she is the
     * child's mother and her partner's partner again, and only her namesake is still mourned.
     */
    public static void namesakes(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Location at = t.at(3, 0, 3).getLocation().toCenterLocation();
            Colonist kid = new Colonist(UUID.randomUUID(), "Ivy Smith", 1, at.clone());
            Colonist mum = new Colonist(UUID.randomUUID(), "Cora Smith", 2, at.clone());
            Colonist namesake = new Colonist(UUID.randomUUID(), "Cora Smith", 3, at.clone());
            Colonist dad = new Colonist(UUID.randomUUID(), "Bram Smith", 4, at.clone());
            c.colonists.addAll(List.of(kid, mum, namesake, dad));
            Family.born(kid, mum, dad, c.colonists);
            kid.family.siblings.add(namesake.id); // so it mourns her too

            c.health.kill(mum);
            c.health.kill(namesake);
            equal(List.of(Family.Kin.of(mum), Family.Kin.of(namesake)), kid.mourns, "both mourned, by id");

            Grave hers = c.graves.stream().filter(g -> mum.id.equals(g.who)).findFirst().orElse(null);
            check(hers != null, "her grave knows whose it is");
            c.revive(hers);
            Colonist back = c.colonists.stream().filter(x -> x.id.equals(mum.id)).findFirst().orElse(null);
            check(back != null, "brought back under her own id");
            check(kid.family.relatedTo(back), "her child's mother again");
            equal(back.id, dad.family.partner, "her partner, unpaired since, takes her back");
            equal(dad.id, back.family.partner, "and she him");
            equal(List.of(Family.Kin.of(namesake)), kid.mourns, "only the namesake still mourned");
            return null;
        });
    }
}
