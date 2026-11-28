package com.monstermilitia;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.monstermilitia.command.CommandMilitia;
import com.monstermilitia.compat.ntm.NtmCompat;
import com.monstermilitia.config.IdListResolver;
import com.monstermilitia.equipment.EquipmentLibrary;
import com.monstermilitia.events.MilitiaEvents;
import com.monstermilitia.proxy.CommonProxy;
import com.monstermilitia.world.MilitiaWorld;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;

/**
 * Main entry point of Monster Militia.
 */
@Mod(modid = MonsterMilitiaMod.MODID, name = MonsterMilitiaMod.NAME, version = MonsterMilitiaMod.VERSION,
        acceptableRemoteVersions = "*", acceptedMinecraftVersions = "[1.12,1.12.2]")
public class MonsterMilitiaMod {

    public static final String MODID = "monstermilitia";
    public static final String NAME = "Monster Militia";
    public static final String VERSION = "1.2.3";

    public static final Logger LOGGER = LogManager.getLogger(MODID);

    @Mod.Instance(MODID)
    public static MonsterMilitiaMod instance;

    @SidedProxy(
            clientSide = "com.monstermilitia.proxy.ClientProxy",
            serverSide = "com.monstermilitia.proxy.CommonProxy")
    public static CommonProxy proxy;

    /** Attackers that must not dig/build on the surface (golems of other mods). */
    public static final List<Class<?>> ExcludedSurfaceAttackers = new ArrayList<>();
    /** Attackers that are never touched by the militia logic. */
    public static final List<Class<?>> ExcludedAttackers = new ArrayList<>();
    /** Attackers that are managed by the militia. */
    public static final List<Class<?>> IncludedAttackers = new ArrayList<>();
    /** Attackers that only fight back after a player hits them (they never start a hunt). */
    public static final List<Class<?>> RetaliatingAttackers = new ArrayList<>();
    /** Additional targets the militia may hunt (players are handled separately). */
    public static final List<Class<?>> IncludedTargets = new ArrayList<>();
    /** Engineers: attackers allowed to dig through blocks and place bridge blocks. */
    public static final List<Class<?>> IncludedBuilders = new ArrayList<>();
    /** Attackers that can see targets through blocks, needs {@code xray_attacks}. */
    public static final List<Class<?>> XrayAttackers = new ArrayList<>();
    /** Blocks the militia must never destroy or replace. */
    public static final Set<Block> ProtectedBlocks = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
    /** Blocks used to build bridges (empty = random wooden plank). */
    public static final Set<Block> BridgeBlocks = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
    /** Fluids an attacker may spill with a bucket, see {@code hazard_fluids}. */
    public static final Set<Fluid> HazardFluids = Collections.newSetFromMap(new IdentityHashMap<Fluid, Boolean>());

    /** One militia state per loaded server world. */
    private static final Map<World, MilitiaWorld> militiaWorlds = new HashMap<>();

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MonsterMilitiaConfig.load(event.getSuggestedConfigurationFile());

        proxy.preInit(event);

        MinecraftForge.EVENT_BUS.register(new MilitiaEvents());

