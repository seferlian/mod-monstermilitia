package com.monstermilitia.compat.ntmee;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.equipment.EquipmentLibrary;
import com.monstermilitia.equipment.EquipmentLibrary.EquipmentType;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundEvent;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/**
 * The gun and grenade pools of the Extended Edition compat, resolved from the {@code ntm_guns} and
 * {@code ntm_grenades} sections of {@code monstermilitia_equipment.cfg}.
 *
 * <p>The sections follow the rules of the equipment file (see
 * {@link com.monstermilitia.compat.ntm.NtmCompat} for the Community Edition counterpart): one entry
 * per line, several ids per line separated by commas, {@code modid:item} or
 * {@code modid:item:meta}. Both sections are filled from the registry of the other mod while they
 * are empty, entries the NTM does not know and entries a mob cannot use are logged and skipped.</p>
 *
 * <p>The EE has no Sedna system: a gun is an {@code ItemGunBase} with a {@code GunConfiguration}
 * that lists the bullet keys of its magazine, and that is all a mob needs. Every gun with at least
 * one resolvable bullet key is usable, including the belt fed ones (a mob carries no ammo items, so
 * the belt is never asked for) and the energy guns (the mob spawns the projectile of their
 * configuration instead of the beam a player gets). The 42 throwable grenades of the EE all have
 * their own entity class, the table below maps the item to it.</p>
 *
 * <p>Two exceptions, both are thrown as the fragmentation grenade of the EE by mobs, the safe twin
 * that spawns the same hundred fragments and the fire from a blast that is attributed to the
 * thrower. The brimstone casts its thrower to a player in its {@code onUpdate} and in its
 * {@code explode}, the ZOMG hands its thrower to {@code ExplosionChaos#zomg}, which casts it to a
 * player as well, so the first tick of either one thrown by a mob would crash the server.</p>
 */
public final class NtmEeEquipment {

    /**
     * The throwable grenades of the EE, in the order of {@code ItemGrenade#onItemRightClick}: the
     * registry name without the namespace and the entity class it spawns.
     */
    private static final String[] GRENADE_ITEMS = {
            "grenade_generic", "grenade_strong", "grenade_frag", "grenade_fire",
            "grenade_shrapnel", "grenade_cluster", "grenade_flare", "grenade_electric",
            "grenade_poison", "grenade_gas", "grenade_cloud", "grenade_pink_cloud",
            "grenade_smart", "grenade_mirv", "grenade_breach", "grenade_burst",
            "grenade_pulse", "grenade_plasma", "grenade_tau", "grenade_schrabidium",
            "grenade_nuke", "grenade_lemon", "grenade_gascan", "grenade_mk2",
            "grenade_aschrab", "grenade_nuclear", "grenade_zomg", "grenade_solinium",
            "grenade_black_hole", "grenade_if_generic", "grenade_if_he", "grenade_if_bouncy",
            "grenade_if_sticky", "grenade_if_impact", "grenade_if_incendiary", "grenade_if_toxic",
            "grenade_if_concussion", "grenade_if_brimstone", "grenade_if_mystery",
            "grenade_if_spark", "grenade_if_hopwire", "grenade_if_null"
    };
    private static final String GRENADE_PACKAGE = "com.hbm.entity.grenade.";
    private static final String[] GRENADE_ENTITIES = {
            "EntityGrenadeGeneric", "EntityGrenadeStrong", "EntityGrenadeFrag", "EntityGrenadeFire",
            "EntityGrenadeShrapnel", "EntityGrenadeCluster", "EntityGrenadeFlare",
            "EntityGrenadeElectric", "EntityGrenadePoison", "EntityGrenadeGas",
            "EntityGrenadeCloud", "EntityGrenadePC", "EntityGrenadeSmart", "EntityGrenadeMIRV",
            "EntityGrenadeBreach", "EntityGrenadeBurst", "EntityGrenadePulse",
            "EntityGrenadePlasma", "EntityGrenadeTau", "EntityGrenadeSchrabidium",
            "EntityGrenadeNuke", "EntityGrenadeLemon", "EntityGrenadeGascan", "EntityGrenadeMk2",
            "EntityGrenadeASchrab", "EntityGrenadeNuclear", "EntityGrenadeZOMG",
            "EntityGrenadeSolinium", "EntityGrenadeBlackHole", "EntityGrenadeIFGeneric",
            "EntityGrenadeIFHE", "EntityGrenadeIFBouncy", "EntityGrenadeIFSticky",
            "EntityGrenadeIFImpact", "EntityGrenadeIFIncendiary", "EntityGrenadeIFToxic",
            "EntityGrenadeIFConcussion", "EntityGrenadeIFBrimstone", "EntityGrenadeIFMystery",
            "EntityGrenadeIFSpark", "EntityGrenadeIFHopwire", "EntityGrenadeIFNull"
    };
    /**
     * Grenades a mob cannot throw with their own entity, mapped to the entity a mob gets instead:
     * the brimstone casts its thrower to a player in its {@code onUpdate} and {@code explode}, the
     * ZOMG passes it to {@code ExplosionChaos#zomg}, which casts it too. The fragmentation grenade
     * has the closest safe effect (a hundred fragments plus fire, attributed to the thrower of the
     * blast).
     */
    private static final Map<String, String> GRENADE_SUBSTITUTES = new LinkedHashMap<>();

