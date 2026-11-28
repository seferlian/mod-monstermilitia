package com.monstermilitia;

import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import com.monstermilitia.config.Schedule;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraftforge.common.config.ConfigCategory;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;

/**
 * Configuration of the mod, backed by a Forge 1.12.2 {@code Configuration} file
 * ({@code config/monstermilitia.cfg}).
 *
 * <p>Values live in static fields and are refreshed by {@link #sync()} after the file is read,
 * which keeps the rest of the mod free of {@code ConfigValue} indirection.</p>
 *
 * <p>The id lists ({@code included_attackers}, {@code protected_blocks}, ...) are stored as raw
 * strings here and resolved into registry objects by
 * {@link MonsterMilitiaMod#refreshIdLists()} once every mod has registered its content.</p>
 */
public final class MonsterMilitiaConfig {

    private static final String CATEGORY = Configuration.CATEGORY_GENERAL;
    private static final String[] MILITIA_MODES = {"ALWAYS", "NEVER"};
    /** Values of the {@code equipment_pickup} option, see {@link EquipmentPickupMode}. */
    private static final String[] PICKUP_MODES = {"ALWAYS", "ACTIVE", "NEVER"};
    private static final String[] BLOCK_LIST_MODES = {"BLACKLIST", "WHITELIST"};
    private static final String BUILDER_LIST_COMMENT = "Engineers: attackers allowed to dig "
            + "through blocks and place bridge blocks (empty = nobody digs or builds; how many of "
            + "them are engineers is set by engineer_chance)";
    private static final String REVISION_COMMENT =
            "Internal file revision, used to migrate old configs; do not edit";
    /**
     * Current revision of {@code monstermilitia.cfg}. Bumped whenever a default changed in a way that
     * needs a one time migration of existing files.
     */
    private static final int CONFIG_REVISION = 3;

    /** Entities handled by the militia; {@code #} entries also match subclasses. */
    public static final String[] DEFAULT_INCLUDED_ATTACKERS = {
            "#net.minecraft.entity.monster.EntityMob"
    };
    /**
     * Attackers that never start a hunt on their own: they only fight back after a player hits
     * them. Takes precedence over {@code included_attackers}.
     */
    public static final String[] DEFAULT_RETALIATING_ATTACKERS = {
            "#drzhark.mocreatures.entity.passive.MoCEntityBear",
            "#drzhark.mocreatures.entity.passive.MoCEntityBoar",
            "#net.minecraft.entity.passive.EntityAnimal"
    };
    public static final String[] DEFAULT_EXCLUDED_ATTACKERS = {
            "#net.minecraft.entity.monster.EntityEnderman",
            "#crazypants.enderzoo.entity.EntityOwl"
    };
    public static final String[] DEFAULT_EXCLUDED_SURFACE_ATTACKERS = {
            "#drzhark.mocreatures.entity.monster.MoCEntityGolem",
            "#drzhark.mocreatures.entity.monster.MoCEntityMiniGolem"
    };
    /** Extra targets; players are controlled by {@code target_players} instead. */
    public static final String[] DEFAULT_INCLUDED_TARGETS = {
            "minecraft:villager",
            "minecraft:villager_golem"
    };
    /**
     * Engineers: mobs that dig through blocks and bridge gaps. Digging and building belong
     * together, so one list controls both. An empty list disables digging and bridging for every
     * mob; creepers are handled by {@code creepers_explode_walls} instead.
     */
    public static final String[] DEFAULT_INCLUDED_BUILDERS = {
            "#net.minecraft.entity.monster.EntityZombie",
            "#net.minecraft.entity.monster.EntitySkeleton"
    };
    /** Fluids an attacker may spill on its target with a bucket (registry names). */
    public static final String[] DEFAULT_HAZARDOUS_FLUIDS = {
            "minecraft:lava"
    };
    /**
     * Blocks engineers bridge with by default. Glass instead of wooden planks keeps expensive
     * oredicted planks (for example the rare wood of a tech mod) out of the default bridge; the
     * list is still editable and an emptied list falls back to random planks again.
     */
    public static final String[] DEFAULT_BRIDGE_BLOCKS = {
            "minecraft:glass"
    };
    /**
     * Blocks the militia must never destroy or replace.
     *
     * <p>Every vanilla block with a tile entity is listed here: containers keep their contents and
     * are walked around instead of being dug out or covered by a bridge block. The list is the
     * single source of truth for the tile entity rule, so a modded container only has to be added
     * here. With {@code protected_blocks_mode = WHITELIST} the militia may only touch the blocks of
     * this list.</p>
     */
    public static final String[] DEFAULT_PROTECTED_BLOCKS = {
            "minecraft:bedrock",
            "minecraft:barrier",
            "minecraft:end_portal",
            "minecraft:end_portal_frame",
            "minecraft:structure_block",
            "minecraft:command_block",
            "minecraft:repeating_command_block",
            "minecraft:chain_command_block",
            // Vanilla blocks with a tile entity.
            "minecraft:beacon",
            "minecraft:bed",
            "minecraft:brewing_stand",
            "minecraft:chest",
            "minecraft:daylight_detector",
            "minecraft:daylight_detector_inverted",
            "minecraft:dispenser",
            "minecraft:dropper",
            "minecraft:enchanting_table",
            "minecraft:end_gateway",
            "minecraft:ender_chest",
            "minecraft:flower_pot",
            "minecraft:furnace",
            "minecraft:hopper",
            "minecraft:jukebox",
            "minecraft:lit_furnace",
            "minecraft:mob_spawner",
            "minecraft:piston_extension",
            "minecraft:skull",
            "minecraft:standing_banner",
            "minecraft:standing_sign",
            "minecraft:trapped_chest",
            "minecraft:wall_banner",
            "minecraft:wall_sign",
            // Coloured shulker boxes are separate blocks in 1.12.
            "minecraft:black_shulker_box",
            "minecraft:blue_shulker_box",
            "minecraft:brown_shulker_box",
            "minecraft:cyan_shulker_box",
            "minecraft:gray_shulker_box",
            "minecraft:green_shulker_box",
            "minecraft:light_blue_shulker_box",
            "minecraft:lime_shulker_box",
            "minecraft:magenta_shulker_box",
            "minecraft:orange_shulker_box",
            "minecraft:pink_shulker_box",
            "minecraft:purple_shulker_box",
            "minecraft:red_shulker_box",
            "minecraft:silver_shulker_box",
            "minecraft:white_shulker_box",
            "minecraft:yellow_shulker_box"
    };

