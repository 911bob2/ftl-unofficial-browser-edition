"""Render the Hyperspace compatibility matrix for docs/HYPERSPACE.md.

Usage: python -I gen-hs-catalogue.py <FTL-Hyperspace checkout (1b05a07)> <out.md> [<merged MV data dir>]

Every active hook (HOOK_METHOD/_PRIORITY, HOOK_STATIC/_PRIORITY, HOOK_GLOBAL/_PRIORITY outside comments) of HS's
src/ is listed under its file; [FILES] gives each file's features with gate, MV use, status, area and notes.
The script fails when a file with hooks has no [FILES] entry (or an entry has no hooks), so the matrix stays
complete when HS is updated. With the merged data dir (data/*.xml of Hyperspace 1.23.2 with Multiverse 5.5.1
merged), "MV uses" counts the elements named in a row in Multiverse 5.5.1's merged files (comments removed).

Status: verified = the whole feature compared with recorded runs of the original game (FTL 1.6.9 + HS 1.23.2);
implemented = ported, checked by a probe, a unit check or against the XML/source, with parts compared with the
original where the notes say so; partial = parts ported (the
notes say which are missing); missing = not ported; n/a = no equivalent in the browser engine.
"""
import glob, os, re, sys
from collections import Counter

hs, out = sys.argv[1:3]
data = sys.argv[3] if len(sys.argv) > 3 else None

