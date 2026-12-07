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
        assertTrue(kid.family.relatedTo(mum), "a parent, by name");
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
        assertArrayEquals(new String[]{"Cora Smith", "Bob Brown"}, first.family.parents);
        Family.born(second, a, b, List.of(a, b, first));
        assertEquals(Set.of(first.id), second.family.siblings, "the parents' children, once");
        assertEquals(Set.of(second.id), first.family.siblings, "and the older one knows the newborn");
        assertEquals(Set.of(first.id, second.id), a.family.children);
    }

    @Test
    void noParentsMeansNoLinks() {
        Colonist kid = citizen("Ivy Smith");
        Family.born(kid, null, null, List.of());
        assertArrayEquals(new String[]{"", ""}, kid.family.parents);
        assertTrue(kid.family.siblings.isEmpty());
    }
}