        LOGGER.info("Monster Militia {} is loading for Minecraft 1.12.2.", VERSION);
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        // Every mod has registered its entities and blocks by now, so the id lists can be resolved.
        refreshIdLists();
        proxy.init(event);
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        // Every mod has registered its items by now, so the equipment pool is scanned once here.
        EquipmentLibrary.load();
        // The NTM compat resolves its own item lists at the same point of the loading order.
        NtmCompat.init();
        proxy.postInit(event);
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new CommandMilitia());
        LOGGER.info("Monster Militia initialized on server.");
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        clearMilitiaWorlds();
    }

    /**
     * Returns (and lazily creates) the militia state of the given world.
     *
     * @return the militia state, or {@code null} for the client side
     */
    public static MilitiaWorld getMilitiaWorld(World world) {
        if (world == null || world.isRemote) {
            return null;
        }
        MilitiaWorld militiaWorld = militiaWorlds.get(world);
        if (militiaWorld == null) {
            militiaWorld = new MilitiaWorld(world);
            militiaWorlds.put(world, militiaWorld);
            MinecraftForge.EVENT_BUS.register(militiaWorld);
        }
        return militiaWorld;
    }

    /**
     * @return the militia state of the world if it already exists, without creating (and
     *         registering) a new one. Used by event handlers that must not modify the event bus
     *         while it is posting an event.
     */
    public static MilitiaWorld getExistingMilitiaWorld(World world) {
        return (world == null || world.isRemote) ? null : militiaWorlds.get(world);
    }

    /**
     * Turns the whole mod on or off. Disabling cleans up every loaded world right away (targets
     * are dropped, militia goals removed, retaliating mobs calmed down); enabling lets the next
     * active tick of each world rebuild the militia, so no restart is needed.
     *
     * @return whether the value actually changed
     */
    public static boolean setModEnabled(boolean enabled) {
        boolean changed = MonsterMilitiaConfig.isModEnabled() != enabled;
        MonsterMilitiaConfig.setModEnabled(enabled);
        if (!enabled) {
            for (MilitiaWorld militiaWorld : militiaWorlds.values()) {
                militiaWorld.disableMilitia();
            }
        }
        if (changed) {
            LOGGER.info("Monster Militia {}", enabled ? "enabled" : "disabled");
        }
        return changed;
    }

    /** Unregisters the militia state of a single world (used on world unload). */
    public static void releaseMilitiaWorld(World world) {
        MilitiaWorld militiaWorld = militiaWorlds.remove(world);
        if (militiaWorld != null) {
            MinecraftForge.EVENT_BUS.unregister(militiaWorld);
            militiaWorld.clear();
        }
    }

    /** Drops every militia state, so no stale worlds leak between server runs. */
    public static void clearMilitiaWorlds() {
        for (MilitiaWorld militiaWorld : militiaWorlds.values()) {
            MinecraftForge.EVENT_BUS.unregister(militiaWorld);
            militiaWorld.clear();
        }
        militiaWorlds.clear();
    }

    /**
     * Resolves the id lists of the config into entity classes and blocks. Called during init,
     * when all mods have registered their content, and again on every config reload.
     */
    public static void refreshIdLists() {
        replace(IncludedAttackers, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.includedAttackers, "included_attackers"));
        replace(RetaliatingAttackers, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.retaliatingAttackers, "retaliating_attackers"));
        replace(ExcludedAttackers, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.excludedAttackers, "excluded_attackers"));
        replace(ExcludedSurfaceAttackers, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.excludedSurfaceAttackers, "excluded_surface_attackers"));
        replace(IncludedTargets, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.includedTargets, "included_targets"));
        replace(IncludedBuilders, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.includedBuilders, "included_builders"));
        replace(XrayAttackers, IdListResolver.resolveEntityClasses(
                MonsterMilitiaConfig.xrayAttackers, "enable_xray_for"));

        ProtectedBlocks.clear();
        ProtectedBlocks.addAll(IdListResolver.resolveBlocks(
                MonsterMilitiaConfig.protectedBlocks, "protected_blocks"));
        BridgeBlocks.clear();
        BridgeBlocks.addAll(IdListResolver.resolveBlocks(
                MonsterMilitiaConfig.bridgeBlocks, "bridge_blocks"));
        HazardFluids.clear();
        HazardFluids.addAll(IdListResolver.resolveFluids(
                MonsterMilitiaConfig.hazardFluids, "hazard_fluids"));

        // The equipment pool is a separate file and follows a config reload. It is never scanned
        // before postInit, see MonsterMilitiaMod#postInit.
        if (EquipmentLibrary.isLoaded()) {
            EquipmentLibrary.load();
        }
        // Same for the item lists of the optional NTM compat: only read after postInit.
        NtmCompat.reload();

        for (MilitiaWorld militiaWorld : militiaWorlds.values()) {
            militiaWorld.invalidateCaches();
        }
        if (IncludedBuilders.isEmpty()) {
            LOGGER.info("Monster Militia: included_builders is empty, no mob digs through "
                    + "blocks or builds bridges (add mobs to included_builders to enable it).");
        }
        if (HazardFluids.isEmpty()) {
            LOGGER.info("Monster Militia: hazard_fluids is empty, no mob spills a bucket.");
        }
        LOGGER.info("Monster Militia ids: {} attackers, {} retaliating attackers, {} targets, "
                        + "{} engineers ({}% of them per spawn), {} xray attackers, "
                        + "{} protected blocks ({}), {} hazardous fluids",
                IncludedAttackers.size(), RetaliatingAttackers.size(), IncludedTargets.size(),
                IncludedBuilders.size(), Math.round(MonsterMilitiaConfig.engineerChance * 100.0F),
                XrayAttackers.size(),
                ProtectedBlocks.size(),
                MonsterMilitiaConfig.protectedBlocksWhitelist ? "whitelist" : "blacklist",
                HazardFluids.size());
    }

    private static void replace(List<Class<?>> target, List<Class<?>> values) {
        target.clear();
        target.addAll(values);
    }

    /** Picks the configured bridge block, or a random wooden plank when the list is empty. */
    public static Block pickBridgeBlock(Random rand) {
        if (!BridgeBlocks.isEmpty()) {
            int index = rand.nextInt(BridgeBlocks.size());
            for (Block block : BridgeBlocks) {
                if (index-- == 0) {
                    return block;
                }
            }
        }
        List<Block> planks = new ArrayList<>();
        for (ItemStack stack : OreDictionary.getOres("plankWood")) {
            if (stack.isEmpty()) {
                continue;
            }
            Block block = Block.getBlockFromItem(stack.getItem());
            if (block != Blocks.AIR && !planks.contains(block)) {
                planks.add(block);
            }
        }
        return planks.isEmpty() ? Blocks.PLANKS : planks.get(rand.nextInt(planks.size()));
    }

    public static boolean isSurfaceExcluded(Entity entity) {
        return matches(ExcludedSurfaceAttackers, entity);
    }

    public static boolean isExcludedAttacker(Entity entity) {
        return matches(ExcludedAttackers, entity);
    }

    public static boolean isIncludedAttacker(Entity entity) {
        return !matches(ExcludedAttackers, entity) && matches(IncludedAttackers, entity)
                && !matches(RetaliatingAttackers, entity);
    }

    /**
     * @return whether the entity only retaliates: it never hunts on its own, but fights a player
     *         back after being hit. {@code excluded_attackers} wins over this list.
     */
    public static boolean isRetaliatingAttacker(Entity entity) {
        return !matches(ExcludedAttackers, entity) && matches(RetaliatingAttackers, entity);
    }

    /**
     * @return whether the entity is listed in {@code included_builders}: it may dig through blocks
     *         and place bridge blocks. Both belong to the same role, an empty
     *         {@code included_builders} disables digging and bridging for every mob. Creepers are
     *         excluded on purpose: digging is done with bare hands and a creeper that tunnels would
     *         just stand in its own explosion, so they use {@code creepers_explode_walls} instead.
     *         This is only the list check, the role itself is {@link #isEngineer(Entity)}.
     */
    public static boolean isIncludedBuilder(Entity entity) {
        return !(entity instanceof EntityCreeper) && matches(IncludedBuilders, entity);
    }

    /**
     * @return whether the entity is an engineer of the militia: listed in {@code included_builders}
     *         and it won its {@code engineer_chance} roll. A mob that is listed in both
     *         {@code included_attackers} and {@code included_builders} therefore digs and bridges
     *         only with that chance, the rest of its kind hunt as ordinary attackers.
     *
     * <p>The roll is derived from the UUID of the entity, so it is stable for the whole lifetime of
     * a mob and does not change on a chunk or config reload; {@code engineer_chance = 1.0} brings
     * back the old behaviour where every listed attacker is an engineer.</p>
     */
    public static boolean isEngineer(Entity entity) {
        return isIncludedBuilder(entity) && winsEngineerRoll(entity);
    }

    /** @return the UUID based {@code engineer_chance} roll, see {@link #isEngineer(Entity)} */
    private static boolean winsEngineerRoll(Entity entity) {
        float chance = MonsterMilitiaConfig.engineerChance;
        if (chance >= 1.0F) {
            return true;
        }
        if (chance <= 0.0F || entity == null) {
            return false;
        }
        UUID id = entity.getUniqueID();
        if (id == null) {
            return false;
        }
        // Mix both halves so neighbouring UUIDs do not land in the same bucket, then compare on a
        // 0..10000 scale (1 % = 100) against the configured chance.
        long mixed = id.getMostSignificantBits() * 0x9E3779B97F4A7C15L ^ id.getLeastSignificantBits();
        int bucket = (int) Math.floorMod(mixed, 10000L);
        return bucket < Math.round(chance * 10000.0F);
    }

    /** @return whether the entity can see targets through blocks (needs {@code xray_attacks}) */
    public static boolean isXrayEnabled(Entity entity) {
        return MonsterMilitiaConfig.xrayAttacks && matches(XrayAttackers, entity);
    }

    /**
     * @return whether the block must never be destroyed or replaced by the militia.
     *
     * <p>{@code protected_blocks_mode = BLACKLIST} (the default) protects the listed blocks and
     * lets the militia touch everything else. {@code WHITELIST} inverts the list: only the listed
     * blocks may be destroyed or replaced, everything else is off limits. Either way a tile entity
     * block is only touched when the server owner explicitly wants it, because the default list
     * contains every vanilla tile entity block.</p>
     */
    public static boolean isProtectedBlock(Block block) {
        if (block == null) {
            return true;
        }
        if (MonsterMilitiaConfig.protectedBlocksWhitelist) {
            return !ProtectedBlocks.contains(block);
        }
        return ProtectedBlocks.contains(block);
    }

    public static boolean isIncludedTarget(Entity entity) {
        return matches(IncludedTargets, entity);
    }

    private static boolean matches(List<Class<?>> classes, Entity entity) {
        if (entity == null) {
            return false;
        }
        for (Class<?> clazz : classes) {
            if (clazz.isInstance(entity)) {
                return true;
            }
        }
        return false;
    }
}
