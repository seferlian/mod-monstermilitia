package com.monstermilitia.api;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.world.MilitiaWorld;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Stable entry point for other mods that want to interact with Monster Militia.
 *
 * <p>Everything in this class is safe to call from a client or a server thread: client worlds
 * simply have no militia state, and the default {@link MilitiaControl} allows all actions.</p>
 */
public final class MonsterMilitiaAPI {

    public static final String MODID = MonsterMilitiaMod.MODID;

    private static volatile MilitiaControl militiaControl = MilitiaControl.ALWAYS_TRUE;

    private MonsterMilitiaAPI() {
    }

    /** @return the currently installed control hook, never {@code null} */
    public static MilitiaControl getMilitiaControl() {
        return militiaControl;
    }

    /** Installs a control hook; passing {@code null} restores the permissive default. */
    public static void setMilitiaControl(MilitiaControl control) {
        militiaControl = (control == null) ? MilitiaControl.ALWAYS_TRUE : control;
    }

    public static boolean canMilitiaBreakBlock(World world, BlockPos pos) {
        return militiaControl.canMilitiaBreakBlock(world, pos);
    }

    public static boolean canMilitiaBreakBlock(World world, BlockPos pos, IBlockState state) {
        return militiaControl.canMilitiaBreakBlock(world, pos, state);
    }

    public static boolean canMilitiaPlaceBlock(World world, BlockPos pos) {
        return militiaControl.canMilitiaPlaceBlock(world, pos);
    }

    public static boolean canMilitiaPlaceBlock(World world, BlockPos pos, IBlockState state) {
        return militiaControl.canMilitiaPlaceBlock(world, pos, state);
    }

    /** @return whether the mod is globally enabled ({@code /militia on|off}, {@code enable_mod}) */
    public static boolean isModEnabled() {
        return MonsterMilitiaConfig.isModEnabled();
    }

    /**
     * Turns the whole mod on or off, the value is stored in {@code config/monstermilitia.cfg}.
     * Disabling cleans up every loaded world immediately.
     *
     * @return whether the value actually changed
     */
    public static boolean setModEnabled(boolean enabled) {
        return MonsterMilitiaMod.setModEnabled(enabled);
    }

    /**
     * @return whether the entity only fights back after a player hits it and never starts a hunt
     *         on its own ({@code retaliating_attackers})
     */
    public static boolean isRetaliatingAttacker(Entity entity) {
        return MonsterMilitiaMod.isRetaliatingAttacker(entity);
    }

    /**
     * @return whether the militia is currently active in the world, this combines the dimension
     * whitelist, {@code passive_days}, {@code active_days} and {@code active_time}
     */
    public static boolean isMilitiaActive(World world) {
        return MonsterMilitiaConfig.isActiveNow(world);
    }

    /** @return the age of the world in full days ({@code /time set} does not change it) */
    public static long getWorldDay(World world) {
        return MonsterMilitiaConfig.getWorldDay(world);
    }

    /**
     * @return the militia state of the given server world, or {@code null} on the client
     */
    public static MilitiaWorld getMilitiaWorld(World world) {
        return MonsterMilitiaMod.getMilitiaWorld(world);
    }

    /** @return whether the entity is handled by the militia logic */
    public static boolean isMilitiaAttacker(Entity entity) {
        return MonsterMilitiaMod.isIncludedAttacker(entity);
    }

    /** @return whether the entity is one of the targets the militia hunts */
    public static boolean isMilitiaTarget(Entity entity) {
        return MonsterMilitiaMod.isIncludedTarget(entity);
    }
}