    /** Master switch of the mod, {@code /militia on|off} changes it. */
    public static boolean enableMod = true;
    public static String militiaOverworld = "ALWAYS";
    public static String militiaUnderground = "ALWAYS";
    /** Parsed {@link #militiaOverworld}/{@link #militiaUnderground}, refreshed by {@link #sync()}. */
    private static volatile MonsterMilitiaConfigEnum overworldMode = MonsterMilitiaConfigEnum.ALWAYS;
    private static volatile MonsterMilitiaConfigEnum undergroundMode = MonsterMilitiaConfigEnum.ALWAYS;
    public static boolean militiaNether = true;
    public static boolean militiaDimensions = true;
    public static boolean killMobsDaytime = true;
    public static boolean attackAnimals = true;
    public static boolean attackOtherMobs = false;
    public static boolean injectVanillaGoals = true;
    public static boolean targetPlayers = true;
    public static boolean modifyResistance = true;
    public static boolean dropDestroyedBlocks = false;
    public static boolean digUnbreakable = false;
    /** Show the vanilla crack overlay on blocks the militia is currently digging. */
    public static boolean showBreakProgress = true;
    /** Play the vanilla block hit sound while the militia damages a block. */
    public static boolean digSound = true;
    /**
     * Creepers of the militia ignite and blow up a wall that blocks the way instead of digging
     * through it. They never dig or build, see {@code included_builders}.
     */
    public static boolean creepersExplodeWalls = true;
    public static boolean debug = false;
    /** Mobs in {@code retaliating_attackers} fight back after a player hits them. */
    public static boolean enablePassiveRetaliation = true;
    /** Ticks a retaliating mob keeps hunting the player that hit it. */
    public static int retaliationTimeout = 200;
    /**
     * Damage a retaliating mob deals when it reaches the player that hit it. Vanilla passive mobs
     * have no working melee attack ({@code EntityMob} owns that implementation, everything else
     * uses an empty stub), so the damage has to be applied by the mod. {@code 0} turns it off.
     */
    public static double retaliationDamage = 2.0D;
    /** Distance (in blocks) at which a retaliating mob hits the player. */
    public static double retaliationAttackRange = 2.0D;
    /** Ticks between two hits of a retaliating mob. */
    public static int retaliationAttackInterval = 20;
    /**
     * Radius (in blocks) around a hit mob in which mobs of the same type join the fight. The whole
     * herd retaliates once one of them is hit; {@code 0} limits retaliation to the hit mob itself.
     */
    public static double retaliationGroupRadius = 16.0D;

    /**
     * Shield behaviour of attackers that spawn with one. A blocking mob blocks any hit that comes
     * from the front while it has a target (there is no range, the shield stays raised as long as the
     * mob is in combat). The shield wears out like a player's one, see {@code shield_durability}.
     */
    public static boolean shieldBlock = true;
    /** Durability of a shield the militia issued, {@code 0} = the shield never breaks. */
    public static int shieldDurability = 336;

    /** Attackers with an ender pearl teleport next to their target. */
    public static boolean enderPearlAttack = true;
    /** Ticks between two pearl throws of the same mob. */
    public static int enderPearlInterval = 300;
    /** Maximum distance (in blocks) at which a pearl is thrown. */
    public static double enderPearlRange = 32.0D;

    /** Attackers with a bucket spill a hazardous fluid on their target. */
    public static boolean hazardBucketAttack = true;
    /** Ticks between two bucket spills of the same mob. */
    public static int hazardBucketInterval = 300;
    /** Maximum distance (in blocks) at which a bucket is emptied. */
    public static double hazardBucketRange = 6.0D;
    /** Fluids a bucket may contain to be used as a weapon (see {@code DEFAULT_HAZARDOUS_FLUIDS}). */
    public static String[] hazardFluids = DEFAULT_HAZARDOUS_FLUIDS.clone();
    /**
     * Ticks a spilled fluid stays in the world before the mod removes it again. The spill is
     * remembered by its fluid, so both the flowing and the static form of the same fluid is removed
     * while a block a player placed there in the meantime is kept.
     */
    public static int hazardFluidTicks = 100;

    /** Attackers with TNT throw a lit charge at their target. */
    public static boolean thrownTntAttack = true;
    /** Ticks between two thrown charges of the same mob. */
    public static int thrownTntInterval = 200;
    /** Fuse (in ticks) of a thrown charge. */
    public static int thrownTntFuse = 80;
    /** Maximum distance (in blocks) at which a charge is thrown. */
    public static double thrownTntRange = 24.0D;
    /**
     * The combat items of the militia are not used up: a hazardous bucket stays filled and a pearl or
     * a charge stays in the off hand, so only the attack cooldowns limit them. Off = one use per
     * item (an emptied bucket replaces itself in the off hand, a pearl or a charge is consumed).
     */
    public static boolean infiniteCombatItems = true;

    /**
     * A mob holds its ranged attack while another attacker of the militia stands on the line of
     * fire: the shot or throw would hit a friend between the mob and its target. The line is checked
     * from the eyes of the shooter to the point the projectile is aimed at (the miss point of
     * {@code ntm_gun_miss_chance} included), a block in between ends it early, so a friend behind a
     * wall does not stop an attack. Applies to the NTM guns and grenades, ender pearls and thrown
     * charges; the spilled bucket of {@code hazard_bucket_attack} is no projectile and unaffected.
     */
    public static boolean avoidFriendlyFire = true;

    /**
     * Compatibility with HBM's Nuclear Tech (modid {@code hbm}, Community Edition or Extended
     * Edition): the militia fires the guns of that mod in the main hand and throws its grenades with
     * the off hand. The other mod stays optional (the CE is only a compile time dependency, the EE
     * is reached by reflection), so everything here is ignored while {@code hbm} is not installed.
     * Which guns and grenades may be used at all is decided by the {@code ntm_guns} and
     * {@code ntm_grenades} sections of {@code monstermilitia_equipment.cfg}, which are filled from the
     * registry of the other mod while they are empty.
     */
    public static boolean ntmCompat = true;
    /**
     * Ticks between two shots of the same mob. The NTM paces its guns with timers that only run for
     * a player (the CE gun state machine, the EE click handler), so this value alone decides the
     * rate of fire of a mob.
     */
    public static int ntmGunInterval = 10;
    /** Maximum distance (in blocks) at which an NTM gun is fired. */
    public static double ntmGunRange = 24.0D;
    /**
     * Chance (0..1) that a shot of an NTM gun is aimed next to the target instead of at it. The gun
     * fires anyway (ammo, sound, fire animation unless {@code ntm_gun_still_arms} is on,
     * {@code ntm_gun_interval}), so a mob with a gun keeps looking dangerous while it still misses
     * sometimes. {@code 0} turns every shot into a hit.
     */
    public static float ntmGunMissChance = 0.2F;
    /**
     * A mob keeps the arm of its main hand still while it fires a gun: the shot itself is unchanged
     * (projectile, sound, {@code ntm_gun_interval}), only the swing animation is skipped. Melee
     * attacks, grenade throws and the tool swing of an engineer are not affected.
     */
    public static boolean ntmGunStillArms = false;
    /** Ticks between two thrown grenades of the same mob. */
    public static int ntmGrenadeInterval = 200;
    /** Maximum distance (in blocks) at which an NTM grenade is thrown. */
    public static double ntmGrenadeRange = 24.0D;

