package dev.minecp.build;

import dev.minecp.colony.Flag;
import dev.minecp.citizen.Colonist;
import dev.minecp.job.Tool;
import dev.minecp.logistics.Rack;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.util.BlockVector;

import org.bukkit.block.TileState;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import org.bukkit.persistence.PersistentDataType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A structure (saved with a vanilla structure block) to be built block by block at a position.
 * Structure voids are left alone; barriers mean "fill with dirt unless already solid" (foundations).
 * Progress is not stored: steps whose block is already right are skipped, so a reloaded order resumes by itself.
 */
public final class BuildOrder {
    /**
     * {@code fill}: a filler spot (barrier in the structure) that is only filled with dirt when not already solid.
     * {@code rack}: a chest standing in for the mod's storage rack, tagged with {@link #RACK_MARKER} when placed.
     * {@code flag}: a colony banner, tagged with {@link Flag#KEY} when placed.
     * {@code look}: the structure's banner or sign, whose patterns or text {@link #decorate} copies; else null.
     */
    public record Step(Block block, BlockData data, boolean fill, boolean rack, boolean flag, org.bukkit.block.BlockState look) {
        public Step(Block block, BlockData data, boolean fill, boolean rack, boolean flag) {
            this(block, data, fill, rack, flag, null);
        }

        /** Once placed: the banner's patterns or the sign's text from the structure, which its block data doesn't carry. */
        public void decorate() {
            if (look instanceof org.bukkit.block.Banner from && block.getState(false) instanceof org.bukkit.block.Banner to) {
                to.setPatterns(from.getPatterns());
                to.update(true, false);
            } else if (look instanceof org.bukkit.block.Sign from && block.getState(false) instanceof org.bukkit.block.Sign to) {
                for (var side : org.bukkit.block.sign.Side.values()) {
                    var a = from.getSide(side);
                    var b = to.getSide(side);
                    for (int i = 0; i < 4; i++) b.line(i, a.line(i));
                    b.setColor(a.getColor());
                    b.setGlowingText(a.isGlowingText());
                }
                to.setWaxed(from.isWaxed());
                to.update(true, false);
            }
        }

        public boolean isClear() { return data.getMaterial().isAir(); }
        /** One snow layer is left where air goes, as the mod's builder (its builder_can_replace tag: what vanilla replaces when placing). */
        private static boolean thinSnow(Block b) {
            return b.getBlockData() instanceof org.bukkit.block.data.type.Snow snow && snow.getLayers() == 1;
        }
        public boolean done() {
            if (fill) return block.getType().isSolid();
            // Compare type only: neighbour updates change states like fence connections after placing.
            return isClear() ? block.isEmpty() || thinSnow(block) : block.getType() == data.getMaterial() && (!flag || Flag.is(block)); // a plain banner is another block in the mod
        }
        /** The tool that turns the block already there into this one in place (shovel: path, hoe: farmland), or null. */
        public Tool convertWith() {
            Material want = data.getMaterial(), have = block.getType();
            if (want == Material.DIRT_PATH && FLATTENS.contains(have)) return Tool.SHOVEL;
            if (want == Material.FARMLAND && TILLS.contains(have)) return Tool.HOE;
            return null;
        }
        /** The item this step uses up as an item (a Storage Rack for rack spots, a Colony Banner for flags), or null if it is free. */
        public ItemStack item() {
            Material m = cost();
            return m == null ? null : rack ? Rack.item() : flag ? Flag.item() : new ItemStack(m);
        }
        /** The item this step uses up, or null if it is free. */
        public Material cost() {
            if (isClear()) return null;
            // A fluid costs its bucket and the empty bucket comes back (Structurize's item for a fluid block, used "bucket-aware" by the mod's builder).
            if (data.getMaterial() == Material.WATER) return Material.WATER_BUCKET;
            if (data.getMaterial() == Material.LAVA) return Material.LAVA_BUCKET;
            if (convertWith() != null) return null;
            // Players can't get path or farmland items without Silk Touch: lay dirt, flattened or tilled as it goes down.
            if (data.getMaterial() == Material.DIRT_PATH || data.getMaterial() == Material.FARMLAND) return Material.DIRT;
            if (twoTall(data) && ((Bisected) data).getHalf() == Bisected.Half.TOP) return null; // paid by the bottom half
            if (data instanceof Bed b && b.getPart() == Bed.Part.HEAD) return null;
            Material m = data.getPlacementMaterial();
            return m.isItem() && !m.isAir() ? m : null;
        }
    }

    /** What a shovel flattens into a path and a hoe tills into farmland, as in vanilla. */
    private static final Set<Material> FLATTENS = EnumSet.of(Material.GRASS_BLOCK, Material.DIRT, Material.PODZOL,
            Material.COARSE_DIRT, Material.MYCELIUM, Material.ROOTED_DIRT);
    private static final Set<Material> TILLS = EnumSet.of(Material.GRASS_BLOCK, Material.DIRT, Material.DIRT_PATH);

