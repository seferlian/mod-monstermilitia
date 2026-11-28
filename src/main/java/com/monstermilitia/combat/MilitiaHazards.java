package com.monstermilitia.combat;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.IFluidBlock;

/**
 * Fluid blocks the militia placed with a bucket, removed again after {@code hazard_fluid_ticks}.
 *
 * <p>A spilled fluid is a temporary weapon, not a new landscape: a lava bucket would otherwise
 * burn a hole into the base of a player forever (and a fluid source never disappears on its own).
 * A spill is remembered by its <em>fluid</em>, never by the block that was placed, because the
 * placed block does not stay the same: {@code FluidUtil} fills the position with
 * {@code Blocks.FLOWING_LAVA} at level {@code 0} and the first fluid tick turns exactly that block
 * into the static {@code Blocks.LAVA} source ({@code BlockDynamicLiquid#updateTick}). Comparing
 * blocks therefore never matched a spill that lived longer than a tick, and the source stayed
 * forever. Comparing the fluid removes both forms, while a block a player placed in the meantime
 * (stone, obsidian, ...) resolves to no fluid and is kept.</p>
 *
 * <p>One instance belongs to one {@code MilitiaWorld} and is ticked from its world tick,
 * which also runs while the militia is off, so no fluid outlives the schedule.</p>
 */
public final class MilitiaHazards {

    private final World world;
    private final List<Hazard> hazards = new ArrayList<>();

    public MilitiaHazards(World world) {
        this.world = world;
    }

    /**
     * Remembers a spilled fluid block for removal.
     *
     * @param pos    position of the placed fluid
     * @param fluid  fluid that was placed there, static and flowing form of it alike
     * @param expiry absolute world tick the fluid is removed at
     */
    public void watch(BlockPos pos, Fluid fluid, long expiry) {
        if (pos == null || fluid == null) {
            return;
        }
        for (int i = 0, size = this.hazards.size(); i < size; i++) {
            Hazard known = this.hazards.get(i);
            if (known.pos.equals(pos)) {
                known.fluid = fluid;
                known.material = materialOf(fluid);
                known.expiry = expiry;
                return;
            }
        }
        this.hazards.add(new Hazard(pos.toImmutable(), fluid, expiry));
    }

    /** Removes every fluid whose lifetime is over. Called once per world tick. */
    public void tick(long now) {
        for (int i = this.hazards.size() - 1; i >= 0; i--) {
            Hazard hazard = this.hazards.get(i);
            if (now < hazard.expiry) {
                continue;
            }
            this.hazards.remove(i);
            // Only the fluid of this spill goes: a block another entity placed meanwhile stays.
            if (isFluidOf(this.world.getBlockState(hazard.pos), hazard)) {
                this.world.setBlockToAir(hazard.pos);
            }
        }
    }

    /**
     * @return whether the block at that position still is the fluid of the spill, in its static or
     *         its flowing form
     */
    private static boolean isFluidOf(IBlockState state, Hazard hazard) {
        Block block = state.getBlock();
        Fluid fluid = (block instanceof IFluidBlock)
                ? ((IFluidBlock) block).getFluid()
                : FluidRegistry.lookupFluidForBlock(block);
        if (fluid != null) {
            return fluid == hazard.fluid;
        }
        // A fluid block that is neither an IFluidBlock nor registered (some mods do that): fall
        // back to the material of the spilled fluid, which at least keeps water and lava apart.
        return hazard.material != null && hazard.material.isLiquid()
                && state.getMaterial() == hazard.material;
    }

    /** @return the material of the fluid, used as a fallback for unregistered fluid blocks */
    private static Material materialOf(Fluid fluid) {
        Block block = fluid.getBlock();
        return (block == null) ? null : block.getDefaultState().getMaterial();
    }

    /** One spilled fluid block and the tick it disappears at. */
    private static final class Hazard {

        private final BlockPos pos;
        private Fluid fluid;
        /** Material of {@link #fluid}, resolved once: the fallback for unregistered fluid blocks. */
        private Material material;
        private long expiry;

        private Hazard(BlockPos pos, Fluid fluid, long expiry) {
            this.pos = pos;
            this.fluid = fluid;
            this.material = materialOf(fluid);
            this.expiry = expiry;
        }
    }
}