    public static int aggroRange = 120;
    public static int aggroVerticalRange = 32;
    /**
     * Attackers from {@code enable_xray_for} ignore the line of sight check when they pick a
     * target. There is no separate radius: the normal {@code aggro_range} box is used.
     */
    public static boolean xrayAttacks = false;
    public static int passiveDays = 0;
    public static int hotRadius = 64;
    public static int coldInterval = 30;
    public static int digInterval = 8;
    /** Ticks between two bridge blocks placed by the same mob. */
    public static int bridgeInterval = 20;
    public static int targetSearchInterval = 10;
    public static int navInterval = 10;
    public static int burnInterval = 20;
    public static int damageMemoryTicks = 60;
    public static int maxDamagedBlocks = 2048;
    public static int surfaceLevel = 40;
    public static int maxResistance = 90;
    public static double resistanceMultiplier = 0.8D;

    /** Raw id lists, resolved by {@link MonsterMilitiaMod#refreshIdLists()}. */
    public static String[] includedAttackers = DEFAULT_INCLUDED_ATTACKERS.clone();
    public static String[] retaliatingAttackers = DEFAULT_RETALIATING_ATTACKERS.clone();
    public static String[] excludedAttackers = DEFAULT_EXCLUDED_ATTACKERS.clone();
    public static String[] excludedSurfaceAttackers = DEFAULT_EXCLUDED_SURFACE_ATTACKERS.clone();
    public static String[] includedTargets = DEFAULT_INCLUDED_TARGETS.clone();
    public static String[] includedBuilders = DEFAULT_INCLUDED_BUILDERS.clone();
    /**
     * Share of the attackers in {@code included_builders} that really become engineers, the rest of
     * them hunt as ordinary attackers. Rolled per mob from its UUID, so the role of a mob is stable
     * for its whole lifetime and does not change on a chunk or config reload.
     */
    public static float engineerChance = 0.2F;
    public static String[] xrayAttackers = new String[0];
    public static String[] protectedBlocks = DEFAULT_PROTECTED_BLOCKS.clone();
    /** {@code protected_blocks_mode}: {@code true} = WHITELIST, {@code false} = BLACKLIST. */
    public static volatile boolean protectedBlocksWhitelist = false;
    public static String[] bridgeBlocks = DEFAULT_BRIDGE_BLOCKS.clone();

    /**
     * Equipment issued by the mod when an attacker is registered. The pool of items itself lives in
     * {@code config/monstermilitia_equipment.cfg} and can be edited by hand, these values only decide
     * how often and in which slots it is used.
     */
    public static boolean giveEquipment = true;
    /**
     * Chance that a newly registered attacker rolls armor in its empty armor slots. Rolled on its
     * own: the weapon and the off hand item have their own chances and never take this roll.
     */
    public static float equipmentChance = 1.0F;
    /**
     * Chance for a weapon in the main hand, rolled for every registered attacker on its own. The off
     * hand item never competes with it, {@code 1.0} arms the whole militia.
     */
    public static float equipmentWeaponChance = 0.5F;
    /**
     * Chance that a non-engineer rolls its off hand at all, rolled on its own and before the item
     * chances of that hand. An engineer keeps the hand for its bridge block.
     */
    public static float equipmentOffhandChance = 0.55F;
    public static float equipmentHelmetChance = 0.55F;
    public static float equipmentChestplateChance = 0.50F;
    public static float equipmentLeggingsChance = 0.50F;
    public static float equipmentBootsChance = 0.50F;
    /** Chance for a shield in the off hand of a non-engineer, rolled last (see {@code shield_block}). */
    public static float equipmentShieldChance = 0.25F;
    /** Chance for an ender pearl in the off hand, rolled after the bucket. */
    public static float equipmentPearlChance = 0.10F;
    /** Chance for a hazardous fluid bucket in the off hand, rolled first. */
    public static float equipmentHazardBucketChance = 0.05F;
    /** Chance for a thrown explosive in the off hand, rolled after the pearl. */
    public static float equipmentTntChance = 0.10F;
    /**
     * Chance for a gun of the {@code ntm_guns} section of {@code monstermilitia_equipment.cfg} in the
     * main hand, rolled before the weapon pool of that file (needs {@code ntm_compat}). Engineers
     * only roll it when {@code equipment_engineer_gun} is on, every other attacker always does.
     */
    public static float equipmentNtmGunChance = 0.5F;
    /** Chance for a grenade of the {@code ntm_grenades} section in the off hand, after the pearl. */
    public static float equipmentNtmGrenadeChance = 0.25F;
    /** Drop chance of every item the mod issued ({@code 0} = never, {@code 1} = always). */
    public static float equipmentDropChance = 0.0F;
    /** Builders carry their bridge block in the off hand. */
    public static boolean equipmentBuilderBlock = true;
    /**
     * Engineers may roll a gun of {@code ntm_guns} instead of their tool. Off by default: an
     * engineer keeps its pickaxe, axe or shovel, only ordinary attackers carry firearms.
     */
    public static boolean equipmentEngineerGun = false;
    /** Prefer complete material sets (iron sword plus iron armor) from the equipment pool. */
    public static boolean equipmentSets = true;
    /**
     * Items the militia may use (registry names, optional {@code :meta}). Empty = the whole pool.
     * Wins over {@code monstermilitia_equipment.cfg}, so it survives an {@code equipment_rescan}.
     */
    public static String[] equipmentWhitelist = new String[0];
    /** Items the militia never uses, even when they are part of the pool. */
    public static String[] equipmentBlacklist = new String[0];
    /** Regenerate {@code monstermilitia_equipment.cfg} from the registry on the next load. */
    public static boolean equipmentRescan = false;
    /**
     * Whether attackers and engineers pick up items of {@code monstermilitia_equipment.cfg} that lie
     * on the ground and put them into an empty slot that fits them: {@code ALWAYS} works even
     * outside the active time (only {@code enable_mod} has to be on), {@code ACTIVE} only while the
     * militia is active, {@code NEVER} disables the mechanic. Parsed into {@link #pickupMode}.
     */
    public static String equipmentPickup = "ACTIVE";

    private static Configuration configuration;
    private static volatile Schedule schedule = Schedule.always();
    /** Parsed {@link #equipmentPickup}, refreshed by {@link #sync()}. */
    private static volatile EquipmentPickupMode pickupMode = EquipmentPickupMode.ACTIVE;
    private static volatile long configVersion;
    /** Set when an outdated key was dropped, so the next save rewrites the file even if nothing else changed. */
    private static boolean configDirty;

    private MonsterMilitiaConfig() {
    }

    /** Loads (or creates) {@code config/monstermilitia.cfg}. Called during pre-init. */
    public static void load(File file) {
        configuration = new Configuration(file);
        configuration.load();
        sync();
        if (configuration.hasChanged() || configDirty) {
            configDirty = false;
            configuration.save();
        }
        MonsterMilitiaMod.LOGGER.info("Monster Militia config loaded from {}", file.getName());
    }

