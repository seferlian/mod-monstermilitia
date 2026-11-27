package com.monstermilitia.compat.ntmee;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundEvent;
import net.minecraft.world.World;

/**
 * The reflection layer of the Extended Edition of HBM's Nuclear Tech.
 *
 * <p>The CE and the EE cannot be installed together and share the names of most of their classes
 * while their signatures differ ({@code EntityBulletBase}, {@code GunConfiguration},
 * {@code BulletConfiguration}, {@code ModItems}, ...). The build therefore only compiles against
 * the CE, and every EE type is reached through this class by name: nothing here is linked at class
 * loading time, so a missing EE class only makes {@link #ensure()} fail once, which the compat
 * facade turns into a disabled feature instead of a broken game.</p>
 *
 * <p>Only what a mob needs is resolved: the gun configuration of an item, the bullet keys it
 * accepts, the bullet configuration of a key (for the pellet count) and the bullet entity. The
 * {@code fire()} of the gun is not used - it is the click handler of the item and wants a player -
 * the mob spawns the bullets itself.</p>
 */
public final class NtmEeAccess {

    /** Name of the gun item of the EE; the CE has {@code sedna.ItemGunBaseNT} instead. */
    public static final String GUN_CLASS = "com.hbm.items.weapon.ItemGunBase";
    /** Name of the Sedna gun item of the CE, used to tell the two editions apart. */
    public static final String CE_GUN_CLASS = "com.hbm.items.weapon.sedna.ItemGunBaseNT";

    private static volatile boolean initialised;
    /** Set when the EE classes could not be resolved, every further call reports the same error. */
    private static volatile IllegalStateException failure;

    private static Class<?> gunBase;
    private static Class<?> gunConfiguration;
    private static Class<?> bulletConfiguration;
    private static Method pullConfig;
    private static volatile Method magTypeAccessor;
    private static volatile boolean magTypeResolved;
    private static boolean magTypeStatic;
    private static Field mainConfigField;
    private static Field bulletKeysField;
    private static Field roundsPerCycleField;
    private static Field firingSoundField;
    private static Field firingPitchField;
    private static Field bulletsMinField;
    private static Field bulletsMaxField;
    private static Field enableGunsField;
    private static Class<?> bulletType;
    /** Resolved on first use, see {@link #bulletConstructor(World, EntityLivingBase)}. */
    private static volatile Constructor<?> bulletEntity;

    private NtmEeAccess() {
    }

    /** @return whether the item is a gun of the EE ({@code ItemGunBase} or a subclass) */
    public static boolean isGun(Item item) {
        ensure();
        return item != null && gunBase.isInstance(item);
    }