    public final String structure;
    public final Location origin;
    public final StructureRotation rotation;
    public final boolean mirror; // mirrored front to back (x flipped) before turning, as the mod's build tool mirrors
    public final List<Step> steps;
    private int cursor = 0;

    /**
     * A blueprint entity (item frame, armour stand, painting, minecart): the builder places these last, as the mod's
     * SPAWN stage. {@code template} is the structure's copy (its location relative to the structure); {@code at} where
     * it goes.
     */
    public record Piece(org.bukkit.entity.Entity template, Location at) {
        private static final List<org.bukkit.inventory.EquipmentSlot> GEAR = List.of(org.bukkit.inventory.EquipmentSlot.HEAD, org.bukkit.inventory.EquipmentSlot.CHEST,
                org.bukkit.inventory.EquipmentSlot.LEGS, org.bukkit.inventory.EquipmentSlot.FEET, org.bukkit.inventory.EquipmentSlot.HAND, org.bukkit.inventory.EquipmentSlot.OFF_HAND);

        /**
         * An item as the builder pays for it, and so as it places it: a potion with its contents (a water bottle isn't
         * any bottle); anything else plain, so an enchanted helmet or a filled map isn't had for a plain one.
         */
        private static ItemStack paid(ItemStack i) {
            return i.getType() == Material.POTION ? i.asOne() : new ItemStack(i.getType());
        }

        /**
         * What placing it uses up (the mod's getListOfStackForEntity): a frame and the item in it; an armour stand and
         * what it wears and holds; anything else its pick item (a painting, a chest minecart...), the mod's branch for
         * those that it switched off for a Forge problem a plugin doesn't have.
         */
        public List<ItemStack> cost() {
            List<ItemStack> out = new ArrayList<>();
            if (template instanceof org.bukkit.entity.ItemFrame f) {
                out.add(new ItemStack(Material.ITEM_FRAME)); // the mod's: a plain frame for a glow frame too
                if (!f.getItem().isEmpty()) out.add(paid(f.getItem()));
            } else if (template instanceof org.bukkit.entity.ArmorStand a) {
                out.add(new ItemStack(Material.ARMOR_STAND));
                for (var slot : GEAR) if (!a.getEquipment().getItem(slot).isEmpty()) out.add(paid(a.getEquipment().getItem(slot)));
            } else if (!(template instanceof org.bukkit.entity.Mob)) {
                ItemStack pick = template.getPickItemStack();
                if (!pick.isEmpty()) out.add(new ItemStack(pick.getType())); // any painting will do, not only its picture
            }
            return out;
        }

        /** Those of its kind at its spot: within half a block (ours; the mod's Structurize checks the spot's entities). */
        public java.util.Collection<org.bukkit.entity.Entity> found() {
            return at.getWorld().getNearbyEntities(at, 0.5, 0.5, 0.5, e -> e.getType() == template.getType());
        }

        /** One like it is there already. */
        public boolean done() {
            return !found().isEmpty();
        }

        /**
         * Spawns a copy where it goes, like a summon, turned and mirrored with the building as vanilla's structure
         * placement turns entities: mirroring flips east and west, each quarter turn is 90 degrees clockwise. Paid for
         * (the builder's), its frame item and gear are what was paid ({@link #paid}); else the blueprint's.
         */
        public org.bukkit.entity.Entity spawn(StructureRotation rotation, boolean mirror, boolean paidFor) {
            Location to = at.clone();
            float yaw = template.getLocation().getYaw();
            to.setYaw((mirror ? -yaw : yaw) + 90 * rotation.ordinal()); // NONE, CLOCKWISE_90, CLOCKWISE_180, COUNTERCLOCKWISE_90: 0 to 3 quarter turns
            to.setPitch(template.getLocation().getPitch());
            var e = template.copy(to);
            // The copy keeps neither a hanging entity's facing (it comes out facing south) nor a frame's item: both set here, and the gear too.
            if (template instanceof org.bukkit.entity.Hanging was && e instanceof org.bukkit.entity.Hanging made)
                made.setFacingDirection(turn(was.getFacing(), rotation, mirror), true);
            if (template instanceof org.bukkit.entity.ItemFrame was && e instanceof org.bukkit.entity.ItemFrame made) {
                made.setItem(paidFor && !was.getItem().isEmpty() ? paid(was.getItem()) : was.getItem(), false);
                made.setRotation(was.getRotation());
            }
            if (template instanceof org.bukkit.entity.ArmorStand was && e instanceof org.bukkit.entity.ArmorStand made)
                for (var slot : GEAR) {
                    ItemStack i = was.getEquipment().getItem(slot);
                    made.getEquipment().setItem(slot, paidFor && !i.isEmpty() ? paid(i) : i);
                }
            return e;
        }