    /** Re-reads the file and refreshes the resolved id lists (used on config reload). */
    public static void reload() {
        if (configuration == null) {
            return;
        }
        configuration.load();
        sync();
        if (configuration.hasChanged() || configDirty) {
            configDirty = false;
            configuration.save();
        }
        MonsterMilitiaMod.refreshIdLists();
    }

    /** Re-reads all values from the already opened configuration file. */
    public static void sync() {
        if (configuration == null) {
            return;
        }

        enableMod = configuration.getBoolean("enable_mod", CATEGORY, enableMod,
                "Master switch of the mod; /militia on|off changes this value");
        militiaOverworld = configuration.getString("militia_overworld", CATEGORY, militiaOverworld,
                "Militia Overworld Surface. Options: ALWAYS, NEVER (moon phases are set by active_days; "
                        + "active_time and the other schedule keys still apply)",
                MILITIA_MODES);
        militiaUnderground = configuration.getString("militia_underground", CATEGORY, militiaUnderground,
                "Militia Overworld Underground. Options: ALWAYS, NEVER (moon phases are set by active_days; "
                        + "active_time and the other schedule keys still apply)",
                MILITIA_MODES);
        overworldMode = MonsterMilitiaConfigEnum.fromString("militia_overworld", militiaOverworld);
        undergroundMode = MonsterMilitiaConfigEnum.fromString("militia_underground", militiaUnderground);
        militiaNether = configuration.getBoolean("militia_nether", CATEGORY, militiaNether,
                "Allow monster militia in the Nether");
        militiaDimensions = configuration.getBoolean("militia_dimensions", CATEGORY, militiaDimensions,
                "Allow monster militia in other modded dimensions");
        killMobsDaytime = configuration.getBoolean("kill_mobs_daytime", CATEGORY, killMobsDaytime,
                "All mobs burn in daylight under the open sky if true (shade, roofs, rain and water "
                        + "protect them, like the vanilla sun burn); false also stops the vanilla "
                        + "sun burn of the militia mobs (see MilitiaEvents#onLivingUpdate)");
        attackAnimals = configuration.getBoolean("attack_animals", CATEGORY, attackAnimals,
                "Mobs will target animals if true");
        attackOtherMobs = configuration.getBoolean("attack_other_mobs", CATEGORY, attackOtherMobs,
                "Allow militia mobs to attack other monsters (friendly fire)");
        injectVanillaGoals = configuration.getBoolean("inject_vanilla_goals", CATEGORY, injectVanillaGoals,
                "Add militia target goals (animals, golems, snowmen) to attacker AI");
        targetPlayers = configuration.getBoolean("target_players", CATEGORY, targetPlayers,
                "Players are valid militia targets");
        modifyResistance = configuration.getBoolean("modify_resistance", CATEGORY, modifyResistance,
                "Limit the blast resistance used for digging to max_resistance");
        dropDestroyedBlocks = configuration.getBoolean("drop_destroyed_blocks", CATEGORY, dropDestroyedBlocks,
                "Destroyed blocks drop items (vanilla behaviour, can cause lag)");
        digUnbreakable = configuration.getBoolean("dig_unbreakable", CATEGORY, digUnbreakable,
                "Allow digging blocks with negative hardness (dangerous, protected_blocks still applies)");
        showBreakProgress = configuration.getBoolean("show_break_progress", CATEGORY, showBreakProgress,
                "Show the vanilla crack overlay on blocks the militia is digging");
        digSound = configuration.getBoolean("dig_sound", CATEGORY, digSound,
                "Play the vanilla block hit sound while the militia damages a block");
        creepersExplodeWalls = configuration.getBoolean("creepers_explode_walls", CATEGORY,
                creepersExplodeWalls,
                "Creepers of the militia ignite and blow up walls that block the way to their target "
                        + "(they never dig or place blocks themselves)");
        debug = configuration.getBoolean("debug", CATEGORY, debug, "Enable debug logging");
        enablePassiveRetaliation = configuration.getBoolean("enable_passive_retaliation", CATEGORY,
                enablePassiveRetaliation,
                "Mobs listed in retaliating_attackers fight back after a player hits them");
        retaliationTimeout = configuration.getInt("retaliation_timeout", CATEGORY, retaliationTimeout,
                800, 72000, "Ticks a retaliating mob keeps hunting the player that hit it");
        retaliationDamage = configuration.getFloat("retaliation_damage", CATEGORY,
                (float) retaliationDamage, 0.0F, 100.0F,
                "Damage a retaliating mob deals to the player that hit it (0 = no forced damage)");
        retaliationAttackRange = configuration.getFloat("retaliation_attack_range", CATEGORY,
                (float) retaliationAttackRange, 1.0F, 8.0F,
                "Distance (in blocks) at which a retaliating mob hits the player");
        retaliationAttackInterval = configuration.getInt("retaliation_attack_interval", CATEGORY,
                retaliationAttackInterval, 5, 200, "Ticks between two hits of a retaliating mob");
        retaliationGroupRadius = configuration.getFloat("retaliation_group_radius", CATEGORY,
                (float) retaliationGroupRadius, 0.0F, 64.0F,
                "Radius (in blocks) in which mobs of the same type join the fight when one of them "
                        + "is hit (0 = only the hit mob retaliates)");

        shieldBlock = configuration.getBoolean("shield_block", CATEGORY, shieldBlock,
                "Attackers that spawn with a shield raise it and block hits from the front; the "
                        + "shield wears out like a player's one");
        shieldDurability = configuration.getInt("shield_durability", CATEGORY, shieldDurability,
                0, 100000, "Durability of a shield the militia issued (0 = the shield never breaks)");
        enderPearlAttack = configuration.getBoolean("ender_pearl_attack", CATEGORY,
                enderPearlAttack,
                "Attackers with an ender pearl in the off hand teleport next to their target");
        enderPearlInterval = configuration.getInt("ender_pearl_interval", CATEGORY,
                enderPearlInterval, 20, 72000, "Ticks between two pearl throws of the same mob");
        enderPearlRange = configuration.getFloat("ender_pearl_range", CATEGORY,
                (float) enderPearlRange, 1.0F, 128.0F,
                "Maximum distance (in blocks) at which a pearl is thrown");
        hazardBucketAttack = configuration.getBoolean("hazard_bucket_attack", CATEGORY,
                hazardBucketAttack,
                "Attackers with a bucket of a hazardous fluid spill it on their target");
        hazardBucketInterval = configuration.getInt("hazard_bucket_interval", CATEGORY,
                hazardBucketInterval, 20, 72000, "Ticks between two bucket spills of the same mob");
        hazardBucketRange = configuration.getFloat("hazard_bucket_range", CATEGORY,
                (float) hazardBucketRange, 1.0F, 32.0F,
                "Maximum distance (in blocks) at which a bucket is emptied");
        hazardFluids = configuration.getStringList("hazard_fluids", CATEGORY,
                DEFAULT_HAZARDOUS_FLUIDS.clone(),
                "Fluids a bucket may contain to be used as a weapon (registry names, "
                        + "e.g. minecraft:lava)");
        hazardFluidTicks = configuration.getInt("hazard_fluid_ticks", CATEGORY, hazardFluidTicks,
                20, 72000, "Ticks a spilled fluid stays in the world before the mod removes it");
        thrownTntAttack = configuration.getBoolean("thrown_tnt_attack", CATEGORY, thrownTntAttack,
                "Attackers with TNT in the off hand throw a lit charge at their target");
        thrownTntInterval = configuration.getInt("thrown_tnt_interval", CATEGORY,
                thrownTntInterval, 20, 72000, "Ticks between two thrown charges of the same mob");
        thrownTntFuse = configuration.getInt("thrown_tnt_fuse", CATEGORY, thrownTntFuse,
                20, 400, "Fuse (in ticks) of a thrown charge");
        thrownTntRange = configuration.getFloat("thrown_tnt_range", CATEGORY,
                (float) thrownTntRange, 1.0F, 64.0F,
                "Maximum distance (in blocks) at which a charge is thrown");
        infiniteCombatItems = configuration.getBoolean("infinite_combat_items", CATEGORY,
                infiniteCombatItems,
                "The bucket, pearl and charge of a mob are not used up: a bucket stays filled and the "
                        + "item stays in the off hand, only the attack cooldowns limit them (false = "
                        + "one use per item)");
        avoidFriendlyFire = configuration.getBoolean("avoid_friendly_fire", CATEGORY,
                avoidFriendlyFire,
                "A mob does not shoot or throw while another attacker of the militia stands on the "
                        + "line of fire to its target (NTM guns and grenades, ender pearls, thrown "
                        + "charges); a wall between them still allows the attack, the bucket of "
                        + "hazard_bucket_attack is unaffected");
        // HBM's Nuclear Tech is optional: the compat module does nothing without it, and the guns
        // and grenades it may use live in the equipment file (sections ntm_guns / ntm_grenades).
        // Both editions of that mod are supported (Community Edition and Extended Edition), the
        // edition is detected at runtime.
        ntmCompat = configuration.getBoolean("ntm_compat", CATEGORY, ntmCompat,
                "Fire the guns and throw the grenades of HBM's Nuclear Tech (the 'hbm' mod, "
                        + "Community Edition or Extended Edition) when it is installed; the items the "
                        + "militia may use are listed in the ntm_guns and ntm_grenades sections of "
                        + "monstermilitia_equipment.cfg");
        ntmGunInterval = configuration.getInt("ntm_gun_interval", CATEGORY, ntmGunInterval,
                1, 72000, "Ticks between two shots of the same mob (the gun timers of the NTM only "
                        + "run for a player, so this value alone paces the shots)");
        ntmGunRange = configuration.getFloat("ntm_gun_range", CATEGORY, (float) ntmGunRange,
                1.0F, 128.0F, "Maximum distance (in blocks) at which an NTM gun is fired");
        ntmGunMissChance = configuration.getFloat("ntm_gun_miss_chance", CATEGORY,
                ntmGunMissChance, 0.0F, 1.0F,
                "Chance (0..1) that a shot is aimed next to the target instead of at it; the gun "
                        + "still fires, so a mob keeps its rate of fire and only misses (0 = every "
                        + "shot hits)");
        ntmGunStillArms = configuration.getBoolean("ntm_gun_still_arms", CATEGORY, ntmGunStillArms,
                "A mob does not swing its arm when it fires a gun; the shot itself is unchanged, "
                        + "only the animation is skipped (melee, grenades and tool swings keep "
                        + "theirs)");
        ntmGrenadeInterval = configuration.getInt("ntm_grenade_interval", CATEGORY,
                ntmGrenadeInterval, 20, 72000,
                "Ticks between two thrown grenades of the same mob");
        ntmGrenadeRange = configuration.getFloat("ntm_grenade_range", CATEGORY,
                (float) ntmGrenadeRange, 1.0F, 64.0F,
                "Maximum distance (in blocks) at which an NTM grenade is thrown");

        aggroRange = configuration.getInt("aggro_range", CATEGORY, aggroRange, 1, 500,
                "Aggro range of militia mobs (in blocks)");
        aggroVerticalRange = configuration.getInt("aggro_vertical_range", CATEGORY, aggroVerticalRange, 1, 512,
                "Vertical part of the aggro box (in blocks)");
        xrayAttacks = configuration.getBoolean("xray_attacks", CATEGORY, xrayAttacks,
                "Mobs listed in enable_xray_for ignore the line of sight check when picking a "
                        + "target (the whole aggro_range is used, there is no separate radius)");
        // Older builds used the int key xray_range although only "0 = off" had an effect. The value
        // is migrated into xray_attacks and the outdated key is dropped from the file.
        ConfigCategory general = configuration.getCategory(CATEGORY);
        if (general.containsKey("xray_range")) {
            // save() writes the Property values, so the boolean has to be set there as well.
            if (general.get("xray_range").getInt(0) > 0) {
                xrayAttacks = true;
                Property migrated = general.get("xray_attacks");
                if (migrated != null) {
                    migrated.set(true);
                }
            }
            general.remove("xray_range");
            configDirty = true;
        }
        passiveDays = configuration.getInt("passive_days", CATEGORY, passiveDays, 0, 100000,
                "World age in days before the mod starts affecting mobs");
        hotRadius = configuration.getInt("hot_radius", CATEGORY, hotRadius, 1, 500,
                "Mobs this close to a player are processed every tick, farther mobs use cold_interval");
        coldInterval = configuration.getInt("cold_interval", CATEGORY, coldInterval, 1, 1200,
                "Ticks between updates of mobs outside hot_radius");
        digInterval = configuration.getInt("dig_interval", CATEGORY, digInterval, 1, 200,
                "Ticks between digging/bridging attempts of a single mob");
        bridgeInterval = configuration.getInt("bridge_interval", CATEGORY, bridgeInterval, 1, 200,
                "Ticks between two bridge blocks placed by the same mob");
        targetSearchInterval = configuration.getInt("target_search_interval", CATEGORY, targetSearchInterval, 1, 200,
                "Ticks between target searches of a hot mob");
        navInterval = configuration.getInt("nav_interval", CATEGORY, navInterval, 1, 200,
                "Ticks between navigation updates of a hot mob");
        burnInterval = configuration.getInt("burn_interval", CATEGORY, burnInterval, 1, 1200,
                "Ticks between daylight burn damage ticks");
        damageMemoryTicks = configuration.getInt("damage_memory_ticks", CATEGORY, damageMemoryTicks, 20, 72000,
                "Ticks without a hit after which the partial block damage is reset");
        maxDamagedBlocks = configuration.getInt("max_damaged_blocks", CATEGORY, maxDamagedBlocks, 16, 65536,
                "Maximum number of blocks that can be damaged at the same time per world");
        surfaceLevel = configuration.getInt("surface_level", CATEGORY, surfaceLevel, 0, 255,
                "Y level that separates the surface from the underground militia");
        maxResistance = configuration.getInt("max_resistance", CATEGORY, maxResistance, 1, 100,
                "Maximum dig work of one block in damage points (higher = obsidian and other hard blocks take longer)");
        resistanceMultiplier = configuration.getFloat("resistance_multiplier", CATEGORY,
                (float) resistanceMultiplier, 0.1F, 5.0F,
                "Scales the dig work of every block (higher = slower digging)");

        includedAttackers = configuration.getStringList("included_attackers", CATEGORY,
                DEFAULT_INCLUDED_ATTACKERS.clone(),
                "Attackers managed by the militia (registry names or #class names)");
        retaliatingAttackers = configuration.getStringList("retaliating_attackers", CATEGORY,
                DEFAULT_RETALIATING_ATTACKERS.clone(),
                "Attackers that only fight back after a player hits them "
                        + "(takes precedence over included_attackers)");
        excludedAttackers = configuration.getStringList("excluded_attackers", CATEGORY,
                DEFAULT_EXCLUDED_ATTACKERS.clone(),
                "Attackers that are never touched by the militia");
        excludedSurfaceAttackers = configuration.getStringList("excluded_surface_attackers", CATEGORY,
                DEFAULT_EXCLUDED_SURFACE_ATTACKERS.clone(),
                "Attackers that must not dig on the surface (other mods' golems)");
        includedTargets = configuration.getStringList("included_targets", CATEGORY,
                DEFAULT_INCLUDED_TARGETS.clone(),
                "Extra targets the militia may hunt; players are controlled by target_players");
        includedBuilders = configuration.getStringList("included_builders", CATEGORY,
                DEFAULT_INCLUDED_BUILDERS.clone(), BUILDER_LIST_COMMENT);
        engineerChance = configuration.getFloat("engineer_chance", CATEGORY, engineerChance,
                0.0F, 1.0F,
                "Chance that an attacker listed in included_builders really becomes an engineer; "
                        + "the rest of them hunt as ordinary attackers (0.2 = 20 % engineers, "
                        + "1.0 = every listed attacker digs and bridges)");
        xrayAttackers = configuration.getStringList("enable_xray_for", CATEGORY, new String[0],
                "Attackers that can see targets through blocks (needs xray_attacks)");
        protectedBlocks = configuration.getStringList("protected_blocks", CATEGORY,
                DEFAULT_PROTECTED_BLOCKS.clone(),
                "Blocks the militia must never destroy or replace "
                        + "(by default every vanilla block with a tile entity, see protected_blocks_mode)");
        protectedBlocksWhitelist = parseBlockListMode(configuration.getString("protected_blocks_mode",
                CATEGORY, protectedBlocksWhitelist ? "WHITELIST" : "BLACKLIST",
                "BLACKLIST = the blocks of protected_blocks are never touched, "
                        + "WHITELIST = only those blocks may be destroyed or replaced", BLOCK_LIST_MODES));
        bridgeBlocks = configuration.getStringList("bridge_blocks", CATEGORY,
                DEFAULT_BRIDGE_BLOCKS.clone(),
                "Blocks used for bridges; every engineer picks its own block from the list "
                        + "(empty = random wooden plank)");

        // Revision 1: old builds shipped an empty included_builders list together with a hidden
        // fallback to the diggers. The fallback is gone, so such a file is migrated once to the
        // default instead of leaving every world without builders. An empty list written after
        // that revision is a deliberate "nobody builds" and stays empty.
        //
        // Revision 2: digging and building are one "engineer" role now. The old included_diggers
        // list is merged into included_builders and the outdated key is dropped from the file, so
        // every mob that dug before keeps doing it (and starts bridging as well).
        //
        // Revision 3: the default equipment chances were raised, issued items never drop by
        // default and engineers bridge with glass instead of random (possibly expensive) planks.
        // Only a value that still holds the old default is rewritten, a chance the owner changed
        // by hand survives the migration.
        int revision = configuration.getInt("config_revision", CATEGORY, 0, 0, Integer.MAX_VALUE,
                REVISION_COMMENT);
        if (revision < CONFIG_REVISION) {
            ConfigCategory generalCategory = configuration.getCategory(CATEGORY);
            if (revision < 1 && includedBuilders.length == 0) {
                includedBuilders = DEFAULT_INCLUDED_BUILDERS.clone();
                setBuilderList(includedBuilders);
                MonsterMilitiaMod.LOGGER.info("Monster Militia: included_builders was empty in "
                                + "an old config, using the new default {} (empty the list again to "
                                + "disable bridging)", Arrays.toString(includedBuilders));
            }
            if (revision < 2) {
                Property diggers = generalCategory.get("included_diggers");
                if (diggers != null) {
                    Set<String> merged = new LinkedHashSet<>();
                    addListEntries(merged, includedBuilders);
                    addListEntries(merged, diggers.getStringList());
                    if (!merged.isEmpty()) {
                        includedBuilders = merged.toArray(new String[0]);
                        setBuilderList(includedBuilders);
                    }
                    generalCategory.remove("included_diggers");
                    MonsterMilitiaMod.LOGGER.info("Monster Militia: included_diggers was merged "
                                    + "into included_builders (digging and building are one role "
                                    + "now): {}", Arrays.toString(includedBuilders));
                }
            }
            if (revision < 3) {
                Property bridges = generalCategory.get("bridge_blocks");
                if (bridges != null && bridges.getStringList().length == 0) {
                    bridgeBlocks = DEFAULT_BRIDGE_BLOCKS.clone();
                    bridges.set(bridgeBlocks);
                    MonsterMilitiaMod.LOGGER.info("Monster Militia: bridge_blocks was empty in an "
                                    + "old config, using the new default {}",
                            Arrays.toString(bridgeBlocks));
                }
                migrateDefault(generalCategory.get("equipment_chance"), 0.35D, 0.6D);
                migrateDefault(generalCategory.get("equipment_weapon_chance"), 0.35D, 0.5D);
                migrateDefault(generalCategory.get("equipment_ntm_gun_chance"), 0.25D, 0.5D);
                migrateDefault(generalCategory.get("equipment_drop_chance"), 0.05D, 0.0D);
            }
            Property revisionProperty = generalCategory.get("config_revision");
            if (revisionProperty != null) {
                revisionProperty.set(CONFIG_REVISION);
            }
            configDirty = true;
        }

        giveEquipment = configuration.getBoolean("give_equipment", CATEGORY, giveEquipment,
                "Give attackers a weapon, armor and an off hand item once when they are registered "
                        + "(an engineer carries its bridge block in that hand instead, the item pool "
                        + "is config/monstermilitia_equipment.cfg)");
        equipmentChance = configuration.getFloat("equipment_chance", CATEGORY, equipmentChance,
                0.0F, 1.0F,
                "Chance that a newly registered attacker rolls armor in its empty armor slots (the "
                        + "weapon and the off hand item have their own chances)");
        equipmentWeaponChance = configuration.getFloat("equipment_weapon_chance", CATEGORY,
                equipmentWeaponChance, 0.0F, 1.0F,
                "Chance for a weapon in the main hand, rolled on its own and not after "
                        + "equipment_chance (1.0 = every attacker is armed, the off hand item never "
                        + "takes that slot)");
        equipmentOffhandChance = configuration.getFloat("equipment_offhand_chance", CATEGORY,
                equipmentOffhandChance, 0.0F, 1.0F,
                "Chance that a non-engineer rolls its off hand at all, rolled on its own before the "
                        + "item chances of that hand (bucket, pearl, grenade, explosive, shield)");
        equipmentHelmetChance = configuration.getFloat("equipment_helmet_chance", CATEGORY,
                equipmentHelmetChance, 0.0F, 1.0F, "Chance for a helmet in an empty head slot");
        equipmentChestplateChance = configuration.getFloat("equipment_chestplate_chance", CATEGORY,
                equipmentChestplateChance, 0.0F, 1.0F,
                "Chance for a chestplate in an empty chest slot");
        equipmentLeggingsChance = configuration.getFloat("equipment_leggings_chance", CATEGORY,
                equipmentLeggingsChance, 0.0F, 1.0F,
                "Chance for leggings in an empty legs slot");
        equipmentBootsChance = configuration.getFloat("equipment_boots_chance", CATEGORY,
                equipmentBootsChance, 0.0F, 1.0F, "Chance for boots in an empty feet slot");
        equipmentShieldChance = configuration.getFloat("equipment_shield_chance", CATEGORY,
                equipmentShieldChance, 0.0F, 1.0F,
                "Chance for a shield in the off hand of a non-engineer, rolled last (needs "
                        + "shield_block)");
        equipmentPearlChance = configuration.getFloat("equipment_pearl_chance", CATEGORY,
                equipmentPearlChance, 0.0F, 1.0F,
                "Chance for an ender pearl in the off hand, rolled after the bucket");
        equipmentHazardBucketChance = configuration.getFloat("equipment_hazard_bucket_chance", CATEGORY,
                equipmentHazardBucketChance, 0.0F, 1.0F,
                "Chance for a bucket of hazardous fluid in the off hand, rolled first");
        equipmentTntChance = configuration.getFloat("equipment_tnt_chance", CATEGORY,
                equipmentTntChance, 0.0F, 1.0F,
                "Chance for a thrown explosive in the off hand, rolled after the pearl (needs "
                        + "thrown_tnt_attack)");
        equipmentNtmGunChance = configuration.getFloat("equipment_ntm_gun_chance", CATEGORY,
                equipmentNtmGunChance, 0.0F, 1.0F,
                "Chance for a gun of the ntm_guns section of the equipment file in the main hand, "
                        + "rolled before the normal weapon pool (needs ntm_compat; engineers only "
                        + "roll it with equipment_engineer_gun)");
        equipmentNtmGrenadeChance = configuration.getFloat("equipment_ntm_grenade_chance", CATEGORY,
                equipmentNtmGrenadeChance, 0.0F, 1.0F,
                "Chance for a grenade of the ntm_grenades section of the equipment file in the off "
                        + "hand, rolled after the pearl (needs ntm_compat)");
        equipmentDropChance = configuration.getFloat("equipment_drop_chance", CATEGORY,
                equipmentDropChance, 0.0F, 1.0F,
                "Drop chance of every item the mod issued (0 = never, 1 = always); anything a "
                        + "mob already carried keeps its own drop chance");
        equipmentBuilderBlock = configuration.getBoolean("equipment_builder_block", CATEGORY,
                equipmentBuilderBlock,
                "Builders carry their bridge block in the off hand (independent of equipment_chance)");
        equipmentEngineerGun = configuration.getBoolean("equipment_engineer_gun", CATEGORY,
                equipmentEngineerGun,
                "Engineers may roll a gun of ntm_guns instead of their tool (needs ntm_compat and "
                        + "equipment_ntm_gun_chance; false keeps every engineer with a pickaxe, axe "
                        + "or shovel)");
        equipmentSets = configuration.getBoolean("equipment_sets", CATEGORY, equipmentSets,
                "Prefer complete material sets (an iron sword plus iron armor instead of a random "
                        + "mix of all materials)");
        equipmentWhitelist = configuration.getStringList("equipment_whitelist", CATEGORY,
                new String[0],
                "Items the militia may use, e.g. minecraft:iron_sword or modid:item:meta "
                        + "(empty = the whole monstermilitia_equipment.cfg); it also applies after "
                        + "an equipment_rescan");
        equipmentBlacklist = configuration.getStringList("equipment_blacklist", CATEGORY,
                new String[0],
                "Items the militia never uses, wins over equipment_whitelist");
        equipmentRescan = configuration.getBoolean("equipment_rescan", CATEGORY, equipmentRescan,
                "Regenerate config/monstermilitia_equipment.cfg from every registered item; the key "
                        + "is reset to false after the file was written");
        equipmentPickup = configuration.getString("equipment_pickup", CATEGORY, equipmentPickup,
                "Whether attackers and engineers pick up items of monstermilitia_equipment.cfg that "
                        + "lie on the ground and put them into an empty slot that fits them: ALWAYS "
                        + "= even outside the active time (only enable_mod has to be on), ACTIVE = "
                        + "only while the militia is active, NEVER = never",
                PICKUP_MODES);
        pickupMode = EquipmentPickupMode.fromString("equipment_pickup", equipmentPickup);

        schedule = Schedule.parse(
                configuration.getStringList("active_days", CATEGORY, new String[0],
                        "Moon phases when the militia is active, 0 is the full moon, "
                                + "e.g. 0,1,2 or 4-7 (empty = every day)"),
                configuration.getStringList("active_time", CATEGORY, new String[0],
                        "Time of day ranges when the militia is active, e.g. 13000-23000 or 19:00-05:00 (empty = always)"),
                configuration.getStringList("active_dimID", CATEGORY, new String[0],
                        "Dimension ids where the militia is active (empty = every dimension)"));
        configVersion++;
    }

