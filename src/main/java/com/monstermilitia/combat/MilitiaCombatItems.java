package com.monstermilitia.combat;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.api.MonsterMilitiaAPI;
import com.monstermilitia.equipment.EquipmentLibrary;
import com.monstermilitia.world.MilitiaAttacker;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemShield;
import net.minecraft.item.ItemStack;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidActionResult;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;

/**
 * Item attacks of a single attacker: ender pearl, hazardous fluid bucket, thrown charge and the
 * raised shield.
 *
 * <p>The items themselves come from the equipment pool ({@code pearls}, {@code hazard_buckets},
 * {@code explosives}, {@code shields}), so a server owner decides what the militia may throw by
 * editing one file. Each kind of attack has its own cooldown in the mob state, which is why a mob
 * with a pearl and a bucket of lava does not use both at the same tick.</p>
 *
 * <p>Every item of this class lives in the off hand: the main hand keeps the weapon of the mob, so
 * a melee attack never turns into a throw because the mob carries a pearl. The items are not used
 * up either ({@code infinite_combat_items}), only their cooldowns limit them - the spilled fluid is
 * what disappears, after {@code hazard_fluid_ticks}.</p>
 *
 * <p>The shield is not an attack: it is raised while the mob has a target and the blocking itself
 * happens in the damage event, see {@link #blocksHit(EntityLiving, DamageSource)}.</p>
 *
 * <p>A pearl or a charge is not thrown while another attacker of the militia stands on the way to
 * the target ({@code avoid_friendly_fire}), see {@link MilitiaLineOfFire}. The spilled bucket is no
 * projectile and stays unaffected.</p>
 */
public final class MilitiaCombatItems {

    /** Closest distance a pearl or a charge is thrown at; closer the mob simply hits. */
    private static final double MIN_THROW_DISTANCE = 4.0D;
    /** Gravity a thrown charge is pulled down with, needed to aim above the target. */
    private static final double CHARGE_GRAVITY = 0.04D;
    /** Ticks a charge is in the air per block of distance, used for the ballistic aim. */
    private static final double CHARGE_TICKS_PER_BLOCK = 1.0D;
    private static final double CHARGE_MIN_FLIGHT = 8.0D;
    private static final double CHARGE_MAX_FLIGHT = 40.0D;

    private MilitiaCombatItems() {
    }

    /**
     * Runs the item attacks of one attacker. Called from the hot update of the world tick, so the
     * mob only pays for the checks while it has a target.
     *
     * @param hazards sink of the world a spilled fluid is reported to
     * @param now     current world tick
     */
    public static void update(EntityLiving mob, EntityLivingBase target, MilitiaAttacker state,
            MilitiaHazards hazards, long now) {
        World world = mob.world;
        if (world == null || world.isRemote || target == null || !target.isEntityAlive()) {
            return;
        }
        raiseShield(mob);
        double distance = mob.getDistance(target);
        if (MonsterMilitiaConfig.hazardBucketAttack
                && distance <= MonsterMilitiaConfig.hazardBucketRange && now >= state.nextLava
                && spillBucket(mob, target, hazards, now)) {
            state.nextLava = now + MonsterMilitiaConfig.hazardBucketInterval;
        }
        if (MonsterMilitiaConfig.enderPearlAttack && distance > MIN_THROW_DISTANCE
                && distance <= MonsterMilitiaConfig.enderPearlRange && now >= state.nextPearl) {
            if (MilitiaLineOfFire.friendOnLine(mob, target)) {
                // A pearl ignores entities, so a friend on the line would not be hit - but the mob
                // would teleport through its own front line. Re-checked within a few ticks.
                state.nextPearl = MilitiaLineOfFire.blockedCooldown(now,
                        MonsterMilitiaConfig.enderPearlInterval);
            } else if (throwPearl(mob, target)) {
                state.nextPearl = now + MonsterMilitiaConfig.enderPearlInterval;
            }
        }
        if (MonsterMilitiaConfig.thrownTntAttack && distance > MIN_THROW_DISTANCE
                && distance <= MonsterMilitiaConfig.thrownTntRange && now >= state.nextTnt) {
            if (MilitiaLineOfFire.friendOnLine(mob, target)) {
                // The charge flies at the target, not over the front line: a friend on the way would
                // catch it or its blast.
                state.nextTnt = MilitiaLineOfFire.blockedCooldown(now,
                        MonsterMilitiaConfig.thrownTntInterval);
            } else if (throwCharge(mob, target)) {
                state.nextTnt = now + MonsterMilitiaConfig.thrownTntInterval;
            }
        }
    }

