# Monster Militia

[![Build](https://github.com/seferlian/mod-monstermilitia/actions/workflows/build.yml/badge.svg)](https://github.com/seferlian/mod-monstermilitia/actions/workflows/build.yml)
[![License: PolyForm Shield 1.0.0](https://img.shields.io/badge/license-PolyForm%20Shield%201.0.0-blue)](LICENSE)

Monster Militia is a hostile-mob overhaul for Minecraft 1.12.2. Vanilla mobs stop wandering around
and start working together: a zombie that hears you digs through the wall you are hiding behind, a
skeleton shoots from a tower it reached over a bridge of its own planks, a creeper opens the wall of
your base, and the rest of the pack follows. Mobs equip weapons and armor, use shields, ender pearls,
buckets of lava, lit TNT and — when HBM's Nuclear Tech is installed — its guns and grenades. Animals
are not safe either, and hitting one mob makes it and its neighbours come for you.

Everything is server side and configurable: what counts as an attacker or a target, when the mod is
active (day time, moon phases, dimensions), how hard blocks resist digging, how large the mob
equipment pool is, and whether other mods may veto block breaking or placing.

## Minecraft 1.12.2

The mod targets **Minecraft 1.12.2 / Forge 14.23.5.2847** and builds with
[RetroFuturaGradle](https://github.com/GTNewHorizons/RetroFuturaGradle).

* Gradle 8.8 itself runs on **Java 17+**: locally the launcher JVM is picked by `dev.bat`, in CI by
  `actions/setup-java`. The mod is compiled with a **Java 8** toolchain (`java.toolchain` in
  `build.gradle`) that Gradle provisions automatically through the foojay resolver declared in
  `settings.gradle`, so no JDK 8 has to be installed by hand.
* `gradlew build` produces `build/libs/monstermilitia-1.12.2-1.2.3.jar` — already reobfuscated,
  ready to be dropped into a `mods/` folder.
* `gradlew runClient` starts the dev client (config is written to `run/config/monstermilitia.cfg`),
  `gradlew runServer` the dev server.
* The mod id is `monstermilitia`: it names the config files (`config/monstermilitia.cfg`,
  `config/monstermilitia_equipment.cfg`) and is the id other mods use in their dependencies.

### Running

The `gradlew` script validates `JAVA_HOME`, and on this machine `JAVA_HOME` points at a Java 8 JRE
that no longer exists. Use `dev.bat`: it picks a valid JDK for the Gradle launcher itself (JDK 21
from `~/.gradle/jdks`, then 17, then anything) and forwards every argument to Gradle.

```bat
dev.bat              :: start the dev client (= dev.bat runClient)
dev.bat runServer    :: start the dev server
dev.bat build        :: build build/libs/monstermilitia-1.12.2-1.2.3.jar
dev.bat runClient --debug-jvm   :: wait for a debugger on port 5005
```

* **VS Code** — `Ctrl+Shift+B` runs `MC: runClient (dev client 1.12.2)`, or `Ctrl+Shift+P` →
  `Tasks: Run Task` → `MC: ...`. The tasks are in `.vscode/tasks.json`, and `.vscode/settings.json`
  points the Java/Gradle extensions at the JDK 21 (build) and JDK 8 (toolchain) installations.
  With the *Gradle for Java* extension the same runs are also listed in the Gradle view under
  the root project → `Tasks → other` (`runClient`, `runServer`, `runObfClient`, `runObfServer`, ...).
* **IntelliJ IDEA** — Gradle tool window → `Tasks → other → runClient`; set
  *Settings → Build Tools → Gradle → Gradle JVM* to the JDK 21 above.
* **Plain terminal** — `.\dev.bat build` / `.\dev.bat runClient`.

### Public API

Other mods can veto militia actions (claims, protected regions, ...):

```java
MonsterMilitiaAPI.setMilitiaControl(new MilitiaControl() {
    @Override
    public boolean canMilitiaBreakBlock(World world, BlockPos pos) {
        return !MyClaimManager.isProtected(world, pos);
    }

    @Override
    public boolean canMilitiaPlaceBlock(World world, BlockPos pos) {
        return !MyClaimManager.isProtected(world, pos);
    }
});
```

`MonsterMilitiaAPI` also exposes `getMilitiaWorld(World)`, `isMilitiaAttacker(Entity)`,
`isMilitiaTarget(Entity)`, `isRetaliatingAttacker(Entity)`, `isMilitiaActive(World)`, `getWorldDay(World)`,
`isModEnabled()` and `setModEnabled(boolean)`. The `MilitiaControl`
interface has state aware overloads (`canMilitiaBreakBlock(World, BlockPos, IBlockState)`,
`canMilitiaPlaceBlock(World, BlockPos, IBlockState)`) that default to the position based methods.

### Command

```
/militia <on|off|status>
```

| Subcommand | Effect |
| --- | --- |
| `on` | Enables the mod; the next active tick of every loaded world rebuilds the militia |
| `off` | Disables the mod immediately: targets are dropped, militia goals removed, retaliating mobs calmed down and the block damage memory cleared |
| `status` | Shows whether the mod is enabled, whether the militia is active in the sender's world, the number of tracked attackers/targets and the number of retaliating mobs |

The command requires permission level 2 (operators, command blocks). In a single player world the
**creative mode of the host** is accepted as well, so a world created without cheats can still be
switched off. The value is written to `config/monstermilitia.cfg` (`enable_mod`), so it survives a
restart; with `enable_mod = false` the mod does nothing at all until it is turned back on.

### Config (`config/monstermilitia.cfg`, category `general`)

Every id list accepts registry names (`minecraft:zombie`, the namespace is optional) and/or
`#fully.qualified.ClassName` entries, which also match subclasses. Several ids may be separated by
commas. Unknown entries are skipped with a warning in the log, they never crash the game.
Changing the file while the game runs is applied on the next config (re)load.

| Key | Default | Meaning |
| --- | --- | --- |
| `enable_mod` | `true` | Master switch, changed by `/militia on\|off` |
| `militia_overworld` | `ALWAYS` | Surface militia: `ALWAYS`, `NEVER` (moon phases: `active_days`) |
| `militia_underground` | `ALWAYS` | Underground militia: `ALWAYS`, `NEVER` (moon phases: `active_days`) |
| `militia_nether` | `true` | Allow militia in the Nether |
| `militia_dimensions` | `true` | Allow militia in modded dimensions |
| `kill_mobs_daytime` | `true` | Militia mobs burn in daylight under the open sky, unless they wear a helmet; shade, roofs, rain and water protect them, like the vanilla sun burn (`false` also stops the vanilla sun burn of zombies and skeletons) |
| `attack_animals` | `true` | Mobs also target animals |
| `attack_other_mobs` | `false` | Mobs may attack other monsters (friendly fire) |
| `inject_vanilla_goals` | `true` | Add animal/golem/snowman target goals to attackers |
| `enable_passive_retaliation` | `true` | Mobs from `retaliating_attackers` fight back after a player hits them |
| `retaliation_timeout` | `200` | Ticks a retaliating mob keeps hunting its attacker |
| `retaliation_damage` | `2.0` | Damage a retaliating mob deals when it reaches the player (`0` = no forced damage) |
| `retaliation_attack_range` | `2.0` | Distance (in blocks) at which a retaliating mob hits the player |
| `retaliation_attack_interval` | `20` | Ticks between two hits of a retaliating mob |
| `retaliation_group_radius` | `16.0` | Radius (in blocks) in which mobs of the same type join the fight when one of them is hit (`0` = only the hit mob retaliates) |
| `target_players` | `true` | Players are valid militia targets |
| `aggro_range` | `120` | Horizontal target search radius in blocks |
| `aggro_vertical_range` | `32` | Vertical part of the target search box |
| `xray_attacks` | `false` | Mobs from `enable_xray_for` ignore line of sight when picking a target (no separate radius, the whole `aggro_range` box is used) |
| `passive_days` | `0` | World age in days before the militia starts |
| `hot_radius` | `64` | Mobs this close to a player (or to their own target) are processed every tick |
| `cold_interval` | `30` | Ticks between updates of mobs outside `hot_radius` |
| `dig_interval` | `8` | Ticks between digging attempts of one mob |
| `bridge_interval` | `20` | Ticks between two bridge blocks or stair steps of one mob |
| `target_search_interval` | `10` | Ticks between target searches of a hot mob |
| `nav_interval` | `10` | Ticks between navigation updates |
| `burn_interval` | `20` | Ticks between daylight burn damage ticks |
| `damage_memory_ticks` | `60` | Ticks without a hit after which the partial block damage is reset (minimum `20`) |
| `max_damaged_blocks` | `2048` | Maximum damaged blocks per world |
| `surface_level` | `40` | Y level that separates surface and underground militia |
| `modify_resistance` | `true` | Clamp the dig work of a block at `max_resistance` |
| `max_resistance` | `90` | Maximum dig work (damage points) of one block |
| `resistance_multiplier` | `0.8` | Scales the dig work of every block (higher = slower digging) |
| `dig_unbreakable` | `false` | Allow digging blocks with negative hardness |
| `show_break_progress` | `true` | Show the vanilla crack overlay on blocks the militia is digging |
| `dig_sound` | `true` | Play the vanilla block hit sound while the militia damages a block |
| `creepers_explode_walls` | `true` | Creepers of the militia ignite and blow up walls that block the way, but only while the target is within 6 blocks (they never dig or build) |
| `shield_block` | `true` | Attackers with a shield raise it in combat and block hits from the front (see [Combat items](#combat-items)) |
| `shield_durability` | `336` | Wear a militia shield takes before it breaks (`0` = it never breaks) |
| `ender_pearl_attack` | `true` | Attackers with an ender pearl teleport next to their target |
| `ender_pearl_interval` | `300` | Ticks between two pearl throws of one mob |
| `ender_pearl_range` | `32.0` | Maximum distance (in blocks) a pearl is thrown at |
| `thrown_tnt_attack` | `true` | Attackers with TNT in the off hand throw a lit charge at their target |
| `thrown_tnt_interval` | `200` | Ticks between two thrown charges of one mob |
| `thrown_tnt_fuse` | `80` | Fuse (in ticks) of a thrown charge |
| `thrown_tnt_range` | `24.0` | Maximum distance (in blocks) a charge is thrown at |
| `infinite_combat_items` | `true` | A bucket, pearl and charge are not used up: the item stays in the off hand, only the cooldowns limit the attacks |
| `avoid_friendly_fire` | `true` | A mob does not shoot or throw while another attacker of the militia stands on the line of fire to its target: NTM guns and grenades, ender pearls and thrown charges are held back, a wall between them still allows the attack (the bucket of `hazard_bucket_attack` is no projectile and unaffected) |
| `ntm_compat` | `true` | Fire the guns and throw the grenades of HBM's Nuclear Tech (mod `hbm`, Community Edition or Extended Edition) when it is installed (see [NTM compat](#ntm-compat)); the items it may use are the `ntm_guns` / `ntm_grenades` sections of `monstermilitia_equipment.cfg`, the parts of a universal grenade are the `ntm_grenade_contents` section |
| `ntm_gun_interval` | `10` | Ticks between two shots of one mob |
| `ntm_gun_range` | `24.0` | Maximum distance (in blocks) at which a gun is fired |
| `ntm_gun_miss_chance` | `0.2` | Chance (0–1) that a shot is aimed next to its target instead of at it; the gun still fires, the projectile just flies by (`0` = every shot hits) |
| `ntm_gun_still_arms` | `false` | The mob does not swing its arm when it fires a gun; the shot (projectile, sound, rate of fire) is unchanged and melee attacks, grenades and tool swings keep their animation |
| `ntm_grenade_interval` | `200` | Ticks between two thrown grenades of one mob |
| `ntm_grenade_range` | `24.0` | Maximum distance (in blocks) at which a grenade is thrown |
| `hazard_bucket_attack` | `true` | Attackers with a bucket of a hazardous fluid empty it on their target |
| `hazard_bucket_interval` | `300` | Ticks between two bucket spills of one mob |
| `hazard_bucket_range` | `6.0` | Maximum distance (in blocks) a bucket is emptied at |
| `hazard_fluids` | `minecraft:lava` | Fluids a bucket must contain to be used as a weapon (registry names) |
| `hazard_fluid_ticks` | `100` | Ticks a spilled fluid stays in the world before the mod removes it again |
| `drop_destroyed_blocks` | `false` | Destroyed blocks drop items (vanilla behaviour) |
| `give_equipment` | `true` | Newly registered attackers get a weapon, armor and an off hand item from `config/monstermilitia_equipment.cfg` (only while the militia is active, see [Schedule](#schedule)) |
| `equipment_chance` | `0.6` | Chance that a mob rolls armor in its empty armor slots, rolled once for the four slots (the weapon and the off hand item have their own chances) |
| `equipment_weapon_chance` | `0.5` | Chance for a main hand weapon, rolled on its own (`1.0` arms every attacker, the off hand item never takes that slot) |
| `equipment_offhand_chance` | `0.35` | Chance that a non-engineer rolls its off hand at all, rolled on its own before the item chances below (an engineer keeps the hand for its bridge block) |
| `equipment_helmet_chance` | `0.15` | Chance for a helmet in an empty head slot |
| `equipment_chestplate_chance` | `0.10` | Chance for a chestplate in an empty chest slot |
| `equipment_leggings_chance` | `0.10` | Chance for leggings in an empty legs slot |
| `equipment_boots_chance` | `0.10` | Chance for boots in an empty feet slot |
| `equipment_shield_chance` | `0.25` | Chance for a shield in an empty off hand of a non-engineer, rolled last (needs `shield_block`) |
| `equipment_pearl_chance` | `0.10` | Chance for an ender pearl in an empty off hand, rolled after the bucket (needs `ender_pearl_attack`) |
| `equipment_hazard_bucket_chance` | `0.05` | Chance for a bucket of a hazardous fluid in an empty off hand, rolled first (needs `hazard_bucket_attack`) |
| `equipment_tnt_chance` | `0.10` | Chance for thrown TNT in an empty off hand, rolled after the pearl and the NTM grenade (needs `thrown_tnt_attack`) |
| `equipment_ntm_gun_chance` | `0.5` | Chance for a gun of `ntm_guns` in the main hand of an ordinary attacker, rolled before the weapon pool (needs `ntm_compat`; engineers only roll it with `equipment_engineer_gun`) |
| `equipment_ntm_grenade_chance` | `0.25` | Chance for a grenade of `ntm_grenades` in an empty off hand, rolled after the pearl (needs `ntm_compat`) |
| `equipment_drop_chance` | `0` | Drop chance of the items the mod issued (`0` = never, `1` = always) |
| `equipment_builder_block` | `true` | Engineers always carry the bridge block of their role in the off hand (an occupied off hand is kept) |
| `equipment_engineer_gun` | `false` | Engineers may roll a gun of `ntm_guns` instead of their tool; `false` keeps every engineer with a pickaxe, axe or shovel |
| `equipment_sets` | `true` | Prefer one material set (an iron sword plus iron armor) over a random mix of all materials |
| `equipment_whitelist` | *(empty)* | Only these items may be used, wins over the pool file (registry names, optional `:meta`) |
| `equipment_blacklist` | *(empty)* | These items are never used, wins over `equipment_whitelist` |
| `equipment_rescan` | `false` | Rebuild `monstermilitia_equipment.cfg` from the registry on the next load, resets itself to `false`; the `ntm_grenade_contents` restriction list is kept as written |
| `equipment_pickup` | `ACTIVE` | Attackers and engineers pick up drops of `monstermilitia_equipment.cfg` that lie on the ground and equip them into an empty slot that fits them: `ALWAYS` = even outside the active time (only `enable_mod` has to be on), `ACTIVE` = only while the militia is active, `NEVER` = never |
| `debug` | `false` | Verbose logging of digging/bridging |

#### ID lists

| Key | Default | Meaning |
| --- | --- | --- |
| `included_attackers` | `#net.minecraft.entity.monster.EntityMob` | Mobs managed by the militia |
| `retaliating_attackers` | MoC bear/boar | Passive mobs that only fight back after being hit (wins over `included_attackers`) |
| `excluded_attackers` | `#…EntityEnderman`, `#…EntityOwl` | Mobs never touched by the militia |
| `excluded_surface_attackers` | MoC golem/mini golem | Mobs that must not dig on the surface |
| `included_targets` | `minecraft:villager`, `minecraft:villager_golem` | Extra targets (players use `target_players`) |
| `included_builders` | `#…EntityZombie`, `#…EntitySkeleton` | Engineers: mobs allowed to dig through blocks **and** bridge gaps (an empty list disables both; creepers never dig or build, they blow walls up instead) |
| `engineer_chance` | `0.2` | Share of the attackers in `included_builders` that really become engineers, the rest of them hunt as ordinary attackers (`1.0` = every listed attacker digs and bridges, `0.0` = nobody does) |
| `enable_xray_for` | *(empty)* | Mobs that ignore walls while picking a target (needs `xray_attacks`) |
| `protected_blocks` | all vanilla tile entity blocks, bedrock, barrier, portals, command/structure blocks | Blocks the militia must never destroy or replace (see `protected_blocks_mode`) |
| `protected_blocks_mode` | `BLACKLIST` | `BLACKLIST` = the listed blocks are untouchable, `WHITELIST` = only the listed blocks may be destroyed or replaced |
| `bridge_blocks` | `minecraft:glass` | Bridge materials, every engineer picks its own block from the list (empty = wooden planks) |

A mob with `{NoAI:1b}` is never managed by the militia. Vanilla parks the whole AI of such a mob (its
target and task lists, its navigator), and the mod lets go of it as well: it is not registered, gets no
gear, fires no gun, throws no grenade, digs no tunnel and does not hit back when a player hurts it. The
mob is picked up again on the next tick after the tag is removed.

#### Equipment

`give_equipment` hands a weapon, armor and an off hand item (an engineer a bridge block, everyone
else a shield, an ender pearl, thrown TNT or a bucket of a hazardous fluid) to a mob **once**, when
the militia registers it. Registration happens on the entity join, on a chunk load and in the
reconcile pass, so a mob uses an NBT flag (`monstermilitia_equipped_1`) to remember that its roll was
already made; the flag is set even when the roll fails, otherwise a chunk reload would re-roll the
gear. The bridge block is not part of that roll: an engineer gets it with `equipment_builder_block`
whenever its role is (re)computed, so the block also shows up on mobs that become engineers after a
config reload. The main hand only ever holds the weapon; a charge that an older build put there is
moved into the off hand (or dropped, when that hand is taken) by the same registration. The weapon, the
armor and the off hand item roll on separate chances (`equipment_weapon_chance`,
`equipment_chance`, `equipment_offhand_chance`) that never block each other, so
`equipment_weapon_chance = 1` arms every registered attacker even when the chances for the armor and
the off hand item are low.

The item pool itself is `config/monstermilitia_equipment.cfg`. It is written on the first start (after
all mods registered their items) and is the single source of truth afterwards:

```
equipment {
    S:swords <
        minecraft:iron_sword
        minecraft:diamond_sword
        modid:some_sword:3
    >
    S:axes <
        ...
    >
}
```

* Sections: `swords`, `axes`, `pickaxes`, `shovels`, `other_weapons`, `shields`, `pearls`,
  `explosives`, `hazard_buckets`, `helmets`, `chestplates`, `leggings`, `boots`, and the two
  sections of the [NTM compat](#ntm-compat), `ntm_guns` and `ntm_grenades`. The scanner fills
  them from the registry: `ItemSword` → `swords`, `ItemAxe` → `axes`, `ItemPickaxe` → `pickaxes`,
  `ItemSpade` → `shovels`, `ItemShield` → `shields`, `ItemEnderPearl` → `pearls`, TNT blocks →
  `explosives`, `ItemBucket` → `hazard_buckets`, `ItemArmor` by its armor slot, and every item that
  adds attack damage in the main hand → `other_weapons`. Modded tools do not extend the vanilla
  classes, so they are classified by their Forge tool class as well (`Item#getToolClasses`:
  `sword`, `axe`, `pickaxe`, `shovel`/`spade` - Tinkers' Construct or Thermal Foundation work that
  way); a tool class the militia does not hand out (hoe, wrench, saw, ...) and a bow stay out, exactly
  like vanilla hoes. The
  scanner of the NTM sections is the compat itself: a gun is listed only when a mob can fire it (in
  the CE that means its magazine can be filled, in the EE that its bullet key resolves), a grenade
  when the compat can throw it, and both sections stay empty while the `hbm` mod is missing.
* `hazard_buckets` is scanned as *every* bucket (water, milk, empty, modded), but a bucket is only
  rolled when its fluid is listed in `hazard_fluids`, so a mob never wastes its off hand on a bucket
  of water. A section that does not exist yet (an older file) falls back to the vanilla item
  (`Items.SHIELD`, `Items.ENDER_PEARL`, `Blocks.TNT`, `Items.LAVA_BUCKET`); set
  `equipment_rescan = true` to let the scanner fill the new sections of an older file, an existing
  but empty section disables that kind of equipment.
* Entries are `modid:item` or `modid:item:meta`; the namespace may be omitted (`minecraft` is
  assumed) and several ids may be separated by commas. Unknown entries are skipped with a warning.
* Edit the file to remove over powered modded gear or to add items the scanner cannot classify (NBT
  based tools, special metadata). The mod never rewrites an existing file unless you set
  `equipment_rescan = true` (the key resets itself to `false` after the file was written) or delete
  the whole file. A missing or empty *section* stays as it is, so deleting a section disables it -
  the only exceptions are the two NTM sections, see [NTM compat](#ntm-compat). The pool is re-read
  whenever `monstermilitia.cfg` is reloaded, so hand edits apply without a restart.
* `equipment_whitelist` / `equipment_blacklist` filter the pool from `monstermilitia.cfg` and survive
  an `equipment_rescan`; the blacklist wins over the whitelist.
* `equipment_sets` groups the pool by the material part of the registry name
  (`minecraft:iron_sword` and `minecraft:iron_boots` are the set `minecraft:iron`) and lets a mob
  use one set: an iron sword comes with iron armor instead of a random mix of leather and diamond.
  Only groups with at least two sections become a set, and sets with a weapon the role can use are
  preferred.
* The role decides the weapon: an engineer carries a pickaxe, axe or shovel, every other attacker a
  sword or another weapon of the pool (`other_weapons`), and a gun of `ntm_guns` replaces that weapon
  when the NTM compat is installed. Only empty slots are filled, a skeleton keeps its bow and a
  zombie its own sword. The main hand is the weapon slot and nothing else: a non-engineer rolls its
  off hand afterwards - hazardous bucket, ender pearl, thrown TNT, shield - in that order, only one
  item is handed out. Engineers keep that hand for the bridge block, so they never roll these.
  Creepers are skipped entirely, and issued items use `equipment_drop_chance` (default `0`, nothing
  drops) instead of the vanilla `0.085`.
* `equipment_pickup` lets an attacker or engineer walk over a dropped item of the pool and equip it
  into the empty slot it belongs to: armor into its armor slot, a tool or weapon into the main hand,
  and in the off hand only what one of its attacks really uses (a bucket of a hazardous fluid, an
  ender pearl, a grenade, thrown TNT, a shield, in that order). The whole stack is taken at once, so
  a dropped gun keeps its magazine and a stack of pearls stays a stack. A picked up item behaves like
  issued gear: it gets `equipment_drop_chance` and is used up according to `infinite_combat_items`
  (with the default `true` a picked up pearl, bucket, charge or grenade is never consumed and a gun
  keeps its magazine filled, so the mob carries it forever). The mechanic is independent of
  `give_equipment` - a mob that rolled no gear can still arm itself from the ground. Items of a
  section whose attack is switched off (`hazard_bucket_attack`, `ender_pearl_attack`, ...) and items
  a role never uses are left alone.
* A helmet is sun protection as well: a mob with any item in its head slot never burns in daylight,
  even with `kill_mobs_daytime = true` (see [Schedule](#schedule)).
* **Warning:** a modded weapon with a huge attack damage value ends up in the pool automatically.
  Delete it from `monstermilitia_equipment.cfg` (or list it in `equipment_blacklist`) if the militia
  becomes too strong.

Engineers are enabled out of the box for zombies and skeletons, so the militia digs and bridges without
any edit. Only a share of them is an engineer though: `engineer_chance` (default `0.2`) decides per
mob whether a listed attacker digs and bridges or hunts as an ordinary attacker, so a horde keeps a
mix of engineers and regular mobs instead of every zombie carrying a bridge block. The roll is derived
from the UUID of the mob, so it is stable for the whole lifetime of that mob, survives a chunk or
config reload and is not re-rolled when the mob is loaded again. Set `engineer_chance = 1.0` to make
every listed attacker an engineer again, `0.0` to keep the list but stop digging and bridging
everywhere. Digging and building are one role: a mob that may dig through a wall also bridges the gap
behind it, so there is only `included_builders`. A config written by an older build that still
contains `included_diggers` is migrated once (config revision 2): the old list is merged into
`included_builders`, the outdated key is removed from the file and a log line reports the result.
Config revision 3 also switches a still empty `bridge_blocks` list to the new default
`minecraft:glass` and raises the default equipment chances, but only where the old default was still
in place - a value edited by hand is never touched. An empty `included_builders` turns the whole role
off - no digging **and** no bridging, e.g.

```
S:included_builders <
>
```

Restricting it to one mob is a normal id list edit, e.g. only zombies:

```
S:included_builders <
    net.minecraft.entity.monster.EntityZombie
>
```

#### Combat items

The non engineer attackers fight with the items of the `shields`, `pearls`, `explosives` and
`hazard_buckets` sections of `monstermilitia_equipment.cfg`, so one file decides what the militia may
throw. Every one of them is carried in the off hand - the main hand keeps the weapon, so a melee
attack never turns into a throw - and with `infinite_combat_items` (default `true`) they are not used
up either: the bucket stays filled and the pearl/charge stays in the hand, only the cooldowns limit
the attacks. Every kind of attack has its own cooldown in the mob state, so the same attack never
repeats before its interval has passed (a mob that carries a bucket and a pearl may still use both in
one tick, the bucket needs a target within `hazard_bucket_range`, the pearl one beyond four blocks),
and all of them need a living target.

A pearl or a charge is not thrown while another attacker of the militia stands between the mob and
its target (`avoid_friendly_fire`, default `true`): a charge would catch a friend of the front line,
and a pearl ignores entities, so the friend would survive - but the mob would teleport into its own
front line instead of closing in from behind it. The line is checked from the eyes of the shooter to
the centre of the target, a wall in between ends the check early (a friend behind a wall never stops
a throw), and a blocked throw is re-checked within four ticks instead of skipping its whole interval.
The target itself never counts, so a mob that was ordered to fight another attacker
(`attack_other_mobs`) still throws at it. The spilled bucket is no projectile and stays unaffected.

* **Shield** (`shield_block`, `shield_durability`): a shield in the off hand is raised as soon as the
  mob has a target and blocks every hit that comes from the front - the vanilla test, i.e. the damage
  location has to be in front of the mob's look vector, arrows included. A blocked hit is cancelled,
  plays the vanilla shield sound, knocks a melee attacker back and wears the shield by
  `1 + damage` points; at `shield_durability` wear the shield breaks (sound included) and the mob is
  unprotected again. Fire, lava, poison and wither have no damage location, so they are never
  blocked, and `shield_durability = 0` makes a militia shield unbreakable.
* **Ender pearl** (`ender_pearl_attack`, `ender_pearl_interval`, `ender_pearl_range`): a pearl in the
  off hand is thrown at the target from more than 4 and up to `ender_pearl_range` blocks away. It is
  a vanilla pearl, so the mob teleports to where it lands and takes the vanilla 5 damage - a mob with
  a pearl trades a few hearts for the distance, and keeps the pearl unless
  `infinite_combat_items = false`.
* **Thrown TNT** (`thrown_tnt_attack`, `thrown_tnt_interval`, `thrown_tnt_fuse`,
  `thrown_tnt_range`): TNT in the off hand is thrown as a normal `EntityTNTPrimed` with the
  configured fuse. The flight is aimed ballistically (about one tick per block, the vertical speed
  compensates the gravity), so a charge reaches a target up to `thrown_tnt_range` blocks away and
  explodes at its feet. The explosion is the vanilla TNT one: it hurts entities and destroys blocks
  (TNT ignores `mobGriefing`, unlike a creeper), so a charge also blows a hole into a wall the militia
  cannot dig.
* **Hazardous bucket** (`hazard_bucket_attack`, `hazard_bucket_interval`, `hazard_bucket_range`,
  `hazard_fluids`, `hazard_fluid_ticks`): a bucket of a hazardous fluid is emptied on the target from
  up to `hazard_bucket_range` blocks away. The fluid is placed through `FluidUtil`, so vaporizing
  fluids and modded fluids behave like a player using the bucket; with `infinite_combat_items` the
  bucket stays full (only the placed fluid is a copy), otherwise the emptied container replaces it in
  the off hand and the mob uses the bucket once. The spilled fluid disappears again after
  `hazard_fluid_ticks`, so a bucket does not burn a permanent hole into a base. The placement respects
  the `MonsterMilitiaAPI` veto (`canMilitiaPlaceBlock`), like every bridge block.

#### NTM compat

HBM's Nuclear Tech (mod id `hbm`) is an optional soft dependency. Two editions of it exist and
cannot be installed together; the compat detects the installed one at startup and logs
`Community Edition` or `Extended Edition`:

| Edition | Gun system | How the compat reaches it |
| --- | --- | --- |
| Community Edition | Sedna (`com.hbm.items.weapon.sedna.ItemGunBaseNT`) | Compiled against it, the jars the build uses are CE jars |
| Extended Edition | Classic (`com.hbm.items.weapon.ItemGunBase`) | Pure reflection, class names only - the two editions share class names with different signatures, so nothing of the EE is linked into the built jar |

Everything of the compat is skipped while the mod is missing. With `ntm_compat = true` the militia
uses the guns of the `ntm_guns` section of `monstermilitia_equipment.cfg` in the main hand and the
grenades of the `ntm_grenades` section in the off hand (`equipment_ntm_gun_chance`, default `0.5` for
ordinary attackers, and `equipment_ntm_grenade_chance`, default `0.25`, decide how often a newly
registered attacker receives one). Engineers roll a gun only with `equipment_engineer_gun = true`;
by default they keep their pickaxe, axe or shovel. A modpack with the NTM needs no setup: both
sections are filled from the registry of the other mod while they are empty, and the entries follow
the rules of the equipment file (unknown or unusable ids are logged and skipped).

Unlike every other section of that file an empty `ntm_guns` or `ntm_grenades` is not "disabled": the
compat scans the gun and grenade items of the NTM, writes them into the empty section and reads it
back like every other pool, so the file is written once when the NTM is installed for the first time.
For the same reason a section whose entries were written for the other edition (a CE list on an EE
server or vice versa) is rebuilt from the installed edition: no or only a minority of its ids resolve
in the current registry, while a hand written list with a single typo is kept. Trim the list afterwards
to keep a mob away from a rocket launcher; to switch the compat off use `ntm_compat = false` (or
`equipment_ntm_gun_chance = 0` / `equipment_ntm_grenade_chance = 0`), because an emptied section
refills itself on the next start. `ntm_grenade_contents` is exempt from this rebuild, see above.

An older build read the ids from the `ntm_guns` / `ntm_grenades` keys of `monstermilitia.cfg`. Those
keys are ignored now (Forge keeps them in the file, delete them by hand); move a hand written list
into the matching section of `monstermilitia_equipment.cfg`, otherwise the section starts empty and is
filled with every gun or grenade the NTM offers.

Every attack has its own cooldown per mob, so a gun and a grenade may be used in the same tick but
never repeat before their interval has passed. A weapon whose code throws an exception (an exotic
gun that needs more of a player than a mob can provide) is skipped until the next config reload
instead of disabling the whole compat.

`avoid_friendly_fire` (default `true`) keeps the militia from shooting its own front line: a mob does
not fire a gun or throw a grenade while another attacker of the militia stands between it and the
point the projectile is aimed at. The check follows the shot itself - from the eyes of the shooter to
the aim point of that shot, so the miss point of `ntm_gun_miss_chance` is used when a shot is rolled
as a miss - a block in between ends it early (a friend behind a wall never blocks anything) and the
target itself never counts, so a mob that was ordered to fight another attacker (`attack_other_mobs`)
still fights it. A blocked attack is re-checked within four ticks instead of skipping its whole
interval, so the mob fires as soon as its own front line has moved; the same key also holds back
ender pearls and thrown charges (see [Combat items](#combat-items)).

The key also covers the attacks the mod does not fire itself. A skeleton keeps its vanilla bow (the
equipment only fills an empty main hand), a blaze throws its own fireballs, a witch its potions, and a
gun of an edition the compat leaves alone fires through its own goal: none of those ask the mod before
the shot leaves. Instead the rule is enforced on the projectile - a shot that is about to hit another
attacker is dropped and flies on, so it passes its own front line and can still reach the target it was
aimed at. For the projectiles that run their own hit test (the bullets of the NTM) the damage of the hit
is dropped instead. With `false` every mob shoots the way it did before: straight at its target,
whatever stands in between.

`ntm_gun_miss_chance` (default `0.2`) applies to the guns of both editions: a shot rolled as a miss
is aimed sideways past the target (1.5–3 blocks, random side) and above or below its centre, so the
gun fires with its own projectiles, sound, recoil and rate of fire, the projectile just flies by.
The roll happens once per shot, the aim of that one shot decides it, and grenades are unaffected.
`0` makes every shot hit again, `1` makes the militia shoot past the target every time. On top of
that the NTM adds the spread of the gun itself (the hip fire spread of a `Receiver` in the CE, the
bullet configuration in the EE), so a share of the shots that are not rolled as a miss still misses -
more with a shotgun or a submachine gun than with a rifle.

`ntm_gun_still_arms` (default `false`) skips only the arm swing of a shot: the projectile leaves, the
sound is played and `ntm_gun_interval` still paces the shots, the mob just keeps its arm still. Melee
attacks, thrown grenades and the tool swing of an engineer are not affected.

##### Community Edition: Sedna guns

* **Guns** (`ntm_gun_interval`, `ntm_gun_range`): a gun takes the weapon slot, so an ordinary
  attacker rolls it before the weapon pool of `monstermilitia_equipment.cfg` and keeps its sword only
  when it did not get one. An engineer only rolls it with `equipment_engineer_gun` (off by default)
  and otherwise keeps the pickaxe, axe or shovel of its role. A shot uses the fire logic of the gun
  itself (`Receiver#getOnFire`), so every gun keeps its own
  projectiles, damage, spread, recoil and animation - the mob only provides what a player normally
  does: it is turned towards its target, the magazine is refilled (a mob carries no ammo items, a shot
  costs it nothing) and the fire sound is played. Belt-fed guns work: the standard cartridge of the
  belt is put into the fake ammo inventory for each shot, so the belt never has to be reloaded by the
  mob. Fluid guns work too: the Chemthrower tank is filled with a random usable NTM fluid when the
  mob receives the gun (never water, air or a placeholder fluid), and that fluid is kept between
  shots. Energy guns have their internal energy magazine refilled per shot. The mining drill is not
  treated as a gun. `ntm_gun_interval` alone paces the shots, because the gun timer of the NTM only
  runs in the inventory of a player. The fire goal the NTM attaches to any mob that holds one of its
  guns (`MobUtil#addFireTask`, `EntityAIFireGun`) is removed again from a militia mob right after its
  join event: that goal fires the gun a second time on its own timer (which doubles the real rate of
  fire) and a belt-fed gun crashes on the empty ammo inventory it hands to the magazine. The goal is
  only removed from a gun the compat fires itself and from every gun of `ntm_guns`; a gun the NTM
  handed out itself and the compat cannot fire (a skelegun of a skeleton in a polluted chunk) keeps
  its goal and its own shots. `ntm_gun_still_arms` skips only the arm swing of a shot, the projectile
  leaves either way.
* **Grenades** (`ntm_grenade_interval`, `ntm_grenade_range`): a grenade is carried in the off hand
  and thrown at a target from more than 4 and up to `ntm_grenade_range` blocks away. The flight is
  aimed ballistically like the vanilla charge, and both kinds of the NTM are supported: the universal
  grenade (`hbm:grenade_universal`, built from the `ntm_grenade_contents` section described below) and
  the throwable dynamite (`hbm:stick_dynamite`, an impact grenade has a negative fuse). The grenade
  uses the explosion of the NTM, so the militia gets the same blast a player would cause;
  `infinite_combat_items` decides whether the stack is used up.
* **Dormant militia**: outside `active_days`/`active_time` a tracked attacker still fires an
  already-held NTM gun or throws an already-held grenade at its own vanilla target, as long as its
  dimension passes `active_dimID`, its Overworld layer passes the `militia_*` flags and
  `passive_days` has elapsed. No militia target is assigned, no new gear is rolled and the native
  NTM fire goal stays suppressed; only a target the mob can see is used. Without a target the
  compat just keeps the native goal off the mob.

##### Universal grenade contents

`ntm_grenade_contents` in `monstermilitia_equipment.cfg` controls which parts a militia universal
grenade may be built from. It is not an item pool: every line is `filling:<name>`, `shell:<name>` or
`fuze:<name>`, using the enum names of the NTM Community Edition:

```
S:ntm_grenade_contents <
    filling:POWDER
    filling:HE
    filling:DEMO
    filling:INC
    filling:WP
    filling:CLUSTER
    shell:FRAG
    shell:STICK
    fuze:S3
    fuze:S7
    fuze:IMPACT
>
```

All 13 CE fillings, the four shells and the five fuzes are allowed by default (the generated section
lists every one); the snippet above is a trimmed example. Delete a line to forbid that part; an empty
section (or a list with no shell/filling pair the NTM accepts) disables the randomization and falls
back to the classic `FRAG` shell, `HE` filling and `S3` fuze. Incompatible pairs are never built:

| Shell | Allowed fillings |
| --- | --- |
| `FRAG`, `STICK` | `POWDER`, `HE`, `DEMO`, `INC`, `WP`, `CLUSTER` |
| `TECH` | `EMP`, `PLASMA`, `LASER` |
| `NUKE` | `CLUSTER_HEAVY`, `NUCLEAR`, `NUCLEAR_DEMO`, `SCHRAB` |

All five fuzes (`S3`, `S7`, `S15`, `IMPACT`, `AIRBURST`) may be combined with any shell. Every part
is picked with the same chance, so with the default list one out of four universal grenades has a
`NUKE` shell and one out of sixteen carries the `NUCLEAR` filling itself.

> [!WARNING]
> The default list includes nuclear and other high-yield fillings. A mob with a `NUKE` shell can
> level a base; delete those `filling:` / `shell:` lines in a survival pack if that is not wanted.

A universal grenade that carries no parts at all - a stack handed out by a build without this
section, one a player dropped or one taken from a creative tab - has no `shell`/`filling`/`fuze`
NBT, and the NTM falls back to the first constant of every kind for it (`FRAG`, `POWDER`, `S3`), so
every such grenade explodes the same way. A militia mob therefore gives such a stack a random
combination of this section before it throws it, which also fixes the mobs of an older save. The log
reports the resolved part counts (`Monster Militia NTM grenade contents: 13 fillings, 4 shells, 5
fuzes ...`); a warning there means the section is empty and the randomization is off.

Unlike the item pools, `ntm_grenade_contents` belongs to the server owner: `equipment_rescan` never
rebuilds it, so a deleted entry stays forbidden. The section exists only for the Community Edition
and applies only to `hbm:grenade_universal`; the Extended Edition ignores it, and grenades with fixed
contents (dynamite and the other generic grenades) are never randomized.

##### Extended Edition: classic guns

The EE has no fire lambda a mob could call (its `fire()` is the click handler of the item), so the
compat spawns the bullet entity of the gun configuration itself - the same projectile a player
shoots, with the damage, penetration and effects the NTM defined for it.

* **Guns**: every classic gun (`ItemGunBase` and its subclasses, 55 items) is usable as soon as its
  `GunConfiguration` lists a bullet key the compat can resolve, which is the case for all of them.
  Belt fed guns work (a mob carries no ammo items, so the belt is never asked for) and so do the
  energy guns. The bullet is taken from the first entry of the configuration (`mainConfig.config`),
  which is the standard ammo of the gun; the pellet count of that bullet times the rounds of a cycle
  gives the projectiles of one shot, capped at 12. The mob is turned towards its target, the fire
  sound of the configuration is played and the arm swings (unless `ntm_gun_still_arms` is on). No
  ammo and no durability is lost - a shot costs the mob nothing, exactly like the CE side.
  `ntm_gun_interval` paces the shots.
* **Grenades**: all 42 throwable grenades of the EE are supported (`hbm:grenade_generic`,
  `hbm:grenade_frag`, `hbm:grenade_if_*`, ...), each with its own entity class and its own effect.
  The flight is aimed ballistically like the CE side, the thrower is set on the grenade (the
  fragmentation and incendiary blast reads it) and `infinite_combat_items` decides whether the stack
  is used up. Two exceptions, both thrown by a mob as the fragmentation grenade: the EE class of
  `hbm:grenade_if_brimstone` casts its thrower to a player in `onUpdate` and `explode`, and
  `hbm:grenade_zomg` passes its thrower to `ExplosionChaos#zomg`, which casts it too, so the server
  would crash on the first tick. The mob gets the hundred fragments and the fire of `grenade_frag`
  instead.
* Known differences of the EE layer: a "beam" gun (Gauss, Vortex, Egon, OSIPR) fires the standard
  projectile of its configuration instead of a hitscan beam, the charged alternate fire of the OSIPR
  and the Gauss rifle is not available, the super shotgun does not fire its hook, and the GPS darter
  does not tag its target. Those guns still hurt, they just do not do what they do in a player's
  hands. The legacy 17 `Gun*` classes of very old NTM versions are not supported: they require an
  actual `EntityPlayer`.
* Verified against the release build `NTM-Extended-1.12.2-2.0.3` (`_safe`, `_par` and `_armor` too): the
  compat only reads members whose names the EE keeps when its jar is reobfuscated (`mainConfig`,
  `config`, `getMagType`, `pullConfig`, `bulletsMin` / `bulletsMax`, `roundsPerCycle`, `firingSound`,
  `firingPitch`, `enableGuns`) and finds the entity constructors by their shape, so one code path serves
  a dev jar and a release jar. All 55 guns and all 42 grenade entities of that version resolve.

> [!WARNING]
> The EE scan enables **every** gun and grenade it finds, including launchers and nuclear ordnance:
> `gun_rpg`, `gun_karl`, `gun_panzerschreck`, `gun_quadro`, `gun_hk69` (grenade launcher),
> `gun_fatman`, `gun_proto`, `gun_mirv`, `gun_bf` (the Fat Man family), `gun_zomg` (its projectile
> does 10000-25000 damage), the nuclear grenades (`grenade_nuke`, `grenade_nuclear`, `grenade_mirv`,
> `grenade_zomg`, `grenade_schrabidium`, `grenade_aschrab`, `grenade_solinium`, `grenade_black_hole`)
> and the other high-yield ones (`grenade_tau`, `grenade_lemon`, `grenade_mk2`, `grenade_plasma`,
> `grenade_pulse`). A mob with one of them can level a base from outside its render distance. Trim
> the `ntm_guns` and `ntm_grenades` sections of `monstermilitia_equipment.cfg` in a survival pack, for
> example to a plain firearm list:
>
> ```
> equipment {
>     S:ntm_guns <
>         hbm:gun_revolver
>         hbm:gun_deagle
>         hbm:gun_ar15
>         hbm:gun_uzi
>         hbm:gun_mp40
>         hbm:gun_thompson
>         hbm:gun_uboinik
>         hbm:gun_ks23
>         hbm:gun_bolt_action
>     >
>     S:ntm_grenades <
>         hbm:grenade_generic
>         hbm:grenade_frag
>         hbm:grenade_shrapnel
>     >
> }
> ```
>
> An emptied section refills itself on the next start, use `ntm_compat = false` to switch the whole
> compat off instead.

##### NTM in the dev client

The compat can be tested without a production instance: drop the three jars into `devmods/` in the
project root and run `dev.bat runClient` as usual.

| Jar | Where from |
| --- | --- |
| `ntm-ce-2.6.1.0-dev.jar` | WarFactory `ntm-ce-2.6.1.0:dev-compile` (the deobfuscated dev jar, *not* the release jar) |
| `mixinbooter-11.18.jar` | [MixinBooter](https://github.com/CleanroomMC/MixinBooter/releases) — required by the NTM |
| `CTM-MC1.12.2-1.0.2.31.jar` | [CTM](https://www.curseforge.com/minecraft/mc-mods/ctm) — `required-client` dependency of the NTM |

`build.gradle` adds `devmods/*.jar` as `runtimeOnly`, i.e. to the classpath of the dev run, because
FML only instantiates the `FMLCorePlugin` of a mod whose classes the `LaunchClassLoader` can already
see — a jar in `run/mods` is registered too late for that in a development environment (the coremod
then fails with `ClassNotFoundException`). On the classpath FML itself extracts the NTM access
transformer (`META-INF/hbm_at.cfg`, 164 rules) and the shipped mixins apply, so no manual AT setup is
needed. The folder is git-ignored and nothing of it ends up in the built mod jar, so a normal release
build is unaffected; delete the jars (or the folder) to run the dev client without the NTM.

The table above is the Community Edition. The Extended Edition cannot be compiled against (its
classes clash with the CE ones) and is not needed for a build, but a runtime test of the EE layer is
possible: delete the CE jar from `devmods/`, drop a **deobfuscated** EE jar there instead (the
MCP-named dev jar of the EE build), add MixinBooter (the EE coremod needs it too) and run the client.
A dev run resolves Minecraft classes by their MCP names, so the release jar of the NTM cannot start
there at all - it is compiled against the obfuscated names - which is the only reason a dev jar is
needed here. The build itself does not change, the compat picks the layer at startup from the
detected edition.

In a normal (production) instance the ordinary **release jar** of either edition is used: nothing has
to be deobfuscated. The compat finds the NTM classes by the names of the mod (`com.hbm....`, a Forge
mod never obfuscates its own classes) and locates the constructors and `getMagType` by their shape -
the world, the shooter, an enum hand - because the Minecraft types of a release jar carry the
obfuscated names there and a lookup by `Class` would miss them.

#### Schedule

| Key | Default | Meaning |
| --- | --- | --- |
| `active_days` | *(empty)* | Moon phases the militia is active in, `0` = full moon, e.g. `0`, `0,4`, `2-4` |
| `active_time` | *(empty)* | Time ranges, ticks (`13000-23000`) or clock time (`19:00-05:00`) |
| `active_dimID` | *(empty)* | Dimension ids, e.g. `0`, `-1`, `0,7` (empty = every dimension) |

`active_days` is a list of moon phases: Minecraft has eight of them (`0`…`7`), phase `0` is the
full moon and the numbers are exactly `World#getMoonPhase()`, so `0` is the same night that makes
slimes spawn and `4` is the new moon. Because the phase follows the actual moon, `/time set`
shifts it, while `passive_days` counts the age of the world (`totalWorldTime`) and is not affected
by `/time set`. `active_time` wraps around midnight and is evaluated with the current world time. A
dimension must pass the `active_dimID` whitelist *and* the existing `militia_*` flags. In the
Overworld the layer is chosen per mob by `surface_level`: a mob above it needs
`militia_overworld`, a mob below it needs `militia_underground`. Disabling both layers makes the
Overworld inactive; `militia_nether` and `militia_dimensions` do the same for the Nether and modded
dimensions.

The phase is the phase of the whole day, not of its night: `world.getWorldTime() / 24000` only
changes at the turn of the day, so `active_days = 0` makes the militia active for all 24 000 ticks of
the full moon, daylight included. The only key that narrows the militia to a part of the day is
`active_time` (empty = the whole day, `13000-23000` or `19:00-05:00` = night only). An active day
therefore still burns the attackers in the sun while `kill_mobs_daytime = true`, unless they wear a
helmet (issued armor protects its wearer). Shade, roofs, rain and water protect the mobs as well:
the burn uses the same test as the vanilla sun burn (daytime, a bright enough spot, an open sky
above the eyes and a dry mob). Set the key to `false` (and leave `active_time` empty) for a militia
that hunts around the clock.

Notes:

* An existing config that still contains it is read as `ALWAYS` with a warning, and
  the moon phases are controlled by `active_days` alone (`0` is the full moon).
* `passive_days` is the grace period: no goals are injected and no digging happens before the world
  is old enough.
* Outside the active time the mobs are vanilla again: an attacker keeps the gear it already got (the
  militia sleeps, it does not disarm itself), but it receives nothing new - no weapon, no armor, no
  bridge block - and its injected target goals and hold goal are removed, a running crossing or
  stair climb is stopped and its militia target is dropped. Everything comes back on the first
  active tick, together with the equipment roll that was skipped while the militia slept.
  The documented exceptions are the `equipment_pickup` mode (a drop can still be equipped while the
  militia sleeps) and already-held NTM guns or grenades: they keep firing at the vanilla target of
  the mob while its dimension/layer is enabled, without militia goals or new gear. `equipment_pickup`
  is controlled only by its own mode, not by the schedule.
* Attackers and targets are registered through the entity join, chunk load/unload and death events;
  every 100 ticks a reconcile pass repairs anything that was missed (e.g. entities that were
  already loaded when the world state was created).
* `protected_blocks` works as a blacklist by default: the listed blocks are neither destroyed nor
  replaced. The default list contains bedrock, barrier, portals, command/structure blocks and
  **every vanilla block with a tile entity** (chests, furnaces, hoppers, signs, banners, mob
  spawners, shulker boxes, ...), so containers keep their contents and the militia walks around them.
  With `protected_blocks_mode = WHITELIST` the list is inverted: only the listed blocks may be
  destroyed or replaced, everything else is off limits. Blocks with negative hardness (bedrock,
  portals, ...) are unbreakable unless `dig_unbreakable` is enabled.
* Digging follows the vanilla block hardness, the same number the player's mining time is based on:
  one digging attempt of a mob applies `1` damage and a block needs about
  `hardness × 12 × resistance_multiplier` damage. Dirt therefore falls after a few attempts (≈2 s per
  mob with `dig_interval = 8`), stone after about fifteen (≈6 s) and obsidian reaches the
  `max_resistance` cap (≈36 s); a militia stacks its damage on the same block, so several mobs are
  proportionally faster. While a block is being dug it shows the vanilla crack overlay
  (`show_break_progress`) and plays the vanilla block hit sound (`dig_sound`, throttled per world);
  the break sound itself is the vanilla one from `World#destroyBlock`. The mob turns its body and
  head towards the block, keeps looking at it between two attempts and swings the arm that holds the
  tool (`MonsterMilitiaWorldDiggerBase#aimAndSwing`), and an engineer swings its off hand when it
  places a bridge block. Partial damage is reset when
  the block was not hit for `damage_memory_ticks` (default `60`, i.e. three seconds; the value is
  raised automatically to at least `cold_interval + dig_interval` so cold mobs can finish their
  blocks), so a wall the mob gave up on regenerates and its cracks disappear. Blast resistance is
  only used as a lower bound, so blast proof blocks
  with a low hardness stay tough; `modify_resistance = true` clamps the work and the resistance of
  the block itself is never modified.
* Mobs only dig when the target is really out of reach. A mob that can already walk to its target
  leaves the world alone - only a blocked route (wall, lava, deep water, fatal drop) makes it start
  breaking blocks or building a bridge. The reachability probe is the vanilla path finder, cached
  for 20 ticks per mob. A partial path alone does not count as blocked: the vanilla finder stops
  after 200 nodes and at its search range, so a path that ends far away only means "the target is
  farther away than the search radius" and the mob keeps walking. Only a probe that ends within
  three blocks of the mob proves a real obstacle (a sealed base, a wall right in front of it). A
  probe that never leaves the mob's own node is an obstacle too: a completely sealed mob has no cell
  to walk to at all. Only a target on the mob's node or sharing an edge with it counts as reached
  then - a diagonal neighbour still has the corner between the two and has to break the closest
  straight wall first, which is why an engineer used to stand still in front of a boxed in player.
  The vanilla finder treats water as expensive but passable, so a found path also
  has to stay dry: a route that crosses a column the engineer would have to bridge (lava, water
  deeper than one block) counts as blocked, otherwise an engineer would never start its bridge over
  an ocean. A ranged attacker (`IRangedAttackMob`, i.e. skeletons, snowmen, casters) that
  sees the target within 15 blocks is already shooting from its stand and does not dig or bridge
  either; a ranged mob that is out of range or has no line of sight still closes in. A bridge
  crossing that was already started is always finished.
* Every engineer picks its own block from `bridge_blocks` when it is registered (default
  `minecraft:glass`, empty = a wooden plank), so a militia does not paint all bridges with one
  material and a mob keeps its material for all of its crossings. Bridge blocks are placed at most
  once per `bridge_interval` ticks and mob (`20` by default) and only by `included_builders`. An
  engineer steps up only when the destination is passable and the
  step block was really placed, so a protected or still solid block above no longer makes it jump
  into the wall. Navigation is updated only when the mob has no running path and aims at the mob's
  own height, which stops the stuttering/standing around while a militia walks and builds.
* An engineer never walks into the gap it is bridging: it steps onto a block as soon as it is placed
  and stands still on the last placed block while the next one waits for `bridge_interval` (a
  movement goal with priority `0` suspends the melee goal of the mob for that time). A gap is
  bridged when the block ahead is lava, when it is water/liquid more than one block deep, or when
  the ground below is more than ten blocks away; shallow dips and short drops are simply walked
  down. The crossing keeps the engineer's own level, so a gap is closed the same way whether the
  target stands on the engineer's height, one block above or one block below it; a column in front
  of the engineer that holds neither a wall nor a gap and is too low for the mob (a one block high
  tunnel) turns it towards the wall beside itself instead of leaving it in front of open air. Plain
  open air never turns it: the mob walks into that column itself. When the crossing makes no
  progress for about ten seconds (the block ahead is protected, the step cannot be reached, ...) the
  mob gives up, drops its target and looks for a new one, so it cannot be held on one spot forever.
  An engineer that dug through a column walks into the opening itself - within three blocks of its
  target the world navigation is skipped and the vanilla melee goal cannot path to a sealed in
  player, so that last step belongs to the digger - and keeps working on the next column behind it;
  when even that step is refused it hits the block behind the opening from where it stands.
* A target that is higher than one block is reached with a staircase instead of the old straight
  tower: an engineer builds one block up and one block to the side, so every step is a normal one
  block jump with a cleared head room and the rest of the militia can follow it up. Every step block
  goes onto one of the **four orthogonal neighbours** of the block the engineer stands on: no
  diagonal steps, no cube corners (a mob does not walk diagonally) and never a block straight above
  the engineer, unless there already is a block beside that spot on the same level - a one wide
  pillar would leave the rest of the militia behind. The step goes straight towards the target's
  column while the mob is farther than one cell away from it and circles that column along the same
  four sides once it is inside (clockwise by default, the other way around after a failed attempt),
  so the staircase keeps up with a moving target without ever leaving the neighbourhood of the
  engineer's own block. Blocks in the way are dug through like on any other route (protected and
  unbreakable blocks are left alone), a thick platform is worked through hit by hit. The engineer
  climbs every step by itself; the same priority `0` movement goal that holds a bridging mob only
  keeps the melee goal muted while it walks and puts the mob onto the step it just placed - a
  neighbouring block, never through a wall or over a gap - solely when it does not make it up within
  three seconds. The climb ends as soon as a walkable route to the target exists or the target is no
  longer above the mob; a climb that cannot prepare a step for ten seconds stops for a moment, keeps
  its target and tries again.
* Creepers are never engineers, even when they are added to `included_builders`: a creeper
  that cannot reach its target walks up to the obstacle and ignites while `creepers_explode_walls`
  is enabled **and the target is no farther than 6 blocks**; a creeper whose target is still far
  away keeps walking instead of wasting itself on an obstacle that does not lead to the target.
  The explosion is the vanilla one (30 tick fuse, swelling animation, primed sound,
  `mobGriefing` is respected) and the creeper dies, so the militia trades one creeper for a hole in
  the wall. The vanilla swell goal alone cannot do that: it requires a line of sight to the target,
  which a wall in front of the player prevents.
* `inject_vanilla_goals = false` disables the extra target goals entirely; mobs then only use their
  own AI plus the militia navigation.
* Line of sight matters only when a target is *picked*: `xray_attacks = false` (the default) makes
  every attacker use the vanilla `EntitySenses` raycast, so a player who is completely sealed in is
  not chosen from a distance. Once a mob has seen a target it is remembered as `seenTarget` and the
  sight check never makes the mob lose it again: the vanilla target goals would drop it after 60
  ticks without sight or as soon as it leaves their (much smaller) follow range, so the target is
  re-assigned whenever the vanilla goals clear it. It is only dropped when it dies, leaves the world,
  becomes forbidden by the config or leaves `aggro_range`/`aggro_vertical_range`, which is why a
  militia that saw the player once keeps digging towards them.
  `xray_attacks = true` removes the sight check for the mobs in `enable_xray_for`, i.e. they pick a
  target behind a wall (and start digging, bridging or blowing it up) within the normal
  `aggro_range` / `aggro_vertical_range` box - there is no separate xray radius.
* Injected goals are recognised by their class instead of an NBT tag, so a mob keeps its goals after
  a chunk/world reload and never gets duplicates. The goals are removed again when the mob stops
  being an attacker or when the mod is switched off.
* Passive retaliation ignores the schedule: mobs from `retaliating_attackers` never start a hunt on
  their own, but after a player hits one of them its fleeing/tempt/breeding goals are suspended for
  `retaliation_timeout` ticks, a melee goal is injected and the player becomes the target. Every mob
  of the same type within `retaliation_group_radius` blocks (default `16`, `0` disables it) joins
  the fight, so a whole herd answers one hit. The mob gives up when the player dies, flees farther
  than 32 blocks or switches to creative, and its original goals are restored. Pets never retaliate
  against their owner and `excluded_attackers` always wins.
* The melee goal alone would never hurt anybody: in vanilla only `EntityMob`, `EntityWolf` and a few
  other mobs implement `attackEntityAsMob` (the `attackDamage` attribute), every other mob inherits
  an empty stub that returns `false`. A reacting cow or pig therefore deals `retaliation_damage`
  through `DamageSource.causeMobDamage` when it stands within `retaliation_attack_range` blocks of
  the player, at most once every `retaliation_attack_interval` ticks. The damage is raised to the
  mob's own `attackDamage` attribute when that is higher (a wolf never bites weaker than before) and
  the hit is skipped while the player is still in the invulnerability frames of a previous hit, so
  it never stacks with the mob's own attack. `retaliation_damage = 0` turns the forced damage off.

#### Performance

The tick loop is written to scale with the number of *nearby* mobs, not with the total militia size:

* `hot_radius` / `cold_interval` split the attackers into hot (processed every tick) and cold mobs
  (refreshed every `cold_interval` ticks). Cold mobs still dig, navigate and search targets, they
  just do it once per `cold_interval` instead of once per `dig_interval` / `nav_interval`.
  The hot/cold decision itself is re-evaluated every 10 ticks, not every tick.
* No `loadedEntityList` copy happens per tick: targets are indexed by chunk and attackers keep
  their state in a map, so a target search only touches the chunk buckets around the mob.
* Line of sight (`getEntitySenses().canSee`) is a raycast and therefore only checked for the three
  closest candidates that could still beat the player target. Mobs from `enable_xray_for` skip it
  while `xray_attacks` is on.
* The block damage memory is keyed by packed `long` positions with a TTL of `damage_memory_ticks`
  (purged every 10 ticks) and bounded by `max_damaged_blocks`, so digging cannot leak memory and
  partial damage regenerates instead of surviving forever.
* The role lists (`included_builders`, `enable_xray_for`,
  `excluded_surface_attackers`) are resolved once per mob and only recomputed after a config reload.

## Building and releases

The build is the same everywhere - no machine-specific paths are committed:

```bat
dev.bat build          :: local Windows checkout -> build/libs/monstermilitia-1.12.2-1.2.3.jar
```

```sh
./gradlew build        # local Linux/macOS checkout, or CI
```

* `build/libs/monstermilitia-1.12.2-1.2.3.jar` is reobfuscated (`reobfJar` is a finalizer of `jar`)
  and can be dropped straight into `mods/`; the `...-dev.jar` next to it is the un-reobfuscated
  development jar and is not meant for players.
* CI: [`.github/workflows/build.yml`](.github/workflows/build.yml) runs on every push to `main`, on
  pull requests and manually (`workflow_dispatch`). It builds on Ubuntu with JDK 21, lets Gradle
  download the Java 8 toolchain, and uploads the reobfuscated jar as the `monstermilitia-jar`
  artifact of the run.
* Release: push a tag, for example `git tag -a v1.2.3 -m "Monster Militia 1.2.3"` followed by
  `git push origin v1.2.3`. The same workflow then creates a GitHub Release with generated release
  notes and attaches the jar to it.

## License

Monster Militia is distributed under the
[PolyForm Shield License 1.0.0](https://polyformproject.org/licenses/shield/1.0.0). The full text is
in [`LICENSE`](LICENSE) and travels inside every built jar as `META-INF/LICENSE`.

In short:

* You may read, modify and redistribute the code, including forks and add-ons.
* You may **not** use it to provide a product that competes with Monster Militia or with another
  product the licensor provides using it.
* Every copy you distribute must keep these terms (or the URL above) and the notice line below.

```
Required Notice: Copyright 2025-2026 Seferlian (https://github.com/seferlian)
```

Minecraft and Forge are not part of this repository and keep their own licenses; the optional
HBM's Nuclear Tech compatibility layer only links against that mod at runtime.



