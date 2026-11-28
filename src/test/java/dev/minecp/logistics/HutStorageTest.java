package dev.minecp.logistics;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A hut's storage as one inventory: slots run through its parts in order, and adding fills the first part before the
 * next. Runs without a server: the parts are array-backed fakes, the items opaque tokens (a real ItemStack needs the
 * server's registries), each slot holding one, as a full stack would.
 */
class HutStorageTest {
    /** A token item: never looked into, only passed along and compared by identity. */
    private static ItemStack token() {
        try {
            var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (ItemStack) ((sun.misc.Unsafe) f.get(null)).allocateInstance(ItemStack.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** A chest of {@code size} slots: one token a slot; adding takes the first empty slot, removing the same token. */
    private static Inventory part(ItemStack[] slots) {
        return (Inventory) Proxy.newProxyInstance(Inventory.class.getClassLoader(), new Class<?>[]{Inventory.class}, (p, m, a) -> switch (m.getName()) {
            case "getSize" -> slots.length;
            case "getItem" -> slots[(int) a[0]];
            case "setItem" -> { slots[(int) a[0]] = (ItemStack) a[1]; yield null; }
            case "getContents" -> slots.clone();
            case "addItem" -> {
                HashMap<Integer, ItemStack> left = new HashMap<>();
                ItemStack[] items = (ItemStack[]) a[0];
                outer:
                for (int k = 0; k < items.length; k++) {
                    for (int i = 0; i < slots.length; i++) if (slots[i] == null) { slots[i] = items[k]; continue outer; }
                    left.put(k, items[k]);
                }
                yield left;
            }
            case "removeItem" -> {
                HashMap<Integer, ItemStack> left = new HashMap<>();
                ItemStack[] items = (ItemStack[]) a[0];
                outer:
                for (int k = 0; k < items.length; k++) {
                    for (int i = 0; i < slots.length; i++) if (slots[i] == items[k]) { slots[i] = null; continue outer; }
                    left.put(k, items[k]);
                }
                yield left;
            }
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    @Test
    void slotsRunThroughThePartsInOrder() {
        ItemStack[] chest = new ItemStack[27], rack = new ItemStack[27];
        HutStorage s = new HutStorage(List.of(part(chest), part(rack)));
        assertEquals(54, s.getSize());
        ItemStack a = token(), b = token();
        s.setItem(27, a);
        assertSame(a, rack[0], "slot 27 is the rack's first");
        s.setItem(26, b);
        assertSame(b, chest[26], "slot 26 is the chest's last");
        assertSame(a, s.getItem(27));
        ItemStack[] all = s.getContents();
        assertEquals(54, all.length);
        assertSame(b, all[26]);
        assertSame(a, all[27]);
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> s.getItem(54));
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> s.getItem(-1));
    }

    @Test
    void addingFillsTheHutChestFirst() {
        ItemStack[] chest = new ItemStack[2], rack = new ItemStack[2];
        HutStorage s = new HutStorage(List.of(part(chest), part(rack)));
        ItemStack a = token(), b = token(), c = token(), d = token(), e = token();
        assertTrue(s.addItem(a, b).isEmpty());
        assertSame(a, chest[0]);
        assertSame(b, chest[1]);
        assertNull(rack[0], "the rack waits until the chest is full");
        assertTrue(s.addItem(c).isEmpty());
        assertSame(c, rack[0], "then the rack takes what doesn't fit");
        var left = s.addItem(d, e);
        assertSame(d, rack[1]);
        assertEquals(1, left.size(), "with every part full the rest comes back");
        assertSame(e, left.get(1), "keyed by its place in the call, as Bukkit's addItem");
    }

    @Test
    void removingReachesEveryPart() {
        ItemStack[] chest = new ItemStack[2], rack = new ItemStack[2];
        HutStorage s = new HutStorage(List.of(part(chest), part(rack)));
        ItemStack inRack = token(), missing = token();
        rack[1] = inRack;
        var left = s.removeItem(inRack, missing);
        assertNull(rack[1], "taken from the rack");
        assertEquals(1, left.size());
        assertSame(missing, left.get(1), "what no part has comes back");
    }
}
