package com.monstermilitia.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import com.monstermilitia.MonsterMilitiaMod;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/**
 * Turns the human readable entries of the id lists in {@code monstermilitia.cfg} into registry
 * objects.
 *
 * <p>Two formats are supported for every entry:</p>
 * <ul>
 *     <li>{@code minecraft:zombie} - a registry name of an entity (or block, or fluid). The
 *     namespace may be omitted, {@code minecraft} is assumed then.</li>
 *     <li>{@code #net.minecraft.entity.monster.EntityMob} - a fully qualified class name. Class
 *     entries also match subclasses, so one entry can describe "all mobs".</li>
 * </ul>
 *
 * <p>A single list entry may contain several ids separated by commas, so both</p>
 * <pre>
 * S:included_attackers &lt;
 *     minecraft:zombie
 *     minecraft:skeleton
 * &gt;
 * </pre>
 * <p>and {@code included_attackers=minecraft:zombie,minecraft:skeleton} work.</p>
 *
 * <p>Unknown entries are skipped with a warning instead of failing the mod, a typo in the config
 * must never take the server down.</p>
 */
public final class IdListResolver {

    private IdListResolver() {
    }

    /** Resolves entity ids/class names into entity classes, keeping list order. */
    public static List<Class<?>> resolveEntityClasses(String[] values, String key) {
        List<Class<?>> result = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                for (String token : split(value)) {
                    Class<?> cls = resolveEntityClass(token, missing);
                    if (cls != null && !result.contains(cls)) {
                        result.add(cls);
                    }
                }
            }
        }
        warnMissing(key, missing);
        return result;
    }

    /** Resolves block ids/class names into a set of blocks (identity based, blocks are singletons). */
    public static Set<Block> resolveBlocks(String[] values, String key) {
        Set<Block> result = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
        List<String> missing = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                for (String token : split(value)) {
                    Block block = resolveBlock(token, missing);
                    if (block != null) {
                        result.add(block);
                    }
                }
            }
        }
        warnMissing(key, missing);
        return result;
    }

    /** Resolves fluid ids/block names into a set of fluids (identity based, fluids are singletons). */
    public static Set<Fluid> resolveFluids(String[] values, String key) {
        Set<Fluid> result = Collections.newSetFromMap(new IdentityHashMap<Fluid, Boolean>());
        List<String> missing = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                for (String token : split(value)) {
                    Fluid fluid = resolveFluid(token, missing);
                    if (fluid != null) {
                        result.add(fluid);
                    }
                }
            }
        }
        warnMissing(key, missing);
        return result;
    }

    private static List<String> split(String value) {
        List<String> tokens = new ArrayList<>();
        if (value == null) {
            return tokens;
        }
        for (String part : value.split(",")) {
            String token = part.trim();
            if (!token.isEmpty() && !tokens.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    /**
     * Loads a class by its fully qualified name for the {@code #class} entries of the id lists.
     *
     * @return the class, {@code null} when it is not on the class path (a mod that is not installed
     *         is not an error, the entry is only reported as missing)
     */
    private static Class<?> resolveClass(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException | LinkageError e) {
            MonsterMilitiaMod.LOGGER.debug("Class not found: {}", className);
            return null;
        }
    }

    private static Class<?> resolveEntityClass(String id, List<String> missing) {
        if (id.startsWith("#")) {
            String className = id.substring(1).trim();
            Class<?> cls = resolveClass(className);
            if (cls == null) {
                missing.add(id);
            }
            return cls;
        }
        ResourceLocation name = parse(id);
        if (name == null) {
            missing.add(id);
            return null;
        }
        EntityEntry entry = ForgeRegistries.ENTITIES.getValue(name);
        if (entry == null) {
            missing.add(id);
            return null;
        }
        try {
            return entry.getEntityClass();
        } catch (RuntimeException e) {
            missing.add(id);
            return null;
        }
    }

    private static Block resolveBlock(String id, List<String> missing) {
        if (id.startsWith("#")) {
            String className = id.substring(1).trim();
            Class<?> cls = resolveClass(className);
            if (cls == null || !Block.class.isAssignableFrom(cls)) {
                missing.add(id);
                return null;
            }
            ResourceLocation name = blockName(cls);
            Block block = (name == null) ? null : ForgeRegistries.BLOCKS.getValue(name);
            if (block == null) {
                missing.add(id);
            }
            return block;
        }
        ResourceLocation name = parse(id);
        if (name == null) {
            missing.add(id);
            return null;
        }
        Block block = ForgeRegistries.BLOCKS.getValue(name);
        if (block == null || block == Blocks.AIR) {
            missing.add(id);
            return null;
        }
        return block;
    }

    /**
     * Resolves a fluid id. The fluid registry is asked first (vanilla registers {@code lava} and
     * {@code water} without a namespace), then the block registry, so {@code minecraft:lava} and
     * {@code minecraft:flowing_lava} both find the lava fluid.
     */
    private static Fluid resolveFluid(String id, List<String> missing) {
        String token = id.trim();
        Fluid fluid = FluidRegistry.getFluid(token);
        if (fluid == null) {
            int colon = token.indexOf(':');
            if (colon >= 0) {
                fluid = FluidRegistry.getFluid(token.substring(colon + 1));
            }
        }
        if (fluid == null) {
            ResourceLocation name = parse(token);
            Block block = (name == null) ? null : ForgeRegistries.BLOCKS.getValue(name);
            if (block != null && block != Blocks.AIR) {
                fluid = FluidRegistry.lookupFluidForBlock(block);
            }
        }
        if (fluid == null) {
            missing.add(id);
        }
        return fluid;
    }

    /** Looks up the registry name of a block class, used for {@code #class} entries. */
    private static ResourceLocation blockName(Class<?> cls) {
        for (Block block : ForgeRegistries.BLOCKS) {
            if (block != null && block.getClass() == cls) {
                return block.getRegistryName();
            }
        }
        return null;
    }

    private static ResourceLocation parse(String id) {
        String value = id.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.indexOf(':') < 0) {
            value = "minecraft:" + value;
        }
        try {
            return new ResourceLocation(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void warnMissing(String key, List<String> missing) {
        if (missing.isEmpty()) {
            return;
        }
        MonsterMilitiaMod.LOGGER.warn("Monster Militia config '{}': ignoring {} unknown entr{}: {}",
                key, missing.size(), (missing.size() == 1 ? "y" : "ies"), missing);
    }
}
