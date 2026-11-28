package com.monstermilitia.compat.ntm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.BiConsumer;

import com.hbm.entity.grenade.EntityGrenadeBouncyGeneric;
import com.hbm.entity.grenade.EntityGrenadeImpactGeneric;
import com.hbm.entity.grenade.EntityGrenadeUniversal;
import com.hbm.entity.mob.ai.EntityAIFireGun;
import com.hbm.items.weapon.ItemGenericGrenade;
import com.hbm.items.weapon.grenade.ItemGrenadeUniversal;
import com.hbm.items.weapon.sedna.BulletConfig;
import com.hbm.items.weapon.sedna.GunConfig;
import com.hbm.items.weapon.sedna.ItemGunBaseNT;
import com.hbm.items.weapon.sedna.ItemGunBaseNT.GunState;
import com.hbm.items.weapon.sedna.ItemGunBaseNT.LambdaContext;
import com.hbm.items.weapon.sedna.Receiver;
import com.hbm.items.weapon.sedna.mags.IMagazine;
import com.hbm.items.weapon.sedna.mags.MagazineBelt;
import com.hbm.items.weapon.sedna.mags.MagazineEnergy;
import com.hbm.items.weapon.sedna.mags.MagazineFluid;
import com.hbm.items.weapon.sedna.mags.MagazineInfinite;
import com.hbm.items.weapon.sedna.mags.MagazineSingleTypeBase;
import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.combat.MilitiaLineOfFire;
import com.monstermilitia.world.MilitiaAttacker;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * Fires the gun of the main hand and throws the grenade of the off hand of an attacker.
 *
 * <p>Both actions are limited by their own config interval and range ({@code ntm_gun_interval},
 * {@code ntm_gun_range}, {@code ntm_grenade_interval}, {@code ntm_grenade_range}) and by the item
 * the mob carries: the compat never hands a weapon out by itself, see
 * {@link com.monstermilitia.equipment.MilitiaEquipment}. A mob keeps its melee weapon only in the main
 * hand, the off hand is the throwing hand, exactly like the vanilla pearl and charge attacks of
 * {@link com.monstermilitia.combat.MilitiaCombatItems}.</p>
 *
 * <p>A shot goes through the fire lambda of the gun ({@code Receiver#getOnFire}), so every gun keeps
 * its own projectiles, damage, spread and animations. Only what a player normally provides is added
 * here: the gun is aimed at the target and readied (the state machine of the gun does not run on a
 * mob, its items are never ticked), the magazine is refilled (a mob carries no ammo items; a belt
 * fed gun gets a fresh cartridge, a fluid or energy gun its tank) and the fire sound is played at the
 * mob (the NTM plays it in the click handler of the gun, which a mob never triggers).</p>
 *
 * <p>The NTM attaches its own fire goal ({@code EntityAIFireGun}) to every mob that holds one of its
 * guns. That goal fires the gun a second time, so the mob shoots twice as fast as
 * {@code ntm_gun_interval} allows, and it crashes on belt fed guns: it hands an empty ammo
 * inventory to {@code MagazineBelt#useUpAmmo}, which does not tolerate one. The goal is therefore
 * removed from a militia mob, see {@link #removeNativeFireTask(EntityLiving)}.</p>
 *
 * <p>A mob holds its fire while another attacker of the militia stands on the line of fire to its
 * target ({@code avoid_friendly_fire}), see {@link MilitiaLineOfFire}. Guns and grenades share that
 * check, and a blocked attack is retried within a few ticks instead of skipping its whole interval.</p>
 */
final class NtmCombat {

    /** Closest distance a grenade is thrown at, closer the mob simply hits with its weapon. */
    private static final double MIN_THROW_DISTANCE = 4.0D;
    /**
     * Inventory the fire lambdas search for ammo. It is emptied before every shot and only a belt
     * fed gun gets a fresh cartridge there, so a shot still costs the mob nothing.
     */
    private static final IInventory AMMO = new InventoryBasic("monstermilitia_ntm", false, 1);
    /**
     * Guns whose fire lambda threw an exception, skipped for the rest of the session: one exotic gun
     * must not disable the whole compat through the kill switch of {@link NtmCompat}. Cleared on
     * every config reload.
     */
    private static final Set<String> FAILED_GUNS = new HashSet<>();

    private NtmCombat() {
    }

    /** Forgets the guns that failed, a config reload may have fixed or removed them. */
    static void reset() {
        FAILED_GUNS.clear();
    }

    /**
     * Runs the NTM attacks of one attacker. Called from the hot update of the world tick next to the
     * vanilla item attacks, so the attack checks are only paid while the mob has a target.
     *
     * @param now current world tick
     */
    static void update(EntityLiving mob, EntityLivingBase target, MilitiaAttacker state, long now) {
        World world = mob.world;
        if (world == null || world.isRemote) {
            return;
        }
        // Checked before the target: a mob that was armed after its join event (gear of a sleeping
        // militia, gear given through the API) still has to lose the fire goal of the NTM.
        if (!state.ntmFireTaskStripped && removeNativeFireTask(mob)) {
            state.ntmFireTaskStripped = true;
        }
        if (target == null || !target.isEntityAlive()) {
            return;
        }
        double distance = mob.getDistance(target);
        if (distance <= MonsterMilitiaConfig.ntmGunRange && now >= state.nextNtmGun) {
            // The point of this shot: the target, or a point next to it when the miss roll failed.
            Vec3d point = missRoll(mob) ? NtmProjectiles.missPoint(mob, target)
                    : MilitiaLineOfFire.targetPoint(target);
            if (MilitiaLineOfFire.friendOnLine(mob, target, point)) {
                // A friend stands in the line of fire: the shot is re-checked within a few ticks
                // instead of losing the whole interval, so the mob fires as soon as the way is free.
                state.nextNtmGun = MilitiaLineOfFire.blockedCooldown(now,
                        MonsterMilitiaConfig.ntmGunInterval);
            } else if (fireGun(mob, point)) {
                state.nextNtmGun = now + MonsterMilitiaConfig.ntmGunInterval;
            }
        }
        if (distance > MIN_THROW_DISTANCE && distance <= MonsterMilitiaConfig.ntmGrenadeRange
                && now >= state.nextNtmGrenade) {
            Vec3d point = MilitiaLineOfFire.targetPoint(target);
            if (MilitiaLineOfFire.friendOnLine(mob, target, point)) {
                state.nextNtmGrenade = MilitiaLineOfFire.blockedCooldown(now,
                        MonsterMilitiaConfig.ntmGrenadeInterval);
            } else if (throwGrenade(mob, target, point)) {
                state.nextNtmGrenade = now + MonsterMilitiaConfig.ntmGrenadeInterval;
            }
        }
    }

    /**
     * Removes the fire goal the NTM adds to every mob that holds one of its Sedna guns
     * ({@code MobUtil#addFireTask} on {@code EntityJoinWorldEvent}). The goal fires the gun on its
     * own timer next to {@link #fireGun(EntityLiving, EntityLivingBase, boolean)} and crashes on a
     * belt fed gun, so a militia mob must not run it.
     *
     * <p>Only a gun the compat fires itself loses the goal, plus every gun of {@code ntm_guns}: a
     * mob that was armed before {@code ntm_compat} was switched off would run the goal again, and a
     * belt fed gun crashes the server on the empty ammo inventory of the goal. A gun the NTM handed
     * out itself - a skelegun of a skeleton in a polluted chunk - keeps its goal while the compat
     * cannot fire it, otherwise the mob would carry a gun it never shoots.</p>
     *
     * @return whether the mob holds a gun the goal is removed from (now or never added);
     *         {@code false} while the main hand has no gun yet or holds one the compat leaves to
     *         the NTM, the mob is checked again
     */
    static boolean removeNativeFireTask(EntityLiving mob) {
        ItemStack gun = mob.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND);
        if (!(gun.getItem() instanceof ItemGunBaseNT)) {
            return false;
        }
        if (!NtmEquipment.isConfiguredGun(gun)
                && !(MonsterMilitiaConfig.ntmCompat && NtmEquipment.findReceiver(gun) != null)) {
            return false;
        }
        // Copy first: removeTask() modifies the very set that would be iterated.
        List<EntityAIBase> stale = new ArrayList<>(2);
        for (EntityAITasks.EntityAITaskEntry entry : mob.tasks.taskEntries) {
            if (entry.action instanceof EntityAIFireGun) {
                stale.add(entry.action);
            }
        }
        for (int i = 0, size = stale.size(); i < size; i++) {
            mob.tasks.removeTask(stale.get(i));
        }
        if (!stale.isEmpty() && MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("Monster Militia: removed {} fire goal(s) of the NTM "
                    + "from {}", stale.size(), mob.getName());
        }
        return true;
    }

    /** @return whether the next shot is rolled as a miss ({@code ntm_gun_miss_chance}) */
    private static boolean missRoll(EntityLiving mob) {
        float chance = MonsterMilitiaConfig.ntmGunMissChance;
        return chance > 0.0F && mob.getRNG().nextDouble() < (double) chance;
    }

    /**
     * Fires the gun of the main hand once at the given point.
     *
     * @param point the point the shot is aimed at: the target, or a point next to it when the shot
     *        is rolled as a miss ({@code ntm_gun_miss_chance})
     * @return whether the gun fired
     */
    private static boolean fireGun(EntityLiving mob, Vec3d point) {
        ItemStack gun = mob.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND);
        Receiver receiver = NtmEquipment.findReceiver(gun);
        if (receiver == null) {
            return false;
        }
        String id = String.valueOf(gun.getItem().getRegistryName());
        if (FAILED_GUNS.contains(id)) {
            return false;
        }
        GunConfig config = ((ItemGunBaseNT) gun.getItem()).getConfig(gun, 0);
        BiConsumer<ItemStack, LambdaContext> onFire = receiver.getOnFire(gun);
        if (config == null || onFire == null) {
            return false;
        }
        // The game only ticks the items of a player inventory, so the state machine of the gun does
        // not run on a mob: a stack that was never used starts out as DRAWING, and the fire lambdas
        // that go through the click handler of the gun only shoot an idle gun. The mob therefore
        // readies the gun itself, the pace comes from ntm_gun_interval instead of the gun timer.
        if (ItemGunBaseNT.getState(gun, 0) != GunState.IDLE) {
            ItemGunBaseNT.setState(gun, 0, GunState.IDLE);
        }
        // The projectile of the gun leaves along the view axis of the shooter, and the fire lambda
        // only knows the rotation of the entity - so the mob is turned before it pulls the trigger.
        NtmProjectiles.aimAt(mob, point);
        if (!prepare(receiver, gun, mob.getRNG())) {
            return false;
        }
        try {
            onFire.accept(gun, new LambdaContext(config, mob, AMMO, 0));
        } catch (RuntimeException e) {
            FAILED_GUNS.add(id);
            MonsterMilitiaMod.LOGGER.warn("Monster Militia: the NTM gun '{}' cannot be fired by "
                    + "a mob, it is skipped until the config is reloaded", id, e);
            return false;
        }
        // The shot used up a round of the magazine, so it is filled for the next one.
        prepare(receiver, gun, mob.getRNG());
        playFireSound(mob, receiver, gun);
        if (!MonsterMilitiaConfig.ntmGunStillArms) {
            // Only the animation is skipped, the shot went out above already.
            mob.swingArm(EnumHand.MAIN_HAND);
        }
        return true;
    }

    /**
     * Throws the grenade of the off hand at the target, aimed ballistically like the vanilla charge
     * of {@link com.monstermilitia.combat.MilitiaCombatItems}: the projectile is in the air for about one
     * tick per block and the vertical speed compensates the gravity it loses on the way.
     *
     * @param point the point the throw is aimed at, the centre of the target
     * @return whether a grenade was thrown
     */
    private static boolean throwGrenade(EntityLiving mob, EntityLivingBase target, Vec3d point) {
        ItemStack offhand = mob.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND);
        if (!NtmEquipment.isConfiguredGrenade(offhand)) {
            return false;
        }
        if (offhand.getItem() instanceof ItemGrenadeUniversal) {
            // A universal grenade without parts (a stack an older build handed out, one a player
            // dropped, ...) always goes off as the same grenade: the NTM falls back to the first
            // enum constant of every part that is missing from its NBT, so it is given the contents
            // of ntm_grenade_contents before it is thrown.
            NtmEquipment.fillContents(offhand, mob.getRNG());
        }
        World world = mob.world;
        // The thrower constructors of the NTM place the grenade relative to the look direction of the
        // mob, so it is turned towards the aim point like it is for a shot.
        NtmProjectiles.aimAt(mob, point);
        Entity grenade = spawnGrenade(world, mob, offhand);
        if (grenade == null || !NtmProjectiles.lob(mob, target, grenade)) {
            return false;
        }
        mob.swingArm(EnumHand.OFF_HAND);
        if (!MonsterMilitiaConfig.infiniteCombatItems) {
            offhand.shrink(1);
        }
        return true;
    }

    /**
     * Creates the entity of a configured grenade. The universal grenade of the NTM CE and the legacy
     * generic ones ({@code stick_dynamite}, ...) each have their own entity, and an impact grenade
     * has to be told apart from a bouncing one by its fuse.
     *
     * @return the entity, {@code null} for a grenade this compat does not know
     */
    private static Entity spawnGrenade(World world, EntityLiving mob, ItemStack stack) {
        if (stack.getItem() instanceof ItemGrenadeUniversal) {
            // The two argument constructor only copies the grenade data, the thrower and the
            // position are set here - the four argument one wants a player.
            EntityGrenadeUniversal grenade = new EntityGrenadeUniversal(world, stack);
            grenade.setThrower(mob);
            grenade.setPosition(mob.posX, mob.posY + (double) mob.getEyeHeight() - 0.1D, mob.posZ);
            return grenade;
        }
        if (stack.getItem() instanceof ItemGenericGrenade) {
            ItemGenericGrenade item = (ItemGenericGrenade) stack.getItem();
            if (ItemGenericGrenade.getFuseTicks(item) < 0) {
                // A negative fuse means the grenade goes off on impact instead of on a timer.
                EntityGrenadeImpactGeneric grenade =
                        new EntityGrenadeImpactGeneric(world, mob, EnumHand.OFF_HAND);
                grenade.setType(item);
                return grenade;
            }
            EntityGrenadeBouncyGeneric grenade =
                    new EntityGrenadeBouncyGeneric(world, mob, EnumHand.OFF_HAND);
            grenade.setType(item);
            return grenade;
        }
        return null;
    }

    /**
     * Makes the gun ready to fire: the magazine is filled (a mob carries no ammo items) and a stack
     * that was never crafted by a player is given the standard ammo of the gun, its magazine would
     * otherwise fall back to an unrelated bullet type. A belt fed gun gets its standard cartridge in
     * the fake ammo inventory, a fluid gun its tank filled with a usable NTM fluid.
     *
     * @return whether the gun can fire
     */
    private static boolean prepare(Receiver receiver, ItemStack gun, Random rand) {
        // A belt is consumed from the inventory, so the fake inventory is emptied on every prepare
        // and filled with exactly the cartridge this shot needs. This also keeps a shot free for the
        // mob: every shot gets the same fresh stack back.
        AMMO.clear();
        IMagazine<?> magazine = receiver.getMagazine(gun);
        if (magazine == null) {
            return false;
        }
        if (magazine instanceof MagazineInfinite) {
            return true;
        }
        if (magazine instanceof MagazineEnergy) {
            magazine.setAmount(gun, magazine.getCapacity(gun));
            return true;
        }
        if (magazine instanceof MagazineBelt) {
            return prepareBelt((MagazineBelt) magazine, gun);
        }
        if (magazine instanceof MagazineFluid) {
            return NtmEquipment.fillFluid(gun, rand, false);
        }
        if (!(magazine instanceof MagazineSingleTypeBase)) {
            return false;
        }
        MagazineSingleTypeBase singleType = (MagazineSingleTypeBase) magazine;
        List<BulletConfig> accepted = singleType.acceptedBullets;
        if (accepted == null || accepted.isEmpty()) {
            return false;
        }
        if (!accepted.contains(singleType.getType(gun, AMMO))) {
            // A stack that was never crafted by a player carries no bullet type, and the magazine
            // would fall back to an unrelated one: the standard ammo of the gun is taken instead.
            singleType.setType(gun, accepted.get(0));
            if (!accepted.contains(singleType.getType(gun, AMMO))) {
                return false;
            }
        }
        magazine.setAmount(gun, magazine.getCapacity(gun));
        return true;
    }

    /** Fills the fake inventory with the standard cartridge of a belt fed gun. */
    private static boolean prepareBelt(MagazineBelt belt, ItemStack gun) {
        List<BulletConfig> accepted = belt.acceptedBullets;
        if (accepted == null || accepted.isEmpty()) {
            return false;
        }
        BulletConfig bullet = null;
        ItemStack ammo = ItemStack.EMPTY;
        for (BulletConfig candidate : accepted) {
            ammo = NtmEquipment.ammoStack(candidate);
            if (!ammo.isEmpty()) {
                bullet = candidate;
                break;
            }
        }
        if (bullet == null) {
            return false;
        }
        // The belt consumes from this stack once per shot; the next prepare puts a fresh one back.
        ammo.setCount(Math.max(1, ammo.getMaxStackSize()));
        AMMO.setInventorySlotContents(0, ammo);
        return belt.getType(gun, AMMO) != null;
    }

    /**
     * Plays the fire sound of the gun at the mob: the NTM plays it in the click handler of the gun
     * item, which only a player reaches, and the fire lambda itself is silent.
     */
    private static void playFireSound(EntityLiving mob, Receiver receiver, ItemStack gun) {
        SoundEvent sound = receiver.getFireSound(gun);
        if (sound == null) {
            return;
        }
        mob.world.playSound(null, mob.posX, mob.posY, mob.posZ, sound,
                mob.getSoundCategory(), receiver.getFireVolume(gun), receiver.getFirePitch(gun));
    }
}