# file -> [(feature, gate, MV uses (list of element names or text), status, area, notes)]
FILES = {
 'Global.cpp': [
  ('CApp pointer capture; WorldManager::LoadGame at speed factor 0 with loadingGame set', 'always', 'every run', 'n/a', 'core', 'no equivalent state'),
 ],
 'features/crash-detection/CrashDetectionHooks.cpp': [
  ('Crash and hang detection', 'platform', '-', 'n/a', '-', '-'),
 ],
 'features/cursor-hide/CursorHide.cpp': [
  ('Hide the OS cursor on blur', 'platform', '-', 'n/a', '-', '-'),
 ],
 'features/discord/DiscordIntegration.cpp': [
  ('Discord rich presence', 'platform', ['discord'], 'n/a', '-', 'browser'),
 ],
 'features/freeze-watchdog/FreezeWatchdogHooks.cpp': [
  ('Freeze watchdog while loading', 'platform', '-', 'n/a', '-', '-'),
 ],
 'features/sdl-test/SdlTestHooks.cpp': [
  ('SDL test harness', 'platform', '-', 'n/a', '-', '-'),
 ],
 'game/CustomBoss.cpp': [
  ('Flagship crew per stage, surge drones and barrages, event superDrones/superBarrage', 'content', ['boss'], 'verified', 'ships', 'stage crews follow the same rule as the original (5 aboard at each kill carry over, boarders stay); surge drones, barrages of 17 and the stage 2 super shield follow one rule on both sides, with a 20-30 s TimerHelper goal drawn per surge, so single runs differ by the draws. Not equal for scripts only: `vCrewList` of a destroyed flagship and `superBarrage` as a list'),
 ],
 'game/Debug/Debugging.cpp': [
  ('Logging of event and ship creation, crash catcher', 'platform', '-', 'n/a', '-', '-'),
 ],
 'game/Gameplay/AI/TeleporterBugFixes.cpp': [
  ('GetTeleportCommand/InitiateTeleport rewrites: neutral ships stop teleporting, free-slot limit, TELEPORT_HEAL', 'always', 'every run', 'verified', 'systems', 'compared with the original: free-slot send limit and TELEPORT_HEAL, recall cap, neutral ships, the evacuation rule'),
  ('Hacked teleporter works from every room, ignores cloak', 'option teleporterHackFix', 'off', 'verified', 'systems', 'a hacked enemy teleporter: boarders in three rooms come back; the player teleporter likewise; the cloak clause = original (three hurt boarders recalled from the cloaked player ship under a hacked enemy teleporter)'),
  ('Crew recall through Zoltan bypass', 'option energyBypassTeleportRecall', 'off', 'verified', 'systems', 'recall through the player super shield with Zoltan Shield Bypass'),
 ],
 'game/Gameplay/AugmentValues.cpp': [
  ('Explosive Replicator roll per spent missile (ProjectileFactory::SpendMissiles)', 'always', 'every run', 'verified', 'weapons', "the saved share per spent missile follows the original's roll, with and without the augment; a script's iSpendMissile is spent every loop"),
 ],
 'game/Gameplay/Balance.cpp': [
  ('Hacking drone explodes when hacking loses power before landing', 'option hackingDroneFix (default on)', 'on', 'verified', 'systems', 'on PLAYER_SHIP_HACKER (a ship that starts with hacking): the system damaged the tick the drone leaves: drone gone within a second, no hack lands, one drone spent, as in the original; the explosion itself not compared in a frame'),
  ('Repair drones destroyed before a jump (no Drone Recovery pickup)', 'option repairDroneRecoveryFix (default on)', 'on', 'verified', 'weapons', 'with and without Drone Recovery the repair drone gives no part back on the jump, as in the original. Not deployed afterwards on either side; one flag only scripts see differs'),
  ('Player ion boarder drones on their own timer (ionDelay/ionDelayInitial)', 'option controllableIonDroneFix', 'on (10/6)', 'verified', 'weapons', "first charge 6.00 s after landing, then one every 12 to 12.5 s; lock 3, 4, 5, 5, 5, 5 = original. Vanilla too: the ion drone's sabotage does not damage the system. Door rule not compared"),
  ('Ion on a hacked system extends the lock', 'option hackingIonFix', 'off', 'verified', 'systems', '`Hacking.kt` LockSystem(4-ion) while the hacking drone is out (bHacking, set at launch, not only during a pulse) = original; off in MV'),
 ],
 'game/Gameplay/CustomAchievements.cpp': [
  ('Custom and variable achievements, stats pages, ship achievements', 'content', ['achievement'], 'verified', 'ships', 'hsShipsProbe: 274 achievements, 12 pages, unlock + profile round trip (against the XML); unlock popups through the profile notification queue (`HsAchievements.recentlyUnlocked`); the popup frame and stats pages = original'),
 ],
 'game/Gameplay/CustomBackgroundObject.cpp': [
  ('Background objects in space', 'content', ['backgroundObject'], 'verified', 'render', 'layers (HS swaps front / playerfront), anims, hover/active, timerAction, transform, random start, save; an object in each of 7 layers in the same place and order against ship, asteroids and interface, frame compared with the original'),
 ],
 'game/Gameplay/CustomDamage.cpp': [
  ('Custom damage fields (noSys/noPers, crew spawns, stat boosts, erosion on hit), Lua damage/projectile callbacks, collision and SaveState rewrites', 'content/lua; rewrites always', ['statBoosts', 'erosion'], 'implemented', 'weapons', "a LASER_BURST_1 hit's Damage = original; hit effects through the real handlers; an enemy laser hit's crew spawn (SpawnCrew walks the snowman to the room's next empty slot), erosion (a breach by 4 s, its animation) and hull = original; the beam tile variant (`HsDamage.beamHit`) is not compared; Save/LoadProjectile (the extend's name, damage definition, accuracies, missed drones, with ownerId and destinationSpace) across a save and Continue = original; Lua `CustomDamageDefinition` statBoosts/roomStatBoosts/crewSpawns and `Damage` members registered; CustomCrew.cpp's DamageArea body (priority 9999) in Ship.damage under HS (a certain breach keeps a Rock Plating proc; the System Casing rolls in system rooms only, also on a destroyed system, RESIST only with hull damage): hull, system and breach counts = original"),
 ],
 'game/Gameplay/CustomDrones.cpp': [
  ('Custom drones: crew drones of any race (54 in MV), flak/missile defence and combat drones', 'content', ['droneBlueprint', 'drones'], 'verified', 'weapons', "drone pawn stats of every species = original; every MV drone blueprint installs and powers without an error; nearly all deploy; controllable drones, tooltipName missing; droneAI (fightAI, repairAI, manAI, batteryAI, returnToDroneRoom) in `HsDroneAI`, only for drones that are not intruders (the UpdateDrones hook; a boarding drone body is moved by the boarded ship's intruder pass); the AI gate is GetControllable inside CrewAI (CONTROLLABLE, NO_AI, !CAN_MOVE; selectable does not count), the drone acts during its power-up, its OXYGEN_CHANGE_SPEED/IS_ANAEROBIC change the room's air; walk to the boarder, fight, kill and walk home = original; back in its drone room the body heals at HEAL_SPEED_MULTIPLIER (CustomCrew.cpp UpdateHealth: an HS race replaces CrewDrone's 0.2) with fMedbay 1 while hurt (ShipManager::UpdateCrewmembers), MV's roomba 6.4 hp/s = original; a raced crew drone has its race's powers (CrewMember_Extend::Initialize at construction, the power loop in CrewDrone::OnLoop, CrewMember::Restart's hooks on SetDeployed 0x437770; not saved: CrewDrone::SaveState 0x73dfb0 is empty): the roomba's BREACH power (15 s cooldown) fires at 15 s = original; `<target>` ASTEROIDS (2), SOLID (5) and ALL (6) on the drone blueprint (ProcessDroneBlueprint hook) in ValidTargetObject (SOLID falls through to ALL) and SetWeaponTarget (any drone target may be taken again), the redesigned tooltip's target line by targetType; `<drones><drone><ability ai>` is read (last crewBlueprint/tooltipName win, as ParseDroneNode) but given no behaviour: HS's AbilityDrone is a stub (no timer, BlockRoom room never set, its OnLoop writes through the wrong pointer); DroneSystem::OnLoop BOARDER_RECOVERY: a live boarding drone gives its part back when the fight ends"),
  ('Defense drone range by ship size; combat drones always targetable', 'option defenseDroneFix', 'on', 'verified', 'weapons', "a missile from each side at a drone on the player's ship, position of the first drone shot: left -320 in the original, -380 here; top -160, -320; bottom 420, 440; the fourth direction draws no shot on either side"),
  ('Combat drone hop direction fix', 'option combatDroneRapidFireFix', 'off', 'implemented', 'weapons', 'with the option forced on: 18 hops in 90-270 degrees; one draw `random32() % 181 + 90` on from the old angle, wrapped, as the hook; no tested mod turns it on, not compared with the original'),
  ('Drone select hotkeys; drone crew stations saved', 'options droneSelectHotkeys, droneSaveStations', 'on', 'verified', 'ui', '`HsDroneControls` (crew pawn selected after the powering), `HsHotkeys` drone4..6, `Ship` drone stations; key 5 selects the pawn, saved station row and return = original apart from one row; clicking Save or Return stations drops the selection (vanilla too)'),
 ],
 'game/Gameplay/CustomFleetShips.cpp': [
  ('Custom background fleets (customFleet, fleetDef) and their save', 'content', ['customFleet', 'fleetDef'], 'verified', 'events', "compared with the original (left and both sides, firing, autoDarkening): the same fleet ships, positions, draw order, stencil shadows and big ship; fleets are saved and created again on load; the flagship's arrival box is a CreateLocation (its BOSS_TEXT event's custom fleet built there), and a name an earlier event file defined keeps its HS tags when a later file defines it again (MV's BOSS_TEXT_1 over events_boss.xml): CUSTOM_FLEET_REBEL across the screen = original"),
 ],
 'game/Gameplay/CustomScoreKeeper.cpp': [
  ('Stats page ship-best panel for custom ships, profile extension', 'content', ['customShip'], 'verified', 'ships', "game over, menu, Stats, SHIP BEST tab with a score: frames = original (name, list, A/B/C, #1 score 12); the run's seed box under the game over window, no PAUSED banner over it"),
 ],
 'game/Gameplay/CustomTutorial.cpp': [
  ('The vanilla tutorial does nothing', 'option disableDefaultTutorial', 'on', 'verified', 'core', 'option on: tutorial running, no upgrade button = original; option off differs in the upgrade button (on in the original, off here: with Multiverse\'s lesson list TutorialManager::AllowUpgrades\' IsState("COMBAT_5") / ("INVENTORY_1") look up names that list lacks; not a configuration Multiverse ships), with MV\'s "tutorial unavailable" step not suppressed'),
 ],
 'game/Gameplay/CustomWeapons.cpp': [
  ('Weapon blueprint extensions: shotLimit, freeMissileChance, fireTime, accuracyMod, iconReplace, simultaneousFire, pinpoint beams, mini projectiles, descriptions', 'content', ['shotLimit', 'freeMissileChance', 'fireTime', 'iconReplace', 'simultaneousFire'], 'verified', 'weapons', 'every MV weapon parses, powers and fires; shotLimit, fireTime, pinpoint (20 seeds), simultaneousFire, negative cooldown; volley size, speed, damage and missiles from the blueprint and the weapon\'s own numbers = original; hit statistics not compared; `<statBoosts>` parsed as the weapon loads, in the original\'s blueprint order and before hyperspace.xml (CApp::OnExecute 1.6.9 0x403700, CustomWeapons.cpp:129-136), so every `load=` of Multiverse, Alder\'s Additions and Outer Expansion resolves (hs-weapons units "stat boost load order"); the ProjectileFactory constructor hook makes a weapon from a missing blueprint a Basic Laser, for a ship\'s starting weapons and an event\'s weaponOverride = original (HsShipStart.missingWeapon)'),
  ('Pre-igniter charges player chargers fully', 'option preIgniteChargers', 'on', 'verified', 'weapons', 'ForceCoolup on a powered charger: level and cooldown = original'),
  ('Player artillery aimed by hand', 'option targetableArtillery / ARTILLERY_ORDER', ['targetableArtillery'], 'verified', 'systems', 'on FED and FED_3; aim_artillery hotkeys arm artillery 0/1 (the artillery armed with no weapon slot, its button selected even unpowered) = original'),
 ],
 'game/Gameplay/DroneVTable.cpp': [
  ('Crew drone virtual table (move, health, man, fight, repair, sabotage, suffocation, fire)', 'content', ['droneBlueprint'], 'verified', 'weapons', 'pawn stats = original (see CustomDrones)'),
 ],
 'game/Gameplay/ProjectileVTable.cpp': [
  ('Projectile render layer override', 'content/lua', '-', 'verified', 'weapons', '`AbstractProjectile.nativeForceRenderLayer` (crystal shard 1, else -1; PDSFire 2/1), `ProjectileRuntime.rendersInLayer`; ForceRenderLayer values and OnRenderProjectiles order = original'),
 ],
 'game/Gameplay/Projectile_Extend.cpp': [
  ('Projectile extension data', 'content/lua', '-', 'verified', 'weapons', 'Projectile_Extend name/customDamage/missedDrones/orig, CONSTRUCT_PROJECTILE at the base constructor, Get_Projectile_Extend = original'),
 ],
 'game/Gameplay/ShipUnlocks.cpp': [
  ('Custom ship unlocks and victory unlocks, profile extension, unlock popups', 'content', ['unlockCustomShip', 'victory'], 'verified', 'ships', "hsShipsProbe hangar part: sector unlock with a profile round trip; UnlockShip of a custom ship (PLAYER_SHIP_MVFED): popup icon, title, class and Slot A line = original; the profile is saved after a script's unlock; a real flagship win as MV Kestrel: popups in the original's order (Federation Victory Easy and Normal, ship Victory, Multiversal Victory, Ship Unlocked Union Cruiser), the win achievements and ship victory given when the flagship starts breaking up; a `<finalBoss>` or event `<win>` victory records its own `ach` type (CustomShipUnlocks::setCustomVictoryType, CustomEvents.cpp 5645/6957/7025; reset to flagship by a new game, kept in the run save) and, like every victory but the flagship's, only the ship's victory (SetVictoryAchievement, no ACH_WIN_*): unlocks check hsVictories"),
 ],
 'game/Gameplay/SpaceId.cpp': [
  ('Space id counter from 100, saved with the run, reset in the hangar', 'always', 'every run', 'verified', 'crew', "`HsSpaceId`: one counter for crew, drones and projectiles, saved with the run and restored before the run objects load; `HsHangarIds`: every ship the hangar shows (hideFirstShipPage's Kestrel A first) draws its crew's ids and the run starts from the shown ship's (MV crew ids = original); the ShipManagers the hangar built and dropped (a switch, hideFirstShipPage's Kestrel A, a hangar opened again) are built in the run's game before its ship, with their hangar ids and without drawing from the run's streams (`HsHangarIds.replay`: CONSTRUCT_SHIP_MANAGER/ROOM/SHIP_SYSTEM/CREWMEMBER, MV Kestrel A's 8 systems and its crew's ids = original); `HsDummyCrew`: StatBoostManager's dummy crew (101, before the first ship's CONSTRUCT_SHIP_MANAGER) and the blueprint crew a load makes before the saved crew"),
 ],
 'game/Gameplay/World/Blueprint_Extend.cpp': [
  ('Blueprint description extension', 'content', '-', 'n/a', 'ui', 'HS 1b05a07 marks BlueprintManager::ProcessDescription "NOT WORKING" and has it commented out'),
 ],
 'game/Gameplay/World/CrewAbilities.cpp': [
  ('Crew powers while paused', 'content', ['power'], 'verified', 'crew', 'the power cooldown does not advance over 3 s paused in HS 1.23.2 or here (delta 0), the crew box frames = original; five powers in set states (cooldown, charges, a running temporary effect, a shared resource, ready) keep them over a second paused = original'),
 ],
 'game/Gameplay/World/CrewNames.cpp': [
  ('GetUnusedCrewName: one random32() seeds a std::mt19937, names drawn with mt() >> 1', 'always', 'every run', 'implemented', 'core', 'NativeCrewFactory.newName with Mt19937; names are not deterministic in the original, so not compared'),
 ],
 'game/Gameplay/World/CustomEvents.cpp': [
  ('Custom events: variables, req, loadEvent/loadEventList, queues, aliases, revisit, choice types, beacon types, quests, sector quests, event actions', 'content', ['variable', 'loadEvent', 'req', 'queueEvent', 'loadEventList', 'revisitEvent', 'beaconType', 'quest'], 'verified', 'events', "seeded runs (12345, 101-505): same events, choices and resources at every box as the original; priorityNebulaFix (default hook and rewrite) = original on SECTOR_DYNASTY_UNIQUE (names and nebula flags, infinite map); the original's CheckRequirements (a stealing event always passes, the REPAIR_STATION repair rule) under HS's hook and the `<system>` reward with its choice warnings = original; LOADEVENT leaves no unique used (CommandConsole.cpp:279-302)"),
  ('checkCargo default for requirements', 'option defaults.checkCargo', ['checkCargo'], 'verified', 'events', 'part of the event box comparison with the original'),
  ('Revisit fix, multi-ship fix, alt credit system', 'options upgradeRevisitFix, multiShipFix, altCreditSystem', 'off/off/on', 'verified', 'events', "altCreditSystem in the capability rules; `<finalBoss>` victory (`HsFinalBoss`: alreadyWon/alreadyWonCustom, boss text and credits music saved, the next defeat is the victory, 6 s explosion) = original; multiShipFix with the option on (old ship recalled, crew gone, replaced) and off (old ship kept, a second `<ship load>` makes none) = original; upgradeRevisitFix: off (MV) a revisited beacon's event applies its system upgrade again on arrival, on it does not = original"),
 ],
 'game/Gameplay/World/CustomMap.cpp': [
  ('StarMap::OnLoop rewrite (forced wait, sector choice), all-connections view', 'always; option showAllConnections', 'every run', 'verified', 'events', 'seeded run: the wait = original (no jump while waiting; a refuelled wait keeps the tint and "Waiting..." with the labels on top), the beacon tooltip shows at once (the rewrite and 1.6.14), the out-of-fuel WAIT / DISTRESS tooltips, all-connections lines in white at full alpha while the others fade from 1 to 0.3 along their length (1.6.14 DrawConnection); seeded full runs go through every sector choice with the original\'s maps'),
 ],
 'game/Gameplay/World/CustomRewards.cpp': [
  ('Custom reward generation, named autoReward types', 'content', ['reward', 'autoReward'], 'verified', 'events', 'rewards = original in the event box comparison'),
 ],
 'game/Gameplay/World/CustomSectors.cpp': [
  ('Custom sector map and descriptions', 'content', ['sectorMap', 'sectorDescription'], 'verified', 'events', "sector maps = original for seeds 202, 303, 505 sectors 1-2 and 404 sector 1 (event names and places); duplicate event definitions: the first file wins; seeded full runs go through every sector with the original's maps"),
 ],
 'game/Gameplay/World/CustomShipGenerator.cpp': [
  ('Custom enemy ship generation', 'content', ['shipGenerator'], 'verified', 'ships', '`HsGeneratorEvents` (ShipGenerator::CreateShip hook while `<shipGenerators>` enables it) and the ShipGenerator Lua statics (`HsShipGeneratorLua`); CustomShipGenerator has no Lua-callable member in 1.23.2; a `<shipGenerators/>` ship: hull, systems in vSystemList order, weapon, crew = original'),
 ],
 'game/Gameplay/World/Infinite.cpp': [
  ('Infinite mode', 'option infiniteMode', 'off', 'verified', 'core', '`GameMap.hsInfinite` (ten columns, PushSectorColumn with infiniteSectorMapSeed, no FINAL); infinite-run maps = original except planet picks and hull timing'),
 ],
 'game/Gameplay/World/Seeds.cpp': [
  ('Seeded runs: run seed (mt19937), sector/quest/boss fleet seeds, seed box, saved seeds', 'option seeds (default on)', 'on', 'verified', 'events', 'seeded generation = original (seed 12345: sector 1 locations; maps of seeds 101-505); the seed box (empty, hover, active, typed, Backspace, done, Start hover, cleared) = original frames (hs-hangar.mjs shots with Multiverse)'),
 ],
 'game/Gameplay/World/StarMap.cpp': [
  ('StarMap::GenerateMap/LoadGame rewrites', 'always', 'every run', 'verified', 'events', 'GenerateMap: HsGeneration, maps = original (CustomSectors row); the LoadGame rewrite (reversedPath reset, loaded quests) is not reported (rule in the capability report); loaded quests = original (quest count across a save and continue); reversedPath has no reader outside the rewrite'),
  ('No jump while the wait timer runs', 'always', 'every run', 'verified', 'events', "WAIT starts StarMap's 2.0 s tracker (advanced once per frame); map clicks and hovers are ignored and no jump starts while it runs (`JumpWindow.isWaiting`); the danger zone moves with the tracker and overtakes the beacons it reaches = original (some ticks one tick apart); a jump moves the zone once and holds it at 60, and Hyperspace's RenderLabels hook drops a warning mark once the beacon is out of the next move's reach = original"),
  ('Split all-node view', 'option splitAllNodeView', 'off', 'verified', 'ui', '`JumpWindow` superGrid button, `HsMoreInfo.showAllConnections`: all connections at the start, the tooltip on hover, connections off after a click = original frames; the hover test is strict on the hitbox edges (GenericButton::MouseMove)'),
 ],
 'game/Gameplay/World/TriggeredEvents.cpp': [
  ('Triggered events: timers, jump/death/hull/crew/req triggers, modifiers, UI, save', 'content', ['triggeredEvent'], 'verified', 'events', 'triggeredEventBox timer box in the combat target and warning tip = original (1 s wall-clock aside); libstdc++ unordered_map order as g++ -m32 has it; save round trip; crew counts approximated'),
 ],
 'game/Ship/AlternateOxygenRendering.cpp': [
  ('Gradient oxygen rendering', 'option alternateOxygenRendering', 'off', 'verified', 'render', 'custom and default gradient = original (the More Info alt mode, on by default, forces it off in HS too)'),
 ],
 'game/Ship/Augments.cpp': [
  ('FTL_JUMPER, SECTOR_SCANNER, TELEPORT_RECALL, boarder recall on jump', 'content', ['aug'], 'verified', 'ships', '`hs/ship/HsNavAugments.kt`, `Teleporter.kt` TELEPORT_RECALL: with the augment boarders return on the jump and no warning; without it the same warning dialog and the boarders stay behind = original. Arrival events differ (other beacon), not compared'),
 ],
 'game/Ship/BeamFixes.cpp': [
  ('Weapons keep their ship target in sync', 'always', 'every run', 'n/a', 'weapons', 'the engine re-reads targets'),
 ],
 'game/Ship/CrewMember_Extend.cpp': [
  ('Crew extension data', 'content', ['crew'], 'verified', 'crew', "HsCrewMember; the crew state (CrewMember_Extend, CrewMember, CrewAnimation) compared with the original, canPhaseThroughDoors, lastRoom, lastShipId, powerResourceMap, powerChange, InitiateTeleport; the remaining differences are random draws and time-based shadows; CrewMember ApplyDamage, ShipDamage, ModifyHealth (x SpeedFactor), CanHeal, SetMedbay, Restart, Clone, SetFrozen/NeedFrozenLocation, ClearTask, CheckFighting, Jump, OnInit, SetOutOfGame and realBoostId (HS numbering: weapon blueprints first) = original; SetPath, StartTeleport(Arrive), frozen crew (walk, no repairs) = original states at 0.5/2/5 s; single steps (OnLoop, UpdateMovement, UpdateHealth, UpdateRepair; from inside the crew's own update they run right after it), StartRepair (+ one UpdateRepair), EmptySlot, NeedsSlot, CheckForTeleport, SetCurrentSystem (the console of the crew's own room), CheckSkills, InitializeSkills (starts the trackers; skillUp rows are copies), CycleColorLayer (every layer), SetCurrentShip (ids only, as HS), Kill frees the slot, GetName short = original, except that OnLoop's first step after a move order only plans in the original (one frame); SetPath stops on the exact point; frozen hold next to an unfrozen control; teleport end frame-exact; clone rules on a clone-bay ship (timing, skill loss, legion, x2 speed, holo, clone_ready, the 1 s death hold) = original"),
 ],
 'game/Ship/CrewSpawn.cpp': [
  ('Crew spawned without a slot', 'content', '-', 'verified', 'crew', '`HsCrewRuntime.spawnCrew` (closest free tile with `tile`); six crew into one room: rooms and slots = original'),
 ],
 'game/Ship/CrewVTable.cpp': [
  ('Custom crew virtual table', 'content', ['crew'], 'verified', 'crew', 'validTarget, the CrewMember Lua members; CrewMember methods from the HS 1.6.9 code; OnLoop/UpdateMovement/UpdateRepair/UpdateHealth single steps, SetCurrentSystem, StartRepair, EmptySlot, CycleColorLayer run from Lua = original; the crew animation of a fight is shooting or punching'),
 ],
 'game/Ship/CustomAugments.cpp': [
  ('Custom augments, hidden augments, augment functions, statBoosts on augments', 'content', ['augment', 'hiddenAug', 'function'], 'verified', 'ships', 'hangar starts = original incl. hidden augments (hsShipsProbe); augment stat boosts in the crew stat loop comparison'),
  ('Scrap collector value in choices', 'option showScrapCollectorScrap', 'off', 'verified', 'ui', '`HsAugments` choice-text scrap with the SCRAP_COLLECTOR value (option) or the modifyChoiceTextScrap augments, disableScrapScore/disableScrapAugments; ChoiceBox.rewards / ChoiceText.rewards scrap with and without the option, the implicit Continue choice = original'),
  ('Slug gel scales with ship', 'option scaleSlugGel', 'off', 'verified', 'ships', '`HsClone.slugGelFraction`: OuterHull::OnLoop PartialRepair(SLUG_GEL value x 3) with the option, else 0.75 (native); breach repair 0.375 fDamage per speed unit = original'),
 ],
 'game/Ship/CustomCrew.cpp': [
  ('Custom races: stats, powers, transformations, spawns, AI, mind control, teleport, damage', 'content', ['crew', 'race', 'power', 'transformRace'], 'verified', 'crew', "race stats at start = original; healCrewAmount, damageEnemiesAmount, canPhaseThroughDoors, validTarget = original states (hp within combat noise), noClone/cloneSpeedMultiplier/cloneLoseSkills implemented (`HsCrewEffects`); after the first boost loop = original except on MV's ELITE_SHIP layouts; powers = original at every mark; ApplyDamage (DAMAGE_TAKEN_MULTIPLIER) and ShipDamage (PERS_DAMAGE/PERS_HEAL_MULTIPLIER) = original for human, human_soldier (0.7), engi_defender; clone rules on a clone-bay ship = original (CrewMember_Extend row); for races with one power kind each: crewHealth/enemyHealth/selfHealth, room damage on its own ship with and without shipFriendlyFire, a temporary effect, activateWhenReady with charges and chargeReq, animFrame, 18 requirements, onDeath cancel/continue, a shared power resource, fireChance/breachChance/hullBust, customLockdown, disabledCooldown/disabledCharges/initialCooldownFraction, powers aboard the enemy and the AI's use, jumpCooldown full/reset/continue, chargesPerJump and timed boosts across a jump and a save = original at every mark (fight health within combat noise); an ability's and a death effect's `<event>` go to the event queue (QueueEvent), own-ship power damage keeps the iDamage share (DamageArea hook 200), chargesPerJump as a float; the lanius_augmented oxygen at MV's start beacon follows MV's atmosphere (CALCULATE_LEAK_MODIFIER) = original; fireChance's fire count is random on both sides (Spreader_Fire::StartInRoom draws two tiles, one fire when they match); a `<win>true</win>` power wins the run as ActivatePower: StopPlaylist, the victory sound, the victory screen and only the ship's victory (AchievementTracker::SetVictoryAchievement 1.6.9 0x430040: `<ship>_VICTORY`, HS's hook with the victory type cleared: no DEFEAT_FLAGSHIP unlocks, no typed victory; no ACH_WIN_*) = original; CrewMember::Functional is !bDead for every user (bonus power, power drain, room effects, lifeform detection, HACK_DOORS, custom teleport): a Zoltan's bonus power lasts through its death hold = original"),
  ('Mind control resistance stat', 'option resistsMindControlStat', 'on', 'verified', 'crew', 'CrewStat; MindSystem::OnLoop and CombatAI::UpdateMindControl read RESISTS_MIND_CONTROL, elsewhere IS_TELEPATHIC: three enemy crew queued, plain and isTelepathic-only taken, resistsMindControl resists = original'),
  ('Advanced crew tooltips; newline between tooltips', 'options advancedCrewTooltips, insertNewlineForMultipleCrewTooltips', 'on', 'verified', 'ui', '`HsCrewTooltips`; crew box tooltip frame = original'),
  ('Tile-based crew movement', 'option alternateCrewMovement', 'on', 'verified', 'crew', "`HsTileMovement`; a walk ends on the original's room and tile; the seeded full runs"),
 ],
 'game/Ship/CustomCrystalShard.cpp': [
  ('Crystal shard owner fix; custom crystalShard augments', 'always; option crystalShardFix (default on)', ['crystalShard'], 'implemented', 'weapons', "CRYSTAL_ARMOR shard owned by its ship; one augment per weapon type on a hit: laser, 3-shot flak and missile shards flagged and owned as in the original, beam seen in frames, hull loss with all five 23 on both sides, iteration order from the libstdc++ map port (only indirectly seen); the bomb shard goes straight to a shuffled room of the enemy and lives 2.2 s on both sides (the room is a random draw); a laser or missile shard's target is the room centre from the start, so it flies at that room once in the enemy's space"),
 ],
 'game/Ship/CustomLockdowns.cpp': [
  ('Door lockdown shards per side, custom lockdown durations and door health', 'content', ['lockdown'], 'verified', 'systems', '`HsLockdowns` parses and applies colour, anims and canDilate; the Lua lockdown definition model = original; the drawn colour and anims are not compared; the shard frame = original'),
 ],
 'game/Ship/CustomShips.cpp': [
  ('Custom ships: crew/system limits, rooms, crew list, reactor, noJump, noFuelStalemate, automation', 'content', ['customShip', 'crewLimit', 'noJump', 'noFuelStalemate'], 'verified', 'ships', '967 definitions vs the XML; hangar starts = original (crew species and rooms, weapons, drones, systems, reactor, hull, resources)'),
  ('Enemy weapons start powered and pre-ignited', 'option enemyPreigniterFix', 'on', 'verified', 'weapons', '= original'),
  ('Warning light position, artillery gib mounts, cloak render, hide hull while exploding', 'options warningLightPositionFix, artilleryGibMountFix, cloakRenderFix, hideHullDuringExplosion', 'on/on/on/off', 'verified', 'render', "all four compared (warning flames at the original's positions with and without the fix; artilleryGibMountFix: mount rows = original, gib frames structural, HS_RENDER.md; hideHullDuringExplosion: rows = original, frames structural; boss jump-out frames, HS_UI.md). The lamps under a cloak are the cloaking room's `_glow` image on a 2 s triangle while the cloak is on (`Cloaking.drawRoomFloor`, vanilla too) = original frames"),
 ],
 'game/Ship/OxygenWithoutSystem.cpp': [
  ('Rooms keep oxygen without an oxygen system; system accessors guard missing systems', 'option oxygenWithoutSystem; accessors always', 'on', 'verified', 'systems', "removing the oxygen system keeps the rooms' levels and stops the refill; they drain as without a system = original (room levels every 4 s equal; the ship percentage one tick apart); a re-added system refills"),
 ],
 'game/Ship/Room_Extend.cpp': [
  ('Room extension data (time dilation, erosion, stat boosts)', 'content', '-', 'implemented', 'systems', 'HsRoomSys / Room.extend (systems, weapons, crew)'),
 ],
 'game/Ship/ShipManager_Extend.cpp': [
  ('ShipManager extension data', 'content', '-', 'implemented', 'ships', 'HsShipState'),
 ],
 'game/Ship/ShipSystems/ArtillerySystem.cpp': [
  ('Targetable artillery and its hotkeys', 'option targetableArtillery', ['targetableArtillery'], 'verified', 'systems', 'aiming (`HsArtillery`); aim_artillery1-4 hotkeys in `HotkeyManager`; two artillery via AddSystem, GetSystem(11) the last, hotkeys arm each = original'),
 ],
 'game/Ship/ShipSystems/CustomSuperShield.cpp': [
  ('Augment super shields, colours, textures, bars above 5', 'content', ['superShield'], 'verified', 'systems', '12 + 3 = 15, drone add, InstantCharge, save/load; bars above 5 and the enemy bar and ellipse frames = original'),
 ],
 'game/Ship/ShipSystems/CustomSystems.cpp': [
  ('Custom systems (temporal), levels, exclusivity, clonebay/medbay/mind variants, store replacement, system limits', 'content', ['customSystems', 'temporal'], 'verified', 'systems', 'system start state of the hangar layouts = original apart from a few values; dilation rates = original; temporal AI and box read against the source only (TemporalSystem row)'),
  ('Lua-defined custom systems (`<customSystem>`, ids from 21, with the box events of `lua/InternalEvents.cpp`): the system, its box, box events, RemoveSystem', 'content/lua', '-', 'verified', 'systems', '`HsCustomSystem`, `HsSystemBox` (CreateSystemBoxes rebuilds, SYSTEM_BOX_MOUSE_CLICK to every box), CombatControl selectedSelfRoom; HS example mod (`Mod Files/`) absorber compared with the original: CONSTRUCT_SHIP_SYSTEM with the constructor\'s power in CreateSystems\' order (shields first), `subSystem="true"` systems and the dynamic subsystem row, boxes made at LinkShip, crew manning (any crew in the room mans it, the console and bBoostable make it active), player and enemy boxes, the person icon, the stretched wire, save and reload, a second AddSystem of a type (`HsSystemInstall.duplicate`)'),
  ('Shields without a shield system', 'option shieldWithoutSystem', 'off', 'verified', 'systems', '`HsSuperShield.hasShieldObject`: a super shield without a shield system; `HsDetachedShields`: ShipManager.shieldSystem in room -1, constructed first, out of vSystemList = original'),
  ('Dual medical (medbay and clonebay)', 'option dualMedical', 'off', 'implemented', 'systems', 'store replacement fallback'),
 ],
 'game/Ship/ShipSystems/ErosionEffect.cpp': [
  ('Erosion: system integrity loss, partial breaches, repair multiplier', 'content', ['erosion'], 'implemented', 'weapons', 'MODULAR_CHARGE_CHAOS_FIRE; open-wall order = original (column by column); the tile pick is not compared; room animation missing'),
 ],
 'game/Ship/ShipSystems/HackingSystem.cpp': [
  ('Hacking sound loop only while hacking', 'always', 'every run', 'implemented', 'systems', "hackLoop is one continuous loop while hacking, slid out when it stops, as in the original (Hacking.hsShipSoundLoop)"),
 ],
 'game/Ship/ShipSystems/OxygenSystem.cpp': [
  ('OxygenSystem::OnLoop/GetRefillSpeed rewrite', 'always; option oxygenRefillFix', 'every run (fix off)', 'verified', 'systems', 'the same rule as vanilla; the room refill per game second = original'),
 ],
 'game/Ship/ShipSystems/SystemDescriptionFixes.cpp': [
  ('Medbay/teleporter/clonebay level descriptions', 'always', 'every run', 'verified', 'systems', 'the upgrade box of the medbay = original; same text path for the other two'),
 ],
 'game/Ship/ShipSystems/System_Extend.cpp': [
  ('System extension data (additionalPowerLoss)', 'content/lua', '-', 'verified', 'systems', "a SHIP_LOOP addition alone keeps the bars and lowers GetMaxPower; with the script's own CheckMaxPower (Multiverse sys-limit.lua) shields 8 go to 5 (the loss is applied before SHIP_LOOP, CustomCrew.cpp ShipManager::OnLoop) = original"),
 ],
 'game/Ship/ShipSystems/TemporalSystem.cpp': [
  ('Temporal system: room dilation, AI targets, box UI, save', 'content', ['temporal'], 'verified', 'systems', "dilation rates = original (x4.00 / x0.12); start state of temporal ships = original; AI, box rules and lockdown shards read against TemporalSystem.cpp (a hacking pulse locks it as GetLocked, a target at hull 0 keeps its dilation, also after the destroyed ship went, until its timer ends or the player jumps (G_->GetShipManager(1) stays set until the next location); a save names the target room only while the save holds its ship, a load without it stops the system with the cooldown lock (`GameplaySaveRefsChecks`); lockdown shards dilate by their room); AI and box not run against the original; touch layout: the box's two buttons on the open system panel (ANDROID.md), `GameplayParityTemporalChecks`"),
 ],
 'game/Ship/ShipSystems/TemporalSystemVTable.cpp': [
  ('Temporal system vtable', 'content', ['temporal'], 'implemented', 'systems', 'see TemporalSystem'),
 ],
 'game/Ship/StatBoost.cpp': [
  ('Stat boosts: every type, condition, target, priorities, stacks, timed/room boosts, per-frame evaluation', 'content', ['statBoost'], 'verified', 'crew', "boost loop = original for every player ship and the power scenarios; realBoostId in HS order (the weapon blueprints' boosts first, then hyperspace.xml's) = original; saves carry ids=2, older saves are mapped; MULT, FLAT, SET (two at one priority), FLIP, MIN, MAX, REPLACE_POWER, a recursive statBoost, healthFractionReq, fireCount, extraConditions, systemList with power scaling, whiteList, maxStacks, oxygenReq, manning, silenced, powerCooldown, powerCharges, bonusPower, three sources stacking, augment boosts added and removed mid-run, and every shipTarget and crewTarget (CREW_TARGET, TARGETS_ME, OTHER_ALL, ORIGINAL_OTHER_SHIP, the CURRENT_/ORIGINAL_ crew targets) = original at time marks; a dying crew member's boosts last until bDead (Functional is !IsDead), extraConditions idle/moving are IsBusy/AtFinalGoal; REPLACE_GROUP not compared (no MV use), SET_VALUE has no XML name in HS"),
 ],
 'game/UserInterface/AdditionalWeaponSlots.cpp': [
  ('More than four weapon / drone slots', 'content', '-', 'verified', 'ui', '`Ship` crosshair names for slots 5-10, cursor fallback, artillery aiming; six weapon boxes and the AUTOFIRE button left where four slots put it = original (MU_FED_BATTLESHIP); HS adds no hotkeys past four (`weapon1..4`, `drone4..6`); five drone boxes (hotkeys 5-9, tooltips, a subsystem\'s tooltip over the fifth) = original; the ArmamentHotkey hooks and DroneControl::OnLoop\'s renumbering (a weapon box past four takes drone1.., drone boxes after five or more weapon boxes shift, without weapons they start on weapon1..4, past six drone boxes at max(weapons, 10 - drones)) = `HsHotkeys.armamentHotkeyName` for keys and box labels and numbers; the tooltips name the settings hotkey weapon<n> / drone<n> of the box\'s own number, untouched by the hooks: five weapon boxes and two drone boxes read 1-4, "None", 5, 6 under labels 1-7 = original (`PlayerShipUI.armamentTooltipKey`)'),
 ],
 'game/UserInterface/ArtilleryBarFix.cpp': [
  ('Artillery charge bar by power', 'always', 'every run', 'verified', 'systems', '= original'),
 ],
 'game/UserInterface/CloneQueue.cpp': [
  ('Clone queue UI', 'option enhancedCloneUI', 'on', 'verified', 'ui', "`HsCloneQueue` (no wheel: HS never calls OnScrollWheel); clone bay added, two crew dead and queued, the survivor's power cooldown charges at the original's rate; frames structural"),
 ],
 'game/UserInterface/CommandConsole.cpp': [
  ('HS command console', 'option console', 'on', 'verified', 'ui', "one debug console for vanilla and mods ([CONSOLE.md](CONSOLE.md)), HS's commands 1:1, the input box is the port's console window; command effects = original (HS_UI.md); SWITCH / SWITCHALL rebuild the player ship (still the player's ship from an enemy blueprint: start power, vision, shields; SWITCHALL vSystemList by id) = original; AUG as ShipManager::AddAugmentation (below three, no full box) = original; EVENT as WorldManager::CheckLoadEvent (ClearLocation, a new scene, CreateLocation) = original"),
 ],
 'game/UserInterface/CooldownNumbers.cpp': [
  ('Numeric weapon cooldowns', 'option showNumericalWeaponCooldown', 'on', 'verified', 'weapons', 'weapon bar text pixels = original frame of a fight'),
 ],
 'game/UserInterface/Credits.cpp': [
  ('Credits music replaceable by events (GameOver::OnLoop)', 'always', ['customCredits'], 'implemented', 'ui', '`HsCredits` (altCreditSystem + customCredits: text, background, music replaced by the victory event); default text, background and roll speed = original on the console path (the offset grows by a constant per frame, not with time); music replaced by an event: the `<win music="milkyway">` playlist starts 12.5 s after the victory (StopPlaylist, victory sound; `GameOverWindow.VICTORY_MUSIC_TIME`) = original'),
 ],
 'game/UserInterface/CrewBox_Extend.cpp': [
  ('Crew box extension: ability bars, power buttons, tooltips', 'content', ['power'], 'verified', 'crew', "power effect, finish and temporary effect animations, temporary power strips with baseVisible and stat boost animations are drawn (`HsCrewRender`); the crew box frames = original; paused, mouse on and off: the ability bars of a cooling power, a charged power (1 of 3), a running temporary effect, a shared power resource and a ready power, and the health bars, pixel for pixel = original (the boxes' see-through background and the random crew colours left out)"),
 ],
 'game/UserInterface/CrewManifestVTable.cpp': [
  ('Crew manifest vtable', 'content', '-', 'verified', 'ui', '`ShipWindow` routes MouseUp to the paged manifest; frame = original'),
 ],
 'game/UserInterface/CustomColors.cpp': [
  ('UI colours: textButtons, systemDetails; choice colours', 'content', ['textButtons', 'systemDetails', 'customChoiceColors'], 'verified', 'render', "jump, autofire and pause buttons = original frames; systemDetails not seen on a frame; choice colours normal and hover = original; blue_option / disabled from the source; choice colours unused by MV"),
 ],
 'game/UserInterface/CustomCommandGui.cpp': [
  ('Command GUI extensions (more crew, drone stations)', 'content', '-', 'verified', 'ui', "crew paging (8 a page, page buttons, tooltips), right-drag reorder (MoveCrewMemberToSpot, CustomCrewManifest.cpp; the dragged box follows the mouse, no skills panel) and the MIND_ORDER boxes (mind-controlled enemies after the crew, nine on one page, red boxes) = original frames (box colour matched to the original's pixels); drone stations saved"),
 ],
 'game/UserInterface/CustomCrewManifest.cpp': [
  ('Paged crew manifest, rename input, dismiss sound', 'always (pages); options', 'every run', 'verified', 'ui', '`ShipWindow` (eight boxes a page, effective crew limit, drag swap, rename input, dismiss sound): pages 1 and 2 of ten crew = original (crew looks are random per run); the crew member past the limit in its own box at x 146 right below the over-capacity DropBox, drawn after it = original (tests/overcap.mjs); rename and dismiss sound not compared'),
 ],
 'game/UserInterface/CustomEquipment.cpp': [
  ('Equipment over capacity, cargo, augment pages, dummy slots', 'options multipleOverCapacity, showDummyEquipmentSlots', 'on (dummy 0.3)', 'verified', 'ui', "`HsEquipment` and `ShipEquipmentPanel`: cargo, over-capacity box and its pager = original. Augment boxes in blueprint-name order (ShipInfo::augList is a std::map; vanilla too) and a Lua Equipment add that overflows opens the equipment tab (Equipment::Open) = original; the sell value of the hovered box (MouseMove), InfoBoxes at y 134 = original; multipleOverCapacity changes only the event rewards (IsCompletelyFull): with a full hold the store's weapon and drone boxes stay inactive with the max_weapons tooltip = original"),
 ],
 'game/UserInterface/CustomHotkeys.cpp': [
  ('Extra HS hotkeys in the controls screen', 'always', 'every run', 'verified', 'render', '`HsHotkeys`: four pages = original; names and default keys = original'),
 ],
 'game/UserInterface/CustomReactor.cpp': [
  ('Reactor price tables per ship', 'content', ['customReactor'], 'verified', 'ships', 'prices and bars = original; the reactor InfoBox takes the system box width (333 with Hyperspace alone, 343 with Multiverse) = original'),
 ],
 'game/UserInterface/CustomShipSelect.cpp': [
  ('Hangar: custom ship pages, buttons, A/B/C variants, ship info', 'content', ['customShip'], 'verified', 'ships', "hsShipsProbe: 123 entries, order, 18 pages, cycling, run start (against the XML); hangar and list frames = original (uninstalled-slot style, artillery slot, crew outlines, tutorial order); under the list's open tutorial box the type tabs and page arrows take no hover (ShipSelect::MouseMove 1.6.14 and CustomShipSelect.cpp:1604 return while the tutorial is open; Hangar & AE diagnostic)"),
  ('Advanced Edition forced on, toggle hidden', 'option forceDlc', 'on', 'implemented', 'core', 'MainGame/HangarPresentation; hs-core MV value check'),
  ('Hangar extras: reactor/missile/drone/crew counts, ship achievements', 'options showReactor, extraShipInfo, showShipAchievements', 'on', 'verified', 'ui', '`HsHangarUi`: hangar, reactor hover and ship-victory tooltip = original frames (crew names random); augment pager and dummy slots from `hs-hangar.mjs` only'),
 ],
 'game/UserInterface/CustomSpaceStatus.cpp': [
  ('Space status: several hazards shown together', 'always', 'every run', 'verified', 'ui', "two hazards at once, icons = original; the scene under the stack (the beacon's backdrop under sun and asteroids, a nebula hiding the rest) and the ASB tooltip's fleet variant from dangerZone (the fleet behind the scene) follow the original"),
 ],
 'game/UserInterface/CustomStore.cpp': [
  ('Custom stores, pages, purchase limits, arrow keys', 'content', ['customStore', 'store'], 'verified', 'ships', 'hsShipsProbe: 65 stores, 257 pages, 1445 boxes for seed 1, save round trip (against the XML; store contents not compared with the original); store layout = original (contents are random)'),
 ],
 'game/UserInterface/CustomStoreBox.cpp': [
  ('System store box does not sell installed systems', 'always', 'every run', 'verified', 'ships', 'both confirm texts, their centring and the store dimmed under them with no CLOSE button = original frames; Escape over the confirm closes the store = original; item InfoBoxes 323 wide, the custom store crew box at y 159, prices on boxes the ship cannot take = original'),
 ],
 'game/UserInterface/CustomTabbedWindow.cpp': [
  ('Custom tabs in the ship window', 'option customTabs', 'absent', 'verified', 'ui', 'tab events, window position, draw order and equipment_main_2 = original frames (HS_UI.md)'),
 ],
 'game/UserInterface/CustomUpgrades.cpp': [
  ('Upgrade screen: ship rename, cost threshold, second column', 'options renameShipInRun, systemNoPurchaseThreshold', 'on (999, "--")', 'verified', 'ui', '`HsUpgrades` + `ShipWindow` (paged system boxes 8/4, rename input, price threshold text; `hs-wp2ui.mjs`); two power-bar columns over 8 bars and the levels box scrolled to the reached level (InfoBox takes the ship system\'s maximum) = original (shields at level 10); 16-level shields and 15-level drones (MV PLAYER_SHIP_CIRCLE) and the bars still to buy (HS: the 1.6.9 colour, no hover) = original; the column numbers over 16+ bars, the window x from the widest system levels box (Multiverse\'s 10 px left, HS_UI.md), the scrolled prices at the vanilla x and "--" past the price list = original (a 24-level ship)'),
 ],
 'game/UserInterface/EnemyShipIcons.cpp': [
  ('Enemy ship icons on the target box', 'content', ['shipIcon', 'shipIcons'], 'verified', 'render', "an Auto-Scout's icons on screen with their tooltips = original frames"),
 ],
 'game/UserInterface/Equipment_Extend.cpp': [
  ('Equipment extension data', 'content', '-', 'implemented', 'ui', '`HsEquipment.State` holds what `Equipment_Extend` adds (extra cargo, over-capacity list, pages); saved with the run'),
 ],
 'game/UserInterface/EventButtons.cpp': [
  ('Event buttons (image buttons, text buttons, colours, hideInactive, layout, tooltips, click queues event, save)', 'content', ['eventButton'], 'verified', 'render', "outline geometry = original frame; text buttons (base image, chamfer, label, colours, tooltips) = original frames; a click on an active button queues its event, an inactive one nothing = original; a queued empty event opens no box, as in the original; idx drifts on reload"),
 ],
 'game/UserInterface/EventTooltip.cpp': [
  ('Event choice reward tooltips', 'option eventTooltips', 'on', 'verified', 'render', 'row height, hit box and the panel = original; vanilla too: a choice with rewards takes its height and hover area from the box'),
 ],
 'game/UserInterface/HullNumbers.cpp': [
  ('Hull numbers, hull bars, player HP colour fix', 'options hullNumbers, hullBars, playerHpColorFix', ['hullNumbers', 'hullBars'], 'verified', 'render', "fight crops = original frames; enemy number by TextLibrary::currentLanguage (HS's es/it/ja `enemyText`) = original; boss frame: `bossText` in the title field = original; MV's type 3 in ja/zh-Hans is the 3 px size-by-ID font, a speck in the original too; touch layout: after the box's HULL label, centred on its 12-row tab, off the hull bar (port layout, `GameplayParityHullNumberChecks`)"),
 ],
 'game/UserInterface/MainMenu.cpp': [
  ('Main menu without the ITB button; title screen, logo, splash', 'always / titleScreen', ['titleScreen'], 'verified', 'render', 'main menu = original frame; only cursor and Steam footer differ'),
 ],
 'game/UserInterface/MoreInfoButton.cpp': [
  ('More Info toggle (altMode)', 'always', 'every run', 'verified', 'render', 'hover tooltip and the toggled weapon tooltip on screen = original frames; every place on and off = original, the mode applied at CommandGui::OnLoop, touch by holding ([HS_UI.md](HS_UI.md#more-info-button-moreinfobuttoncpp-multiverses-magnifier))'),
 ],
 'game/UserInterface/RedesignedTooltips.cpp': [
  ('Redesigned weapon/crew/drone/augment tooltips', 'options redesigned*Tooltips', 'on (weapon/drone/augment)', 'verified', 'ui', "`HsTooltips`, `InfoPanel`, `NativeTooltip` = original frames (HS_RENDER.md); `MouseControl:MeasureTooltip` = original text block; a script's MouseControl tooltip (tooltip, title, InstantTooltip, QueueStaticTooltip, overrideTooltipWidth, RenderTooltip, bHideMouse) drawn as MouseControl::OnRender draws it, reset every frame = original rows and frames, MV's addon icon tooltip (HS_UI.md)"),
 ],
 'game/UserInterface/RenderReactorBar.cpp': [
  ('Reactor bar beyond 25 bars', 'always', 'every run', 'verified', 'render', "27 bars and `+N` above 29 (`PlayerShipUI.drawReactorPower`); text position, 27 and 32 bars = original"),
 ],
 'game/UserInterface/SaveFile.cpp': [
  ('HS save files: prefix, backup, transfer, inheritMode', 'always / saveFile', 'prefix mv, inheritMode 2', 'n/a', 'core', 'prefix and inheritMode are replaced: a save holds its profile, a new save starts fresh (FORCE_NEW)'),
 ],
 'game/UserInterface/ScrollingChoiceBox.cpp': [
  ('Scrolling event choice box', 'always', 'every run', 'verified', 'render', 'long event frames = original, clipped from the first frame'),
 ],
 'game/UserInterface/Store_Extend.cpp': [
  ('Store extension data', 'content', '-', 'implemented', 'ships', 'HsStoreState'),
 ],
 'game/UserInterface/SystemBox_Extend.cpp': [
  ('System box extension, SystemBox Lua events', 'content/lua', '-', 'implemented', 'systems', "construct, location, mouse, key pre-empt from Lua; the enemy's boxes' move and render events and the hotkeys' order against KEY_DOWN: `GameplayParityR34Fire11Checks`; moves once a frame, every key, the clicks the original's boxes keep, the hangar's boxes, the running battery's lock: `GameplayParityR34Fire12Checks`; the hangar boxes' pSystem on the hangar's ShipManager, `ships.player` in the hangar, Right and Left rebuilding the one ship shown, the battery after an ion: `GameplayParityR34Fire13Checks`; the hangar ShipManager's constructor, loop and render events and the run keeping it: `GameplayParityR34Fire14Checks`; each compared with a recorded run of the original"),
 ],
 'game/UserInterface/TileBasedCrewMovement.cpp': [
  ('Right-click door opening; tile-based movement', 'options rightClickDoorOpening (default on), alternateCrewMovement', 'on', 'verified', 'ui', '`HsTileMovement`, PlayerShipUI (teleportMove not ported); a right click opens and closes a door = original'),
 ],
 'game/Utilities/CustomLocalization.cpp': [
  ('Custom languages and font overrides', 'content', ['languages'], 'verified', 'ui', "`LanguageFonts` (`<languages>`, `fontOverride` through the TrueType layout), `Translator` (per-language mod texts), `LuaAdaptersSweepLang` (GetFontData, LoadFile, font_text_width, GetText by language, Settings.language/languageSet, GetHotkey/GetHotkeyName, easy_printAutoShrink); Korean, Japanese and English (Hyperspace alone) and Multiverse in Japanese: every row = original (text measuring and wrapping in every font, font_text_width), frames of menu/options/chooser/hangar/event/draw; HS keeps 1.6.9's line breaking (Chinese rules for zh-Hans only); MV has none"),
 ],
 'game/Utilities/CustomTextStyle.cpp': [
  ('Text styles in strings', 'option customTextStyle', 'absent', 'verified', 'render', 'colours, wrap and leading spaces = original frame (HS_UI.md)'),
 ],
 'game/Utilities/Input.cpp': [
  ('Mouse event routing; right-button release to system control', 'always', 'every run', 'implemented', 'ui', "right-button release drops the clone-bay crew pickup (HsCloneQueue.rButtonUp); the wheel goes through ON_MOUSE_SCROLL first, then OnScrollWheel's order (scrolling tooltip, event box, crew tab, equipment tab, else the crew list page whatever window is open; `GameplayParityPsU2Checks`); not compared with a recorded run"),
 ],
 'game/Utilities/LazyResourceLoading.cpp': [
  ('Lazy image loading', 'always; option disableLazyImageLoading', 'every run', 'n/a', '-', 'our loader is lazy'),
 ],
 'game/Utilities/Renderer.cpp': [
  ('Window setup (WINE detection)', 'platform', '-', 'n/a', '-', '-'),
 ],
 'game/Utilities/Resources.cpp': [
  ('hyperspace.xml two-pass parse: version check, options, feature nodes', 'always', 'every run', 'implemented', 'core', 'HsConfig; MV values asserted by tests/hs-core.mjs (HS_EXPECT=mv); repeated blocks and errors as Resources.cpp handles them (above)'),
 ],
 'overrides/FileHelper.cpp': [
  ('User folder and save paths', 'platform', '-', 'n/a', 'core', 'loader storage'),
 ],
}

