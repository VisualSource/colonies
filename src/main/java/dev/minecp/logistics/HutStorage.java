package dev.minecp.logistics;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.HumanEntity;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;

/**
 * A hut's storage as one inventory: its hut chest, then the storage racks inside its building (the mod's building
 * containers: its hut block's item handler spans them all). Slots run through the parts in order; adding fills the hut
 * chest first, then each rack. Not for players to open: it is a view over real chests.
 */
public final class HutStorage implements Inventory {
    private final List<Inventory> parts;
    private final int size;

    public HutStorage(List<Inventory> parts) {
        this.parts = List.copyOf(parts);
        int n = 0;
        for (Inventory p : this.parts) n += p.getSize();
        size = n;
    }

    /** The part and its slot for slot {@code i}; throws as an inventory does for a slot out of range. */
    private Object[] at(int i) {
        if (i < 0 || i >= size) throw new ArrayIndexOutOfBoundsException(i);
        for (Inventory p : parts) {
            if (i < p.getSize()) return new Object[]{p, i};
            i -= p.getSize();
        }
        throw new ArrayIndexOutOfBoundsException(i);
    }

    @Override public int getSize() { return size; }
    @Override public int getMaxStackSize() { return parts.isEmpty() ? 64 : parts.getFirst().getMaxStackSize(); }
    @Override public void setMaxStackSize(int n) { parts.forEach(p -> p.setMaxStackSize(n)); }

    @Override public ItemStack getItem(int i) { Object[] a = at(i); return ((Inventory) a[0]).getItem((int) a[1]); }
    @Override public void setItem(int i, ItemStack item) { Object[] a = at(i); ((Inventory) a[0]).setItem((int) a[1], item); }

    @Override
    public @NotNull HashMap<Integer, ItemStack> addItem(@NotNull ItemStack... items) {
        HashMap<Integer, ItemStack> left = new HashMap<>();
        for (int k = 0; k < items.length; k++) {
            ItemStack rest = items[k];
            for (Inventory p : parts) {
                if (rest == null) break;
                rest = p.addItem(rest).get(0);
            }
            if (rest != null) left.put(k, rest);
        }
        return left;
    }

    @Override
    public @NotNull HashMap<Integer, ItemStack> removeItem(@NotNull ItemStack... items) {
        return remove(items, false);
    }

    @Override
    public @NotNull HashMap<Integer, ItemStack> removeItemAnySlot(@NotNull ItemStack... items) {
        return remove(items, true);
    }

    private HashMap<Integer, ItemStack> remove(ItemStack[] items, boolean anySlot) {
        HashMap<Integer, ItemStack> left = new HashMap<>();
        for (int k = 0; k < items.length; k++) {
            ItemStack rest = items[k];
            for (Inventory p : parts) {
                if (rest == null) break;
                rest = (anySlot ? p.removeItemAnySlot(rest) : p.removeItem(rest)).get(0);
            }
            if (rest != null) left.put(k, rest);
        }
        return left;
    }

    @Override
    public ItemStack @NotNull [] getContents() {
        List<ItemStack> all = new ArrayList<>(size);
        for (Inventory p : parts) all.addAll(Arrays.asList(p.getContents()));
        return all.toArray(ItemStack[]::new);
    }

    @Override
    public void setContents(ItemStack @NotNull [] items) {
        if (items.length > size) throw new IllegalArgumentException("Invalid inventory size (" + items.length + "); expected " + size + " or less");
        for (int i = 0; i < size; i++) setItem(i, i < items.length ? items[i] : null);
    }

    @Override public ItemStack @NotNull [] getStorageContents() { return getContents(); }
    @Override public void setStorageContents(ItemStack @NotNull [] items) { setContents(items); }

    private int count(Material m) {
        int n = 0;
        for (ItemStack i : getContents()) if (i != null && i.getType() == m) n += i.getAmount();
        return n;
    }

    private int count(ItemStack item) {
        int n = 0;
        for (ItemStack i : getContents()) if (i != null && i.isSimilar(item)) n += i.getAmount();
        return n;
    }