    /** @return the currently parsed schedule, never {@code null} */
    public static Schedule getSchedule() {
        return schedule;
    }

    /** @return a counter that is increased on every config reload */
    public static long getConfigVersion() {
        return configVersion;
    }

    /** @return whether the mod is globally enabled, see {@code /militia on|off} */
    public static boolean isModEnabled() {
        return enableMod;
    }

    /**
     * Central switch of the pickup mechanic: {@code NEVER}, and {@code ACTIVE} outside the active
     * time, keep the mobs from picking anything up. {@code ALWAYS} only needs
     * {@link #isModEnabled()}.
     *
     * @param active whether the militia is active in that world right now, see
     *               {@link #isActiveNow(World)}
     * @return whether a mob of the militia may pick up dropped equipment
     */
    public static boolean isEquipmentPickupAllowed(boolean active) {
        return enableMod && pickupMode.isAllowed(active);
    }

    /**
     * Changes the master switch and stores it in {@code config/monstermilitia.cfg}, so a
     * {@code /militia off} also survives a server restart.
     */
    public static void setModEnabled(boolean value) {
        enableMod = value;
        if (configuration == null) {
            return;
        }
        Property property = configuration.get(CATEGORY, "enable_mod", true,
                "Master switch of the mod; /militia on|off changes this value");
        property.set(value);
        configuration.save();
    }

