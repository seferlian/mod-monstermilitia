package com.monstermilitia.compat.ntm;

import java.util.Collections;
import java.util.List;
import java.util.Random;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.compat.ntmee.NtmEeAccess;
import com.monstermilitia.compat.ntmee.NtmEeCombat;
import com.monstermilitia.compat.ntmee.NtmEeEquipment;
import com.monstermilitia.world.MilitiaAttacker;

import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.Loader;

/**
 * Entry point of the optional compatibility with HBM's Nuclear Tech (modid {@code hbm}).
 *
 * <p>Two editions of that mod exist, the Community Edition (Sedna guns) and the Extended Edition
 * (the classic gun system). They cannot be installed together and share the names of most of their
 * classes with different signatures, so the build only compiles against the CE and the edition is
 * detected once at runtime (see {@link Edition}). The CE layer links against the other mod
 * directly, the EE layer is pure reflection ({@link NtmEeEquipment}, {@link NtmEeCombat}), so
 * neither of them is loaded while it does not match. A class loading problem on either side
 * switches the compatibility off for the session instead of breaking the militia, and without the mod
 * every method here is a no-op.</p>
 *
 * <p>Nothing is handed out or fired while the {@code ntm_guns} and {@code ntm_grenades} sections of
 * {@code monstermilitia_equipment.cfg} are empty. The equipment pool fills both sections from the
 * registry of the other mod while they are empty, after that the owner can trim or extend them like
 * every other entry of that file. A list written for the other edition is rebuilt from the current
 * registry automatically; the {@code ntm_grenade_contents} restriction list is never rebuilt.</p>
 */
public final class NtmCompat {

    /** Modid of HBM's Nuclear Tech (both editions). */
    public static final String MODID = "hbm";

    /** Which edition of the other mod is installed, decides the layer that is used. */
    public enum Edition {
        /** The mod is missing, or it has neither of the two known gun systems. */
        NONE,
        /** Community Edition, Sedna guns ({@code sedna.ItemGunBaseNT}). */
        CE,
        /** Extended Edition, classic guns ({@code weapon.ItemGunBase}). */
        EE
    }

    /** Cached result of the mod list check, {@code null} until it is asked the first time. */
    private static Boolean loaded;
    /** Detected edition, {@code null} until the first check. */
    private static Edition edition;
    /** Set once {@link #init()} resolved the configured item lists. */
    private static boolean initialised;
    /** Set when the classes of the other mod could not be used, stops every further attempt. */
    private static boolean broken;


    private NtmCompat() {
    }

    /** @return whether the NTM is installed (the mod list does not change at runtime) */
    public static boolean isAvailable() {
        if (loaded == null) {
            loaded = Boolean.valueOf(Loader.isModLoaded(MODID));
        }
        return loaded.booleanValue();
    }

    /** @return whether the compatibility is switched on, usable and its lists were read */
    public static boolean isEnabled() {
        return initialised && !broken && MonsterMilitiaConfig.ntmCompat;
    }

    /**
     * Detects the edition and resolves {@code ntm_guns} and {@code ntm_grenades}. Called from
     * postInit, when every mod has registered its items.
     */
    public static void init() {
        if (!isAvailable()) {
            return;
        }
        Edition found = edition();
        if (found == Edition.NONE) {
            MonsterMilitiaMod.LOGGER.warn("Monster Militia: the 'hbm' mod is installed but it has "
                    + "neither the Sedna guns of the Community Edition nor the classic guns of the "
                    + "Extended Edition, the NTM compat is switched off");
            return;
        }
        initialised = true;
        MonsterMilitiaMod.LOGGER.info("Monster Militia: HBM's Nuclear Tech ({}) detected, the "
                + "NTM compat is active", found == Edition.CE ? "Community Edition" : "Extended Edition");
        reload();
    }

    /** Re-resolves both item lists after a config reload, does nothing while the compat is off. */
    public static void reload() {
        if (!initialised || broken) {
            return;
        }
        try {
            switch (edition()) {
                case CE:
                    NtmEquipment.reload();
                    NtmCombat.reset();
                    break;
                case EE:
                    NtmEeEquipment.reload();
                    NtmEeCombat.reset();
                    break;
                default:
                    break;
            }
        } catch (RuntimeException | LinkageError e) {
            disable("read the configured NTM items", e);
        }
    }

    /**
     * @return the registry names of every gun a mob can fire, sorted, empty while the NTM is
     *         missing. The equipment pool uses this to fill its {@code ntm_guns} section while that
     *         section is empty, see {@link com.monstermilitia.equipment.EquipmentLibrary}.
     */
    public static List<String> scanGunIds() {
        return scanItems(true);
    }

    /** Same as {@link #scanGunIds()} for the {@code ntm_grenades} section of the equipment pool. */
    public static List<String> scanGrenadeIds() {
        return scanItems(false);
    }

