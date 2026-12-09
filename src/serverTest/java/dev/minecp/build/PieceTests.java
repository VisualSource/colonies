package dev.minecp.build;

import dev.minecp.ColonyTests;
import dev.minecp.Ctx;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.Builder;
import org.bukkit.Material;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Blueprint entities (item frames, armour stands, paintings): pasted, and placed by the builder last (the mod's SPAWN stage), each for what it is made of. */
public final class PieceTests {
    private PieceTests() {}

    private static final int MINUTE = 20 * 60;
    // An original-style house with 2 armour stands, 3 paintings and an item frame.
    private static final String HOUSE = "original/decorations/housing/playermansion";

    private static List<Entity> placed(BuildOrder o) {
        return o.pieces.stream().flatMap(p -> p.found().stream()).toList();
    }

    /** Pastes the house turned and maybe mirrored: every piece where it goes, frames facing the turned way with their item, stands wearing their gear. */
    private static BuildOrder paste(Ctx t, int dx, StructureRotation turn, boolean mirror) {
        BuildOrder o = BuildOrder.create(HOUSE, t.at(dx, 0, 0).getLocation(), turn, mirror, null);
        check(o != null, "the house is in the data pack");
        equal(6, o.pieces.size(), "its entities: " + o.pieces.stream().map(p -> p.template().getType()).toList());
        o.paste();
        for (BuildOrder.Piece p : o.pieces) {
            String what = p.template().getType() + " at " + p.at() + " (" + turn + (mirror ? ", mirrored" : "") + ")";
            check(p.done(), "pasted: " + what + "; near: " + p.at().getWorld().getNearbyEntities(p.at(), 4, 4, 4, e -> e.getType() == p.template().getType())
                    .stream().map(e -> e.getLocation() + " " + e.getFacing()).toList());
            Entity e = p.found().iterator().next();
            if (p.facing(turn, mirror) != null) equal(p.facing(turn, mirror), e.getFacing(), "turned with the house: " + what);
            if (p.template() instanceof ItemFrame f) equal(f.getItem(), ((ItemFrame) e).getItem(), "the item in the frame");
            if (p.template() instanceof ArmorStand a) for (var slot : EquipmentSlot.values())
                if (a.canUseEquipmentSlot(slot)) equal(a.getEquipment().getItem(slot), ((ArmorStand) e).getEquipment().getItem(slot), "the stand's " + slot);
        }
        return o;
    }

    public static void pieces(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        BuildOrder pasted = t.sync(() -> {
            BuildOrder o = paste(t, 40, StructureRotation.CLOCKWISE_90, false);
            for (BuildOrder.Piece p : o.pieces) if (p.template() instanceof Painting)
                equal(List.of(new ItemStack(Material.PAINTING)), p.cost(), "a painting costs a painting");
            paste(t, 80, StructureRotation.COUNTERCLOCKWISE_90, true);
            return o;
        });
        t.ticks(200); // a hanging entity on the wrong block drops off when it next checks
        t.sync(() -> {
            for (BuildOrder.Piece p : pasted.pieces) check(p.done(), "still there: " + p.template().getType() + " at " + p.at());
            placed(pasted).forEach(Entity::remove);
            check(pasted.pieces.stream().noneMatch(BuildOrder.Piece::done), "taken away");
        });

        Hut hut = t.sync(() -> t.place(c, Hut.Type.BUILDER, 16, 0));
        t.await("a builder to be hired", MINUTE, () -> c.builders().stream().anyMatch(b -> c.worker(b) != null));
        Builder b = t.sync(() -> {
            Builder builder = c.builders().getFirst();
            builder.start(BuildOrder.create(HOUSE, t.at(40, 0, 0).getLocation(), StructureRotation.CLOCKWISE_90, false, null), null);
            return builder;
        });
        // a player keeps the hut's chest stocked with what the builder asks for: the frame, its item, the stands and their gear, the paintings
        t.await("the builder to finish", 10 * MINUTE, () -> b.order == null, () -> ColonyTests.supply(c, hut));
        t.sync(() -> {
            for (BuildOrder.Piece p : pasted.pieces) {
                check(p.done(), "the builder placed " + p.template().getType() + " at " + p.at());
                if (p.template() instanceof ItemFrame f && !f.getItem().isEmpty())
                    equal(new ItemStack(f.getItem().getType()), ((ItemFrame) p.found().iterator().next()).getItem(), "the frame holds what was paid: the plain item");
            }
        });
    }
}
