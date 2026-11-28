package com.monstermilitia.compat.ntm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import com.hbm.inventory.fluid.FluidType;
import com.hbm.inventory.fluid.Fluids;
import com.hbm.items.weapon.ItemGenericGrenade;
import com.hbm.items.weapon.grenade.ItemGrenadeFilling.EnumGrenadeFilling;
import com.hbm.items.weapon.grenade.ItemGrenadeFuze.EnumGrenadeFuze;
import com.hbm.items.weapon.grenade.ItemGrenadeShell.EnumGrenadeShell;
import com.hbm.items.weapon.grenade.ItemGrenadeUniversal;
import com.hbm.items.weapon.sedna.BulletConfig;
import com.hbm.items.weapon.sedna.GunConfig;
import com.hbm.items.weapon.sedna.ItemGunBaseNT;
import com.hbm.items.weapon.sedna.Receiver;
import com.hbm.items.weapon.sedna.impl.ItemGunDrill;
import com.hbm.items.weapon.sedna.mags.IMagazine;
import com.hbm.items.weapon.sedna.mags.MagazineBelt;
import com.hbm.items.weapon.sedna.mags.MagazineEnergy;
import com.hbm.items.weapon.sedna.mags.MagazineFluid;
import com.hbm.items.weapon.sedna.mags.MagazineInfinite;
import com.hbm.items.weapon.sedna.mags.MagazineSingleTypeBase;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.equipment.EquipmentLibrary;
import com.monstermilitia.equipment.EquipmentLibrary.EquipmentType;