    /**
     * Raises the shield in the off hand. The active hand is set again whenever the vanilla use was
     * reset (finishing, a teleport, a potion), so a mob that is in combat keeps blocking.
     */
    public static void raiseShield(EntityLiving mob) {
        if (!MonsterMilitiaConfig.shieldBlock || !isShield(mob.getHeldItemOffhand())) {
            return;
        }
        if (!mob.isHandActive()) {
            mob.setActiveHand(EnumHand.OFF_HAND);
        }
    }

    /** @return whether the stack is a shield the militia can block with */
    public static boolean isShield(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof ItemShield;
    }

    /**
     * @return whether the mob blocks that hit with its shield. Same test as the vanilla player
     *         shield: a shield has to be raised and the hit has to come from the front.
     */
    public static boolean blocksHit(EntityLiving mob, DamageSource source) {
        if (!MonsterMilitiaConfig.shieldBlock || source == null || source.isUnblockable()
                || !mob.isHandActive() || !isShield(mob.getActiveItemStack())) {
            return false;
        }
        Vec3d location = source.getDamageLocation();
        if (location == null) {
            // Fire, poison, starvation: nothing to block, the hit has no direction.
            return false;
        }
        Vec3d diff = location.subtractReverse(new Vec3d(mob.posX, mob.posY, mob.posZ));
        diff = new Vec3d(diff.x, 0.0D, diff.z);
        if (diff.lengthSquared() < 1.0E-6D) {
            return false;
        }
        return diff.normalize().dotProduct(mob.getLook(1.0F)) < 0.0D;
    }

    /**
     * Applies a blocked hit: the shield wears out, the block sound is played and a melee attacker is
     * pushed back. The damage itself is cancelled by the caller.
     */
    public static void blockHit(EntityLiving mob, DamageSource source, float amount) {
        ItemStack shield = mob.getHeldItemOffhand();
        World world = mob.world;
        // damageItem() would use the durability of the item, which is wrong for a shield that
        // {@code shield_durability} caps lower or higher, so the wear is tracked in the same value.
        if (isShield(shield) && MonsterMilitiaConfig.shieldDurability > 0) {
            shield.setItemDamage(shield.getItemDamage() + 1 + MathHelper.floor(amount));
            if (shield.getItemDamage() >= MonsterMilitiaConfig.shieldDurability) {
                mob.setItemStackToSlot(EntityEquipmentSlot.OFFHAND, ItemStack.EMPTY);
                mob.resetActiveHand();
                world.playSound(null, mob.posX, mob.posY, mob.posZ, SoundEvents.ITEM_SHIELD_BREAK,
                        mob.getSoundCategory(), 0.8F, 0.8F + mob.getRNG().nextFloat() * 0.4F);
            }
        }
        world.playSound(null, mob.posX, mob.posY, mob.posZ, SoundEvents.ITEM_SHIELD_BLOCK,
                mob.getSoundCategory(), 1.0F, 0.8F + mob.getRNG().nextFloat() * 0.4F);
        // A projectile was already stopped by blocking, only a melee attacker is knocked back.
        Entity attacker = source.getImmediateSource();
        if (!source.isProjectile() && attacker instanceof EntityLivingBase && attacker != mob) {
            EntityLivingBase living = (EntityLivingBase) attacker;
            living.knockBack(mob, 0.5F, mob.posX - living.posX, mob.posZ - living.posZ);
        }
    }

