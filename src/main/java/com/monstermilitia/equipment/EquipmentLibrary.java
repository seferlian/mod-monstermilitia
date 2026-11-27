package com.monstermilitia.equipment;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.compat.ntm.NtmCompat;

import net.minecraft.block.Block;
import net.minecraft.block.BlockTNT;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemAxe;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemBucket;
import net.minecraft.item.ItemEnderPearl;
import net.minecraft.item.ItemHoe;
import net.minecraft.item.ItemPickaxe;
import net.minecraft.item.ItemShield;
import net.minecraft.item.ItemSpade;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.config.ConfigCategory;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/**
 * Item pool used by {@link MilitiaEquipment}.
 *
 * <p>The pool lives in {@code config/monstermilitia_equipment.cfg}. It is generated once from every
 * registered item and afterwards read exactly as it is, so a server owner can delete over powered
 * modded weapons or add items the scanner cannot classify (NBT based tools, custom metadata) by
 * hand. {@code equipment_rescan = true} in {@code monstermilitia.cfg} rebuilds the file from the
 * registry and is reset to {@code false} afterwards.</p>
 *
 * <p>Items are split into sections instead of being re-classified on every spawn: the file is the
 * single source of truth. A section may be emptied or extended at will, unknown registry names are
 * skipped with a warning. The material sets used by {@link #pickSet(Random, boolean)} are derived
 * from the registry names ({@code minecraft:iron_sword} and {@code minecraft:iron_boots} belong to
 * the set {@code minecraft:iron}), so no second file has to be maintained.</p>
 *
 * <p>A section that is missing (a file written before that section existed) still works: the
 * vanilla item of that kind is used as a fallback. Only an existing but empty section disables the
 * equipment, which is what a server owner expects after deleting its lines. The two NTM item
 * sections are the exception: while they are empty they are filled from the registry of the other
 * mod, and {@code ntm_grenade_contents} is a restriction list rather than an item pool, so it is
 * never rebuilt by a rescan.</p>
 */
public final class EquipmentLibrary {

    public static final String FILE_NAME = "monstermilitia_equipment.cfg";
    private static final String CATEGORY = "equipment";
    private static final String NTM_GRENADE_CONTENTS = "ntm_grenade_contents";
    private static final String[] EMPTY = new String[0];
    /**
     * Every part a universal grenade of the NTM CE can be built from. The values are enum names of
     * that edition, not registry names; the compat validates them again and logs and skips an entry
     * a newer NTM no longer has.
     */
    private static final String[] NTM_GRENADE_CONTENT_DEFAULTS = {
            "filling:POWDER",
            "filling:HE",
            "filling:DEMO",
            "filling:INC",
            "filling:WP",
            "filling:CLUSTER",
            "filling:EMP",
            "filling:PLASMA",
            "filling:LASER",
            "filling:CLUSTER_HEAVY",
            "filling:NUCLEAR",
            "filling:NUCLEAR_DEMO",
            "filling:SCHRAB",
            "shell:FRAG",
            "shell:STICK",
            "shell:TECH",
            "shell:NUKE",
            "fuze:S3",
            "fuze:S7",
            "fuze:S15",
            "fuze:IMPACT",
            "fuze:AIRBURST"
    };
    private static final String[] SEPARATORS = {"_", ".", "-"};
    /** Longest tokens first, so {@code chestplate} is removed before {@code chest}. */
    private static final String[] TYPE_TOKENS = {
            "chestplate", "leggings", "helmet", "pickaxe", "shovel", "spade",
            "sword", "boots", "boot", "legs", "helm", "chest", "tool", "axe", "hoe", "pick"
    };

    /** The sections of the config file; armor sections also define the slot. */
    public enum EquipmentType {
        SWORDS("swords", "Swords (scanned as ItemSword or the sword tool class)", null),
        AXES("axes", "Axes (scanned as ItemAxe or the axe tool class)", null),
        PICKAXES("pickaxes", "Pickaxes (scanned as ItemPickaxe or the pickaxe tool class)", null),
        SHOVELS("shovels", "Shovels (scanned as ItemSpade or the shovel tool class)", null),
        OTHER_WEAPONS("other_weapons",
                "Other weapons: items without a tool class that add attack damage in the main hand",
                null),
        SHIELDS("shields", "Shields the militia blocks with (scanned as ItemShield)", null),
        PEARLS("pearls", "Ender pearls used to teleport to the target", null),
        EXPLOSIVES("explosives", "Thrown explosives (scanned as TNT blocks)", null),
        HAZARD_BUCKETS("hazard_buckets",
                "Buckets of a hazardous fluid, emptied on the target (scanned as ItemBucket)", null),
        HELMETS("helmets", "Helmets (scanned as ItemArmor with a head slot)",
                EntityEquipmentSlot.HEAD),
        CHESTPLATES("chestplates", "Chestplates (scanned as ItemArmor with a chest slot)",
                EntityEquipmentSlot.CHEST),
        LEGGINGS("leggings", "Leggings (scanned as ItemArmor with a legs slot)",
                EntityEquipmentSlot.LEGS),
        BOOTS("boots", "Boots (scanned as ItemArmor with a feet slot)",
                EntityEquipmentSlot.FEET),
        /*
         * Sections of the optional NTM compat. Unlike the sections above an empty one is not a
         * deliberate "disabled": it is filled from the registry of the other mod while it is empty,
         * because a compat without guns or grenades would do nothing at all.
         */
        NTM_GUNS("ntm_guns",
                "Guns of HBM's Nuclear Tech (CE or EE) a mob can fire (filled automatically from "
                        + "the registry while the section is empty)", null),
        NTM_GRENADES("ntm_grenades",
                "Grenades of HBM's Nuclear Tech (CE or EE) a mob can throw (filled automatically "
                        + "from the registry while the section is empty)", null);

