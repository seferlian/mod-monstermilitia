package com.monstermilitia;

/**
 * Value of the {@code equipment_pickup} option.
 *
 * <p>Picking up dropped gear is gated on its own, separately from the equipment roll: an attacker
 * that walks over an item of {@code monstermilitia_equipment.cfg} only equips it when the
 * configured mode allows it. {@link #ALWAYS} ignores the schedule entirely (only {@code enable_mod}
 * has to be on), {@link #ACTIVE} follows the same switch as the rest of the militia
 * ({@code active_days}, {@code active_time}, {@code active_dimID}, {@code passive_days}) and
 * {@link #NEVER} turns the mechanic off. Unknown values fall back to {@link #NEVER}, the same way
 * {@link MonsterMilitiaConfigEnum#fromString(String, String)} handles the militia modes.</p>
 */
public enum EquipmentPickupMode {
    ALWAYS,
    ACTIVE,
    NEVER;

    /**
     * @param active whether the militia is active in that world right now
     * @return whether a mob may pick up a dropped item
     */
    public boolean isAllowed(boolean active) {
        return this == ALWAYS || (this == ACTIVE && active);
    }

    /**
     * Case-insensitive lookup used for the {@code equipment_pickup} config value.
     *
     * @param key   config key, only used for the warning message
     * @param value raw value from the config file
     * @return the matching mode, {@link #NEVER} for an unknown value (with a warning)
     */
    public static EquipmentPickupMode fromString(String key, String value) {
        if (value != null) {
            String trimmed = value.trim();
            for (EquipmentPickupMode mode : values()) {
                if (mode.name().equalsIgnoreCase(trimmed)) {
                    return mode;
                }
            }
            MonsterMilitiaMod.LOGGER.warn("Monster Militia config '{}': unknown value '{}', expected "
                    + "ALWAYS, ACTIVE or NEVER - treating it as NEVER.", key, value);
        }
        return NEVER;
    }
}