    /**
     * Throws the ender pearl of the off hand at the target. Vanilla teleports the thrower to the
     * pearl and hurts it, so a mob with a pearl closes a distance at the price of a few hearts.
     * The pearl is not used up unless {@code infinite_combat_items} is off, so the mob keeps it for
     * the next teleport once {@code ender_pearl_interval} has passed.
     *
     * @return whether a pearl was thrown
     */
    private static boolean throwPearl(EntityLiving mob, EntityLivingBase target) {
        ItemStack offhand = mob.getHeldItemOffhand();
        if (!EquipmentLibrary.isPearl(offhand)) {
            return false;
        }
        World world = mob.world;
        EntityEnderPearl pearl = new EntityEnderPearl(world, mob);
        double dx = target.posX - pearl.posX;
        double dz = target.posZ - pearl.posZ;
        double dy = target.posY + (double) target.height * 0.5D - pearl.posY;
        double horizontal = MathHelper.sqrt(dx * dx + dz * dz);
        // Aim above the target: a pearl is pulled down on its way.
        pearl.shoot(dx, dy + horizontal * 0.1D, dz, 1.5F, 1.0F);
        world.spawnEntity(pearl);
        world.playSound(null, mob.posX, mob.posY, mob.posZ, SoundEvents.ENTITY_ENDERPEARL_THROW,
                mob.getSoundCategory(), 0.5F, 0.4F / (mob.getRNG().nextFloat() * 0.4F + 0.8F));
        mob.swingArm(EnumHand.OFF_HAND);
        if (!MonsterMilitiaConfig.infiniteCombatItems) {
            offhand.shrink(1);
        }
        return true;
    }

    /**
     * Empties a bucket of a hazardous fluid on the target. The fluid is placed through
     * {@link FluidUtil}, so vaporizing fluids (water in the nether) and modded fluids behave like a
     * player using the bucket. The returned empty container is only put back into the off hand when
     * {@code infinite_combat_items} is off - {@code tryPlaceFluid} works on a copy of the stack, so
     * the mob otherwise keeps the full bucket for its next spill.
     *
     * <p>The spot is remembered as a fluid, not as a block: {@code tryPlaceFluid} places the flowing
     * form of the fluid at level {@code 0} and the first fluid tick turns that very block into the
     * static source, so a block comparison would never match again (see {@link MilitiaHazards}).</p>
     *
     * @return whether the bucket was emptied
     */
    private static boolean spillBucket(EntityLiving mob, EntityLivingBase target,
            MilitiaHazards hazards, long now) {
        ItemStack offhand = mob.getHeldItemOffhand();
        if (offhand.isEmpty()) {
            return false;
        }
        FluidStack contained = FluidUtil.getFluidContained(offhand);
        if (contained == null) {
            return false;
        }
        Fluid fluid = contained.getFluid();
        if (fluid == null || !MonsterMilitiaMod.HazardFluids.contains(fluid)) {
            return false;
        }
        BlockPos pos = spillPos(mob.world, mob, target);
        if (pos == null) {
            return false;
        }
        // Same veto as the bridge: a claim that forbids the militia to place blocks also forbids a
        // bucket of lava.
        if (!MonsterMilitiaAPI.canMilitiaPlaceBlock(mob.world, pos, fluid.getBlock().getDefaultState())) {
            return false;
        }
        FluidActionResult placed = FluidUtil.tryPlaceFluid(null, mob.world, pos, offhand, contained);
        if (!placed.isSuccess()) {
            return false;
        }
        if (!MonsterMilitiaConfig.infiniteCombatItems) {
            mob.setItemStackToSlot(EntityEquipmentSlot.OFFHAND, placed.getResult());
        }
        mob.swingArm(EnumHand.OFF_HAND);
        hazards.watch(pos, fluid, now + MonsterMilitiaConfig.hazardFluidTicks);
        return true;
    }