        private final String key;
        private final String comment;
        private final EntityEquipmentSlot armorSlot;

        EquipmentType(String key, String comment, EntityEquipmentSlot armorSlot) {
            this.key = key;
            this.comment = comment;
            this.armorSlot = armorSlot;
        }

        public String getKey() {
            return this.key;
        }

        String getComment() {
            return this.comment;
        }

        /** @return the slot this section is meant for, {@code null} for weapons */
        public EntityEquipmentSlot getArmorSlot() {
            return this.armorSlot;
        }
    }

    private static final Map<EquipmentType, List<ItemStack>> pools =
            new EnumMap<>(EquipmentType.class);
    /**
     * Every item of the pool, used as the cheap first check of the pickup mechanic: a stack on the
     * ground that is not in here is never looked at again. Rebuilt by {@link #buildPoolItems()}.
     */
    private static Set<Item> poolItems = Collections.emptySet();
    /**
     * Allowed parts of {@code hbm:grenade_universal}, read from {@code ntm_grenade_contents}. The
     * section is not an item pool: its entries are enum names such as {@code filling:NUCLEAR}, not
     * registry names.
     */
    private static final List<String> ntmGrenadeContents = new ArrayList<>();
    /** Material sets, only groups with at least two different sections are kept. */
    private static final Map<String, Map<EquipmentType, List<ItemStack>>> sets = new HashMap<>();
    /**
     * Sections the config file actually contains. A section that is missing (an old file written
     * before the section existed) falls back to its vanilla item, an existing but empty section is
     * a deliberate "disabled" and stays empty.
     */
    private static final Set<EquipmentType> present = EnumSet.noneOf(EquipmentType.class);
    private static volatile boolean loaded;

    private EquipmentLibrary() {
    }

    /** @return whether the pool was read (and can be used) */
    public static boolean isLoaded() {
        return loaded;
    }