    static {
        GRENADE_SUBSTITUTES.put("grenade_if_brimstone", "EntityGrenadeFrag");
        GRENADE_SUBSTITUTES.put("grenade_zomg", "EntityGrenadeFrag");
    }

    /** Every configured gun, one stack each. */
    private static final List<ItemStack> GUNS = new ArrayList<>();
    /** Every configured grenade, one stack each. */
    private static final List<ItemStack> GRENADES = new ArrayList<>();
    /** Full ids of {@link #GRENADES}, so a held stack can be recognized cheaply. */
    private static final Set<String> GRENADE_IDS = new HashSet<>();
    /** Resolved fire data per gun item, a {@code null} value marks an unusable gun. */
    private static final Map<Item, Shot> SHOTS = new IdentityHashMap<>();
    /** Resolved grenade entity per grenade item, a {@code null} value marks a broken one. */
    private static final Map<Item, Class<?>> GRENADE_TYPES = new IdentityHashMap<>();

    private NtmEeEquipment() {
    }

    /**
     * Everything a mob needs to fire one gun: the accepted bullet keys, how many rounds a cycle
     * fires and the sound of the shot. Resolved once per item.
     */
    public static final class Shot {

        private final int[] keys;
        /** First usable key of the magazine, {@code -1} entries in {@link #keys} are broken. */
        private final int fallback;
        private final int roundsPerCycle;
        private final SoundEvent sound;
        private final float pitch;

        Shot(int[] keys, int fallback, int roundsPerCycle, SoundEvent sound, float pitch) {
            this.keys = keys;
            this.fallback = fallback;
            this.roundsPerCycle = roundsPerCycle;
            this.sound = sound;
            this.pitch = pitch;
        }

        /**
         * @return the bullet key of that ammo type, the first usable key of the gun for an unknown
         *         or unusable one
         */
        public int keyFor(int magType) {
            if (magType >= 0 && magType < keys.length && keys[magType] >= 0) {
                return keys[magType];
            }
            return fallback;
        }

        /** @return the number of rounds one cycle fires, at least one */
        public int roundsPerCycle() {
            return Math.max(1, roundsPerCycle);
        }

        /** @return the fire sound of the gun, {@code null} when it has none */
        public SoundEvent sound() {
            return sound;
        }

        /** @return the pitch of the fire sound, a usable value for a broken one */
        public float pitch() {
            return pitch <= 0.0F ? 1.0F : pitch;
        }
    }

    /** Re-reads both sections of the equipment pool, called on init and on every config reload. */
    public static void reload() {
        GUNS.clear();
        GRENADES.clear();
        GRENADE_IDS.clear();
        SHOTS.clear();
        GRENADE_TYPES.clear();
        collect(EquipmentLibrary.getPool(EquipmentType.NTM_GUNS), "ntm_guns", "gun",
                NtmEeEquipment::isGun, GUNS, new HashSet<>());
        collect(EquipmentLibrary.getPool(EquipmentType.NTM_GRENADES), "ntm_grenades", "grenade",
                NtmEeEquipment::isGrenade, GRENADES, GRENADE_IDS);
        for (Map.Entry<String, String> substitute : GRENADE_SUBSTITUTES.entrySet()) {
            if (GRENADE_IDS.contains("hbm:" + substitute.getKey())) {
                MonsterMilitiaMod.LOGGER.info("Monster Militia NTM EE: 'hbm:{}' is thrown as the"
                        + " {} by mobs, the EE entity needs a player thrower", substitute.getKey(),
                        substitute.getValue());
            }
        }
    }