        private static org.bukkit.block.BlockFace turn(org.bukkit.block.BlockFace f, StructureRotation rotation, boolean mirror) {
            if (mirror && (f == org.bukkit.block.BlockFace.EAST || f == org.bukkit.block.BlockFace.WEST)) f = f.getOppositeFace();
            List<org.bukkit.block.BlockFace> round = List.of(org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.WEST);
            int i = round.indexOf(f);
            return i < 0 ? f : round.get((i + rotation.ordinal()) % 4); // up and down stay
        }

        /** Its facing once turned with the building (hanging entities). */
        public org.bukkit.block.BlockFace facing(StructureRotation rotation, boolean mirror) {
            return template instanceof org.bukkit.entity.Hanging h ? turn(h.getFacing(), rotation, mirror) : null;
        }
    }

    public final List<Piece> pieces = new ArrayList<>();
    // shortcut: not saved, so after a restart a piece that couldn't stay (its wall gone) is paid for and tried again; save it with the order if that shows up
    private int pieceCursor = 0;

    /** The next blueprint entity to place once every block is done, or null. Each is tried once (ours: the mod's builder moves on too). */
    public Piece nextPiece() {
        while (pieceCursor < pieces.size() && pieces.get(pieceCursor).done()) pieceCursor++;
        return pieceCursor < pieces.size() ? pieces.get(pieceCursor) : null;
    }

    /** The current piece is placed, or tried: moves on to the next. */
    public void skipPiece() {
        pieceCursor++;
    }

    /** Tag on the chest that marks a structure's hut block, written by tools/convert_blueprints.py. */
    static final NamespacedKey HUT_MARKER = NamespacedKey.fromString("minecp:hut");
    private final Map<Block, Step> byBlock = new HashMap<>();
    /** Tag on other buildings' hut blocks inside a structure (a barracks' towers), with the mod's id: "barrackstower". */
    static final NamespacedKey SUBHUT_MARKER = NamespacedKey.fromString("minecp:subhut");
    /** Where the structure has other buildings' hut blocks, and which (their mod ids). */
    public final Map<Block, String> subHuts = new java.util.LinkedHashMap<>();
    /** Tag on the chests that stand in for the mod's storage racks (written by the converter), for a custom model later. */
    public static final NamespacedKey RACK_MARKER = NamespacedKey.fromString("minecp:rack");


    private BuildOrder(String structure, Location origin, StructureRotation rotation, boolean mirror, List<Step> steps) {
        this.structure = structure;
        this.origin = origin;
        this.rotation = rotation;
        this.mirror = mirror;
        this.steps = steps;
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE, y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        for (Step s : steps) {
            byBlock.put(s.block, s);
            x0 = Math.min(x0, s.block.getX()); x1 = Math.max(x1, s.block.getX());
            z0 = Math.min(z0, s.block.getZ()); z1 = Math.max(z1, s.block.getZ());
            y0 = Math.min(y0, s.block.getY()); y1 = Math.max(y1, s.block.getY());
        }
        minX = x0; maxX = x1; minZ = z0; maxZ = z1;
        minY = y0; maxY = y1;
    }

    public final int minX, maxX, minZ, maxZ; // the structure's footprint
    final int minY, maxY; // and its height (footprint() gives both)