    private static List<String> scanItems(boolean guns) {
        if (!isAvailable()) {
            return Collections.emptyList();
        }
        try {
            switch (edition()) {
                case CE:
                    return guns ? NtmEquipment.scanGunIds() : NtmEquipment.scanGrenadeIds();
                case EE:
                    return guns ? NtmEeEquipment.scanGunIds() : NtmEeEquipment.scanGrenadeIds();
                default:
                    return Collections.emptyList();
            }
        } catch (RuntimeException | LinkageError e) {
            disable("scan the items of HBM's Nuclear Tech", e);
            return Collections.emptyList();
        }
    }

    /** @return a gun of {@code ntm_guns}, {@link ItemStack#EMPTY} while the feature is off */
    public static ItemStack pickGun(Random rand) {
        if (!isEnabled()) {
            return ItemStack.EMPTY;
        }
        try {
            return (edition() == Edition.CE) ? NtmEquipment.pickGun(rand) : NtmEeEquipment.pickGun(rand);
        } catch (RuntimeException | LinkageError e) {
            disable("pick a gun", e);
            return ItemStack.EMPTY;
        }
    }

    /** @return a grenade of {@code ntm_grenades}, {@link ItemStack#EMPTY} while the feature is off */
    public static ItemStack pickGrenade(Random rand) {
        if (!isEnabled()) {
            return ItemStack.EMPTY;
        }
        try {
            return (edition() == Edition.CE)
                    ? NtmEquipment.pickGrenade(rand) : NtmEeEquipment.pickGrenade(rand);
        } catch (RuntimeException | LinkageError e) {
            disable("pick a grenade", e);
            return ItemStack.EMPTY;
        }
    }

    /**
     * Lets the mob fire the gun in its main hand and throw the grenade in its off hand, see
     * {@link NtmCombat#update(EntityLiving, EntityLivingBase, MilitiaAttacker, long)} for the
     * Community Edition and {@link NtmEeCombat#update(EntityLiving, EntityLivingBase, MilitiaAttacker,
     * long)} for the Extended Edition.
     */
    public static void update(EntityLiving mob, EntityLivingBase target, MilitiaAttacker state, long now) {
        if (!isEnabled()) {
            return;
        }
        try {
            if (edition() == Edition.CE) {
                NtmCombat.update(mob, target, state, now);
            } else {
                NtmEeCombat.update(mob, target, state, now);
            }
        } catch (RuntimeException | LinkageError e) {
            disable("use an NTM weapon", e);
        }
    }

    /**
     * Removes the fire goal the Community Edition attaches to every mob that holds one of its guns,
     * see {@link NtmCombat#removeNativeFireTask(EntityLiving)}. Called for a tracked attacker once
     * the join event of the mob has been handled by every mod, because the goal is added by the NTM
     * while the mob joins the world - a militia mob is already armed at that point.
     *
     * <p>Without it the mob fires its gun a second time next to {@link #update(EntityLiving,
     * EntityLivingBase, MilitiaAttacker, long)} (so the real rate of fire is twice
     * {@code ntm_gun_interval}), and a belt fed gun crashes the server: the goal drives the gun with
     * an empty ammo inventory and {@code MagazineBelt#useUpAmmo} does not tolerate one.</p>
     *
     * <p>Runs while {@code ntm_compat} is off as well, but then only for a gun of
     * {@code ntm_guns}: a mob that was armed before the config was switched keeps the goal
     * otherwise, and a belt fed gun would crash it. A gun the compat cannot fire and the NTM handed
     * out itself (a skelegun of a skeleton in a polluted chunk) keeps its goal and its own shots.
     * The Extended Edition has no such goal.</p>
     */
    public static void suppressNativeFireTask(EntityLiving mob, MilitiaAttacker state) {
        if (mob == null || state == null || state.ntmFireTaskStripped || !isAvailable() || broken
                || edition() != Edition.CE) {
            return;
        }
        try {
            if (NtmCombat.removeNativeFireTask(mob)) {
                state.ntmFireTaskStripped = true;
            }
        } catch (RuntimeException | LinkageError e) {
            disable("remove the fire goal", e);
        }
    }

    /** @return the edition of the installed NTM, {@link Edition#NONE} while it is missing */
    public static Edition edition() {
        if (edition == null) {
            edition = detect();
        }
        return edition;
    }

    private static Edition detect() {
        if (!isAvailable()) {
            return Edition.NONE;
        }
        // The CE wins over the EE: both cannot be installed together, and a broken half of the EE
        // left behind by a wrong install must not shadow the Sedna guns. Both names are compile
        // time constants, so this check does not load the EE layer at all.
        if (hasClass(NtmEeAccess.CE_GUN_CLASS)) {
            return Edition.CE;
        }
        return hasClass(NtmEeAccess.GUN_CLASS) ? Edition.EE : Edition.NONE;
    }

    /** @return whether a class of the other mod is visible, resolved without initialising it */
    private static boolean hasClass(String name) {
        try {
            Class.forName(name, false, NtmCompat.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static void disable(String action, Throwable cause) {
        broken = true;
        MonsterMilitiaMod.LOGGER.warn("Monster Militia: could not " + action
                + " of HBM's Nuclear Tech, the NTM compat is switched off for this session", cause);
    }
}
