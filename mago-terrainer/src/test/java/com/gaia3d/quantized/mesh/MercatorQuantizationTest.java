package com.gaia3d.quantized.mesh;

import com.gaia3d.command.GlobalOptions;
import com.gaia3d.command.TilingSchema;
import com.gaia3d.terrain.util.GeographicTerrainTileUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MercatorQuantizationTest {

    @AfterEach
    void resetOptions() {
        GlobalOptions.recreateInstance();
    }

    @Test
    @Tag("default")
    void vIsLinearInTheLatitudeWithExactEdges() {
        GlobalOptions.recreateInstance();
        GlobalOptions.getInstance().setTilingSchema(TilingSchema.MERCATOR);

        // a high latitude tile, where the mercator angle and the latitude differ the most
        double minMeshY = 150.0;
        double maxMeshY = 165.0;
        double minLat = GeographicTerrainTileUtils.meshYToLatitude(minMeshY);
        double maxLat = GeographicTerrainTileUtils.meshYToLatitude(maxMeshY);
        double latRange = maxLat - minLat;

        assertEquals(0, QuantizedMeshManager.quantizeMercatorV(minMeshY, minMeshY, maxMeshY, minLat, latRange));
        assertEquals(32767, QuantizedMeshManager.quantizeMercatorV(maxMeshY, minMeshY, maxMeshY, minLat, latRange));

        // the middle latitude is in the middle of v, not the middle mercator angle
        double midLatMeshY = GeographicTerrainTileUtils.latitudeToMeshY((minLat + maxLat) / 2.0);
        assertEquals(16384, QuantizedMeshManager.quantizeMercatorV(midLatMeshY, minMeshY, maxMeshY, minLat, latRange), 1);
        assertNotEquals(16384, QuantizedMeshManager.quantizeMercatorV((minMeshY + maxMeshY) / 2.0, minMeshY, maxMeshY, minLat, latRange), 100);

        // an interior vertex very close to an edge stays off the edge
        assertEquals(32766, QuantizedMeshManager.quantizeMercatorV(maxMeshY - 1e-9, minMeshY, maxMeshY, minLat, latRange));
        assertEquals(1, QuantizedMeshManager.quantizeMercatorV(minMeshY + 1e-9, minMeshY, maxMeshY, minLat, latRange));
    }
}
