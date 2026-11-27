package com.monstermilitia.equipment;

import java.util.Random;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.compat.ntm.NtmCompat;
import com.monstermilitia.world.MilitiaAttacker;

import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

/**
 * Hands out equipment to a mob once, when the militia registers it.
 *
 * <p>Registration is not guaranteed to happen while the mob spawns: a chunk reload registers its
 * mobs again and an existing mob may be picked up by the reconcile pass. The
 * {@value #EQUIPPED_TAG} NBT flag therefore remembers that the roll was already made, otherwise a
 * mob could re-roll its gear on every chunk load. The flag is set even when the roll fails, so the
 * chance is rolled exactly once per mob.</p>
 *
 * <p>Only empty slots are filled, anything the mob spawned with (a skeleton's bow, a zombie's
 * sword) is left alone and keeps its own drop chance. Items issued here get
 * {@code equipment_drop_chance}, the role decides the weapon (see
 * {@link EquipmentLibrary#pickWeapon(boolean, Random, String)}). The main hand always keeps the
 * weapon; engineers additionally receive their bridge block in the off hand, every other attacker
 * rolls the off hand (hazardous bucket, ender pearl, NTM grenade, thrown explosive, shield).</p>
 *
 * <p>The three kinds of gear roll on their own chances: {@code equipment_weapon_chance} for the
 * weapon, {@code equipment_chance} for the armor and {@code equipment_offhand_chance} for the off
 * hand item. A mob that fails one of them still gets the other two, so a low chance for the armor
 * never leaves an attacker unarmed or empty handed.</p>
 *
 * <p>Gear that already lies on the ground is not rolled: a mob that walks over a dropped item of the
 * pool equips it through {@link #pickUp(EntityLiving, EntityItem)}, which follows the same role
 * rules and only fills empty slots.</p>
 */
public final class MilitiaEquipment {

    /**
     * NBT flag of the entity data, set when the equipment roll was made. The suffix is a roll
     * version: bumping it makes every already registered mob roll its gear again, which is what a
     * change of the roll logic needs (a mob only rolls while the flag is unset).
     */
    private static final String EQUIPPED_TAG = "monstermilitia_equipped_1";

    private MilitiaEquipment() {
    }

    /**
     * Gives the mob its weapon, armor and off hand item once, honoring {@code give_equipment}. Every
     * kind has its own chance ({@code equipment_weapon_chance}, {@code equipment_chance},
     * {@code equipment_offhand_chance}); the bridge block of an engineer is given by
     * {@link #equipBuilderBlock(EntityLiving, MilitiaAttacker)} and depends on none of them.
     * Safe to call more than once: the second call does nothing for the same mob.
     */
    public static void equipOnce(EntityLiving mob, MilitiaAttacker state, Random rand) {
        if (!MonsterMilitiaConfig.giveEquipment || mob == null || state == null || rand == null
                || mob.world == null || mob.world.isRemote || mob instanceof EntityCreeper) {
            return;
        }
        // The bridge block is functional gear: an engineer always carries it, independent of the
        // equipment roll below, so the block shows up even when no weapon/armor was rolled.
        equipBuilderBlock(mob, state);
        // An older build handed the thrown explosive out into the main hand, which took the weapon
        // slot away from the mob. The roll below cannot fix that (it only fills empty slots), so the
        // leftover charge is moved into an empty off hand - or dropped, when that hand is taken.
        migrateMainHandExplosive(mob);
        NBTTagCompound data = mob.getEntityData();
        if (data.getBoolean(EQUIPPED_TAG)) {
            return;
        }
        data.setBoolean(EQUIPPED_TAG, true);
        if (!EquipmentLibrary.isLoaded()) {
            return;
        }
        equip(mob, state, rand);
    }

