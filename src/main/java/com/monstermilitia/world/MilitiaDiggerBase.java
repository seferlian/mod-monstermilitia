package com.monstermilitia.world;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.api.MonsterMilitiaAPI;
import com.monstermilitia.api.MilitiaControl;
import com.monstermilitia.data.BlockDamageMap;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * Shared block handling of the militia: progressive block damage, bridge building and the
 * registration hook used by {@code addMilitiaMob}.
 *
 * <p>Blocks are destroyed without drops ({@code drop_destroyed_blocks} re-enables them), blocks
 * from {@code protected_blocks} are never touched, negative hardness blocks (bedrock, portals, ...)
 * count as unbreakable and the blast resistance is read through Forge's state sensitive
 * {@code Block#getExplosionResistance(World, BlockPos, Entity, Explosion)} API instead of the
 * reflection based block mutation of the 1.19.2 original.</p>
 *
 * <p>The digging time follows the vanilla {@code Block#getBlockHardness} (the number the player's
 * own mining time is based on): every digging attempt of a mob applies {@link #DAMAGE_PER_HIT}
 * damage and a block needs about {@code hardness * WORK_PER_HARDNESS} damage, so stone takes
 * several attempts while obsidian needs dozens. Blast resistance is only used as a lower bound for
 * blast proof blocks with a low hardness.</p>
 *
 * <p>While a block is being dug, its progress is shown with the vanilla crack overlay
 * ({@code show_break_progress}) and a throttled vanilla hit sound is played ({@code dig_sound}).
 * Every damaged block gets its own break animation id, and the overlay is removed again when the
 * block breaks, when its damage is forgotten (no hit for {@code damage_memory_ticks}) or when the
 * world is unloaded.</p>
 *
 * <p>Coordinates are handled through one reusable {@link BlockPos.MutableBlockPos}; blocks are only
 * read through it (loaded checks, block states, hardness). The block damage memory receives a packed
 * {@code long}, third party API hooks, block destruction and bridge placement receive an immutable
 * position (they hand it to other code or to network packets), so a digging mob no longer allocates
 * a {@code BlockPos} for every checked block.</p>
 */
public class MilitiaDiggerBase {

    /** Damage one digging attempt of a mob applies to a block. */
    private static final int DAMAGE_PER_HIT = 1;
    /**
     * Dig damage a block needs per point of vanilla block hardness. Together with
     * {@code resistance_multiplier} this is the global digging speed knob: stone needs
     * {@code 1.5 * 12 * 0.8 = 15} attempts (about six seconds per mob with {@code dig_interval = 8}).
     */
    private static final float WORK_PER_HARDNESS = 12.0F;
    /** Blast resistance is turned into an equivalent hardness with this divisor. */
    private static final float RESISTANCE_TO_HARDNESS = 12.0F;
    /** Hardness used for blocks with a negative hardness when {@code dig_unbreakable} is on. */
    private static final float UNBREAKABLE_HARDNESS = 50.0F;
    /**
     * First id used for the crack animations. The vanilla client keys {@code DestroyBlockProgress}
     * by an integer id and the server skips the player whose entity id matches it, so the ids start
     * far above every realistic (small, incrementing) entity id.
     */
    private static final int CRACK_ID_BASE = 0x3F000000;
    /** Number of distinct ids the counter hands out before it wraps around. */
    private static final int CRACK_ID_MASK = 0xFFFF;
    /**
     * Ticks between two digging sounds of a whole world. Every mob of a militia damages several
     * blocks per attempt, so an unthrottled hit sound would be pure noise.
     */
    private static final int DIG_SOUND_INTERVAL = 5;

    /** One crack overlay of a block. */
    private static final class Crack {
        final int id;
        int stage;

        Crack(int id) {
            this.id = id;
        }
    }

    protected final MilitiaWorld sw;
    protected final Random random = new Random();
    /**
     * Fallback block for API callers that bridge without a {@link MilitiaAttacker}: tracked mobs use
     * their own {@link MilitiaAttacker#bridgeBlock}, which is picked from {@code bridge_blocks} once
     * per mob.
     */
    protected Block bridge;
    private final BlockDamageMap damaged;
    /** Crack overlays currently shown: packed block position to animation id and visible stage. */
    private final Map<Long, Crack> cracks = new HashMap<>();
    /**
     * Stair steps the engineers of this world placed, mapped to the tick they were built. A mob
     * that is not an engineer looks up its next step here instead of asking the vanilla path
     * finder, which cuts its search at the first cheap ground route and therefore never finds a
     * staircase up to a target standing on a platform (see {@code MilitiaDigger#findRouteStep}).
     */
    protected final Map<BlockPos, Long> routeSteps = new HashMap<>();
    private int nextCrackId;
    /** Next tick a digging sound may be played by this world ({@code dig_sound}). */
    private long nextDigSound;
    private final BlockPos.MutableBlockPos mutPos = new BlockPos.MutableBlockPos();

    public MilitiaDiggerBase(MilitiaWorld sw) {
        this.sw = sw;
        this.bridge = MonsterMilitiaMod.pickBridgeBlock(this.random);
        this.damaged = new BlockDamageMap(MonsterMilitiaConfig.maxDamagedBlocks);
    }


    /**
     * Effective time to live of partial block damage.
     *
     * <p>{@code damage_memory_ticks} resets the damage of a block the militia stopped digging, so a
     * wall a mob gave up on regenerates. A cold mob ({@code cold_interval}) only attacks once per
     * cold update, so the TTL is raised to at least one cold update plus one digging attempt -
     * otherwise cold diggers would restart every block forever.</p>
     */
    private static long damageTtl() {
        return Math.max(MonsterMilitiaConfig.damageMemoryTicks,
                (long) MonsterMilitiaConfig.coldInterval + MonsterMilitiaConfig.digInterval);
    }

    /** Drops cached block data and re-reads the config dependent values (called on config reload). */
    public void invalidateCaches() {
        this.clearCracks();
        this.damaged.clear();
        this.bridge = MonsterMilitiaMod.pickBridgeBlock(this.random);
    }

    /**
     * Applies {@code amount} damage to the block at the given coordinates.
     *
     * @return {@code true} if the block is gone (destroyed now or was air already)
     */
    public boolean damage(int x, int y, int z, int amount) {
        World world = this.sw.getWorld();
        BlockPos.MutableBlockPos pos = this.mutPos.setPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        IBlockState state = world.getBlockState(pos);
        Block type = state.getBlock();
        if (type == Blocks.AIR) {
            return true;
        }
        if (!canBreak(world, x, y, z, state, type)) {
            return false;
        }

        int maxDamage = getMatDmg(world, pos, state, type);
        if (maxDamage < 0) {
            return false;
        }
        if (maxDamage == 0) {
            return destroy(world, new BlockPos(x, y, z), type);
        }

        long key = pos.toLong();
        if (!this.damaged.contains(key) && this.damaged.size() >= MonsterMilitiaConfig.maxDamagedBlocks) {
            return false;
        }
        long now = world.getTotalWorldTime();
        int previous = this.damaged.increment(key, amount, now, damageTtl());
        int total = previous + amount;
        if (total < maxDamage) {
            // The vanilla crack overlay shows how far the militia got instead of the block popping out
            // of nowhere after a few seconds of apparently doing nothing.
            this.showProgress(world, key, total, maxDamage);
            this.playDigSound(world, x, y, z, state, now);
            return false;
        }
        this.damaged.remove(key, 0);
        // destroyBlock() puts the position into an effect packet, which Netty encodes asynchronously:
        // a mutable position would be read after this method returned, so use an immutable copy here.
        return destroy(world, new BlockPos(x, y, z), type);
    }

    /** @return whether the militia is allowed to destroy the given block */
    private boolean canBreak(World world, int x, int y, int z, IBlockState state, Block type) {
        if (MonsterMilitiaMod.isProtectedBlock(type)) {
            return false;
        }
        if (!MonsterMilitiaConfig.digUnbreakable
                && state.getBlockHardness(world, this.mutPos) < 0.0F) {
            return false;
        }
        // The hook belongs to another mod, so it gets its own immutable position.
        return MonsterMilitiaAPI.getMilitiaControl() == MilitiaControl.ALWAYS_TRUE
                || MonsterMilitiaAPI.canMilitiaBreakBlock(world, new BlockPos(x, y, z), state);
    }

    private boolean destroy(World world, BlockPos pos, Block type) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        if (!this.cracks.isEmpty()) {
            this.clearCrack(world, pos);
        }
        boolean removed = world.destroyBlock(pos, MonsterMilitiaConfig.dropDestroyedBlocks);
        if (!removed && world.isAirBlock(pos)) {
            return true;
        }
        if (removed && MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("Militia broke {} at [{},{},{}]", type.getRegistryName(), x, y, z);
        }
        return removed;
    }

    /**
     * @return how much damage the block needs, {@code 0} if it breaks instantly
     *
     * <p>The work is derived from the vanilla {@code Block#getBlockHardness} (the number the
     * player's own mining time is based on), scaled by {@link #WORK_PER_HARDNESS} and
     * {@code resistance_multiplier}: dirt needs a few attempts, stone about fifteen (roughly six
     * seconds per mob) and obsidian reaches the {@code max_resistance} cap. The blast resistance is
     * used as a lower bound only, so blast proof blocks with a low hardness stay tough. Blocks
     * without hardness (torches, flowers, ...) are torn out at once.</p>
     */
    protected int getMatDmg(World world, BlockPos pos, IBlockState state, Block type) {
        float hardness = state.getBlockHardness(world, pos);
        if (hardness == 0.0F) {
            return 0;
        }
        if (hardness < 0.0F) {
            // dig_unbreakable is enabled, but bedrock must still not pop in a single attempt.
            hardness = UNBREAKABLE_HARDNESS;
        }
        hardness = Math.max(hardness, readResistance(world, pos, type) / RESISTANCE_TO_HARDNESS);
        float work = hardness * WORK_PER_HARDNESS * (float) MonsterMilitiaConfig.resistanceMultiplier;
        if (MonsterMilitiaConfig.modifyResistance && work > MonsterMilitiaConfig.maxResistance) {
            work = MonsterMilitiaConfig.maxResistance;
        }
        int maxDamage = Math.max(1, (int) Math.ceil(work));
        if (MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("Block {} has hardness {}, needs {} damage",
                    type.getRegistryName(), hardness, maxDamage);
        }
        return maxDamage;
    }

    /** Reads the resistance through Forge's state sensitive API, with a vanilla fallback. */
    @SuppressWarnings("deprecation")
    private static float readResistance(World world, BlockPos pos, Block type) {
        try {
            return type.getExplosionResistance(world, pos, null, null);
        } catch (RuntimeException e) {
            MonsterMilitiaMod.LOGGER.debug("Block {} failed the state sensitive resistance lookup",
                    type.getRegistryName(), e);
            try {
                return type.getExplosionResistance(null);
            } catch (RuntimeException ignored) {
                return 0.0F;
            }
        }
    }

    /**
     * Registers a mob/target pair. Kept for API compatibility, the militia world now stores the
     * preferred target on its own attacker state.
     */
    public void addMilitiaMob(EntityLiving mob, EntityLivingBase target) {
        this.sw.addMilitiaMob(mob, target);
    }

    /**
     * Places a bridge block at the given coordinates.
     *
     * <p>Only air, liquids and plants are replaced, so a bridge fills the column the mob would fall
     * into without covering a solid block. In blacklist mode {@code protected_blocks} is honoured
     * as well; in whitelist mode the list only decides what may be dug, otherwise a bridge could
     * not even cross water.</p>
     *
     * @param block block to place, {@code null} uses the world wide fallback of this digger
     */
    public boolean bridge(int x, int y, int z, Block block) {
        return bridge(null, x, y, z, block);
    }

    /**
     * Same as {@link #bridge(int, int, int, Block)}, but turns the mob towards the placed block and
     * swings its off hand, so the placement is visible instead of a block popping out of nowhere.
     *
     * @param mob the placing mob, {@code null} for API callers that do not work with a mob
     */
    public boolean bridge(EntityLiving mob, int x, int y, int z, Block block) {
        World world = this.sw.getWorld();
        BlockPos.MutableBlockPos pos = this.mutPos.setPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        if (block == null) {
            block = this.bridge;
        }
        IBlockState bridgeState = block.getDefaultState();
        if (MonsterMilitiaAPI.getMilitiaControl() != MilitiaControl.ALWAYS_TRUE
                && !MonsterMilitiaAPI.canMilitiaPlaceBlock(world, new BlockPos(x, y, z), bridgeState)) {
            return false;
        }
        IBlockState state = world.getBlockState(pos);
        Block current = state.getBlock();
        if (current == block) {
            return true;
        }
        if (!current.isReplaceable(world, pos)) {
            return false;
        }
        if (!MonsterMilitiaConfig.protectedBlocksWhitelist && MonsterMilitiaMod.isProtectedBlock(current)) {
            // Containers are part of protected_blocks, so their contents survive a bridge as well.
            return false;
        }
        // setBlockState() queues the position for the (asynchronous) chunk update packets, so it gets
        // an immutable copy; this only allocates when a bridge block is actually placed.
        BlockPos placed = new BlockPos(x, y, z);
        if (!this.cracks.isEmpty()) {
            // A replaced block must not keep the crack overlay of the militia's earlier digging.
            this.clearCrack(world, placed);
        }
        boolean placedNow = world.setBlockState(placed, bridgeState, 3);
        if (placedNow) {
            aimAndSwing(mob, x, y, z, EnumHand.OFF_HAND);
        }
        return placedNow;
    }

    /**
     * Turns the mob towards a block and swings the hand it works with, so digging and placing are
     * visible: the body and the head face the block (the look helper keeps the head there between
     * two attempts) and the arm animation of the given hand runs.
     *
     * @param mob the working mob, {@code null} when the caller has none
     * @param hand the hand that holds the tool (digging) or the bridge block (placing)
     */
    protected static void aimAndSwing(EntityLiving mob, int x, int y, int z, EnumHand hand) {
        if (mob == null) {
            return;
        }
        double dx = (double) x + 0.5D - mob.posX;
        double dy = (double) y + 0.5D - (mob.posY + (double) mob.getEyeHeight());
        double dz = (double) z + 0.5D - mob.posZ;
        float yaw = (float) (MathHelper.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) (-(MathHelper.atan2(dy, MathHelper.sqrt(dx * dx + dz * dz))
                * (180.0D / Math.PI)));
        mob.rotationYaw = yaw;
        mob.rotationYawHead = yaw;
        mob.rotationPitch = MathHelper.clamp(pitch, -90.0F, 90.0F);
        // The head yaw is clamped to the body yaw every tick, so the look helper gets the same
        // point: the mob keeps facing the block while it waits for the next hit instead of
        // snapping back to its target between two attempts.
        mob.getLookHelper().setLookPosition((double) x + 0.5D, (double) y + 0.5D,
                (double) z + 0.5D, 30.0F, 30.0F);
        mob.swingArm(hand);
    }

    /** Called periodically by {@link MilitiaWorld}: forgets old partial block damage. */
    public void update(long now) {
        this.damaged.purge(now, damageTtl());
        if (this.cracks.isEmpty()) {
            return;
        }
        // Damage that was not refreshed for damage_memory_ticks is dropped above, so the cracks of
        // those blocks have to disappear as well (a wall the militia gave up on regenerates).
        World world = this.sw.getWorld();
        Iterator<Map.Entry<Long, Crack>> iterator = this.cracks.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, Crack> entry = iterator.next();
            if (!this.damaged.contains(entry.getKey())) {
                world.sendBlockBreakProgress(entry.getValue().id, BlockPos.fromLong(entry.getKey()), -1);
                iterator.remove();
            }
        }
    }

    /**
     * Plays the vanilla block hit sound of a block the militia is damaging, like a player does while
     * mining. The break sound itself comes from {@code World#destroyBlock} (the vanilla level event
     * 2001), so only the digging in between was silent.
     *
     * <p>The sound is throttled for the whole world and the position is passed as doubles (the
     * sound packet stores those), so this neither spams the clients of a big militia nor allocates a
     * {@code BlockPos} per hit.</p>
     */
    private void playDigSound(World world, int x, int y, int z, IBlockState state, long now) {
        if (!MonsterMilitiaConfig.digSound || now < this.nextDigSound) {
            return;
        }
        SoundType sound = state.getBlock().getSoundType(state, world, this.mutPos, null);
        if (sound == null || sound.getHitSound() == null) {
            return;
        }
        this.nextDigSound = now + DIG_SOUND_INTERVAL;
        // Volume and pitch of the vanilla block hit of a player.
        world.playSound(null, (double) x + 0.5D, (double) y + 0.5D, (double) z + 0.5D,
                sound.getHitSound(), SoundCategory.BLOCKS, (sound.getVolume() + 1.0F) / 8.0F,
                sound.getPitch() * 0.5F);
    }

    /**
     * Updates the vanilla crack overlay of a block that is still being dug.
     *
     * <p>The client keys {@code DestroyBlockProgress} entries by the breaker id, so every damaged
     * block gets an id of its own (using one id for many blocks would move a single overlay from
     * block to block). The stage is only sent when it changed, which keeps the traffic at one packet
     * per visible crack step and block - digging attempts without progress do not send anything.</p>
     *
     * @param key       packed block position ({@code BlockPos#toLong()})
     * @param damage    damage the block has collected so far
     * @param maxDamage damage the block needs to be destroyed
     */
    private void showProgress(World world, long key, int damage, int maxDamage) {
        if (!MonsterMilitiaConfig.showBreakProgress) {
            return;
        }
        // Vanilla stages are 0..9; the first hit already shows a light crack.
        int stage = Math.min(9, Math.max(1, damage * 10 / Math.max(1, maxDamage)));
        Crack crack = this.cracks.get(Long.valueOf(key));
        if (crack == null) {
            if (this.cracks.size() >= MonsterMilitiaConfig.maxDamagedBlocks) {
                return;
            }
            crack = new Crack(CRACK_ID_BASE + (this.nextCrackId++ & CRACK_ID_MASK));
            this.cracks.put(Long.valueOf(key), crack);
        } else if (crack.stage == stage) {
            return;
        }
        crack.stage = stage;
        // An immutable position: the break animation packet is encoded later, on the Netty thread.
        world.sendBlockBreakProgress(crack.id, BlockPos.fromLong(key), stage);
    }

    /** Removes the crack overlay of one block (the block was destroyed). */
    private void clearCrack(World world, BlockPos pos) {
        Crack crack = this.cracks.remove(Long.valueOf(pos.toLong()));
        if (crack != null) {
            world.sendBlockBreakProgress(crack.id, pos, -1);
        }
    }

    /** Removes every crack overlay of this world (config reload, world unload). */
    private void clearCracks() {
        if (this.cracks.isEmpty()) {
            return;
        }
        World world = this.sw.getWorld();
        for (Map.Entry<Long, Crack> entry : this.cracks.entrySet()) {
            world.sendBlockBreakProgress(entry.getValue().id, BlockPos.fromLong(entry.getKey()), -1);
        }
        this.cracks.clear();
    }

    /** @return whether the block can be walked through without digging it */
    public final boolean isFreePass(int x, int y, int z) {
        World world = this.sw.getWorld();
        BlockPos.MutableBlockPos pos = this.mutPos.setPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        IBlockState state = world.getBlockState(pos);
        return !state.getMaterial().isSolid() && state.getBlock() != Blocks.AIR;
    }

    /**
     * @return whether a mob can stand in the given block (air, grass, water, ...). Unlike
     *         {@link #isFreePass(int, int, int)} a completely empty block counts as passable, which
     *         is what a teleport destination has to be checked against.
     */
    public final boolean isPassable(int x, int y, int z) {
        World world = this.sw.getWorld();
        BlockPos.MutableBlockPos pos = this.mutPos.setPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        return !world.getBlockState(pos).getMaterial().isSolid();
    }

    /**
     * @return whether the block at the position is lava (source or flowing). Used by the bridger,
     *         because a single block deep lava stream is passable for the walk check but must never
     *         be waded through.
     */
    public final boolean isLava(int x, int y, int z) {
        World world = this.sw.getWorld();
        BlockPos.MutableBlockPos pos = this.mutPos.setPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        return world.getBlockState(pos).getMaterial() == Material.LAVA;
    }

    /** Tries to damage a block; used by the digger to decide whether it has to move on. */
    public final boolean tryAttack(int x, int y, int z) {
        return tryAttack(null, x, y, z);
    }

    /**
     * Same as {@link #tryAttack(int, int, int)}, but turns the mob towards the block and swings its
     * main hand, so the digging is visible.
     *
     * @param mob the digging mob, {@code null} for callers that do not work with a mob
     */
    public final boolean tryAttack(EntityLiving mob, int x, int y, int z) {
        World world = this.sw.getWorld();
        BlockPos.MutableBlockPos pos = this.mutPos.setPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        IBlockState state = world.getBlockState(pos);
        Block type = state.getBlock();
        if (type == Blocks.AIR) {
            return false;
        }
        // Protected and unbreakable blocks are walked around instead of being attacked forever.
        if (MonsterMilitiaMod.isProtectedBlock(type)
                || (!MonsterMilitiaConfig.digUnbreakable && state.getBlockHardness(world, pos) < 0.0F)) {
            return false;
        }
        boolean broken = damage(x, y, z, DAMAGE_PER_HIT);
        // The swing is played for the hit that breaks the block as well.
        aimAndSwing(mob, x, y, z, EnumHand.MAIN_HAND);
        return !broken;
    }

    public void clear() {
        this.clearCracks();
        this.damaged.clear();
        // The staircase is world state, not config state: it only goes when the world does.
        this.routeSteps.clear();
    }
}
