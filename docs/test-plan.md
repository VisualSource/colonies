# MineCP in-game test plan

A manual playthrough that touches every feature in `parity.md`. Each check is an action and what should happen. The exact numbers are in `parity.md` under the matching entry. Look them up there rather than copying them here, so this plan doesn't go stale.

Some of this is automated: `./gradlew serverTest` runs the scenarios in `docs/server-tests.md` on a throwaway server. Those still need a look in game only for what a client shows.

Tick the boxes as you go. When something fails, note the step and what happened, and check the server log for `[MineCP]` errors.

## 0. Setup

- [x] `./gradlew installDatapacks`, then start the server. The log shows the startup report with all five style packs loaded and no errors.
- [x] Join with two accounts: **A** (the owner, an operator) and **B** (a second player, not an operator). Some steps need a third, **C**, for neutral and hostile tests.
- [x] Clear the weather and set the time to day. Turn on `/gamerule keepInventory` so a death doesn't lose the test kit.
- [x] Without the resource pack: items show vanilla looks with our names and lore. With the pack: they show the mod-like models (Optional resource pack).

## 1. Regression: the last review's fixes

Do these first, because they are committed but have never been run in game.

- [ ] **Smelter, full chest:** fill a Smeltery's hut chest so that only ore and one free slot are left. The smelter keeps the furnaces running and doesn't break more ore. The hut menu says the chest is full. Empty the chest and it goes back to breaking ore.
- [ ] **Attacker rights** (needs `pvp.enabled: true` and a war between A's and B's colonies; see section 13): as the attacker in the other colony, you can't place blocks, open huts or place huts, but you can open plain containers and graves. A hut's own chest stays closed.
- [ ] **Away colony:** with no owner or officer of colony B online for 2 hours, A's guards don't attack B's citizens. Use a short test by setting the clock or waiting.
- [ ] **Town Hall breaking message:** start breaking an enemy Town Hall several times within a minute. Its colony is told at most once a minute.
- [ ] **Postbox and stash** take about 1.5 s to break in a colony that isn't yours, not a minute.
- [ ] **Whirlwind in PvP:** a knight's whirlwind hit on an armored player does the same damage as on an unarmored one.
- [x] **Kits:** place a Supply Camp and a Supply Ship in each style: medieval oak, spruce, birch, dark oak, and cavern, including the Nether ship and the cavern camp. Every rack in the placed camp is filled with the kit.
- [ ] **Compost list:** the Composter's menu lists items as "name (n)".
- [ ] **Tavern removed:** take a tavern down while visitors are inside or music is playing. Nothing is left stuck, and no errors appear in the log.

## 2. Founding a colony

