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

## Raids

**Raid schedule**:
When a colony's next raid comes and how hard it is: the nights counted since the last raid, a raid decided for the next nightfall, and the colony's raid difficulty, which falls after raids that cost many citizens and rises after raids that cost few.
_Avoid_: raid timer, cooldown

**Raid difficulty**:
A colony's own measure of how strong its raiders are, from 1 to 14, starting at 7. It is separate from config.yml's raids.difficulty, which applies to every colony on the server.
_Avoid_: raid level (the raid level is the colony's size as raiders count it)