    /** @return the directory of {@code monstermilitia.cfg}, {@code null} before pre-init */
    public static File getConfigDirectory() {
        return (configuration == null) ? null : configuration.getConfigFile().getParentFile();
    }

    /**
     * Clears {@code equipment_rescan} after {@code monstermilitia_equipment.cfg} was regenerated, so
     * hand edits survive the next start. Already open config files are updated as well.
     */
    public static void resetEquipmentRescan() {
        equipmentRescan = false;
        if (configuration == null) {
            return;
        }
        Property property = configuration.get(CATEGORY, "equipment_rescan", false,
                "Regenerate config/monstermilitia_equipment.cfg from every registered item; the key "
                        + "is reset to false after the file was written");
        property.set(false);
        configuration.save();
    }

    /** @return the age of the world in full days, {@code /time set} does not change it */
    public static long getWorldDay(World world) {
        return (world == null) ? 0L : world.getTotalWorldTime() / Schedule.TICKS_PER_DAY;
    }

    /**
     * @return the current moon phase of the world, {@code 0} is the full moon. This follows the
     *         vanilla moon, so unlike {@link #getWorldDay(World)} it is shifted by {@code /time set}.
     *
     * <p>{@code World#getMoonPhase()} is {@code @SideOnly(Side.CLIENT)} in 1.12.2 and therefore
     * missing from the dedicated server, which made the mod crash on the first world tick when the
     * server ran {@code active_days}. The phase is computed through the server safe
     * {@code WorldProvider#getMoonPhase(long)} instead, which is the same expression.</p>
     */
    public static int getMoonPhase(World world) {
        return (world == null) ? 0 : world.provider.getMoonPhase(world.getWorldTime());
    }