    @Override public boolean contains(@NotNull Material m) { return count(m) > 0; }
    @Override public boolean contains(ItemStack item) {
        if (item == null) return false;
        for (ItemStack i : getContents()) if (item.equals(i)) return true;
        return false;
    }
    @Override public boolean contains(@NotNull Material m, int amount) { return amount <= 0 || count(m) >= amount; }
    @Override public boolean contains(ItemStack item, int amount) {
        if (item == null) return false;
        if (amount <= 0) return true;
        int n = 0;
        for (ItemStack i : getContents()) if (item.equals(i) && ++n >= amount) return true;
        return false;
    }
    @Override public boolean containsAtLeast(ItemStack item, int amount) { return item != null && (amount <= 0 || count(item) >= amount); }

    @Override
    public @NotNull HashMap<Integer, ? extends ItemStack> all(@NotNull Material m) {
        HashMap<Integer, ItemStack> out = new HashMap<>();
        ItemStack[] c = getContents();
        for (int i = 0; i < c.length; i++) if (c[i] != null && c[i].getType() == m) out.put(i, c[i]);
        return out;
    }

    @Override
    public @NotNull HashMap<Integer, ? extends ItemStack> all(ItemStack item) {
        HashMap<Integer, ItemStack> out = new HashMap<>();
        if (item == null) return out;
        ItemStack[] c = getContents();
        for (int i = 0; i < c.length; i++) if (item.equals(c[i])) out.put(i, c[i]);
        return out;
    }

    @Override public int first(@NotNull Material m) {
        ItemStack[] c = getContents();
        for (int i = 0; i < c.length; i++) if (c[i] != null && c[i].getType() == m) return i;
        return -1;
    }
    @Override public int first(@NotNull ItemStack item) {
        ItemStack[] c = getContents();
        for (int i = 0; i < c.length; i++) if (item.equals(c[i])) return i;
        return -1;
    }
    @Override public int firstEmpty() {
        ItemStack[] c = getContents();
        for (int i = 0; i < c.length; i++) if (c[i] == null || c[i].isEmpty()) return i;
        return -1;
    }
    @Override public boolean isEmpty() {
        for (Inventory p : parts) if (!p.isEmpty()) return false;
        return true;
    }

    @Override public void remove(@NotNull Material m) { parts.forEach(p -> p.remove(m)); }
    @Override public void remove(@NotNull ItemStack item) { parts.forEach(p -> p.remove(item)); }
    @Override public void clear(int i) { setItem(i, null); }
    @Override public void clear() { parts.forEach(Inventory::clear); }
    @Override public int close() { int n = 0; for (Inventory p : parts) n += p.close(); return n; }

    @Override public @NotNull List<HumanEntity> getViewers() {
        List<HumanEntity> out = new ArrayList<>();
        for (Inventory p : parts) for (HumanEntity h : p.getViewers()) if (!out.contains(h)) out.add(h);
        return out;
    }
    @Override public @NotNull InventoryType getType() { return InventoryType.CHEST; }
    @Override public InventoryHolder getHolder() { return parts.isEmpty() ? null : parts.getFirst().getHolder(); }
    @Override public InventoryHolder getHolder(boolean useSnapshot) { return parts.isEmpty() ? null : parts.getFirst().getHolder(useSnapshot); }
    @Override public Location getLocation() { return parts.isEmpty() ? null : parts.getFirst().getLocation(); }

    @Override public @NotNull ListIterator<ItemStack> iterator() { return iterator(0); }

    @Override
    public @NotNull ListIterator<ItemStack> iterator(int index) {
        int start = index < 0 ? size + index + 1 : index; // as CraftBukkit's: a negative index counts from the end
        return new ListIterator<>() {
            int next = start, last = -1;
            @Override public boolean hasNext() { return next < size; }
            @Override public ItemStack next() { if (!hasNext()) throw new NoSuchElementException(); last = next; return getItem(next++); }
            @Override public boolean hasPrevious() { return next > 0; }
            @Override public ItemStack previous() { if (!hasPrevious()) throw new NoSuchElementException(); last = --next; return getItem(next); }
            @Override public int nextIndex() { return next; }
            @Override public int previousIndex() { return next - 1; }
            @Override public void set(ItemStack item) { if (last < 0) throw new IllegalStateException(); setItem(last, item); }
            @Override public void remove() { throw new UnsupportedOperationException("Can't change the size of an inventory!"); }
            @Override public void add(ItemStack item) { throw new UnsupportedOperationException("Can't change the size of an inventory!"); }
        };
    }
}