import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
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
 * skipped, so a typo in the file never stops the militia. The {@code ntm_grenade_contents} section is
 * separate: it holds enum names of the universal grenade parts, not item ids.</p>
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
    /** Normalized ids of {@link #GUNS}, so a held stack can be recognized cheaply. */
    private static final Set<String> GUN_IDS = new HashSet<>();
    /** Normalized ids of {@link #GRENADES}, so a held stack can be recognized cheaply. */
    private static final Set<String> GRENADE_IDS = new HashSet<>();
    /** Parts of {@code hbm:grenade_universal}, filtered by {@code ntm_grenade_contents}. */
    private static final Set<EnumGrenadeFilling> GRENADE_FILLINGS =
            EnumSet.noneOf(EnumGrenadeFilling.class);
    private static final Set<EnumGrenadeShell> GRENADE_SHELLS =
            EnumSet.noneOf(EnumGrenadeShell.class);
    private static final Set<EnumGrenadeFuze> GRENADE_FUZES =
            EnumSet.noneOf(EnumGrenadeFuze.class);

    private NtmEquipment() {
    }

    /** Re-reads both sections of the equipment pool, called on init and on every config reload. */
    static void reload() {
        GUNS.clear();
        GUN_IDS.clear();
        GRENADES.clear();
        GRENADE_IDS.clear();
        GRENADE_FILLINGS.clear();
        GRENADE_SHELLS.clear();
        GRENADE_FUZES.clear();
        collect(EquipmentLibrary.getPool(EquipmentType.NTM_GUNS), "ntm_guns", "gun",
                NtmEquipment::isGun, GUNS, GUN_IDS);
        collect(EquipmentLibrary.getPool(EquipmentType.NTM_GRENADES), "ntm_grenades", "grenade",
                NtmEquipment::isGrenade, GRENADES, GRENADE_IDS);
        readGrenadeContents();
        reportGrenadeContents();
    }

    /** Reads the {@code ntm_grenade_contents} list and resolves each entry to an enum constant. */
    private static void readGrenadeContents() {
        for (String entry : EquipmentLibrary.getGrenadeContents()) {
            int separator = entry.indexOf(':');
            if (separator <= 0 || separator == entry.length() - 1) {
                MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM grenade contents: ignoring '{}'"
                        + ", expected filling:<name>, shell:<name> or fuze:<name>", entry);
                continue;
            }
            String kind = entry.substring(0, separator).trim().toLowerCase(Locale.ROOT);
            String name = entry.substring(separator + 1).trim().toUpperCase(Locale.ROOT);
            try {
                switch (kind) {
                    case "filling":
                        GRENADE_FILLINGS.add(EnumGrenadeFilling.valueOf(name));
                        break;
                    case "shell":
                        GRENADE_SHELLS.add(EnumGrenadeShell.valueOf(name));
                        break;
                    case "fuze":
                        GRENADE_FUZES.add(EnumGrenadeFuze.valueOf(name));
                        break;
                    default:
                        MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM grenade contents: "
                                + "ignoring '{}', unknown kind '{}'", entry, kind);
                        break;
                }
            } catch (IllegalArgumentException e) {
                MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM grenade contents: ignoring '{}'"
                        + ", the NTM CE has no such part", entry);
            }
        }
    }

    /**
     * Logs what the {@code ntm_grenade_contents} list resolved to. The number of parts is the only
     * trace of the randomization in a log, so a section that did not parse (or that the owner
     * trimmed) is visible instead of silently falling back to the classic combination.
     */
    private static void reportGrenadeContents() {
        if (GRENADE_FILLINGS.isEmpty() || GRENADE_SHELLS.isEmpty() || GRENADE_FUZES.isEmpty()) {
            MonsterMilitiaMod.LOGGER.warn("Monster Militia NTM grenade contents: {} filling(s), "
                            + "{} shell(s), {} fuze(s), the universal grenade falls back to "
                            + "FRAG/HE/S3 - list at least one filling, shell and fuze under "
                            + "'ntm_grenade_contents' to randomize it",
                    GRENADE_FILLINGS.size(), GRENADE_SHELLS.size(), GRENADE_FUZES.size());
            return;
        }
        MonsterMilitiaMod.LOGGER.info("Monster Militia NTM grenade contents: {} fillings, "
                        + "{} shells, {} fuzes, a universal grenade gets a random combination of them",
                GRENADE_FILLINGS.size(), GRENADE_SHELLS.size(), GRENADE_FUZES.size());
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

    /**
     * @return a gun of {@code ntm_guns} a mob can carry, {@link ItemStack#EMPTY} when none is set.
     *         A fluid gun (the Chemthrower) is handed out with a random usable NTM fluid instead of
     *         its empty or water-filled default tank.
     */
    static ItemStack pickGun(Random rand) {
        ItemStack gun = pick(GUNS, rand);
        if (!gun.isEmpty()) {
            fillFluid(gun, rand, false);
        }
        return gun;
    }

    /**
     * @return a grenade of {@code ntm_grenades}, {@link ItemStack#EMPTY} when none is set. The
     *         universal grenade is built from the configured filling/shell/fuze sets; a grenade
     *         with fixed contents (dynamite, ...) is returned unchanged.
     */
    static ItemStack pickGrenade(Random rand) {
        ItemStack grenade = pick(GRENADES, rand);
        if (grenade.getItem() instanceof ItemGrenadeUniversal) {
            grenade = randomUniversal(rand);
        }
        if (!grenade.isEmpty()) {
            grenade.setCount(Math.max(1, grenade.getMaxStackSize()));
        }
        return grenade;
    }

    /**
     * Builds a universal grenade from {@code ntm_grenade_contents}. A set the owner emptied means
     * "do not randomize this part": the well known FRAG/HE/S3 combination is used instead, because
     * an empty section must not stop the grenade from being thrown.
     */
    private static ItemStack randomUniversal(Random rand) {
        if (GRENADE_SHELLS.isEmpty() || GRENADE_FILLINGS.isEmpty() || GRENADE_FUZES.isEmpty()) {
            return ItemGrenadeUniversal.make(EnumGrenadeShell.FRAG, EnumGrenadeFilling.HE,
                    EnumGrenadeFuze.S3);
        }
        List<EnumGrenadeShell> shells = new ArrayList<>();
        for (EnumGrenadeShell shell : GRENADE_SHELLS) {
            if (!compatibleFillings(shell).isEmpty()) {
                shells.add(shell);
            }
        }
        if (shells.isEmpty()) {
            return ItemGrenadeUniversal.make(EnumGrenadeShell.FRAG, EnumGrenadeFilling.HE,
                    EnumGrenadeFuze.S3);
        }
        EnumGrenadeShell shell = pickOne(shells, rand);
        List<EnumGrenadeFilling> fillings = compatibleFillings(shell);
        EnumGrenadeFilling filling = pickOne(fillings, rand);
        EnumGrenadeFuze fuze = pickOne(new ArrayList<>(GRENADE_FUZES), rand);
        return ItemGrenadeUniversal.make(shell, filling, fuze);
    }

    /**
     * @return whether the stack carries the parts a universal grenade is built from. A plain
     *         {@code hbm:grenade_universal} has neither: a build without this section, a drop of a
     *         player or a stack out of a creative tab carries no {@code shell}/{@code filling}/
     *         {@code fuze} NBT, and the NTM uses the first enum constant of every missing part -
     *         every such grenade goes off as the same FRAG/POWDER/S3 one.
     */
    static boolean hasContents(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag != null && tag.hasKey(ItemGrenadeUniversal.KEY_SHELL, 3);
    }

    /**
     * Gives a universal grenade the contents of {@code ntm_grenade_contents} unless it already has
     * them, see {@link #hasContents(ItemStack)}. Called with the stack in the off hand of a mob
     * before it is thrown, so a grenade of an older build or one a player dropped is not stuck with
     * its default contents forever.
     */
    static void fillContents(ItemStack stack, Random rand) {
        if (hasContents(stack)) {
            return;
        }
        ItemStack built = randomUniversal(rand);
        NBTTagCompound tag = built.getTagCompound();
        if (tag != null) {
            stack.setTagCompound(tag);
        }
    }

    /** @return the configured fillings that the NTM allows in the given shell */
    private static List<EnumGrenadeFilling> compatibleFillings(EnumGrenadeShell shell) {
        List<EnumGrenadeFilling> result = new ArrayList<>();
        for (EnumGrenadeFilling filling : GRENADE_FILLINGS) {
            if (filling.compatibleShells != null && filling.compatibleShells.contains(shell)) {
                result.add(filling);
            }
        }
        return result;
    }

    /** @return whether the stack is a gun of {@code ntm_guns}, the ones the compat fires itself */
    static boolean isConfiguredGun(ItemStack stack) {
        return !stack.isEmpty() && !GUN_IDS.isEmpty() && GUN_IDS.contains(idOf(stack));
    }

    /** @return whether the stack is a configured grenade, only those are thrown */
    static boolean isConfiguredGrenade(ItemStack stack) {
        return !stack.isEmpty() && !GRENADE_IDS.isEmpty() && GRENADE_IDS.contains(idOf(stack));
    }

    /**
     * The receiver a mob fires of the given gun, always the first one.
     *
     * @return the receiver, {@code null} when the stack is no gun of the Sedna system or its
     *         magazine cannot be filled by a mob. Belt fed guns are supported by putting their
     *         standard cartridge into the fake ammo inventory, fluid guns by filling their tank with
     *         a configured NTM fluid, energy guns by refilling their internal energy magazine; the
     *         drill is excluded because it is a mining tool, not a weapon, even though the NTM models
     *         it as a gun.
     */
    static Receiver findReceiver(ItemStack gun) {
        if (gun.isEmpty() || !(gun.getItem() instanceof ItemGunBaseNT)
                || gun.getItem() instanceof ItemGunDrill) {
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
        if (magazine instanceof MagazineBelt) {
            List<BulletConfig> accepted = ((MagazineBelt) magazine).acceptedBullets;
            return (accepted == null || accepted.isEmpty()) ? null : receivers[0];
        }
        return (magazine instanceof MagazineFluid || magazine instanceof MagazineEnergy
                || magazine instanceof MagazineInfinite) ? receivers[0] : null;
    }

    /**
     * Fills the tank of a fluid gun. A valid fluid already in the stack is kept, so a Chemthrower
     * does not change its fluid between shots; an empty or water-filled tank gets a random fluid
     * from the NTM fluid registry.
     *
     * @param force pick a new fluid even if the current one is valid
     * @return whether the stack is a fluid gun and its tank could be filled
     */
    static boolean fillFluid(ItemStack gun, Random rand, boolean force) {
        Receiver receiver = findReceiver(gun);
        if (receiver == null) {
            return false;
        }
        IMagazine<?> magazine = receiver.getMagazine(gun);
        if (!(magazine instanceof MagazineFluid)) {
            return false;
        }
        MagazineFluid fluidMagazine = (MagazineFluid) magazine;
        FluidType current = fluidMagazine.getType(gun, null);
        if (!force && isUsableFluid(current) && accepts(fluidMagazine, current)) {
            fluidMagazine.setAmount(gun, fluidMagazine.getCapacity(gun));
            return true;
        }
        FluidType fluid = pickFluid(fluidMagazine, rand);
        if (fluid == null) {
            return false;
        }
        fluidMagazine.setType(gun, fluid);
        fluidMagazine.setAmount(gun, fluidMagazine.getCapacity(gun));
        return true;
    }

    /** @return a random fluid the magazine accepts, {@code null} when it accepts nothing usable */
    private static FluidType pickFluid(MagazineFluid magazine, Random rand) {
        List<FluidType> candidates = new ArrayList<>();
        FluidType[] accepted = magazine.acceptedTypes;
        if (accepted != null && accepted.length > 0) {
            for (FluidType fluid : accepted) {
                if (isUsableFluid(fluid)) {
                    candidates.add(fluid);
                }
            }
        } else {
            // The Chemthrower has an empty acceptedTypes array, meaning "any NTM fluid".
            FluidType[] all = Fluids.getAll();
            if (all != null) {
                for (FluidType fluid : all) {
                    if (isUsableFluid(fluid)) {
                        candidates.add(fluid);
                    }
                }
            }
        }
        return candidates.isEmpty() ? null : candidates.get(rand.nextInt(candidates.size()));
    }

    /** @return whether the magazine lists the fluid (an empty list means every NTM fluid) */
    private static boolean accepts(MagazineFluid magazine, FluidType fluid) {
        FluidType[] accepted = magazine.acceptedTypes;
        if (accepted == null || accepted.length == 0) {
            return true;
        }
        for (FluidType candidate : accepted) {
            if (candidate == fluid) {
                return true;
            }
        }
        return false;
    }

    /** @return whether the fluid is a real, throwable NTM fluid and not water or placeholder air */
    private static boolean isUsableFluid(FluidType fluid) {
        return fluid != null && fluid != Fluids.NONE && fluid != Fluids.WATER
                && fluid != Fluids.AIR && fluid != Fluids.AIRBLAST && !fluid.hasNoID();
    }

    /** @return the cartridge stack of a bullet configuration, {@link ItemStack#EMPTY} if unknown */
    static ItemStack ammoStack(BulletConfig bullet) {
        if (bullet == null || bullet.ammo == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = bullet.ammo.toStack();
        return stack == null ? ItemStack.EMPTY : stack;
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

    private static <T> T pickOne(List<T> pool, Random rand) {
        return pool.get(rand.nextInt(pool.size()));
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
