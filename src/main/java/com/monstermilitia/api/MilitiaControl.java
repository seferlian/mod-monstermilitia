package com.monstermilitia.api;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Extension point that lets other mods (claim/protection plugins, region mods, ...) veto
 * what the militia is allowed to do in the world.
 *
 * <p>Install a custom implementation with
 * {@link MonsterMilitiaAPI#setMilitiaControl(MilitiaControl)} during pre-init or init.</p>
 *
 * <p>The state aware overloads default to the position based methods, so existing
 * implementations keep working unchanged and only need to override them when the block state is
 * needed (e.g. to allow logs but forbid planks).</p>
 */
public interface MilitiaControl {

    /** Default implementation: the militia may do anything. */
    MilitiaControl ALWAYS_TRUE = new MilitiaControl() {
        @Override
        public boolean canMilitiaBreakBlock(World world, BlockPos pos) {
            return true;
        }

        @Override
        public boolean canMilitiaPlaceBlock(World world, BlockPos pos) {
            return true;
        }
    };

    /** @return {@code false} to forbid digging/destroying the block at {@code pos} */
    boolean canMilitiaBreakBlock(World world, BlockPos pos);

    /** @return {@code false} to forbid placing a bridge block at {@code pos} */
    boolean canMilitiaPlaceBlock(World world, BlockPos pos);

    /**
     * State aware variant, called before {@link #canMilitiaBreakBlock(World, BlockPos)}.
     *
     * @param state the current state of the block that would be destroyed
     */
    default boolean canMilitiaBreakBlock(World world, BlockPos pos, IBlockState state) {
        return canMilitiaBreakBlock(world, pos);
    }

    /**
     * State aware variant, called before {@link #canMilitiaPlaceBlock(World, BlockPos)}.
     *
     * @param state the block state that would be placed
     */
    default boolean canMilitiaPlaceBlock(World world, BlockPos pos, IBlockState state) {
        return canMilitiaPlaceBlock(world, pos);
    }
}

