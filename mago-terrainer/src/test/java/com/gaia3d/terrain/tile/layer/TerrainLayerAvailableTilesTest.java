package com.gaia3d.terrain.tile.layer;

import com.gaia3d.terrain.tile.core.TileRange;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@Tag("default")
class TerrainLayerAvailableTilesTest {

    private static void tile(Path tileset, int depth, int x, int y) throws IOException {
        Path file = tileset.resolve(depth + "/" + x + "/" + y + ".terrain");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[]{0});
    }

    private static TerrainLayer layer() {
        TerrainLayer terrainLayer = new TerrainLayer();
        terrainLayer.setDefault();
        terrainLayer.setBounds(new double[]{-180.0, -90.0, 180.0, 90.0});
        return terrainLayer;
    }

    @Test
    void aFolderWithoutTilesIsRejectedWithAMessage(@TempDir Path folder) throws IOException {
        // e.g. the GeoTIFF folder given as the input of --json
        Files.write(folder.resolve("dem.tif"), new byte[]{0});
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> layer().generateAvailableTiles(folder.toString()));
        assertTrue(exception.getMessage().contains("No terrain tiles"), exception.getMessage());
    }

    @Test
    void aMissingFolderIsRejected(@TempDir Path folder) {
        assertThrows(IllegalArgumentException.class,
                () -> layer().generateAvailableTiles(folder.resolve("missing").toString()));
    }

    @Test
    void theDepthFoldersWithoutTilesAreSkipped(@TempDir Path tileset) throws IOException {
        tile(tileset, 0, 0, 0);
        tile(tileset, 0, 1, 0);
        // an interrupted run: the folders of depth 1 exist, but no tile is written yet
        Files.createDirectories(tileset.resolve("1/2"));

        TerrainLayer terrainLayer = layer();
        terrainLayer.generateAvailableTiles(tileset.toString());

        assertEquals(1, terrainLayer.getAvailable().size());
        TileRange range = terrainLayer.getAvailable().get(0);
        assertEquals(0, range.getTileDepth());
        assertEquals(0, range.getMinTileX());
        assertEquals(1, range.getMaxTileX());
        assertEquals(0, range.getMinTileY());
        assertEquals(0, range.getMaxTileY());
    }

    @Test
    void theBoundsAreTheExtentOfTheDeepestTiles(@TempDir Path tileset) throws IOException {
        tile(tileset, 0, 1, 0);
        // depth 2: 45° tiles, x 5..6 = 45°..135°, y 2 = 0°..45° (TMS, from the south)
        tile(tileset, 2, 5, 2);
        tile(tileset, 2, 6, 2);

        TerrainLayer terrainLayer = layer();
        terrainLayer.generateAvailableTiles(tileset.toString());

        assertArrayEquals(new double[]{45.0, 0.0, 135.0, 45.0}, terrainLayer.getBounds(), 1.0e-9);
    }
}
