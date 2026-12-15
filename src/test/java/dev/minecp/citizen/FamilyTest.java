package dev.minecp.citizen;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FamilyTest {
    private static Colonist citizen(String name) {
        return new Colonist(UUID.randomUUID(), name, 0, new Location(null, 0, 64, 0));
    }

    @Test
    void familyIsRelatedAndTheDeadAreForgotten() {
        Colonist mum = citizen("Cora Smith"), kid = citizen("Ivy Smith"), other = citizen("Nell Brown");
        Family.born(kid, mum, null, List.of(mum));
        assertTrue(mum.family.relatedTo(kid), "a child");
        assertTrue(kid.family.relatedTo(mum), "a parent");
        assertFalse(mum.family.relatedTo(other));
        mum.family.partner = other.id;
        assertTrue(mum.family.relatedTo(other), "a partner");
        mum.family.forget(other.id);
        mum.family.forget(kid.id);
        assertNull(mum.family.partner);
        assertFalse(mum.family.relatedTo(kid));
        assertTrue(kid.family.relatedTo(mum), "parents stay, as the mod's");
    }

    @Test
    void aBirthLinksParentsPartnersAndSiblings() {
        Colonist a = citizen("Cora Smith"), b = citizen("Bob Brown"), first = citizen("Ivy Smith"), second = citizen("Max Brown");
        Family.born(first, a, b, List.of(a, b));
        assertEquals(b.id, a.family.partner, "the parents become partners");
        assertEquals(a.id, b.family.partner);
        assertArrayEquals(new Family.Kin[]{Family.Kin.of(a), Family.Kin.of(b)}, first.family.parents);
        Family.born(second, a, b, List.of(a, b, first));
        assertEquals(Set.of(first.id), second.family.siblings, "the parents' children, once");
        assertEquals(Set.of(second.id), first.family.siblings, "and the older one knows the newborn");
        assertEquals(Set.of(first.id, second.id), a.family.children);
    }

    @Test
    void noParentsMeansNoLinks() {
        Colonist kid = citizen("Ivy Smith");
        Family.born(kid, null, null, List.of());
        assertArrayEquals(new Family.Kin[2], kid.family.parents);
        assertTrue(kid.family.siblings.isEmpty());
    }

    @Test
    void aNamesakeIsNoParent() {
        Colonist mum = citizen("Cora Smith"), kid = citizen("Ivy Smith"), namesake = citizen("Cora Smith");
        Family.born(kid, mum, null, List.of(mum));
        assertTrue(kid.family.relatedTo(mum));
        assertFalse(kid.family.relatedTo(namesake), "names repeat; parents go by id");
    }

    @Test
    void kinSavedAndLoaded() {
        Colonist mum = citizen("Cora Smith");
        assertEquals(Family.Kin.of(mum), Family.Kin.load(Family.Kin.of(mum).save()));
        Family.Kin unknown = new Family.Kin(null, "Cora Smith");
        assertEquals(unknown, Family.Kin.load(unknown.save()), "no id: \"? name\"");
        assertEquals(unknown, Family.Kin.load("Cora Smith"), "a 1.3.0 save's bare name");
        assertNull(Family.Kin.load(""), "no parent");
    }
}