    /**
     * Puts the bridge block of the role into the off hand. Called at registration and again on
     * every role refresh, so a mob that becomes an engineer after a config reload gets its block
     * too. An occupied off hand (shield, totem, ...) is left alone.
     */
    public static void equipBuilderBlock(EntityLiving mob, MilitiaAttacker state) {
        if (!MonsterMilitiaConfig.giveEquipment || !MonsterMilitiaConfig.equipmentBuilderBlock
                || mob == null || state == null || !state.builder || state.bridgeBlock == null
                || mob.world == null || mob.world.isRemote || mob instanceof EntityCreeper) {
            return;
        }
        if (!mob.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND).isEmpty()) {
            return;
        }
        equip(mob, EntityEquipmentSlot.OFFHAND, new ItemStack(state.bridgeBlock));
    }

    /**
     * @return whether the mob wears an item in its head slot. A helmet is the sun protection of the
     *         militia: such a mob never burns in daylight, independent of {@code kill_mobs_daytime}.
     */
    public static boolean hasHelmet(EntityLivingBase mob) {
        return mob != null && !mob.getItemStackFromSlot(EntityEquipmentSlot.HEAD).isEmpty();
    }

    /**
     * Rolls the gear of a mob, every kind on its own chance: the weapon
     * ({@code equipment_weapon_chance}), the armor ({@code equipment_chance}) and the off hand item
     * ({@code equipment_offhand_chance}). Independent rolls are what makes a high chance of one kind
     * work no matter how low the chances of the others are.
     */
    private static void equip(EntityLiving mob, MilitiaAttacker state, Random rand) {
        String set = MonsterMilitiaConfig.equipmentSets
                ? EquipmentLibrary.pickSet(rand, state.builder)
                : null;
        equipWeapon(mob, state.builder, rand, set);
        // equipment_chance is the chance that a mob wears armor at all, rolled once for the four
        // slots.
        if (rand.nextDouble() < MonsterMilitiaConfig.equipmentChance) {
            equipArmor(mob, EntityEquipmentSlot.HEAD,
                    MonsterMilitiaConfig.equipmentHelmetChance, rand, set);
            equipArmor(mob, EntityEquipmentSlot.CHEST,
                    MonsterMilitiaConfig.equipmentChestplateChance, rand, set);
            equipArmor(mob, EntityEquipmentSlot.LEGS,
                    MonsterMilitiaConfig.equipmentLeggingsChance, rand, set);
            equipArmor(mob, EntityEquipmentSlot.FEET,
                    MonsterMilitiaConfig.equipmentBootsChance, rand, set);
        }
        if (state.builder) {
            // The off hand of an engineer carries the bridge block, see equipBuilderBlock().
            return;
        }
        // The off hand of every other attacker has its own roll, the item chances are nested in it.
        if (chance(rand, MonsterMilitiaConfig.equipmentOffhandChance)) {
            equipOffhand(mob, rand);
        }
    }

    /**
     * Rolls the weapon slot on its own chance ({@code equipment_weapon_chance}), independent of
     * {@code equipment_chance}: a gun of the NTM compat first (its chance is a share of the armed
     * mobs), the pool of the role as the fallback. Only an empty main hand is filled, so a skeleton
     * keeps its bow.
     *
     * <p>Engineers only roll the gun when {@code equipment_engineer_gun} is on and otherwise keep
     * the pickaxe, axe or shovel of their role.</p>
     */
    private static void equipWeapon(EntityLiving mob, boolean builder, Random rand, String set) {
        if (!mob.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND).isEmpty()
                || !chance(rand, MonsterMilitiaConfig.equipmentWeaponChance)) {
            return;
        }
        // A gun takes the weapon slot of the mob, the sword of the pool is only the fallback for a
        // mob that did not get one.
        if (NtmCompat.isEnabled() && (!builder || MonsterMilitiaConfig.equipmentEngineerGun)
                && chance(rand, MonsterMilitiaConfig.equipmentNtmGunChance)) {
            equip(mob, EntityEquipmentSlot.MAINHAND, NtmCompat.pickGun(rand));
        }
        if (mob.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND).isEmpty()) {
            equip(mob, EntityEquipmentSlot.MAINHAND,
                    EquipmentLibrary.pickWeapon(builder, rand, set));
        }
    }

    /**
     * Moves a thrown explosive from the main hand into the off hand: the main hand is the weapon slot
     * and a charge in it would replace the weapon of the mob (an older build of the mod handed the
     * charge out that way, and the roll below only fills empty slots). A charge that cannot be moved
     * (the off hand carries a shield or the bridge block) is removed: it would only block the weapon
     * slot.
     */
    private static void migrateMainHandExplosive(EntityLiving mob) {
        ItemStack main = mob.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND);
        if (!EquipmentLibrary.isExplosive(main)) {
            return;
        }
        if (mob.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND).isEmpty()) {
            equip(mob, EntityEquipmentSlot.OFFHAND, main.copy());
        }
        mob.setItemStackToSlot(EntityEquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    /**
     * Rolls the off hand of an attacker that is not an engineer and passed the
     * {@code equipment_offhand_chance} roll: a hazardous bucket first, then an ender pearl, then a
     * thrown explosive, then a shield. Only one item is handed out, the order is the priority of the
     * item. The main hand keeps the weapon in every case, so a mob always fights with its weapon and
     * only throws what the other hand carries.
     */
    private static void equipOffhand(EntityLiving mob, Random rand) {
        if (!mob.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND).isEmpty()) {
            return;
        }
        if (MonsterMilitiaConfig.hazardBucketAttack
                && chance(rand, MonsterMilitiaConfig.equipmentHazardBucketChance)) {
            ItemStack bucket = EquipmentLibrary.pickHazardBucket(rand);
            if (!bucket.isEmpty()) {
                equip(mob, EntityEquipmentSlot.OFFHAND, bucket);
                return;
            }
        }
        if (MonsterMilitiaConfig.enderPearlAttack
                && chance(rand, MonsterMilitiaConfig.equipmentPearlChance)) {
            ItemStack pearl = EquipmentLibrary.pickPearl(rand);
            if (!pearl.isEmpty()) {
                equip(mob, EntityEquipmentSlot.OFFHAND, pearl);
                return;
            }
        }
        // A grenade of the NTM compat is rolled after the pearl: the pearl is a teleport, the
        // grenade a ranged attack, an attacker carries only one of them.
        if (NtmCompat.isEnabled()
                && chance(rand, MonsterMilitiaConfig.equipmentNtmGrenadeChance)) {
            ItemStack grenade = NtmCompat.pickGrenade(rand);
            if (!grenade.isEmpty()) {
                equip(mob, EntityEquipmentSlot.OFFHAND, grenade);
                return;
            }
        }
        if (MonsterMilitiaConfig.thrownTntAttack
                && chance(rand, MonsterMilitiaConfig.equipmentTntChance)) {
            ItemStack explosive = EquipmentLibrary.pickExplosive(rand);
            if (!explosive.isEmpty()) {
                equip(mob, EntityEquipmentSlot.OFFHAND, explosive);
                return;
            }
        }
        if (MonsterMilitiaConfig.shieldBlock && chance(rand, MonsterMilitiaConfig.equipmentShieldChance)) {
            equip(mob, EntityEquipmentSlot.OFFHAND, EquipmentLibrary.pickShield(rand));
        }
    }

    private static boolean chance(Random rand, float value) {
        return value > 0.0F && rand.nextDouble() < value;
    }

    private static void equipArmor(EntityLiving mob, EntityEquipmentSlot slot, float chance,
            Random rand, String set) {
        if (chance <= 0.0F || !mob.getItemStackFromSlot(slot).isEmpty()
                || rand.nextDouble() >= chance) {
            return;
        }
        equip(mob, slot, EquipmentLibrary.pickArmor(slot, rand, set));
    }

    private static void equip(EntityLiving mob, EntityEquipmentSlot slot, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        mob.setItemStackToSlot(slot, stack);
        mob.setDropChance(slot, MonsterMilitiaConfig.equipmentDropChance);
    }

    /**
     * Takes a dropped item of the militia equipment and puts it into the empty slot it belongs to.
     *
     * <p>Unlike {@link #equipOnce(EntityLiving, MilitiaAttacker, Random)} this runs while the mob is
     * already registered, so the role is read from the mob instead of a state: the engineer roll is
     * derived from the UUID of the mob and never changes. The whole stack is taken at once (a gun
     * keeps its magazine, a stack of pearls stays a stack) and behaves exactly like issued gear: it
     * gets {@code equipment_drop_chance} and is used up according to
     * {@code infinite_combat_items}.</p>
     *
     * @return whether the item was picked up
     */
    public static boolean pickUp(EntityLiving mob, EntityItem drop) {
        if (mob == null || drop == null || mob.isDead || drop.isDead || mob.world == null
                || mob.world.isRemote || mob.world != drop.world || mob instanceof EntityCreeper) {
            return false;
        }
        ItemStack ground = drop.getItem();
        if (ground.isEmpty()) {
            return false;
        }
        EntityEquipmentSlot slot = EquipmentLibrary.pickupSlot(
                MonsterMilitiaMod.isEngineer(mob), ground);
        if (slot == null || !mob.getItemStackFromSlot(slot).isEmpty()) {
            return false;
        }
        equip(mob, slot, ground);
        drop.setDead();
        return true;
    }
}