counts = Counter()
if data:
    for f in glob.glob(os.path.join(data, '*.xml')):
        t = open(f, encoding='utf-8', errors='replace').read()
        t = re.sub(r'<!--.*?-->', '', t, flags=re.S)
        for m in re.finditer(r'<([A-Za-z_][\w.\-]*)[\s/>]', t):
            counts[m.group(1)] += 1


def mv(uses):
    if isinstance(uses, str):
        return uses
    if not data:
        return ', '.join(f'`{u}`' for u in uses)
    return ', '.join(f'`{u}` {counts.get(u, 0)}' for u in uses)


HOOK = re.compile(r'^\s*(HOOK_(?:METHOD|STATIC|GLOBAL)(?:_PRIORITY)?)\s*\((.*)$', re.M)
by_file = {}
for root, _, files in os.walk(os.path.join(hs, 'src')):
    for fn in sorted(files):
        if not fn.endswith('.cpp'):
            continue
        p = os.path.join(root, fn)
        rel = os.path.relpath(p, os.path.join(hs, 'src')).replace(os.sep, '/')
        t = open(p, encoding='utf-8', errors='replace').read()
        t = re.sub(r'/\*.*?\*/', lambda m: chr(10) * m.group(0).count(chr(10)), t, flags=re.S)
        t = re.sub(r'^\s*//.*$', '', t, flags=re.M)
        hooks = []
        for m in HOOK.finditer(t):
            parts = [a.strip() for a in m.group(2).split(',')]
            name = parts[0] if m.group(1).startswith('HOOK_GLOBAL') else parts[0] + '::' + parts[1]
            if 'PRIORITY' in m.group(1):
                name += '(' + (parts[1] if m.group(1).startswith('HOOK_GLOBAL') else parts[2]) + ')'
            hooks.append(name)
        if hooks:
            by_file[rel] = hooks

