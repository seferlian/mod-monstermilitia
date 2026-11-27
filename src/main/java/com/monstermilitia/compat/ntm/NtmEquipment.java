package com.monstermilitia.compat.ntm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import com.hbm.items.weapon.ItemGenericGrenade;
import com.hbm.items.weapon.grenade.ItemGrenadeUniversal;
import com.hbm.items.weapon.sedna.BulletConfig;
import com.hbm.items.weapon.sedna.GunConfig;
import com.hbm.items.weapon.sedna.ItemGunBaseNT;
import com.hbm.items.weapon.sedna.Receiver;
import com.hbm.items.weapon.sedna.mags.IMagazine;
import com.hbm.items.weapon.sedna.mags.MagazineInfinite;
import com.hbm.items.weapon.sedna.mags.MagazineSingleTypeBase;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.equipment.EquipmentLibrary;
import com.monstermilitia.equipment.EquipmentLibrary.EquipmentType;

import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/**
 * The gun and grenade pools of the NTM compat, resolved from the {@code ntm_guns} and
 * {@code ntm_grenades} sections of {@code monstermilitia_equipment.cfg}.
 *
 * <p>The sections follow the rules of the equipment file: one entry per line, several ids per line
 * separated by commas, {@code modid:item} or {@code modid:item:meta}. The equipment pool fills a
 * section from the registry of the other mod while it is empty, so the compat works out of the box;
 * entries the NTM does not know and entries that are not a weapon a mob can use are logged and
 * skipped, so a typo in the file never stops the militia.</p>
 *
 * <p>Loaded lazily like the rest of the compat, see {@link NtmCompat}: without the NTM installed
 * none of the NTM types below are touched, the class is only reached through
 * {@link NtmCompat#pickGun(Random)} and friends.</p>
 */
final class NtmEquipment {

    /** Every configured gun, one stack each. */
    private static final List<ItemStack> GUNS = new ArrayList<>();
    /** Every configured grenade, one stack each. */
    private static final List<ItemStack> GRENADES = new ArrayList<>();
    /** Normalized ids of {@link #GRENADES}, so a held stack can be recognized cheaply. */
    private static final Set<String> GRENADE_IDS = new HashSet<>();

    private NtmEquipment() {
    }

    /** Re-reads both sections of the equipment pool, called on init and on every config reload. */
    static void reload() {
        GUNS.clear();
        GRENADES.clear();
        GRENADE_IDS.clear();
        collect(EquipmentLibrary.getPool(EquipmentType.NTM_GUNS), "ntm_guns", "gun",
                NtmEquipment::isGun, GUNS, new HashSet<>());
        collect(EquipmentLibrary.getPool(EquipmentType.NTM_GRENADES), "ntm_grenades", "grenade",
                NtmEquipment::isGrenade, GRENADES, GRENADE_IDS);
    }

    /**
     * @return the sorted registry names of every gun a mob can fire, empty while the NTM is
     *         missing. The equipment pool writes this into its {@code ntm_guns} section while that
     *         section is empty, so the pool has an owner editable list like every other section.
     */
    static List<String> scanGunIds() {
        return scan(NtmEquipment::isGun);
    }

    /** Same as {@link #scanGunIds()} for the {@code ntm_grenades} section. */
    static List<String> scanGrenadeIds() {
        return scan(NtmEquipment::isGrenade);
    }

    /** @return the sorted registry names of every registered item that is of the given kind */
    private static List<String> scan(Predicate<ItemStack> type) {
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
                usable = type.test(new ItemStack(item));
            } catch (RuntimeException e) {
                // A gun with a broken definition must not stop the scan of the other items.
                MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM scan skipped {}: {}", name,
                        e.toString());
                continue;
            }
            if (usable) {
                ids.add(name.toString());
            }
        }
        Collections.sort(ids);
        return ids;
    }

    /** @return a gun of {@code ntm_guns} a mob can carry, {@link ItemStack#EMPTY} when none is set */
    static ItemStack pickGun(Random rand) {
        return pick(GUNS, rand);
    }

    /** @return a grenade of {@code ntm_grenades}, {@link ItemStack#EMPTY} when none is set */
    static ItemStack pickGrenade(Random rand) {
        return pick(GRENADES, rand);
    }

    /** @return whether the stack is a configured grenade, only those are thrown */
    static boolean isConfiguredGrenade(ItemStack stack) {
        return !stack.isEmpty() && !GRENADE_IDS.isEmpty() && GRENADE_IDS.contains(idOf(stack));
    }

    /**
     * The receiver a mob fires of the given gun, always the first one.
     *
     * @return the receiver, {@code null} when the stack is no gun of the Sedna system or its
     *         magazine cannot be filled by a mob: a belt fed gun wants a belt item in the inventory
     *         of a player, and an energy or fluid gun wants its inner tank refilled, neither of
     *         which a mob can do
     */
    static Receiver findReceiver(ItemStack gun) {
        if (gun.isEmpty() || !(gun.getItem() instanceof ItemGunBaseNT)) {
            return null;
        }
        GunConfig config = ((ItemGunBaseNT) gun.getItem()).getConfig(gun, 0);
        if (config == null) {
            return null;
        }
        Receiver[] receivers = config.getReceivers(gun);
        if (receivers == null || receivers.length == 0 || receivers[0] == null) {
            return null;
        }
        IMagazine<?> magazine = receivers[0].getMagazine(gun);
        if (magazine instanceof MagazineSingleTypeBase) {
            List<BulletConfig> accepted = ((MagazineSingleTypeBase) magazine).acceptedBullets;
            return (accepted == null || accepted.isEmpty()) ? null : receivers[0];
        }
        return (magazine instanceof MagazineInfinite) ? receivers[0] : null;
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

    /** @return whether the stack is a gun of this compat, see {@link #findReceiver(ItemStack)} */
    private static boolean isGun(ItemStack stack) {
        return findReceiver(stack) != null;
    }

    /** @return whether the stack is a grenade this compat can throw */
    private static boolean isGrenade(ItemStack stack) {
        return stack.getItem() instanceof ItemGrenadeUniversal
                || stack.getItem() instanceof ItemGenericGrenade;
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
    private static String idOf(ItemStack stack) {
        ResourceLocation name = stack.getItem().getRegistryName();
        String id = (name == null) ? "minecraft:air" : name.toString();
        return (stack.getMetadata() == 0) ? id : id + ":" + stack.getMetadata();
    }
}