    /** @return the {@code GunConfiguration} of the item, {@code null} for anything else */
    public static Object mainConfig(Item item) {
        ensure();
        if (item == null || !gunBase.isInstance(item)) {
            return null;
        }
        try {
            return mainConfigField.get(item);
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    /**
     * @return the bullet keys the gun accepts, in the order of its magazine: the first one is the
     *         standard ammo, which is what a mob without NBT on the stack fires
     */
    @SuppressWarnings("unchecked")
    public static List<Integer> bulletKeys(Object gunConfig) {
        ensure();
        if (gunConfig == null) {
            return Collections.emptyList();
        }
        try {
            Object value = bulletKeysField.get(gunConfig);
            return (value instanceof List) ? (List<Integer>) value : Collections.emptyList();
        } catch (IllegalAccessException e) {
            return Collections.emptyList();
        }
    }

    /** @return the number of rounds one cycle of the gun fires, {@code 1} when it is unknown */
    public static int roundsPerCycle(Object gunConfig) {
        return readInt(roundsPerCycleField, gunConfig, 1);
    }

    /** @return the fire sound of the gun, {@code null} when it has none */
    public static SoundEvent firingSound(Object gunConfig) {
        ensure();
        if (gunConfig == null || firingSoundField == null) {
            return null;
        }
        try {
            Object value = firingSoundField.get(gunConfig);
            return (value instanceof SoundEvent) ? (SoundEvent) value : null;
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    /** @return the pitch of the fire sound, {@code 1} when it is unknown */
    public static float firingPitch(Object gunConfig) {
        ensure();
        if (gunConfig == null || firingPitchField == null) {
            return 1.0F;
        }
        try {
            return firingPitchField.getFloat(gunConfig);
        } catch (IllegalAccessException e) {
            return 1.0F;
        }
    }

    /** @return the bullet configuration of a key, {@code null} for a key the EE does not know */
    public static Object bulletConfig(int key) {
        ensure();
        try {
            return pullConfig.invoke(null, Integer.valueOf(key));
        } catch (IllegalAccessException | InvocationTargetException e) {
            return null;
        }
    }

    /** @return the lowest pellet count of a bullet, {@code 1} for an unknown configuration */
    public static int bulletsMin(Object bulletConfig) {
        return readInt(bulletsMinField, bulletConfig, 1);
    }

    /** @return the highest pellet count of a bullet, {@code 1} for an unknown configuration */
    public static int bulletsMax(Object bulletConfig) {
        return readInt(bulletsMaxField, bulletConfig, 1);
    }

    /**
     * @return the ammo type stored on the stack ({@code 0} for a stack a mob was given): the index
     *         of the accepted bullet key the gun fires, see {@link #bulletKeys(Object)}
     */
    public static int magType(ItemStack stack) {
        ensure();
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        Method method = magTypeMethod(stack);
        if (method == null) {
            return 0;
        }
        try {
            Object target = magTypeStatic ? null : stack.getItem();
            Object value = method.invoke(target, stack);
            return (value instanceof Number) ? ((Number) value).intValue() : 0;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
    }

    /**
     * Finds {@code getMagType(ItemStack)} by name and shape. The parameter type carries the
     * obfuscated name of {@code ItemStack} in a release jar, so the stack instance decides which
     * overload takes a stack instead of a {@code Class} lookup.
     */
    private static Method magTypeMethod(ItemStack stack) {
        if (magTypeResolved) {
            return magTypeAccessor;
        }
        synchronized (NtmEeAccess.class) {
            if (!magTypeResolved) {
                magTypeAccessor = findMagType(stack);
                magTypeResolved = true;
            }
        }
        return magTypeAccessor;
    }

    private static Method findMagType(ItemStack stack) {
        for (Method candidate : gunBase.getMethods()) {
            if (!"getMagType".equals(candidate.getName())) {
                continue;
            }
            Class<?>[] params = candidate.getParameterTypes();
            if (params.length == 1 && params[0].isInstance(stack)) {
                magTypeStatic = Modifier.isStatic(candidate.getModifiers());
                return candidate;
            }
        }
        // Without it every stack is treated as its standard ammo, which is what a mob gets.
        return null;
    }

    /** @return whether guns are enabled in the config of the NTM itself ({@code GeneralConfig}) */
    public static boolean gunsEnabled() {
        ensure();
        if (enableGunsField == null) {
            return true;
        }
        try {
            return enableGunsField.getBoolean(null);
        } catch (IllegalAccessException e) {
            return true;
        }
    }

    /** Spawns one bullet of the given key, leaving along the look axis of the shooter. */
    public static void spawnBullet(World world, int key, EntityLivingBase shooter, EnumHand hand) {
        ensure();
        try {
            Entity bullet = (Entity) bulletConstructor(world, shooter).newInstance(world,
                    Integer.valueOf(key), shooter, hand);
            world.spawnEntity(bullet);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Throwable cause = (e instanceof InvocationTargetException)
                    ? ((InvocationTargetException) e).getCause() : e;
            throw new IllegalStateException("could not spawn a bullet of the NTM EE", cause);
        }
    }

    /** The constructor of {@code EntityBulletBase} is looked up once and cached. */
    private static Constructor<?> bulletConstructor(World world, EntityLivingBase shooter) {
        Constructor<?> cached = bulletEntity;
        if (cached != null) {
            return cached;
        }
        synchronized (NtmEeAccess.class) {
            if (bulletEntity == null) {
                bulletEntity = entityConstructor(bulletType, world, shooter, true);
                if (bulletEntity == null) {
                    throw new IllegalStateException("the EntityBulletBase of the NTM EE has no "
                            + "(World, int, EntityLivingBase, EnumHand) constructor");
                }
            }
            return bulletEntity;
        }
    }

    /**
     * Finds an entity constructor by its shape instead of its parameter types. A release jar of
     * the NTM is reobfuscated, so the Minecraft types of its parameters ({@code World},
     * {@code EntityLivingBase}, {@code EnumHand}) carry the obfuscated names there and a lookup by
     * {@code Class} would fail, while the shape is the same in a deobfuscated dev jar and in a
     * release jar: the world, the shooter (both may be a supertype) and an enum hand, plus the
     * bullet key in front of the shooter for {@code EntityBulletBase}.
     *
     * @param withKey {@code true} for the {@code (World, int, EntityLivingBase, EnumHand)}
     *                bullet constructor, {@code false} for the
     *                {@code (World, EntityLivingBase, EnumHand)} grenade constructors
     * @return the constructor, {@code null} when the class has none of that shape
     */
    public static Constructor<?> entityConstructor(Class<?> type, World world,
            EntityLivingBase shooter, boolean withKey) {
        int arity = withKey ? 4 : 3;
        int shooterIndex = withKey ? 2 : 1;
        Constructor<?>[] declared = type.getDeclaredConstructors();
        for (Constructor<?> candidate : declared) {
            Class<?>[] params = candidate.getParameterTypes();
            if (params.length != arity || !params[0].isInstance(world)) {
                continue;
            }
            if (withKey && params[1] != int.class) {
                continue;
            }
            if (!params[shooterIndex].isInstance(shooter) || !params[arity - 1].isEnum()) {
                continue;
            }
            try {
                candidate.setAccessible(true);
            } catch (RuntimeException e) {
                // A public constructor works without it, keep looking otherwise.
                if (!Modifier.isPublic(candidate.getModifiers())) {
                    continue;
                }
            }
            return candidate;
        }
        return null;
    }

    private static int readInt(Field field, Object target, int fallback) {
        ensure();
        if (field == null || target == null) {
            return fallback;
        }
        try {
            return field.getInt(target);
        } catch (IllegalAccessException | IllegalArgumentException e) {
            return fallback;
        }
    }

    private static void ensure() {
        if (initialised) {
            return;
        }
        initialize();
    }

    /** Runs once per session, the guard keeps the hot path of {@link #ensure()} lock free. */
    private static synchronized void initialize() {
        if (initialised) {
            return;
        }
        if (failure != null) {
            throw new IllegalStateException("the NTM EE classes are not usable", failure);
        }
        try {
            resolve();
            initialised = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            failure = new IllegalStateException("the NTM EE classes are not usable", e);
            throw failure;
        }
    }

    /**
     * Resolves the types a mob needs. Everything the mob cannot work without is mandatory (a
     * missing piece disables the compat), the sound, the pitch and the gun switch of the NTM config
     * are optional, a gun without them still fires.
     */
    private static void resolve() throws ReflectiveOperationException {
        gunBase = type(GUN_CLASS);
        gunConfiguration = type("com.hbm.handler.GunConfiguration");
        bulletConfiguration = type("com.hbm.handler.BulletConfiguration");
        Class<?> syncing = type("com.hbm.handler.BulletConfigSyncingUtil");

        pullConfig = syncing.getMethod("pullConfig", int.class);
        mainConfigField = gunBase.getField("mainConfig");
        bulletKeysField = gunConfiguration.getField("config");
        bulletsMinField = bulletConfiguration.getField("bulletsMin");
        bulletsMaxField = bulletConfiguration.getField("bulletsMax");

        roundsPerCycleField = optionalField(gunConfiguration, "roundsPerCycle");
        firingSoundField = optionalField(gunConfiguration, "firingSound");
        firingPitchField = optionalField(gunConfiguration, "firingPitch");
        enableGunsField = optionalField(type("com.hbm.config.GeneralConfig"), "enableGuns");

        bulletType = type("com.hbm.entity.projectile.EntityBulletBase");
    }

    private static Field optionalField(Class<?> owner, String name) {
        try {
            return owner.getField(name);
        } catch (NoSuchFieldException | RuntimeException e) {
            return null;
        }
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        // The classes are not initialised here: a static initialiser of the NTM may still be
        // waiting for its own mod to finish loading, and reading a field initialises it anyway.
        return Class.forName(name, false, NtmEeAccess.class.getClassLoader());
    }
}

