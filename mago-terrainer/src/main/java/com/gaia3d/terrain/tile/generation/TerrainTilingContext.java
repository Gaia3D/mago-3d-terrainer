package com.gaia3d.terrain.tile.generation;

import com.gaia3d.terrain.util.GeographicTerrainTileUtils;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class TerrainTilingContext {
    private final int rasterTileSize = 256;
    private boolean originIsLeftUp = false;

    public boolean originIsLeftUp() {
        return originIsLeftUp;
    }

    /** "CRS84" or "WEB_MERCATOR", from the tiling scheme of the options. */
    public String getImageryType() {
        return GeographicTerrainTileUtils.isMercator() ? "WEB_MERCATOR" : "CRS84";
    }
}