    /** @return whether every section of the pool is empty */
    public static boolean isEmpty() {
        for (EquipmentType type : EquipmentType.values()) {
            List<ItemStack> pool = pools.get(type);
            if (pool != null && !pool.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Reads {@code monstermilitia_equipment.cfg}, or regenerates it from the item registry when the
     * file is missing, has no sections at all or {@code equipment_rescan} is set.
     */
    public static synchronized void load() {
        File directory = MonsterMilitiaConfig.getConfigDirectory();
        if (directory == null) {
            return;
        }
        File file = new File(directory, FILE_NAME);
        boolean rescan = MonsterMilitiaConfig.equipmentRescan;
        Configuration configuration = new Configuration(file);
        configuration.load();
        boolean generate = rescan || !file.isFile() || !hasAnySection(configuration);

        Map<EquipmentType, List<String>> scanned = generate ? scanAll() : null;
        Set<String> whitelist = parseIds(MonsterMilitiaConfig.equipmentWhitelist,
                "equipment_whitelist");
        Set<String> blacklist = parseIds(MonsterMilitiaConfig.equipmentBlacklist,
                "equipment_blacklist");
        ConfigCategory category = configuration.getCategory(CATEGORY);
        // This section is a user owned restriction, not a registry pool: equipment_rescan must not
        // rebuild it and an entry the owner deleted has to stay forbidden.
        boolean contentsCreated = readNtmGrenadeContents(configuration);
        present.clear();
        for (EquipmentType type : EquipmentType.values()) {
            Property property;
            if (generate) {
                // Recreating the property turns a hand written single line into a list again.
                category.remove(type.getKey());
                property = configuration.get(CATEGORY, type.getKey(), EMPTY, type.getComment());
                property.set(scanned.get(type).toArray(new String[0]));
            } else {
                property = category.get(type.getKey());
                if (property == null) {
                    // A section the server owner deleted stays deleted instead of being recreated.
                    pools.put(type, new ArrayList<ItemStack>());
                    continue;
                }
            }
            present.add(type);
            List<ItemStack> pool = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            for (String value : property.getStringList()) {
                for (String token : split(value)) {
                    ItemStack stack = parseStack(token);
                    if (stack == null) {
                        missing.add(token);
                    } else if (isAllowed(stack, whitelist, blacklist)) {
                        pool.add(stack);
                    }
                }
            }
            if (!missing.isEmpty()) {
                MonsterMilitiaMod.LOGGER.warn("Monster Militia equipment '{}': ignoring {} "
                                + "unknown entr{}: {}", type.getKey(), missing.size(),
                        missing.size() == 1 ? "y" : "ies", missing);
            }
            pools.put(type, pool);
        }
        // The NTM sections are the one exception to "an empty section stays empty": they belong to
        // an optional compat, so an empty one is filled from the registry of the other mod instead.
        boolean filled = fillNtmSections(configuration, whitelist, blacklist);
        if (generate) {
            configuration.setCategoryComment(CATEGORY,
                    "Item pool of the militia equipment. One registry name per line, the namespace "
                            + "may be omitted (minecraft is assumed). Append :meta for a specific "
                            + "damage value. Delete a line to remove the item, empty a section to "
                            + "disable it, set equipment_rescan = true in monstermilitia.cfg to "
                            + "rebuild this file (ntm_grenade_contents is kept as written). The "
                            + "ntm_guns and ntm_grenades sections are refilled from the registry "
                            + "while they are empty or were written for the other NTM edition.");
        }
        if (generate || filled || contentsCreated) {
            // A generated file is written completely; an existing one only when an NTM section
            // changed, so hand written comments and entries are preserved on a normal start.
            configuration.save();
        }
        if (rescan) {
            MonsterMilitiaConfig.resetEquipmentRescan();
        }

        buildSets();
        buildPoolItems();
        loaded = true;
        if (generate) {
            MonsterMilitiaMod.LOGGER.info("Monster Militia equipment pool written to {}",
                    file.getName());
        }
        MonsterMilitiaMod.LOGGER.info("Monster Militia equipment pool: {} swords, {} axes, "
                        + "{} pickaxes, {} shovels, {} other weapons, {} armor pieces ({} sets), "
                        + "{} shields, {} pearls, {} explosives, {} hazardous buckets, "
                        + "{} NTM guns, {} NTM grenades",
                size(EquipmentType.SWORDS), size(EquipmentType.AXES), size(EquipmentType.PICKAXES),
                size(EquipmentType.SHOVELS), size(EquipmentType.OTHER_WEAPONS),
                size(EquipmentType.HELMETS) + size(EquipmentType.CHESTPLATES)
                        + size(EquipmentType.LEGGINGS) + size(EquipmentType.BOOTS),
                sets.size(), size(EquipmentType.SHIELDS), size(EquipmentType.PEARLS),
                size(EquipmentType.EXPLOSIVES), size(EquipmentType.HAZARD_BUCKETS),
                size(EquipmentType.NTM_GUNS), size(EquipmentType.NTM_GRENADES));
        if (isEmpty()) {
            MonsterMilitiaMod.LOGGER.warn("Monster Militia equipment pool is empty, attackers "
                    + "will not receive any equipment (edit {})", FILE_NAME);
        }
    }

    private static boolean hasAnySection(Configuration configuration) {
        ConfigCategory category = configuration.getCategory(CATEGORY);
        for (EquipmentType type : EquipmentType.values()) {
            if (category.containsKey(type.getKey())) {
                return true;
            }
        }
        return false;
    }

    private static int size(EquipmentType type) {
        List<ItemStack> pool = pools.get(type);
        return (pool == null) ? 0 : pool.size();
    }

    /**
     * @return the configured pool of a section, read only, empty when the section is missing or
     *         empty. Used by the NTM compat, which hands out the pools of {@link
     *         EquipmentType#NTM_GUNS} and {@link EquipmentType#NTM_GRENADES}.
     */
    public static List<ItemStack> getPool(EquipmentType type) {
        List<ItemStack> pool = pools.get(type);
        return (pool == null) ? Collections.<ItemStack>emptyList()
                : Collections.unmodifiableList(pool);
    }

    /**
     * @return the parts the militia may put into a universal grenade, read from
     *         {@code ntm_grenade_contents}. The entries are enum names of the NTM CE
     *         ({@code filling:HE}, {@code shell:FRAG}, {@code fuze:S3}), not registry names; an
     *         empty list means "no randomization", not "everything is allowed".
     */
    public static List<String> getGrenadeContents() {
        return Collections.unmodifiableList(ntmGrenadeContents);
    }

    /**
     * Reads the user owned {@code ntm_grenade_contents} section. Unlike every item pool this section
     * is never rebuilt by {@code equipment_rescan}: an owner who deletes {@code filling:NUCLEAR}
     * wants that filling to stay forbidden. The default list is only written when the key does not
     * exist yet, and only for the CE (the EE universal grenade has no such components).
     *
     * @return whether the section had to be created and the file therefore has to be written
     */
    private static boolean readNtmGrenadeContents(Configuration configuration) {
        ntmGrenadeContents.clear();
        if (NtmCompat.edition() != NtmCompat.Edition.CE) {
            return false;
        }
        ConfigCategory category = configuration.getCategory(CATEGORY);
        Property property = category.get(NTM_GRENADE_CONTENTS);
        boolean created = false;
        if (property == null) {
            property = configuration.get(CATEGORY, NTM_GRENADE_CONTENTS,
                    NTM_GRENADE_CONTENT_DEFAULTS,
                    "Parts a mob may put into hbm:grenade_universal (NTM Community Edition). "
                            + "One entry per line: filling:<name>, shell:<name> or fuze:<name>. "
                            + "Delete a line to forbid that part. An empty section disables the "
                            + "randomization and falls back to FRAG/HE/S3. This section is kept "
                            + "as written by equipment_rescan.");
            created = true;
        }
        for (String value : property.getStringList()) {
            ntmGrenadeContents.addAll(split(value));
        }
        return created;
    }

    /**
     * Fills the two NTM sections while they are empty, or when most of their ids belong to the
     * other edition of the NTM. An empty section of the compat is not a deliberate "disabled" (the
     * other sections work that way): without guns or grenades the compat would do nothing at all, so
     * the registry of the other mod is scanned and the ids are written into the file, where the owner
     * can edit them like every other entry.
     *
     * @return whether a section was filled and the file therefore has to be written
     */
    private static boolean fillNtmSections(Configuration configuration, Set<String> whitelist,
            Set<String> blacklist) {
        boolean changed = fillNtmSection(configuration, EquipmentType.NTM_GUNS,
                NtmCompat.scanGunIds(), whitelist, blacklist);
        changed |= fillNtmSection(configuration, EquipmentType.NTM_GRENADES,
                NtmCompat.scanGrenadeIds(), whitelist, blacklist);
        return changed;
    }

    private static boolean fillNtmSection(Configuration configuration, EquipmentType type,
            List<String> ids, Set<String> whitelist, Set<String> blacklist) {
        Property property = configuration.getCategory(CATEGORY).get(type.getKey());
        List<String> tokens = new ArrayList<>();
        if (property != null) {
            for (String value : property.getStringList()) {
                tokens.addAll(split(value));
            }
        }
        if (!tokens.isEmpty() && !belongsToCurrentEdition(tokens, ids)) {
            // The owner edited the list, but it was written for the other NTM edition (a CE server
            // switched to the EE or back): none or only a minority of its ids exist in the current
            // registry. Rebuild it from the current edition instead of warning about every line.
            if (ids.isEmpty()) {
                // The NTM is not installed or has nothing this compat can use, keep the file as is.
                return false;
            }
        } else if (!tokens.isEmpty()) {
            // The section already lists ids of this edition, the loop above resolved (and filtered)
            // them already.
            return false;
        }
        if (ids.isEmpty()) {
            // The NTM is not installed or has nothing this compat can use, nothing to write.
            return false;
        }
        if (property == null) {
            // An older file has no NTM section yet, the key has to be created before it can be set.
            property = configuration.get(CATEGORY, type.getKey(), EMPTY, type.getComment());
        }
        property.set(ids.toArray(new String[0]));
        List<ItemStack> pool = new ArrayList<>();
        for (String id : ids) {
            ItemStack stack = parseStack(id);
            if (stack != null && isAllowed(stack, whitelist, blacklist)) {
                pool.add(stack);
            }
        }
        pools.put(type, pool);
        present.add(type);
        MonsterMilitiaMod.LOGGER.info("Monster Militia equipment '{}': section was empty or "
                        + "written for another NTM edition, filled with {} entr{} of the NTM compat",
                type.getKey(), ids.size(), ids.size() == 1 ? "y" : "ies");
        return true;
    }

    /**
     * @return whether at least half of the entries name an item the current edition scanned. A
     *         single hand written typo must not throw away the rest of a working list, while a list
     *         copied from the other edition (none of its ids resolve) has to be rebuilt.
     */
    private static boolean belongsToCurrentEdition(List<String> tokens, List<String> ids) {
        if (ids.isEmpty()) {
            return true;
        }
        Set<String> known = new HashSet<>(ids);
        int found = 0;
        for (String token : tokens) {
            ItemStack stack = parseStack(token);
            if (stack != null && known.contains(idOf(stack))) {
                found++;
            }
        }
        return found > 0 && found * 2 >= tokens.size();
    }

    /** Scans every registered item once and sorts the ids of every section. */
    private static Map<EquipmentType, List<String>> scanAll() {
        Map<EquipmentType, List<String>> result = new EnumMap<>(EquipmentType.class);
        for (EquipmentType type : EquipmentType.values()) {
            result.put(type, new ArrayList<String>());
        }
        for (Item item : ForgeRegistries.ITEMS) {
            if (item == null || item == Items.AIR) {
                continue;
            }
            ResourceLocation name = item.getRegistryName();
            if (name == null) {
                continue;
            }
            EquipmentType type;
            try {
                type = classify(item);
            } catch (RuntimeException e) {
                // A modded item with a broken attribute implementation must not stop the scan.
                MonsterMilitiaMod.LOGGER.warn("Monster Militia equipment scan skipped {}: {}",
                        name, e.toString());
                continue;
            }
            if (type != null) {
                result.get(type).add(name.toString());
            }
        }
        // The NTM sections are not classified above: the compat module knows which guns a mob can
        // actually fire and which items are grenades, and it is a no-op while the mod is missing.
        result.get(EquipmentType.NTM_GUNS).addAll(NtmCompat.scanGunIds());
        result.get(EquipmentType.NTM_GRENADES).addAll(NtmCompat.scanGrenadeIds());
        for (List<String> ids : result.values()) {
            Collections.sort(ids);
        }
        return result;
    }

    /**
     * @return the section an item belongs to, {@code null} when it is neither a tool, an armor
     *         piece nor a weapon. Tools are recognised by their class ({@code ItemSword},
     *         {@code ItemAxe}, ...) and, for the modded ones, by the Forge tool classes of the item
     *         ({@code Item#getToolClasses}), which is what mods like Tinkers' Construct or
     *         Thermal Foundation use instead of the vanilla classes. Items without any tool class
     *         are only treated as weapons when they add attack damage in the main hand, which keeps
     *         blocks, food and bows out of the pool.
     */
    private static EquipmentType classify(Item item) {
        if (item instanceof ItemArmor) {
            return armorType(((ItemArmor) item).armorType);
        }
        if (item instanceof ItemShield) {
            return EquipmentType.SHIELDS;
        }
        if (item instanceof ItemEnderPearl) {
            return EquipmentType.PEARLS;
        }
        if (item instanceof ItemBlock && Block.getBlockFromItem(item) instanceof BlockTNT) {
            return EquipmentType.EXPLOSIVES;
        }
        if (item instanceof ItemBucket) {
            return EquipmentType.HAZARD_BUCKETS;
        }
        if (item instanceof ItemSword) {
            return EquipmentType.SWORDS;
        }
        if (item instanceof ItemAxe) {
            return EquipmentType.AXES;
        }
        if (item instanceof ItemPickaxe) {
            return EquipmentType.PICKAXES;
        }
        if (item instanceof ItemSpade) {
            return EquipmentType.SHOVELS;
        }
        // Hoes are farming tools, a hoe with a damage bonus is still not a weapon.
        if (item instanceof ItemHoe) {
            return null;
        }
        Set<String> toolClasses = item.getToolClasses(new ItemStack(item));
        if (toolClasses != null && !toolClasses.isEmpty()) {
            if (toolClasses.contains("sword")) {
                return EquipmentType.SWORDS;
            }
            if (toolClasses.contains("axe")) {
                return EquipmentType.AXES;
            }
            if (toolClasses.contains("pickaxe")) {
                return EquipmentType.PICKAXES;
            }
            if (toolClasses.contains("shovel") || toolClasses.contains("spade")) {
                return EquipmentType.SHOVELS;
            }
            // Any other tool class (hoe, wrench, saw, ...) is a working tool, not a weapon.
            return null;
        }
        return hasAttackDamage(item) ? EquipmentType.OTHER_WEAPONS : null;
    }

    private static EquipmentType armorType(EntityEquipmentSlot slot) {
        if (slot == EntityEquipmentSlot.HEAD) {
            return EquipmentType.HELMETS;
        }
        if (slot == EntityEquipmentSlot.CHEST) {
            return EquipmentType.CHESTPLATES;
        }
        if (slot == EntityEquipmentSlot.LEGS) {
            return EquipmentType.LEGGINGS;
        }
        if (slot == EntityEquipmentSlot.FEET) {
            return EquipmentType.BOOTS;
        }
        return null;
    }

    private static boolean hasAttackDamage(Item item) {
        return new ItemStack(item).getAttributeModifiers(EntityEquipmentSlot.MAINHAND)
                .containsKey(SharedMonsterAttributes.ATTACK_DAMAGE.getName());
    }

    /**
     * Order in which an engineer tries the weapon sections: a tool first, so the engineers of a
     * material set carry the pickaxe, axe or shovel of that set instead of its sword. Engineers
     * never take a sword or another weapon.
     */
    private static final EquipmentType[] ENGINEER_WEAPONS = {
            EquipmentType.PICKAXES, EquipmentType.AXES, EquipmentType.SHOVELS
    };
    /**
     * Order in which a plain attacker tries the weapon sections: a sword first, then any other
     * weapon of the pool (a gun of the NTM compat is rolled separately, before the pool).
     */
    private static final EquipmentType[] ATTACKER_WEAPONS = {
            EquipmentType.SWORDS, EquipmentType.OTHER_WEAPONS
    };

    /**
     * Splits a list entry, so a single line may contain several comma separated ids. Public, so the
     * compat modules can read their own id lists with the same rules.
     */
    public static List<String> split(String value) {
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
     * Parses {@code modid:item} or {@code modid:item:meta} into a stack.
     *
     * @return {@code null} when the entry is malformed or the item does not exist, the caller
     *         warns about it instead of failing the mod
     */
    public static ItemStack parseStack(String id) {
        String[] parts = id.split(":");
        if (parts.length < 1 || parts.length > 3) {
            return null;
        }
        String namespace = ((parts.length == 1) ? "minecraft" : parts[0]).trim();
        String path = ((parts.length == 1) ? parts[0] : parts[1]).trim();
        int meta = 0;
        if (parts.length == 3) {
            try {
                meta = Integer.parseInt(parts[2].trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (namespace.isEmpty() || path.isEmpty() || meta < 0 || meta > 32767) {
            return null;
        }
        ResourceLocation name;
        try {
            name = new ResourceLocation(namespace, path);
        } catch (RuntimeException e) {
            return null;
        }
        Item item = ForgeRegistries.ITEMS.getValue(name);
        if (item == null || item == Items.AIR) {
            return null;
        }
        return new ItemStack(item, 1, meta);
    }

    /** Resolves a configured id list into normalized ids ({@code registry:name[:meta]}). */
    private static Set<String> parseIds(String[] values, String key) {
        Set<String> ids = new HashSet<>();
        List<String> missing = new ArrayList<>();
        for (String value : values) {
            for (String token : split(value)) {
                ItemStack stack = parseStack(token);
                if (stack == null) {
                    missing.add(token);
                } else {
                    ids.add(idOf(stack));
                }
            }
        }
        if (!missing.isEmpty()) {
            MonsterMilitiaMod.LOGGER.warn("Monster Militia config '{}': ignoring {} unknown "
                            + "entr{}: {}", key, missing.size(),
                    missing.size() == 1 ? "y" : "ies", missing);
        }
        return ids;
    }

    private static String idOf(ItemStack stack) {
        ResourceLocation name = stack.getItem().getRegistryName();
        String id = (name == null) ? "minecraft:air" : name.toString();
        return (stack.getMetadata() == 0) ? id : id + ":" + stack.getMetadata();
    }

    private static boolean isAllowed(ItemStack stack, Set<String> whitelist,
            Set<String> blacklist) {
        String id = idOf(stack);
        if (blacklist.contains(id)) {
            return false;
        }
        return whitelist.isEmpty() || whitelist.contains(id);
    }

    /** Groups the pool by material, only groups with at least two sections become a set. */
    private static void buildSets() {
        sets.clear();
        Map<String, Map<EquipmentType, List<ItemStack>>> grouped = new HashMap<>();
        for (EquipmentType type : EquipmentType.values()) {
            if (type == EquipmentType.NTM_GUNS || type == EquipmentType.NTM_GRENADES) {
                // Compat gear never joins a material set: a gun is not the sword of a material.
                continue;
            }
            List<ItemStack> pool = pools.get(type);
            if (pool == null) {
                continue;
            }
            for (ItemStack stack : pool) {
                String key = setKey(stack);
                if (key == null) {
                    continue;
                }
                Map<EquipmentType, List<ItemStack>> group = grouped.get(key);
                if (group == null) {
                    group = new EnumMap<>(EquipmentType.class);
                    grouped.put(key, group);
                }
                List<ItemStack> list = group.get(type);
                if (list == null) {
                    list = new ArrayList<>();
                    group.put(type, list);
                }
                list.add(stack);
            }
        }
        for (Map.Entry<String, Map<EquipmentType, List<ItemStack>>> entry : grouped.entrySet()) {
            if (entry.getValue().size() >= 2) {
                sets.put(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * Collects the items of every section into one set, so the pickup mechanic can skip a dropped
     * stack with a single lookup before the (meta aware) section check runs.
     */
    private static void buildPoolItems() {
        Set<Item> items = new HashSet<>();
        for (EquipmentType type : EquipmentType.values()) {
            List<ItemStack> pool = pools.get(type);
            if (pool == null) {
                continue;
            }
            for (int i = 0, size = pool.size(); i < size; i++) {
                ItemStack stack = pool.get(i);
                if (!stack.isEmpty() && stack.getItem() != null) {
                    items.add(stack.getItem());
                }
            }
        }
        poolItems = items;
    }

    /** @return whether the item is part of the pool of any section at all */
    public static boolean isPoolItem(ItemStack stack) {
        return stack != null && !stack.isEmpty() && poolItems.contains(stack.getItem());
    }

    /**
     * @return the material a registry name is built around ({@code minecraft:iron_sword} becomes
     *         {@code minecraft:iron}), or {@code null} when the name does not contain a tool or
     *         armor token and the item therefore cannot join a set
     */
    private static String setKey(ItemStack stack) {
        ResourceLocation name = stack.getItem().getRegistryName();
        if (name == null) {
            return null;
        }
        String path = name.getPath();
        String material = stripTypeTokens(path);
        if (material.isEmpty() || material.equals(path)) {
            return null;
        }
        return name.getNamespace() + ":" + material;
    }

    private static String stripTypeTokens(String path) {
        String key = path;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String token : TYPE_TOKENS) {
                for (String separator : SEPARATORS) {
                    String suffix = separator + token;
                    if (key.length() > suffix.length() && key.endsWith(suffix)) {
                        key = key.substring(0, key.length() - suffix.length());
                        changed = true;
                    }
                    String prefix = token + separator;
                    if (key.length() > prefix.length() && key.startsWith(prefix)) {
                        key = key.substring(prefix.length());
                        changed = true;
                    }
                }
            }
        }
        return key;
    }

    /**
     * Picks a material set for one mob.
     *
     * <p>Sets that contain a weapon the mob can actually use are preferred, so an engineer gets a
     * pickaxe, axe or shovel and armor of the same material instead of a sword and leather boots. Sets
     * with armor only are used when no weapon set exists at all.</p>
     *
     * @return the set key, {@code null} when the pool has no usable set
     */
    public static String pickSet(Random rand, boolean engineer) {
        if (sets.isEmpty()) {
            return null;
        }
        EquipmentType[] weapons = weaponOrder(engineer);
        List<String> candidates = new ArrayList<>();
        for (Map.Entry<String, Map<EquipmentType, List<ItemStack>>> entry : sets.entrySet()) {
            if (containsAny(entry.getValue(), weapons)) {
                candidates.add(entry.getKey());
            }
        }
        if (candidates.isEmpty()) {
            for (Map.Entry<String, Map<EquipmentType, List<ItemStack>>> entry : sets.entrySet()) {
                if (containsArmor(entry.getValue())) {
                    candidates.add(entry.getKey());
                }
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.get(rand.nextInt(candidates.size()));
    }

    /**
     * Picks a weapon for a mob, honoring its role: an engineer takes a pickaxe, axe or shovel, every
     * other attacker a sword or another weapon of the pool. Inside that order every section is the
     * fallback of the previous one, so an engineer of a modpack without pickaxes still carries an axe
     * or a shovel instead of hunting empty handed.
     *
     * @return a new stack, {@link ItemStack#EMPTY} when the pool has no weapon
     */
    public static ItemStack pickWeapon(boolean engineer, Random rand, String setKey) {
        for (EquipmentType type : weaponOrder(engineer)) {
            ItemStack stack = pick(type, rand, setKey);
            if (!stack.isEmpty()) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * @return a shield from {@code shields}, a vanilla shield when the section does not exist yet,
     *         {@link ItemStack#EMPTY} when the section was emptied on purpose
     */
    public static ItemStack pickShield(Random rand) {
        return pickOrFallback(EquipmentType.SHIELDS, rand, new ItemStack(Items.SHIELD));
    }

    /** @see #pickShield(Random) */
    public static ItemStack pickPearl(Random rand) {
        return pickOrFallback(EquipmentType.PEARLS, rand, new ItemStack(Items.ENDER_PEARL));
    }

    /** @see #pickShield(Random) */
    public static ItemStack pickExplosive(Random rand) {
        return pickOrFallback(EquipmentType.EXPLOSIVES, rand, new ItemStack(Blocks.TNT));
    }

    /**
     * @return a bucket whose fluid is listed in {@code hazard_fluids}, a lava bucket when the
     *         section does not exist yet (and lava is a hazardous fluid), {@link ItemStack#EMPTY}
     *         when the section was emptied on purpose or holds no hazardous fluid
     */
    public static ItemStack pickHazardBucket(Random rand) {
        List<ItemStack> candidates = hazardousBuckets();
        if (!candidates.isEmpty()) {
            return candidates.get(rand.nextInt(candidates.size())).copy();
        }
        if (present.contains(EquipmentType.HAZARD_BUCKETS)) {
            // The section exists: every bucket in it was filtered out, nothing to hand out.
            return ItemStack.EMPTY;
        }
        return MonsterMilitiaMod.HazardFluids.contains(FluidRegistry.LAVA)
                ? new ItemStack(Items.LAVA_BUCKET) : ItemStack.EMPTY;
    }

    /**
     * The pool contains every bucket of the game (water, milk, empty), but only a bucket of a fluid
     * the owner declared hazardous is a weapon, so the entries are filtered by
     * {@code hazard_fluids} when a bucket is rolled.
     */
    private static List<ItemStack> hazardousBuckets() {
        List<ItemStack> pool = pools.get(EquipmentType.HAZARD_BUCKETS);
        if (pool == null || pool.isEmpty()) {
            return Collections.emptyList();
        }
        List<ItemStack> result = new ArrayList<>();
        for (int i = 0, size = pool.size(); i < size; i++) {
            ItemStack stack = pool.get(i);
            if (isHazardBucket(stack)) {
                result.add(stack);
            }
        }
        return result;
    }

    /** @return whether the stack is a bucket of a fluid listed in {@code hazard_fluids} */
    public static boolean isHazardBucket(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        FluidStack contained = FluidUtil.getFluidContained(stack);
        return contained != null && contained.getFluid() != null
                && MonsterMilitiaMod.HazardFluids.contains(contained.getFluid());
    }

    /** @return whether the stack is a pearl of the {@code pearls} section (or a vanilla pearl) */
    public static boolean isPearl(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        return stack.getItem() instanceof ItemEnderPearl
                || inPool(EquipmentType.PEARLS, stack);
    }

    /** @return whether the stack is an explosive of the {@code explosives} section (or TNT) */
    public static boolean isExplosive(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        Item item = stack.getItem();
        return (item instanceof ItemBlock && Block.getBlockFromItem(item) instanceof BlockTNT)
                || inPool(EquipmentType.EXPLOSIVES, stack);
    }

    /**
     * Finds the slot a dropped item belongs into for a mob of that role.
     *
     * <p>The rules are those of the equipment roll in {@link MilitiaEquipment}: armor goes into its
     * armor slot, an engineer uses a tool (or, with {@code equipment_engineer_gun}, a gun) in the
     * main hand and never touches its off hand, because that hand carries the bridge block. Every
     * other attacker uses a weapon or a gun in the main hand and only carries in the off hand what
     * one of its attacks really uses - a hazardous bucket, an ender pearl, a grenade, thrown TNT or
     * a shield, in the order the roll uses them. An item of a section whose attack is switched off
     * is dead weight in the hand of a mob and is therefore not picked up.</p>
     *
     * @param engineer whether the mob is an engineer
     * @param stack    the dropped stack
     * @return the slot to equip it into, {@code null} when the item does not fit the role
     */
    public static EntityEquipmentSlot pickupSlot(boolean engineer, ItemStack stack) {
        if (!isPoolItem(stack)) {
            return null;
        }
        for (EquipmentType type : EquipmentType.values()) {
            EntityEquipmentSlot armor = type.getArmorSlot();
            if (armor != null && inPool(type, stack)) {
                return armor;
            }
        }
        if (engineer) {
            for (EquipmentType type : ENGINEER_WEAPONS) {
                if (inPool(type, stack)) {
                    return EntityEquipmentSlot.MAINHAND;
                }
            }
            if (MonsterMilitiaConfig.equipmentEngineerGun && NtmCompat.isEnabled()
                    && inPool(EquipmentType.NTM_GUNS, stack)) {
                return EntityEquipmentSlot.MAINHAND;
            }
            return null;
        }
        if (NtmCompat.isEnabled() && inPool(EquipmentType.NTM_GUNS, stack)) {
            return EntityEquipmentSlot.MAINHAND;
        }
        for (EquipmentType type : ATTACKER_WEAPONS) {
            if (inPool(type, stack)) {
                return EntityEquipmentSlot.MAINHAND;
            }
        }
        if (MonsterMilitiaConfig.hazardBucketAttack && isHazardBucket(stack)
                && inPool(EquipmentType.HAZARD_BUCKETS, stack)) {
            return EntityEquipmentSlot.OFFHAND;
        }
        if (MonsterMilitiaConfig.enderPearlAttack && inPool(EquipmentType.PEARLS, stack)) {
            return EntityEquipmentSlot.OFFHAND;
        }
        if (NtmCompat.isEnabled() && inPool(EquipmentType.NTM_GRENADES, stack)) {
            return EntityEquipmentSlot.OFFHAND;
        }
        if (MonsterMilitiaConfig.thrownTntAttack && inPool(EquipmentType.EXPLOSIVES, stack)) {
            return EntityEquipmentSlot.OFFHAND;
        }
        if (MonsterMilitiaConfig.shieldBlock && inPool(EquipmentType.SHIELDS, stack)) {
            return EntityEquipmentSlot.OFFHAND;
        }
        return null;
    }

    private static ItemStack pickOrFallback(EquipmentType type, Random rand, ItemStack fallback) {
        List<ItemStack> pool = pools.get(type);
        if (pool != null && !pool.isEmpty()) {
            return pick(type, rand, null);
        }
        if (present.contains(type)) {
            // The section exists and is empty: the server owner disabled this kind of equipment.
            return ItemStack.EMPTY;
        }
        return fallback.copy();
    }

    /** @return whether the stack is an entry of the configured pool of that section */
    private static boolean inPool(EquipmentType type, ItemStack stack) {
        List<ItemStack> pool = pools.get(type);
        if (pool == null) {
            return false;
        }
        for (int i = 0, size = pool.size(); i < size; i++) {
            if (ItemStack.areItemsEqual(pool.get(i), stack)) {
                return true;
            }
        }
        return false;
    }

    /** @return a new armor stack for the slot, {@link ItemStack#EMPTY} when the pool has none */
    public static ItemStack pickArmor(EntityEquipmentSlot slot, Random rand, String setKey) {
        EquipmentType type = armorType(slot);
        if (type == null) {
            return ItemStack.EMPTY;
        }
        return pick(type, rand, setKey);
    }

    private static ItemStack pick(EquipmentType type, Random rand, String setKey) {
        List<ItemStack> pool = null;
        if (setKey != null) {
            Map<EquipmentType, List<ItemStack>> group = sets.get(setKey);
            if (group != null) {
                pool = group.get(type);
            }
        }
        if (pool == null || pool.isEmpty()) {
            pool = pools.get(type);
        }
        if (pool == null || pool.isEmpty()) {
            return ItemStack.EMPTY;
        }
        return pool.get(rand.nextInt(pool.size())).copy();
    }

    private static EquipmentType[] weaponOrder(boolean engineer) {
        return engineer ? ENGINEER_WEAPONS : ATTACKER_WEAPONS;
    }

    private static boolean containsAny(Map<EquipmentType, List<ItemStack>> group,
            EquipmentType[] types) {
        for (EquipmentType type : types) {
            List<ItemStack> list = group.get(type);
            if (list != null && !list.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsArmor(Map<EquipmentType, List<ItemStack>> group) {
        for (EquipmentType type : EquipmentType.values()) {
            if (type.getArmorSlot() != null && group.containsKey(type)) {
                return true;
            }
        }
        return false;
    }
}