    /**
     * Central switch of the mod: combines the {@code militia_*} dimension flags,
     * {@code active_dimID}, {@code passive_days}, {@code active_days} and {@code active_time}.
     *
     * <p>The Overworld is active while at least one of {@code militia_overworld} and
     * {@code militia_underground} is enabled; the layer itself is checked per mob by
     * {@link #isMilitiaAllowed(Entity)}.</p>
     */
    public static boolean isActiveNow(World world) {
        if (!enableMod || world == null || world.isRemote) {
            return false;
        }
        if (!isDimensionMilitiaEnabled(world)) {
            return false;
        }
        Schedule current = schedule;
        if (current == null) {
            return true;
        }
        if (!current.isDimensionActive(world.provider.getDimension())) {
            return false;
        }
        long worldDay = getWorldDay(world);
        if (worldDay < passiveDays) {
            return false;
        }
        if (!current.isPhaseActive(getMoonPhase(world))) {
            return false;
        }
        long dayTime = world.getWorldTime() % Schedule.TICKS_PER_DAY;
        if (dayTime < 0L) {
            dayTime += Schedule.TICKS_PER_DAY;
        }
        return current.isTimeActive(dayTime);
    }

    /**
     * @return whether the dimension itself is enabled by {@code militia_nether} or
     * {@code militia_dimensions}; the Overworld is enabled while either of its two layers is.
     */
    public static boolean isDimensionMilitiaEnabled(World world) {
        if (world == null || world.isRemote) {
            return false;
        }
        int dimension = world.provider.getDimension();
        if (dimension == 0) {
            return isOverworldMilitia() || isUndergroundMilitia();
        }
        if (dimension == -1) {
            return militiaNether;
        }
        return militiaDimensions;
    }