- [x] Craft a Supply Camp and a Supply Ship from their recipes. Place each on land and on water. The preview, the turning, and the refusal when there's no room all work as the Supply camp entry says.
- [x] The camp's racks hold the start kit, which includes the Town Hall and the Build Tool.
- [ ] Place the Town Hall (#13): nothing is founded yet. Right-click it: the Settlement Covenant opens with "<you>'s Colony". Change the name and found it: the colony has that name and its chunks are claimed. Build goggles show the border. Sneak + right-click rings the bell. Break an unfounded Town Hall: it drops as a Town Hall.
- [ ] Try founding a second colony too close to the first: right-clicking that Town Hall warns, and Pick up gives it back. As B, place a Town Hall inside A's border (A has a town hall): refused.
- [ ] With a colony, place a second Town Hall far away and right-click it: Delete or Abandon. Abandon, confirm: A is "[abandoned]", you are its officer and still open its huts, then the covenant opens. Repeat with Delete: the old colony's citizens are gone, its buildings stay, its land is free.
- [ ] Break your colony's Town Hall (PvP off): the colony, citizens and huts stay; nobody new moves in and no visitors come. Place a Town Hall inside the colony: it is its town hall again (its settings kept). Pick up the Town Hall from its menu and place it elsewhere in the colony: same. With PvP on, an attacker breaking it ends the colony.
- [ ] Commands (#13): `/colonies colony setowner <you> B` makes B the owner and leaves you with no rank. As an officer, `colony setAbandoned <owner>`: the colony is "[abandoned]" and you stay an officer. Remove the last officer: anyone may now break blocks and open chests there, but not manage huts or edit permissions; add an officer and it closes again. As an admin, `colony delete <id>`: two chat prompts; Keep leaves the buildings (hut blocks gone, their chests' items dropped), Delete buildings takes them down too. As a non-admin it says it's turned off unless `commands.delete-colony` is on.
- [ ] Town hall menu → Rename colony: the new name shows in menus and messages. Over 25 letters is cut to 24.
- [ ] Saving (#13): a colony saved before this update loads with its owner, town hall and claims as before. (Load and re-save checked on a headless server, 2026-12-02: same file, owner = file id, center = its town hall, officers and town hall settings kept; a colony in a missing world is skipped and its file left alone.)
- [x] `/colonies colony info` shows the colony. `/colonies colony claiminfo` on a border chunk names A's colony.
- [x] `/colonies resetsupplies B` lets B take a camp again.
- [ ] New commands: `/colonies colony list` shows every colony; clicking a name shows its info. `/colonies whereami` inside and outside the border, `whoami` as A and as B (no colony). `/colonies home` is refused until `commands.home-teleport` is on, then lands by the town hall. As A, `getRanks B` lists B's ranks. `colony canSpawnRaiders <you> false`: `colony info` says it can't be raided and no raid comes at night; `true` and a restart keep it. `/colonies help` shows two clickable links.

## 3. Citizens and growth

- [x] The first 4 citizens move in one at a time at the Town Hall, on the timer. The Town Hall menu's citizen list shows them.
- [x] Citizens have names and skins, and wander about. `/colonies citizens list` and `citizens info <n>` match what you see.
- [x] Build a House. Citizens take beds there and go home at night. They sleep and come out in the morning (Day/night routine).
- [x] Hunger: saturation drops through the day. Citizens eat from the restaurant or their hut, and complain when there's no food. Try `/colonies citizens modify <n> saturation = 0`.
- [ ] Restaurant without its cook (sick, or no cook hired): hungry citizens wait 2 minutes, then take food from the Cook's Hut chest themselves.
- [ ] Rain: farmers and other outdoor workers go in; the cook, healer, teacher, students, researcher, swineherd, guards and quarriers keep working; children still go to school.
- [ ] Citizen menu: the Happiness and Requests buttons open their own pages, and Back returns to the citizen.
- [x] Leisure: in free time, citizens visit the tavern or library and sit or read.
- [ ] Happiness: the factors in the citizen menu change with housing, food, tools, security and the rest. Happiness has an effect, such as the cap on intelligence.
- [x] Children: with a man and a woman and room, a child is born, grows up over the days, and takes a job.
- [ ] Mourning: kill a citizen with `citizens kill`. Its housemates mourn the next day.
- [ ] Health: a citizen loses at most 4 health per hit, heals over time, and is moved out when stuck in a wall.
- [x] Death: a grave appears. Its inventory can be opened. It turns mossy, then goes away.
- [ ] `citizens walk`, `teleport`, `reload` and `trackPath` each do what they say.
- [ ] Citizen numbers: note `/colonies citizens list`, kill citizen #1 with `citizens kill`. The others keep their numbers; the next citizen to move in takes #1.

## 4. Permissions and claims

- [x] `/colonies member add B`, then move B through the ranks: officer, friend, neutral, hostile. At each rank, check that B can or can't break, place, open huts, open containers and use the hut menus. The rank table in the colony's permissions menu matches.
- [x] Change one action for a rank in the permissions menu. The change applies at once and is still there after a restart.
- [x] A hostile player in the colony is attacked by the guards. A neutral player isn't.
- [x] Claims grow as huts are built and upgraded, by each building's claim radius. `reclaimchunks` and `chunkstatus` work, and `claim <owner> <range> true|false` adds or removes chunks.
- [x] Explosions inside the border follow `protection.explosions` in `config.yml` (Permissions entry). Hut blocks, graves and decoration controllers survive them.
- [ ] No zombies or other hostile mobs spawn inside a built hut's building at night (dark corners, roofs); a spawner inside one still works, and raiders still come.

## 5. Builder and construction

- [x] Build Tool: right-click to pick a hut or decoration, preview it, turn and mirror it, and place it. Construction tape marks the site.
- [ ] Build Tool (#11): the Style list sits above the categories. Pick another style and a category: it opens in that style, and the next right-click starts in it again (after a relog too). Set the slider to 3 and move: the preview goes 3 blocks, and the slider still says 3 next time. Preview steps through levels 1, 2, 3... and back to 1.
- [ ] Build Goggles (#12): queue an upgrade and a decoration, then wear the goggles within 50 blocks: each shows ghost blocks and a blue box, and the ghost shrinks as the builder places blocks. A removal shows only its box. Sneak: hut blocks are outlined in red and the working builder in green. Take the goggles off: everything goes.
- [ ] Build Tool near huts (#12): place a new hut next to one below its top level: that hut shows its top level as ghosts with a blue box. Next to a hut at its top level, only the box. Move the preview away: they go.
- [x] The builder asks for materials, using requests (section 6). It fetches them, builds in order (solid, then attached, then entities), uses its tools, and finishes. The Town Hall or hut menu shows its progress.
- [x] Upgrade a hut to its top level. Break a few of its blocks and use Repair building: the builder puts back only those, the level stays, and the colony is told it is repaired. Then use Remove building: the building goes but the hut block stays, and its menu says "taken down". Build level N puts it back at that level. Remove it again, use Pick up building, and place the item (it shows "Level N") somewhere else, by hand and with the build tool: the new hut is that level, taken down, and Build level N builds it there.
- [ ] Banners and signs from blueprints keep their look: the medieval oak Hospital at level 2 has a cross on its two banners, and signs in buildings keep their text.
- [ ] Built fences, panes, bars and walls connect only to what is really beside them (the Miner's Hut at level 2 has fences on its edges), and grass the builder clears snow from loses its snowy look.
- [x] Decoration controller sign: right-click it to upgrade, repair or cancel. Breaking it follows the BREAK_HUTS rule.
- [ ] Waypoints are recorded for built huts.
- [x] A hut upgrade needs a Builder's Hut at that level (a Builder's Hut can always take its own next level); there's no Town Hall cap. Tools are capped by the hut level.
- [x] Repeat one build in each style. Blocks look right, with no missing or odd states. See the reports in `docs/structures/`.
- [x] Every hut recipe in the Hut recipes entry crafts the right hut item.

## 6. Logistics

- [x] Build a Warehouse with racks and assign a courier. Couriers carry items between huts and the warehouse.
- [x] Requests: a hut's needs show in its menu. The warehouse delivers once it holds the item, and the Town Hall's request list shows what nobody can supply.
- [x] Postbox: order an item and the courier brings it. Minimum stock settings keep the item topped up.
- [x] Stash: items put in it are carried to the warehouse.
- [x] Hut settings: change each setting and check that the worker follows it, the setting survives a restart, and changes need MANAGE_HUTS.
- [x] Clipboard, resource scroll and colony map each show the right information.

## 7. Resource jobs

For each job: hire a worker, give it tools, and check that it works, asks for what it needs, and stores its output.

- [x] Lumberjack, with the scepter's area and replanting.
- [ ] Lumberjack again: with Defoliate on in a dense forest, neighbouring trees keep their leaves and get cut later; it cuts from the top down; restart mid-tree and it goes back to the same tree.
- [ ] Lumberjack trips: it cuts a few small trees before going home (32 blocks, trees and plantings counted). Add oak sapling to its Sapling list: it leaves oaks standing and sends oak saplings to the warehouse.
- [ ] Farmer and fields, with the scarecrow and each crop.
- [ ] Farmer crafting: teach it a hay bale; order carved pumpkins (give it shears) and mud (water bottles in its chest) from a postbox.
- [ ] Lumberjack: huge mushrooms, crimson and warped fungi (also in the Nether) and a mangrove get cut, caps and all, and replanted. Order stripped logs and wood from a postbox: it makes them between trees, with an axe.
- [ ] Miner, through levels and shafts.
- [ ] Miner: break a few ladders in the middle of its shaft. It puts them back, top down, before going on.
- [ ] Quarrier, with the simple and medium quarry.
- [ ] Fisherman.
- [ ] Composter, using barrels and making compost.
- [ ] Plantation fields: each plant type.
- [ ] Flower Shop, with composted dirt.
- [ ] Beekeeper, with the hive tool.
- [ ] All five herders.
- [ ] A herder leaves drops on the ground for a while after a kill (it picks them up 1 time in 10 every 4 s).
- [ ] Stable, with cavalry horses.
- [ ] Nether Mine: a trip, the supplies it asks for, the finds it brings back, and the food on its menu.

## 8. Crafter jobs

- [ ] Teach a crafter a recipe. The recipe limit follows the hut level. Recipes outside its kind are refused.
- [ ] Each crafter makes what its entry says: Cook, Sawmill, Stonemason, Stone Smeltery, Blacksmith, Smeltery, Mechanic, Bakery, Chef's Kitchen, Fletcher, Dyer, Glassblower, Crusher, Concrete Mixer, Sifter (with meshes), Alchemist and Enchanter. They use furnaces where the entry says so.
- [ ] Concrete Mixer: it fetches a stack of powder per trip, not a few.
- [ ] Built-in recipes: a Stonemason fills a sandstone request untaught; a level 3 Mechanic makes rails and scrapes oxidized copper with an axe (the axe wears); a level 4 Blacksmith makes a netherite pickaxe and the template goes back in its chest.
- [ ] Chef's Kitchen: craft its hut (smoker in the middle) and build it. Teach it cooked beef (furnace list) and mushroom stew; bread and cake aren't offered. A food request from the Cook's Hut is cooked in its furnaces. While it cooks beef, it doesn't eat the raw or cooked beef in its chest.

## 9. Education and research

- [ ] School: children sit at seats and take recess.
- [ ] Library: students study with paper, with books and with nothing. Intelligence rises, capped by happiness. The odds are the mod's, as decided.
- [x] University: start research, check the costs are taken, and that research finishes after its time. Unlocked buildings and effects apply, for example a hut that research unlocks becomes craftable.
- [ ] University level 2 hires 2 researchers. With 3 researches started, 2 move on at a time; the menu shows the researchers.

## 10. Military and raids

- [ ] Guard Tower: knight, ranger and druid each fight with their own attacks. The guard scepter sets patrol points and the rally banner gathers guards.
- [ ] Fuel list: a new Cook or smelter asks for and burns only coal and charcoal. Add oak logs under Fuel list and it burns them too; empty the list and its menu says it has no fuel.
- [ ] Monsters to ignore: add "creeper" at a guard tower; its guards leave creepers alone but still fight zombies. Raiders are fought whatever is listed.
- [ ] Fleeing: hit a citizen with a zombie near. It runs, then keeps running from any monster within 5 blocks for 10 s, and walks back once safe.
- [ ] Full warehouse: fill its racks and put items in a stash. The colony is told the warehouse is full (once every 5 minutes), and couriers carry on once there is room.
- [ ] Barracks and its towers, the archery, and the combat academy all train their workers.
- [ ] Gatehouse and gates: iron and wooden gates open for citizens. Raiders break wooden gates, as the Gates entry says.
- [ ] Raids: `/colonies colony raid A now` with each raid type, both land and ship. Raiders come, guards fight, buildings may be damaged, and `raidhistory` records it. Try `tonight` too.
- [ ] Mercenaries can be hired.
- [ ] Druids throw potions for a player a zombie hit within the last 30 s.
- [ ] Undo the Ranger research with a ranger tower unfilled: auto hiring doesn't put a ranger there.
- [ ] Guards called by a scroll reappear at their hut when it ends, not walking back.

## 11. Health, sickness and the graveyard

- [x] Sickness: a citizen falls ill and goes to the Hospital, and the healer cures it with the right item.
- [x] Before a Hospital exists, give a sick citizen the cure item yourself through its inventory.
- [ ] Hurt citizen: hit one with a weapon until its menu shows under 6 health (it needs to be fed, above 6 food). With a Hospital, it lies in a free bed there and gets up once above 6.
- [ ] Healer's food: put carrots and potatoes in the Hospital chest and let the healer get hungry. It eats something else, not them.
- [ ] Cure timing: a sick citizen that has waited a while in a hospital bed holds its cure items for a full minute after the healer brings them, not at once.
- [ ] Graveyard: the undertaker digs graves and can bring a citizen back. The Mystical Site raises the undertaker's cap.
- [ ] A revived citizen has the skills and happiness it died with (compare `citizens info` before and after), but no job or home until it is given new ones.
- [ ] Sick or hurt: a sick worker goes by its own work hut first, then to the Hospital.

## 12. Colony connections

- [x] Colony signs: shift-right-click a level-1 gatehouse, then place signs along a walkable path to B's gatehouse.
  - A sign without a walkable path breaks and drops.
  - A sign placed too far from the last one is refused.
- [x] Connect the two colonies, then on the Alliances page: request an alliance, accept it, start a feud and set them back to neutral. Both sides see the events.
- [ ] Travel between allied gatehouses. Non-members pay gold nuggets, and half the payment goes into the destination gatehouse's chest.
- [ ] Breaking a sign or a gatehouse breaks the chain and tells the managers.

## 13. PvP (set `pvp.enabled: true`, restart)

- [ ] Declare war by setting the other colony's owner hostile. The strength check holds: you can attack a colony at most twice as strong as yours.
- [ ] Enter the enemy's land with guards that follow or rally to you. You may break and place there, and the guards of both colonies fight.
- [ ] A worker mining a block that needs a tool takes about 12.5 s per block (a builder about 6 s).
- [ ] Break the enemy's Town Hall. Breaking takes time, the colony is warned, and finishing ends that colony.
- [ ] Set `pvp.enabled: false` again and check that none of the above works any more.

## 14. Advancements and commands

- [x] Advancements: the MineColonies, production and military tabs appear. Founding, building and the rest unlock their advancements.
- [x] Every `/colonies` subcommand runs with tab completion. As B, operator-only commands are refused.

## 15. Saving

- [x] Restart the server mid-game, with builds, trips, research and raids in progress. Everything comes back as it was, except what the parity notes say isn't kept. Also kept now: a tavern's time to its next visitor, a hurt visitor's health, academy sparring partners, the Miner's last tunnel, citizen numbers.
- [ ] `/colonies forceunloadchunks`, then return to the colony. Citizens and huts come back and carry on working.