missing = sorted(set(by_file) - set(FILES))
stale = sorted(set(FILES) - set(by_file))
if missing or stale:
    sys.exit(f'catalogue out of date: missing {missing}, stale {stale}')

rows = [(f, i, r) for f in sorted(by_file) for i, r in enumerate(FILES[f])]
status = Counter(r[3] for _, _, r in rows)
def is_used(r):
    if r[1] == 'platform':
        return False
    if isinstance(r[2], str):
        return r[2] not in ('-', 'off', 'absent')
    return not data or sum(counts.get(u, 0) for u in r[2]) > 0


used = [r for _, _, r in rows if is_used(r)]
used_status = Counter(r[3] for r in used)
total = sum(len(h) for h in by_file.values())
lines = []
lines.append(f'Generated by `tools/hs-tags/gen-hs-catalogue.py` from FTL-Hyperspace 1b05a07 `src/` '
             f'({len(by_file)} files, {total} active hooks, {len(rows)} features)'
             + (' with MV 5.5.1 uses counted in the merged data' if data else '') + '.\n')
lines.append('Status of all features: ' + ', '.join(f'{k} {status[k]}' for k in ('verified', 'implemented', 'partial', 'missing', 'n/a')) + '.\n')
lines.append('Features MV uses or switches on: ' + ', '.join(f'{k} {used_status[k]}' for k in ('verified', 'implemented', 'partial', 'missing', 'n/a')) + '.\n')
lines.append('| Feature | HS file | Hooks | Gate | MV uses | Status | Area | Notes |')
lines.append('|---|---|---|---|---|---|---|---|')
for f, i, (feature, gate, uses, st, owner, evidence) in rows:
    lines.append(f'| {feature} | `{f}` | {len(by_file[f]) if i == 0 else ""} | {gate} | {mv(uses)} | **{st}** | {owner} | {evidence} |')
lines.append('\n<details><summary>Every hook by file</summary>\n')
for f in sorted(by_file):
    lines.append(f'- `{f}`: ' + ', '.join(by_file[f]))
lines.append('\n</details>\n')
open(out, 'w', encoding='utf-8', newline='\n').write('\n'.join(lines))
print(f'{len(by_file)} files, {total} hooks, {len(rows)} features; ' + ', '.join(f'{k} {v}' for k, v in status.items())
      + '; MV-used: ' + ', '.join(f'{k} {v}' for k, v in used_status.items()))