    /**
     * @return the sorted registry names of every gun a mob can fire, empty while the NTM is
     *         missing. The equipment pool writes this into its {@code ntm_guns} section while that
     *         section is empty, so the pool has an owner editable list like every other section.
     */
    public static List<String> scanGunIds() {
        List<String> ids = new ArrayList<>();
        for (Item item : ForgeRegistries.ITEMS) {
            if (item == null || item == Items.AIR) {
                continue;
            }
            ResourceLocation name = item.getRegistryName();
            if (name == null) {
                continue;
            }
            boolean usable;
            try {
                usable = findShot(new ItemStack(item)) != null;
            } catch (RuntimeException e) {
                // A gun with a broken definition must not stop the scan of the other items.
                MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM EE scan skipped {}: {}",
                        name, e.toString());
                continue;
            }
            if (usable) {
                ids.add(name.toString());
            }
        }
        Collections.sort(ids);
        return ids;
    }

    /** Same as {@link #scanGunIds()} for the {@code ntm_grenades} section. */
    public static List<String> scanGrenadeIds() {
        List<String> ids = new ArrayList<>();
        for (Item item : ForgeRegistries.ITEMS) {
            if (item == null || item == Items.AIR) {
                continue;
            }
            ResourceLocation name = item.getRegistryName();
            if (name != null && isKnownGrenade(name)) {
                ids.add(name.toString());
            }
        }
        Collections.sort(ids);
        return ids;
    }


    /**
     * @return the fire data of a gun, {@code null} when the stack is no gun of the EE or none of
     *         the bullet keys of its configuration can be resolved
     */
    public static synchronized Shot findShot(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Item item = stack.getItem();
        if (SHOTS.containsKey(item)) {
            return SHOTS.get(item);
        }
        Shot shot;
        try {
            shot = resolveShot(item);
        } catch (RuntimeException e) {
            MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM EE: could not read the gun '{}':"
                    + " {}", item.getRegistryName(), e.toString());
            shot = null;
        }
        SHOTS.put(item, shot);
        return shot;
    }

    private static Shot resolveShot(Item item) {
        Object config = NtmEeAccess.mainConfig(item);
        if (config == null) {
            return null;
        }
        List<Integer> accepted = NtmEeAccess.bulletKeys(config);
        if (accepted.isEmpty()) {
            return null;
        }
        int[] keys = new int[accepted.size()];
        int fallback = -1;
        for (int i = 0; i < keys.length; i++) {
            Integer key = accepted.get(i);
            int value = (key == null) ? -1 : key.intValue();
            if (value < 0 || NtmEeAccess.bulletConfig(value) == null) {
                // A gun with one broken magazine entry still fires its other ammunition.
                keys[i] = -1;
                continue;
            }
            keys[i] = value;
            if (fallback < 0) {
                fallback = value;
            }
        }
        if (fallback < 0) {
            // A gun whose ammunition is all unknown cannot be fired by a mob, the bullet
            // configuration is what the projectile is built from.
            return null;
        }
        return new Shot(keys, fallback, NtmEeAccess.roundsPerCycle(config),
                NtmEeAccess.firingSound(config), NtmEeAccess.firingPitch(config));
    }

    /** @return a gun of {@code ntm_guns} a mob can carry, {@link ItemStack#EMPTY} when none is set */
    public static ItemStack pickGun(Random rand) {
        return pick(GUNS, rand);
    }

    /** @return a grenade of {@code ntm_grenades}, {@link ItemStack#EMPTY} when none is set */
    public static ItemStack pickGrenade(Random rand) {
        return pick(GRENADES, rand);
    }

    /** @return whether the stack is a configured grenade, only those are thrown */
    public static boolean isConfiguredGrenade(ItemStack stack) {
        return !stack.isEmpty() && !GRENADE_IDS.isEmpty() && GRENADE_IDS.contains(idOf(stack));
    }

    /** @return whether the stack is a gun this compat can fire, see {@link #findShot(ItemStack)} */
    private static boolean isGun(ItemStack stack) {
        return findShot(stack) != null;
    }

    /** @return whether the stack is a grenade this compat can throw */
    private static boolean isGrenade(ItemStack stack) {
        return !stack.isEmpty() && isKnownGrenade(stack.getItem().getRegistryName());
    }

    /** @return whether the registry name is one of the throwable grenades of the EE */
    private static boolean isKnownGrenade(ResourceLocation name) {
        return name != null && "hbm".equals(name.getNamespace()) && indexOf(name.getPath()) >= 0;
    }

    private static int indexOf(String path) {
        for (int i = 0; i < GRENADE_ITEMS.length; i++) {
            if (GRENADE_ITEMS[i].equals(path)) {
                return i;
            }
        }
        return -1;
    }


    /**
     * Creates the entity of a configured grenade. Every grenade of the EE has its own entity class
     * with a {@code (World, EntityLivingBase, EnumHand)} constructor, which places the projectile
     * relative to the look direction and sets the thrower.
     *
     * @return the entity, {@code null} for a grenade this compat does not know
     * @throws IllegalStateException when the entity of a known grenade cannot be created
     */
    public static Entity newGrenade(World world, EntityLiving mob, ItemStack stack) {
        Class<?> type = grenadeType(stack.getItem());
        if (type == null) {
            return null;
        }
        try {
            Constructor<?> constructor = NtmEeAccess.entityConstructor(type, world, mob, false);
            if (constructor == null) {
                throw new IllegalStateException("no (World, EntityLivingBase, EnumHand) constructor");
            }
            Entity grenade = (Entity) constructor.newInstance(world, mob, EnumHand.OFF_HAND);
            setShooter(type, grenade, mob);
            return grenade;
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("could not create the grenade '" + idOf(stack) + "'", e);
        }
    }

    private static synchronized Class<?> grenadeType(Item item) {
        if (GRENADE_TYPES.containsKey(item)) {
            return GRENADE_TYPES.get(item);
        }
        Class<?> type = null;
        ResourceLocation name = item.getRegistryName();
        String path = (name == null) ? null : name.getPath();
        int index = (path == null) ? -1 : indexOf(path);
        if (index >= 0) {
            String entity = GRENADE_SUBSTITUTES.getOrDefault(path, GRENADE_ENTITIES[index]);
            try {
                type = Class.forName(GRENADE_PACKAGE + entity, false,
                        NtmEeEquipment.class.getClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM EE: the grenade '{}' has no "
                        + "entity: {}", idOf(new ItemStack(item)), e.toString());
            }
        }
        GRENADE_TYPES.put(item, type);
        return type;
    }

    /**
     * Sets the {@code shooter} field the fragmentation grenades use for their blast, like the item
     * of the EE does. Grenades without the field (or with a thrower already set) are left alone.
     */
    private static void setShooter(Class<?> type, Entity grenade, EntityLiving mob) {
        try {
            Field shooter = type.getField("shooter");
            if (shooter.get(grenade) == null) {
                shooter.set(grenade, mob);
            }
        } catch (NoSuchFieldException | IllegalAccessException | RuntimeException e) {
            // Optional: only the fragmentation and the incendiary grenade read it.
        }
    }

    /**
     * Resolves one section of the equipment pool. The section is a plain id list the owner may edit,
     * so an entry of the wrong kind is only reported and the rest of the section is still used.
     */
    private static void collect(List<ItemStack> section, String key, String kind,
            Predicate<ItemStack> type, List<ItemStack> pool, Set<String> ids) {
        List<String> wrong = new ArrayList<>();
        for (ItemStack stack : section) {
            String id = idOf(stack);
            if (!type.test(stack)) {
                wrong.add(id);
            } else if (ids.add(id)) {
                pool.add(forMob(stack));
            }
        }
        if (!wrong.isEmpty()) {
            MonsterMilitiaMod.LOGGER.warn("Monster Militia equipment '{}': ignoring {} entr{} "
                            + "that {} not a usable {}: {}", key, wrong.size(),
                    wrong.size() == 1 ? "y" : "ies", wrong.size() == 1 ? "is" : "are", kind, wrong);
        }
    }

    private static ItemStack pick(List<ItemStack> pool, Random rand) {
        return pool.isEmpty() ? ItemStack.EMPTY : pool.get(rand.nextInt(pool.size())).copy();
    }

    /**
     * The stack a mob carries: a gun stays a single item, a grenade stack is filled up so a mob
     * without {@code infinite_combat_items} can throw a few of them before the stack runs out.
     */
    private static ItemStack forMob(ItemStack stack) {
        ItemStack given = stack.copy();
        given.setCount(Math.max(1, given.getMaxStackSize()));
        return given;
    }

    /** Same normalization as the equipment pool: {@code registry:name[:meta]}. */
    public static String idOf(ItemStack stack) {
        ResourceLocation name = stack.getItem().getRegistryName();
        String id = (name == null) ? "minecraft:air" : name.toString();
        return (stack.getMetadata() == 0) ? id : id + ":" + stack.getMetadata();
    }
}

