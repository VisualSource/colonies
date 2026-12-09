# Converted structure reports

`tools/convert_blueprints.py` writes one report per style, `<style>.json`, when the data packs are built (`./gradlew datapacks`). Each lists the blocks it had to replace in each structure, because MineColonies uses blocks a vanilla client doesn't have. `tools/structure_viewer.py` shows them on the structures.

```json
{
  "pack": "medievaloak",
  "structures": {
    "medievaloak/fundamentals/builder1": {
      "size": [11, 9, 11],
      "replaced": [
        {"count": 126, "from": "structurize:blocksolidsubstitution", "to": "minecraft:barrier",
         "why": "foundation filler"},
        {"count": 20, "from": "domum_ornamentum:panel [oak_planks]", "to": "minecraft:oak_trapdoor", "positions": [[2, 2, 3], ...]}
      ]
    }
  }
}
```

Fields with nothing in them are left out.

- `from`: the MineColonies block, with its materials in brackets.
- `to`: the vanilla block it became, or `"structure void"` (nothing placed).
- `why`: present only when the converter gives a reason, for example `unknown block`, `no such block in that material`, `hut block` or `missing in this version`.
- `positions`: `x y z` from the structure's corner. Foundation filler (placed as barriers; the builder puts dirt there only where the ground is not solid) is only counted, so it has none.
- `entities_not_converted`: entities the converter leaves out (dropped items caught in a blueprint, boats, text displays; item frames, armour stands, paintings and minecarts are kept for the builder). Absent when there are none.
- A structure without `replaced` needed no replacements.

## Fixing a building by hand

1. Get a structure block (`/give @s structure_block`), place it, and set it to **Load** mode.
2. Enter the structure name (for example `minecp:medievaloak/fundamentals/builder1`). Press LOAD once to see the outline, and again to place it.
3. The structure's corner is the structure block's position plus the offset (default `0 1 0`). The report's positions are counted from that corner.
4. Replace the approximated blocks listed for that building.
5. Switch the structure block to **Save** mode with the same name and size, and press SAVE.
   It saves to `world/generated/minecp/structure/`, which takes priority over the data pack. So your fix is used, and re-running the converter never touches it.
6. Keep the barrier blocks in the ground: they mark foundation filler.
