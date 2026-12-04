package com.gaia3d.command;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum TilingSchema {
    // 2 x 1 root tiles in longitude and latitude (EPSG:4326)
    GEODETIC("geodetic"),
    // 1 root tile in Web Mercator (EPSG:3857), up to the latitude 85.05
    MERCATOR("mercator");

    private final String argumentName;

    public static TilingSchema fromString(String text) {
        for (TilingSchema schema : TilingSchema.values()) {
            if (schema.argumentName.equalsIgnoreCase(text)) {
                return schema;
            }
        }
        return GEODETIC;
    }

    /**
     * The tiling scheme of the command line option. Unlike {@link #fromString(String)}, an unknown value is rejected, so a
     * typo does not silently write geodetic tiles.
     */
    public static TilingSchema fromArgument(String text) {
        for (TilingSchema schema : TilingSchema.values()) {
            if (schema.argumentName.equalsIgnoreCase(text)) {
                return schema;
            }
        }
        throw new IllegalArgumentException("Unknown tiling scheme: " + text + " (options: geodetic, mercator)");
    }
}
