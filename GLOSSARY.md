# MineCP

A Paper plugin that recreates MineColonies on a vanilla client: colonies of citizens who live in huts and work jobs.

## Huts

**Item list**:
A list of items a hut's players keep, which shapes what its worker does: what it composts, burns, serves or brings along, or which ores, trees or flowers it leaves alone. Named after the mod's item lists.
_Avoid_: filter, whitelist, blacklist

## Citizens

**Citizen**:
A colony member, shown as a Mannequin. In code, a Colonist.
_Avoid_: villager, NPC, worker (a worker is a citizen with a job)

**Citizen AI**:
The rule that decides, every tick, which one state a citizen is in, by checking the states in a fixed priority order. Named after the mod's citizen AI.
_Avoid_: brain, routine (Routine is the colony's clock and sleep rules)

**Citizen state**:
The one thing a citizen is doing this tick, as the Citizen AI chose it: fleeing, talking, sent, a patient in a hospital bed, sheltering from a raid, sleeping, sick, eating, mourning, kept in by rain, at leisure, working, at school, playing or idle. It is worked out again every tick, not remembered.
_Avoid_: activity, task, status (a status is the text shown for it)