    /**
     * Throws a lit charge at the target. The flight is aimed ballistically: the charge is in the air
     * for about one tick per block and the vertical speed compensates the gravity it loses on the
     * way, so a mob hits a target up to {@code thrown_tnt_range} blocks away. The charge comes from
     * the off hand, which keeps the weapon in the main hand.
     *
     * @return whether a charge was thrown
     */
    private static boolean throwCharge(EntityLiving mob, EntityLivingBase target) {
        ItemStack offhand = mob.getHeldItemOffhand();
        if (!EquipmentLibrary.isExplosive(offhand)) {
            return false;
        }
        World world = mob.world;
        EntityTNTPrimed charge = new EntityTNTPrimed(world, mob.posX,
                mob.posY + (double) mob.getEyeHeight() - 0.1D, mob.posZ, mob);
        charge.setFuse(MonsterMilitiaConfig.thrownTntFuse);
        double dx = target.posX - charge.posX;
        double dz = target.posZ - charge.posZ;
        double dy = target.posY + (double) target.height * 0.5D - charge.posY;
        double distance = MathHelper.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1.0E-4D) {
            return false;
        }
        double flight = MathHelper.clamp(distance * CHARGE_TICKS_PER_BLOCK,
                CHARGE_MIN_FLIGHT, CHARGE_MAX_FLIGHT);
        charge.motionX = dx / flight;
        charge.motionY = dy / flight + 0.5D * CHARGE_GRAVITY * flight;
        charge.motionZ = dz / flight;
        world.spawnEntity(charge);
        world.playSound(null, mob.posX, mob.posY, mob.posZ, SoundEvents.ENTITY_TNT_PRIMED,
                mob.getSoundCategory(), 1.0F, 1.0F);
        mob.swingArm(EnumHand.OFF_HAND);
        if (!MonsterMilitiaConfig.infiniteCombatItems) {
            offhand.shrink(1);
        }
        return true;
    }

    /**
     * @return a position the fluid can be placed at: the feet of the target first (so the fluid
     *         reaches it), then the block in front of the mob when the target stands in a solid
     *         block, {@code null} when nothing is free or the only free spot is too close to the
     *         mob itself
     */
    private static BlockPos spillPos(World world, EntityLiving mob, EntityLivingBase target) {
        int x = MathHelper.floor(target.posX);
        int y = MathHelper.floor(target.posY);
        int z = MathHelper.floor(target.posZ);
        for (int dy = 0; dy <= 2; dy++) {
            BlockPos pos = new BlockPos(x, y + dy, z);
            if (canHoldFluid(world, mob, pos)) {
                return pos;
            }
        }
        Vec3d direction = new Vec3d(target.posX - mob.posX, 0.0D, target.posZ - mob.posZ);
        if (direction.lengthSquared() < 1.0E-4D) {
            return null;
        }
        direction = direction.normalize();
        BlockPos pos = new BlockPos(mob.posX + direction.x * 1.5D, MathHelper.floor(mob.posY),
                mob.posZ + direction.z * 1.5D);
        return canHoldFluid(world, mob, pos) ? pos : null;
    }

    /**
     * @return whether a fluid could replace the block at that position
     *
     * <p>A block that the mob stands in or touches is never used: the bucket would be emptied next
     * to its own feet, the fluid flows onto the mob and sets it on fire. Positions inside a one
     * block hull around the mob are therefore skipped - exactly the hull the fluid spreads through
     * during its first ticks.</p>
     */
    private static boolean canHoldFluid(World world, EntityLiving mob, BlockPos pos) {
        IBlockState state = world.getBlockState(pos);
        Material material = state.getMaterial();
        if (material.isLiquid() || material.isSolid() || !state.getBlock().isReplaceable(world, pos)) {
            return false;
        }
        return !mob.getEntityBoundingBox().grow(1.0D).intersects(new AxisAlignedBB(
                pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1.0D, pos.getY() + 1.0D, pos.getZ() + 1.0D));
    }
}
