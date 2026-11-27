package com.monstermilitia;

/**
 * Value of the {@code militia_overworld} / {@code militia_underground} options.
 *
 * <p>The old {@code FULLMOON} mode was removed: it duplicated {@code active_days}, which already
 * selects the moon phases the militia is active on ({@code 0} is the full moon). Old config files
 * are migrated by {@link #fromString(String, String)}: {@code FULLMOON} is read as {@link #ALWAYS}
 * with a warning instead of silently turning the militia off.</p>
 */
public enum MonsterMilitiaConfigEnum {
    ALWAYS(true),
    NEVER(false);

    /** Whether the militia layer is active. */
    public final boolean active;

    MonsterMilitiaConfigEnum(boolean active) {
        this.active = active;
    }

    public boolean isMilitia() {
        return this.active;
    }

    /**
     * Case-insensitive lookup used for the {@code militia_overworld}/{@code militia_underground}
     * config values.
     *
     * @param key   config key, only used for the warning message
     * @param value raw value from the config file
     * @return the matching mode; {@code FULLMOON} is treated as {@link #ALWAYS} for compatibility,
     *         unknown values fall back to {@link #NEVER} (both with a warning)
     */
    public static MonsterMilitiaConfigEnum fromString(String key, String value) {
        if (value != null) {
            String trimmed = value.trim();
            for (MonsterMilitiaConfigEnum mode : values()) {
                if (mode.name().equalsIgnoreCase(trimmed)) {
                    return mode;
                }
            }
            if ("FULLMOON".equalsIgnoreCase(trimmed)) {
                MonsterMilitiaMod.LOGGER.warn("Monster Militia config '{}': FULLMOON was removed "
                        + "because it duplicated active_days; moon phases belong there (0 = full moon). "
                        + "Treating the value as ALWAYS.", key);
                return ALWAYS;
            }
            MonsterMilitiaMod.LOGGER.warn("Monster Militia config '{}': unknown value '{}', expected "
                    + "ALWAYS or NEVER - treating it as NEVER.", key, value);
        }
        return NEVER;
    }
}