    /** Ground spots in a ring 1-2 blocks outside the footprint, where a builder stands to work (like the mod's builders). */
    public List<Block> groundAround() {
        var world = origin.getWorld();
        List<Block> spots = new ArrayList<>();
        for (int x = minX - 2; x <= maxX + 2; x++) for (int z = minZ - 2; z <= maxZ + 2; z++) {
            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) continue;
            Block b = world.getHighestBlockAt(x, z, org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES).getRelative(BlockFace.UP);
            if (Colonist.canStandIn(b)) spots.add(b);
        }
        return spots;
    }

    /** Whether {@code b} is inside the structure's box grown by {@code grow} each way. */
    public boolean around(Block b, int grow) {
        return b.getWorld().equals(origin.getWorld())
                && b.getX() >= minX - grow && b.getX() <= maxX + grow
                && b.getY() >= minY - grow && b.getY() <= maxY + grow
                && b.getZ() >= minZ - grow && b.getZ() <= maxZ + grow;
    }

    /** The other half of a door, tall plant or bed, which should be placed together with this one. */
    public Step partner(Step step) {
        if (step.data instanceof Bed bed)
            return byBlock.get(step.block.getRelative(bed.getPart() == Bed.Part.FOOT ? bed.getFacing() : bed.getFacing().getOppositeFace()));
        if (twoTall(step.data))
            return byBlock.get(step.block.getRelative(((Bisected) step.data).getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN));
        return null;
    }

    /** Doors and tall plants. Stairs and trapdoors are also Bisected, but each half is a whole block. */
    private static boolean twoTall(BlockData data) {
        return data instanceof Bisected && !(data instanceof Stairs) && !(data instanceof TrapDoor);
    }

    /**
     * @param origin where the structure's corner goes
     * @param hut if the structure has a hut marker (the converter tags MineColonies hut blocks), else a decoration
     *            controller, the structure is moved so that lands on this block instead of using {@code origin}; null
     *            to always use origin
     * @param rotation null (with a hut): turned so the marker faces the way the hut block faces (a hut placed by hand)
     * @return null if no structure has that name.
     */
    public static BuildOrder create(String structure, Location origin, StructureRotation rotation, Block hut) {
        return create(structure, origin, rotation, false, hut);
    }

    public static BuildOrder create(String structure, Location origin, StructureRotation rotation, boolean mirror, Block hut) {
        var s = load(structure);
        if (s == null || s.getPalettes().isEmpty()) return null;
        var blocks = s.getPalettes().getFirst().getBlocks();
        Block base = origin.getBlock();
        var entities = s.getEntities(); // new ones each call
        var controller = entities.stream().filter(e -> e.getScoreboardTags().contains(CONTROLLER_TAG)).findFirst().orElse(null);
        // where {@code hut} lands: its decoration controller, else (a quarry's shaft, no hut block) its primary offset's anchor
        var anchor = controller != null ? controller : entities.stream().filter(e -> e.getScoreboardTags().contains(ANCHOR_TAG)).findFirst().orElse(null);
        if (hut != null && anchor != null) {
            if (rotation == null) rotation = StructureRotation.NONE;
            BlockVector at = transform(anchor.getLocation().getBlockX(), anchor.getLocation().getBlockY(), anchor.getLocation().getBlockZ(), rotation, mirror);
            base = hut.getRelative(-at.getBlockX(), -at.getBlockY(), -at.getBlockZ());
        } else if (hut != null) for (var state : blocks) {
            if (state instanceof TileState ts && ts.getPersistentDataContainer().has(HUT_MARKER)) {
                if (rotation == null && state.getBlockData() instanceof Directional marker && hut.getBlockData() instanceof Directional placed)
                    for (StructureRotation r : StructureRotation.values()) {
                        var turned = (Directional) marker.clone();
                        turned.rotate(r);
                        if (turned.getFacing() == placed.getFacing()) { rotation = r; break; }
                    }
                if (rotation == null) rotation = StructureRotation.NONE;
                BlockVector at = transform(state.getX(), state.getY(), state.getZ(), rotation, mirror);
                base = hut.getRelative(-at.getBlockX(), -at.getBlockY(), -at.getBlockZ());
                break;
            }
        }
        if (rotation == null) rotation = StructureRotation.NONE;
        List<Step> clears = new ArrayList<>(), places = new ArrayList<>();
        Map<Block, String> subHuts = new java.util.LinkedHashMap<>();
        for (var state : blocks) {
            BlockVector at = transform(state.getX(), state.getY(), state.getZ(), rotation, mirror);
            BlockData data = state.getBlockData().clone();
            if (mirror) data.mirror(Mirror.FRONT_BACK);
            data.rotate(rotation);
            Block block = base.getRelative(at.getBlockX(), at.getBlockY(), at.getBlockZ());
            var world = block.getWorld();
            if (block.getY() < world.getMinHeight() || block.getY() >= world.getMaxHeight()) continue; // can't build there
            boolean fill = data.getMaterial() == Material.BARRIER;
            boolean rack = state instanceof TileState ts && ts.getPersistentDataContainer().has(RACK_MARKER);
            boolean flag = state instanceof TileState ts && ts.getPersistentDataContainer().has(Flag.KEY);
            if (state instanceof TileState ts && ts.getPersistentDataContainer().has(SUBHUT_MARKER, PersistentDataType.STRING))
                subHuts.put(block, ts.getPersistentDataContainer().get(SUBHUT_MARKER, PersistentDataType.STRING));
            var look = state instanceof org.bukkit.block.Banner && !flag || state instanceof org.bukkit.block.Sign ? state : null;
            Step step = new Step(block, fill ? Material.DIRT.createBlockData() : data, fill, rack, flag, look);
            (step.isClear() ? clears : places).add(step);
        }
        GraveSpot controls = null;
        if (controller != null) {
            var l = controller.getLocation();
            BlockVector at = transform(l.getBlockX(), l.getBlockY(), l.getBlockZ(), rotation, mirror);
            Block block = base.getRelative(at.getBlockX(), at.getBlockY(), at.getBlockZ());
            if (block.getY() >= block.getWorld().getMinHeight() && block.getY() < block.getWorld().getMaxHeight()) { // else none
                controls = new GraveSpot(block, facing(controller.getScoreboardTags(), rotation, mirror));
                clears.add(new Step(block, Material.AIR.createBlockData(), false, false, false)); // room for it
            }
        }
        clears.sort(Comparator.comparingInt((Step st) -> -st.block.getY())); // top down
        // Bottom up, and blocks that hang on others (torches, doors, carpets) after the solid ones.
        places.sort(Comparator.comparing((Step st) -> !st.data.getMaterial().isSolid()).thenComparingInt(st -> st.block.getY()));
        clears.addAll(places);
        BuildOrder order = new BuildOrder(structure, base.getLocation(), rotation, mirror, clears);
        order.subHuts.putAll(subHuts);
        order.controller = controls;
        for (var e : entities) { // marker entities the converter put on MineColonies' scarecrows and named graves
            var tags = e.getScoreboardTags();
            String spot = tags.stream().filter(t -> t.startsWith(WORK_SPOT_TAG)).findFirst().orElse(null);
            if (tags.contains(LEISURE_TAG)) { order.leisure = true; continue; }
            String stand = tags.stream().filter(t -> t.startsWith(SPOT_TAG)).findFirst().orElse(null);
            String gate = tags.stream().filter(t -> t.startsWith(GATE_TAG)).findFirst().orElse(null);
            List<String> plantField = tags.stream().filter(t -> t.startsWith(PLANT_FIELD_TAG)).map(t -> t.substring(PLANT_FIELD_TAG.length())).sorted().toList();
            if (tags.stream().noneMatch(t -> t.startsWith("minecp_"))) { // not a marker: an item frame, armour stand, painting or minecart
                var l = e.getLocation(); // relative to the structure's corner
                double x = mirror ? 1 - l.getX() : l.getX(), z = l.getZ(); // vanilla's StructureTemplate.transform, about the corner
                double[] turned = switch (rotation) {
                    case NONE -> new double[]{x, z};
                    case CLOCKWISE_90 -> new double[]{1 - z, x};
                    case CLOCKWISE_180 -> new double[]{1 - x, 1 - z};
                    case COUNTERCLOCKWISE_90 -> new double[]{z, 1 - x};
                };
                Location at = base.getLocation().add(turned[0], l.getY(), turned[1]);
                at.setYaw(l.getYaw());
                at.setPitch(l.getPitch());
                if (at.getY() >= base.getWorld().getMinHeight() && at.getY() < base.getWorld().getMaxHeight()) order.pieces.add(new Piece(e, at));
                continue;
            }
            if (gate == null && plantField.isEmpty() && !tags.contains(FIELD_TAG) && !tags.contains(GRAVE_TAG) && !tags.contains(SIT_TAG) && !tags.contains(WAYPOINT_TAG) && spot == null && stand == null) continue;
            var l = e.getLocation(); // relative to the structure's corner
            BlockVector at = transform(l.getBlockX(), l.getBlockY(), l.getBlockZ(), rotation, mirror);
            Block block = base.getRelative(at.getBlockX(), at.getBlockY(), at.getBlockZ());
            if (tags.contains(FIELD_TAG)) { order.fields.add(block); continue; }
            if (!plantField.isEmpty()) { order.plantFields.put(block, plantField); continue; }
            if (gate != null) { order.gates.put(block, gate.substring(GATE_TAG.length())); continue; }
            if (tags.contains(WAYPOINT_TAG)) { order.waypoints.add(block); continue; }
            if (stand != null) order.spots.computeIfAbsent(stand.substring(SPOT_TAG.length()), k -> new ArrayList<>()).add(block);
            if (tags.contains(SIT_TAG)) { order.seats.add(block); continue; }
            if (stand != null) continue;
            if (spot != null) { order.workSpots.put(block, spot.substring(WORK_SPOT_TAG.length())); continue; }
            order.graves.add(new GraveSpot(block, facing(tags, rotation, mirror)));
        }
        return order;
    }

    /** A marker's facing (its minecp_facing_ tag), turned with the building. */
    private static BlockFace facing(Set<String> tags, StructureRotation rotation, boolean mirror) {
        var sign = (Directional) Material.OAK_WALL_SIGN.createBlockData();
        for (String t : tags) if (t.startsWith("minecp_facing_"))
            try { sign.setFacing(BlockFace.valueOf(t.substring(14).toUpperCase())); } catch (IllegalArgumentException ignored) {}
        if (mirror) sign.mirror(Mirror.FRONT_BACK);
        sign.rotate(rotation);
        return sign.getFacing();
    }

    /**
     * Taking the building down (the mod's removal work order): clearing every block that is still the structure's own,
     * top down. Foundation filler and anything else that stands there now stays.
     */
    public BuildOrder removal() {
        List<Step> clears = new ArrayList<>();
        for (Step s : steps)
            if (!s.isClear() && !s.fill && s.block.getType() == s.data.getMaterial())
                clears.add(new Step(s.block, Material.AIR.createBlockData(), false, false, false));
        clears.sort(Comparator.comparingInt((Step st) -> -st.block.getY()));
        return new BuildOrder(structure, origin, rotation, mirror, clears);
    }

    /** Tag of the marker entities on a structure's field blocks, written by tools/convert_blueprints.py. */
    static final String FIELD_TAG = "minecp_field";
    /** Where the structure has a field block (a MineColonies scarecrow), to register as a field once built. */
    public final List<Block> fields = new ArrayList<>();
    /** Tag prefix of the marker on a plantation field block, + each of the mod's field tags its blueprint has ("sugar_field"). */
    static final String PLANT_FIELD_TAG = "minecp_plantfield_";
    /** Where the structure has a plantation field block, with its field tags, to register as fields once built. */
    public final Map<Block, List<String>> plantFields = new java.util.LinkedHashMap<>();
    /** Tag of the marker entities on a structure's waypoints (the mod's waypoint blocks, built as air). */
    static final String WAYPOINT_TAG = "minecp_waypoint";
    /** Tag prefix of the markers on a blueprint's gate blocks, + IRON or WOOD (Gates.Kind). */
    static final String GATE_TAG = "minecp_gate_";
    /** Where the structure has gate blocks, and their kind: registered once built, so they open together. */
    public final Map<Block, String> gates = new java.util.LinkedHashMap<>();
    /** Where the structure has a waypoint, for the colony to record once built. */
    public final List<Block> waypoints = new ArrayList<>();
    /** Tag of the marker the converter puts on a blueprint the mod tags "leisure": a place citizens spend free time. */
    static final String LEISURE_TAG = "minecp_leisure";
    /** Whether the build is a leisure site (its decoration controller becomes one once built). */
    public boolean leisure;
    /** Tag of the marker entities on a graveyard's burial spots (MineColonies' named graves), with minecp_facing_<facing>. */
    static final String GRAVE_TAG = "minecp_grave";
    /** Tag of the marker entity on a build's decoration controller, with minecp_facing_<the way its sign faces>. */
    static final String CONTROLLER_TAG = "minecp_controller";
    /** Tag of the marker at a hutless blueprint's primary offset (a quarry's shaft), which {@code hut} lands on. */
    static final String ANCHOR_TAG = "minecp_anchor";
    /** Where its decoration controller goes, or null (DecorationController). */
    public GraveSpot controller;
    /** A graveyard's burial spot (or a decoration controller's) and the way its grave faces. */
    public record GraveSpot(Block block, org.bukkit.block.BlockFace facing) {}
    /** Where the structure has a burial spot. */
    public final List<GraveSpot> graves = new ArrayList<>();

    /**
     * Places it at once with vanilla's structure placement, block entities and their contents included (the mod's
     * instant placement of its supplies); foundation filler becomes dirt where the ground wasn't solid, and keeps the
     * ground where it was.
     */
    public void paste() {
        java.util.Map<Block, BlockData> ground = new java.util.HashMap<>();
        for (Step s : steps) if (s.fill && s.block.getType().isSolid()) ground.put(s.block, s.block.getBlockData());
        var template = load(structure);
        if (template == null) return;
        template.place(origin, false, rotation, mirror ? Mirror.FRONT_BACK : Mirror.NONE,
                0, 1f, new java.util.Random());
        for (Step s : steps) {
            if (s.fill) s.block.setBlockData(ground.getOrDefault(s.block, Material.DIRT.createBlockData()), false);
            if (s.rack) Rack.tag(s.block); // named for its inventory title and the optional pack's model, as the builder's are
        }
        for (Piece p : pieces) if (!p.done()) p.spawn(rotation, mirror, false); // ours, not vanilla's: it would spawn the markers too
    }

    /** Lays {@code m} as the foundation filler instead of dirt (the builder's fill block setting). */
    public void fillWith(Material m) {
        steps.replaceAll(s -> s.fill ? new Step(s.block, m.createBlockData(), true, false, false) : s);
        for (Step s : steps) if (s.fill) byBlock.put(s.block, s);
    }

    /** The step at {@code b}, or null if the structure has none there. */
    Step at(Block b) {
        return byBlock.get(b);
    }

    /** Tag of the marker entities on a blueprint's seats (its "sit" tag positions: the tavern's chairs). */
    static final String SIT_TAG = "minecp_sit";
    /** Where the structure has a seat. */
    public final List<Block> seats = new ArrayList<>();
    /** Tag prefix of the markers on a blueprint's sitting and standing spots, + the mod's tag (sit, sit_in, sit_out, stand_in, stand_out). */
    static final String SPOT_TAG = "minecp_spot_";
    /** Its sitting and standing spots by the mod's tag (for free time: Leisure). Empty in packs converted before they were marked. */
    public final Map<String, List<Block>> spots = new java.util.HashMap<>();

    /** Prefix of the marker entities on a building's work spots, + the mod's tag (a plantation's "sugar", "cactus", "bamboo"; "work"). */
    static final String WORK_SPOT_TAG = "minecp_plant_";
    /** The tag of a work spot that is no plant: an archery's stand. */
    public static final String WORK = "work";
    /** The building's work spots and their tags, in the blueprint's order: the ground under a plantation's plants, an archery's stands. */
    public final Map<Block, String> workSpots = new java.util.LinkedHashMap<>();

    /** The box (minX, maxX+1, minZ, maxZ+1, minY, maxY+1) a hut's building covers, placed on its hut block; null if it has none. */
    public static int[] footprint(String structure, Block hut, StructureRotation rotation, boolean mirror) {
        BuildOrder o = create(structure, hut.getLocation(), rotation, mirror, hut);
        return o == null ? null : o.footprint();
    }

    /** The box this order covers: minX, maxX+1, minZ, maxZ+1 (its footprint), then minY, maxY+1. */
    public int[] footprint() {
        return new int[]{minX, maxX + 1, minZ, maxZ + 1, minY, maxY + 1};
    }

    /** Where a structure's anchor (its primary offset's marker) is inside it, unturned, or null: a raid ship is placed by it. */
    public static BlockVector anchorOf(String structure) {
        var s = load(structure);
        if (s == null) return null;
        for (var e : s.getEntities())
            if (e.getScoreboardTags().contains(ANCHOR_TAG)) return new BlockVector(e.getLocation().getBlockX(), e.getLocation().getBlockY(), e.getLocation().getBlockZ());
        return null;
    }

    public static boolean exists(String structure) {
        return load(structure) != null;
    }

    private static org.bukkit.structure.Structure load(String structure) {
        // Names without a namespace are ours: "house" means minecp:house (structure block name "minecp:house").
        NamespacedKey key = NamespacedKey.fromString(structure.contains(":") ? structure : "minecp:" + structure);
        return key == null ? null : Bukkit.getStructureManager().loadStructure(key);
    }

    /** A structure position turned (and first mirrored, x flipped, like vanilla's FRONT_BACK) around the corner. */
    static BlockVector transform(int x, int y, int z, StructureRotation r, boolean mirror) {
        return rotate(new BlockVector(mirror ? -x : x, y, z), r);
    }

    /** Same rotation around the origin as vanilla structure placement. */
    public static BlockVector rotate(BlockVector v, StructureRotation r) {
        return switch (r) {
            case NONE -> v;
            case CLOCKWISE_90 -> new BlockVector(-v.getBlockZ(), v.getBlockY(), v.getBlockX());
            case CLOCKWISE_180 -> new BlockVector(-v.getBlockX(), v.getBlockY(), -v.getBlockZ());
            case COUNTERCLOCKWISE_90 -> new BlockVector(v.getBlockZ(), v.getBlockY(), -v.getBlockX());
        };
    }

    /** Rotation that makes the structure extend away from a player facing {@code facing}. */
    public static StructureRotation rotationFor(BlockFace facing) {
        return switch (facing) {
            case WEST -> StructureRotation.CLOCKWISE_90;
            case NORTH -> StructureRotation.CLOCKWISE_180;
            case EAST -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
    }

    /**
     * @return the first step not yet done and not on a {@code keep} block, or null when the build is finished.
     * Unbreakable blocks (bedrock, barriers, portal frames) are always left alone.
     */
    public Step next(Predicate<Block> keep) {
        while (cursor < steps.size() && (steps.get(cursor).done() || keep.test(steps.get(cursor).block)
                || steps.get(cursor).block.getType().getHardness() < 0)) cursor++;
        if (cursor >= steps.size()) return null;
        // A bed head or door top can come first in the order; hand out the half that costs the item, so both go down together.
        Step s = steps.get(cursor), other = partner(s);
        return other != null && s.cost() == null && other.cost() != null && !other.done() && !keep.test(other.block) ? other : s;
    }

    /** What the next steps use up, by {@code item} (null: free), counted up to {@code limit} items: one trip's load. */
    public <K> Map<K, Integer> nextLoad(java.util.function.Function<Step, K> item, int limit) {
        Map<K, Integer> want = new java.util.LinkedHashMap<>();
        int total = 0;
        for (Step s : upcoming()) {
            K k = item.apply(s);
            if (k == null || s.done()) continue;
            want.merge(k, 1, Integer::sum);
            if (++total >= limit) break;
        }
        return want;
    }

    /** Structurize's builder iterators (the mod's builder mode setting): the order blocks go down in within each layer. */
    public static final List<String> MODES = List.of("default", "hilbert", "inwardcircle", "inwardcircleheight1", "inwardcircleheight2",
            "inwardcircleheight3", "inwardcircleheight4", "random");

    /**
     * Puts the steps in a builder mode's order (Structurize's BlueprintIterator*), keeping its stages: clearing top
     * down, then solid blocks bottom up, then the rest. Within a layer: "default" row by row, turning at each end;
     * "hilbert" along a Hilbert curve, every other layer back again; "inwardcircle" ring by ring from the outside in,
     * clockwise ("inwardcircleheightN": each ring N layers up before the next ring); "random" in a shuffled column order.
     */
    public void arrange(String mode) {
        if (steps.isEmpty()) return;
        int y0 = Integer.MAX_VALUE;
        for (Step s : steps) y0 = Math.min(y0, s.block.getY());
        int sx = maxX - minX + 1, sz = maxZ - minZ + 1;
        int[][] rank = new int[sx][sz], ring = new int[sx][sz];
        List<int[]> layer = layerOrder(mode, sx, sz);
        for (int i = 0; i < layer.size(); i++) { int[] p = layer.get(i); rank[p[0]][p[1]] = i; ring[p[0]][p[1]] = p[2]; }
        int height = mode.startsWith("inwardcircleheight") ? Integer.parseInt(mode.substring("inwardcircleheight".length())) : 1;
        boolean hilbert = mode.equals("hilbert"), rings = mode.startsWith("inwardcircle");
        int n = layer.size(), fy = y0;
        steps.sort(Comparator.comparingInt((Step s) -> s.isClear() ? 0 : s.data.getMaterial().isSolid() ? 1 : 2).thenComparingLong(s -> {
            int y = s.block.getY() - fy, x = s.block.getX() - minX, z = s.block.getZ() - minZ;
            boolean down = s.isClear();
            int r = rank[x][z];
            if (hilbert && (y & 1) == 1) r = n - 1 - r; // back along the curve on odd layers
            int h = down ? 1 : height; // clearing goes a layer at a time (Structurize's decrement)
            if (rings && h > 1) return ((long) (y / h) << 40) + ((long) ring[x][z] << 28) + ((long) (y % h) << 20) + r; // a ring N layers up, then the next ring
            return ((long) (down ? -y : y) << 20) + r;
        }));
        cursor = 0;
    }

    /** One layer's columns in a mode's order, each as {x, z, ring}. */
    static List<int[]> layerOrder(String mode, int sx, int sz) {
        List<int[]> out = new ArrayList<>();
        if (mode.startsWith("inwardcircle")) {
            boolean[][] seen = new boolean[sx][sz];
            for (int r = 0; ; r++) {
                int ax = r, bx = sx - 1 - r, az = r, bz = sz - 1 - r;
                if (ax > bx || az > bz) break;
                for (int x = ax; x <= bx; x++) add(out, seen, x, az, r);
                for (int z = az + 1; z <= bz; z++) add(out, seen, bx, z, r);
                for (int x = bx - 1; x >= ax; x--) add(out, seen, x, bz, r);
                for (int z = bz - 1; z > az; z--) add(out, seen, ax, z, r);
            }
        } else if (mode.equals("hilbert")) {
            if (sx >= sz) hilbert(out, 0, 0, sx, 0, 0, sz);
            else hilbert(out, 0, 0, 0, sz, sx, 0);
        } else {
            for (int z = 0; z < sz; z++) for (int i = 0; i < sx; i++) out.add(new int[]{z % 2 == 0 ? i : sx - 1 - i, z, 0}); // default: turning at each end
            if (mode.equals("random")) java.util.Collections.shuffle(out);
        }
        return out;
    }

    private static void add(List<int[]> out, boolean[][] seen, int x, int z, int ring) {
        if (seen[x][z]) return;
        seen[x][z] = true;
        out.add(new int[]{x, z, ring});
    }

    /** Structurize's generalized Hilbert curve over a w x h area (BlueprintIteratorHilbert.generateHilbert). */
    private static void hilbert(List<int[]> out, int x, int z, int ax, int az, int bx, int bz) {
        int w = Math.abs(ax + az), h = Math.abs(bx + bz);
        int dax = Integer.compare(ax, 0), daz = Integer.compare(az, 0), dbx = Integer.compare(bx, 0), dbz = Integer.compare(bz, 0);
        if (h == 1) { for (int i = 0; i < w; i++, x += dax, z += daz) out.add(new int[]{x, z, 0}); return; }
        if (w == 1) { for (int i = 0; i < h; i++, x += dbx, z += dbz) out.add(new int[]{x, z, 0}); return; }
        int ax2 = ax / 2, az2 = az / 2, bx2 = bx / 2, bz2 = bz / 2;
        int w2 = Math.abs(ax2 + az2), h2 = Math.abs(bx2 + bz2);
        if (2 * w > 3 * h) {
            if ((w2 & 1) != 0 && w > 2) { ax2 += dax; az2 += daz; }
            hilbert(out, x, z, ax2, az2, bx, bz);
            hilbert(out, x + ax2, z + az2, ax - ax2, az - az2, bx, bz);
        } else {
            if ((h2 & 1) != 0 && h > 2) { bx2 += dbx; bz2 += dbz; }
            hilbert(out, x, z, bx2, bz2, ax2, az2);
            hilbert(out, x + bx2, z + bz2, ax, az, bx - bx2, bz - bz2);
            hilbert(out, x + (ax - dax) + (bx2 - dbx), z + (az - daz) + (bz2 - dbz), -bx2, -bz2, -(ax - ax2), -(az - az2));
        }
    }

    /** Steps from the current one on, for planning what materials to carry. */
    public List<Step> upcoming() {
        return steps.subList(cursor, steps.size());
    }
}