    /**
     * Whether the given entity may take part in the militia at all: its dimension and, in the
     * Overworld, its layer must be enabled, its dimension must pass {@code active_dimID} and
     * {@code passive_days} must have elapsed.
     *
     * <p>This is the physical eligibility gate used by events, equipment rolls and the dormant
     * NTM exception. {@code active_days}/{@code active_time} are intentionally not checked here;
     * combine this method with {@link #isActiveNow(World)} for the full active window.</p>
     */
    public static boolean isMilitiaAllowed(Entity entity) {
        if (!enableMod || entity == null) {
            return false;
        }
        World world = entity.world;
        if (world == null || world.isRemote || !isDimensionMilitiaEnabled(world)) {
            return false;
        }
        Schedule current = schedule;
        if (current != null && !current.isDimensionActive(world.provider.getDimension())) {
            return false;
        }
        if (getWorldDay(world) < passiveDays) {
            return false;
        }
        if (world.provider.getDimension() == 0) {
            if (entity.posY > surfaceLevel) {
                return isOverworldMilitia();
            }
            return isUndergroundMilitia();
        }
        return true;
    }

    /** @return whether the surface militia is enabled, see {@code militia_overworld} */
    public static boolean isOverworldMilitia() {
        return overworldMode.isMilitia();
    }

    /** @return whether the underground militia is enabled, see {@code militia_underground} */
    public static boolean isUndergroundMilitia() {
        return undergroundMode.isMilitia();
    }

    /** Writes the current engineer list back to the file (used by the config migration). */
    private static void setBuilderList(String[] values) {
        configuration.get(CATEGORY, "included_builders", DEFAULT_INCLUDED_BUILDERS.clone(),
                BUILDER_LIST_COMMENT).set(values);
    }

    /**
     * Rewrites a numeric key of an old config when it still holds the old default. A value the
     * owner changed by hand is left alone, so a migration never overrides a custom setting.
     */
    private static void migrateDefault(Property property, double oldDefault, double newDefault) {
        if (property != null && Math.abs(property.getDouble() - oldDefault) < 1.0E-6D) {
            property.set(newDefault);
        }
    }

    /** Adds the entries of a raw config list to {@code target}, splitting comma separated lines. */
    private static void addListEntries(Set<String> target, String[] values) {
        if (values == null) {
            return;
        }
        for (String value : values) {
            if (value == null) {
                continue;
            }
            for (String part : value.split(",")) {
                String token = part.trim();
                if (!token.isEmpty()) {
                    target.add(token);
                }
            }
        }
    }

    /** Parses {@code protected_blocks_mode}; unknown values fall back to the blacklist. */
    private static boolean parseBlockListMode(String value) {
        if (value != null) {
            String trimmed = value.trim();
            if ("WHITELIST".equalsIgnoreCase(trimmed)) {
                return true;
            }
            if (!"BLACKLIST".equalsIgnoreCase(trimmed)) {
                MonsterMilitiaMod.LOGGER.warn("Monster Militia config 'protected_blocks_mode': "
                        + "unknown value '{}', expected BLACKLIST or WHITELIST - using BLACKLIST.", value);
            }
        }
        return false;
    }
}

