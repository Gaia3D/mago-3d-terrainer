package com.gaia3d.terrain.util;

import com.gaia3d.command.GlobalOptions;
import com.gaia3d.command.TilingSchema;
import com.gaia3d.terrain.structure.GeographicExtension;
import com.gaia3d.terrain.tile.core.TileIndices;
import com.gaia3d.terrain.tile.core.TileRange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MercatorTilingSchemeTest {
    private static final double EPSILON = 1e-10;

    @AfterEach
    void resetOptions() {
        GlobalOptions.recreateInstance();
    }

    private static void useScheme(TilingSchema schema) {
        GlobalOptions.recreateInstance();
        GlobalOptions.getInstance().setTilingSchema(schema);
    }

    private static GeographicExtension tileRectangle(int L, int X, int Y) {
        return GeographicTerrainTileUtils.toGeographicExtension(
                GeographicTerrainTileUtils.getGeographicExtentOfTileLXY(L, X, Y, null, "CRS84", false));
    }

    // the latitude of a Web Mercator y as CesiumJS computes it (WebMercatorProjection.mercatorAngleToGeodeticLatitude)
    private static double cesiumLatitude(double mercatorAngle) {
        return Math.toDegrees(Math.PI / 2.0 - 2.0 * Math.atan(Math.exp(-mercatorAngle)));
    }

    @Test
    @Tag("default")
    void rootTileCoversTheWorldUpTo85Degrees() {
        useScheme(TilingSchema.MERCATOR);
        assertEquals(1, GeographicTerrainTileUtils.getTileCountX(0));
        assertEquals(1, GeographicTerrainTileUtils.getTileCountY(0));

        GeographicExtension root = tileRectangle(0, 0, 0);
        assertEquals(-180.0, root.getMinLongitudeDeg(), EPSILON);
        assertEquals(180.0, root.getMaxLongitudeDeg(), EPSILON);
        assertEquals(-GeographicTerrainTileUtils.WEB_MERCATOR_MAX_LATITUDE_DEG, root.getMinLatitudeDeg(), EPSILON);
        assertEquals(GeographicTerrainTileUtils.WEB_MERCATOR_MAX_LATITUDE_DEG, root.getMaxLatitudeDeg(), EPSILON);
    }

    @Test
    @Tag("default")
    void tileRectanglesMatchCesiumWebMercatorTilingScheme() {
        useScheme(TilingSchema.MERCATOR);
        for (int L = 1; L <= 12; L += 3) {
            int n = 1 << L;
            for (int Y = 0; Y < n; Y += Math.max(1, n / 7)) {
                int X = (Y * 5) % n;
                GeographicExtension rectangle = tileRectangle(L, X, Y);
                // TMS: Y from the south
                double south = cesiumLatitude(-Math.PI + 2.0 * Math.PI * Y / n);
                double north = cesiumLatitude(-Math.PI + 2.0 * Math.PI * (Y + 1) / n);
                assertEquals(-180.0 + 360.0 * X / n, rectangle.getMinLongitudeDeg(), EPSILON);
                assertEquals(-180.0 + 360.0 * (X + 1) / n, rectangle.getMaxLongitudeDeg(), EPSILON);
                assertEquals(south, rectangle.getMinLatitudeDeg(), EPSILON, "south of " + L + "/" + X + "/" + Y);
                assertEquals(north, rectangle.getMaxLatitudeDeg(), EPSILON, "north of " + L + "/" + X + "/" + Y);
            }
        }
    }

    @Test
    @Tag("default")
    void childrenSplitTheParentAtTheMercatorMiddle() {
        useScheme(TilingSchema.MERCATOR);
        // in mesh coordinates the tiles are squares, so the children split the parent in the middle like the geodetic tiles
        GeographicExtension parent = GeographicTerrainTileUtils.getGeographicExtentOfTileLXY(5, 9, 21, null, "CRS84", false);
        TileIndices child = new TileIndices(9, 21, 5).getChildLeftDownTileIndices(false);
        GeographicExtension childExtension = GeographicTerrainTileUtils.getGeographicExtentOfTileLXY(child.getL(), child.getX(), child.getY(), null, "CRS84", false);
        assertEquals(parent.getMinLatitudeDeg(), childExtension.getMinLatitudeDeg(), EPSILON);
        assertEquals(parent.getMidLatitudeDeg(), childExtension.getMaxLatitudeDeg(), EPSILON);
        assertEquals(parent.getMidLongitudeDeg(), childExtension.getMaxLongitudeDeg(), EPSILON);
    }

    @Test
    @Tag("default")
    void latitudeAndMeshYRoundTrip() {
        useScheme(TilingSchema.MERCATOR);
        for (double lat = -85.0; lat <= 85.0; lat += 0.5) {
            assertEquals(lat, GeographicTerrainTileUtils.meshYToLatitude(GeographicTerrainTileUtils.latitudeToMeshY(lat)), 1e-9);
        }
        assertEquals(0.0, GeographicTerrainTileUtils.latitudeToMeshY(0.0), EPSILON);
        assertEquals(180.0, GeographicTerrainTileUtils.latitudeToMeshY(GeographicTerrainTileUtils.WEB_MERCATOR_MAX_LATITUDE_DEG), 1e-9);
        // beyond 85.05 the latitudes are clamped to the edge of the root tile
        assertEquals(180.0, GeographicTerrainTileUtils.latitudeToMeshY(90.0), 1e-9);
        assertEquals(-180.0, GeographicTerrainTileUtils.latitudeToMeshY(-89.0), 1e-9);
    }

    @Test
    @Tag("default")
    void tileOfAPointMatchesTheSlippyMapFormula() {
        useScheme(TilingSchema.MERCATOR);
        double lon = 126.978;
        double lat = 37.5665;
        for (int L = 0; L <= 18; L++) {
            int n = 1 << L;
            // the usual XYZ formula (Y from the north), converted to TMS
            int expectedX = (int) Math.floor((lon + 180.0) / 360.0 * n);
            double latRad = Math.toRadians(lat);
            int xyzY = (int) Math.floor((1.0 - Math.log(Math.tan(latRad) + 1.0 / Math.cos(latRad)) / Math.PI) / 2.0 * n);
            int expectedY = n - 1 - xyzY;

            TileIndices tile = GeographicTerrainTileUtils.selectTileIndices(L, lon, GeographicTerrainTileUtils.latitudeToMeshY(lat), null, false);
            assertEquals(expectedX, tile.getX(), "X at depth " + L);
            assertEquals(expectedY, tile.getY(), "Y at depth " + L);
            assertTrue(tile.isValid());
        }
    }

    @Test
    @Tag("default")
    void tileRangeOfAGeographicRectangle() {
        useScheme(TilingSchema.MERCATOR);
        TileRange range = new TileRange();
        // the whole world at depth 3: 8 x 8 tiles
        GeographicTerrainTileUtils.selectTileIndicesArray(3, -180.0, 180.0, -90.0, 90.0, range, false);
        assertEquals(0, range.getMinTileX());
        assertEquals(7, range.getMaxTileX());
        assertEquals(0, range.getMinTileY());
        assertEquals(7, range.getMaxTileY());

        // the northern hemisphere is the upper half (TMS)
        GeographicTerrainTileUtils.selectTileIndicesArray(3, -180.0, 180.0, 1.0, 80.0, range, false);
        assertEquals(4, range.getMinTileY());
        assertEquals(7, range.getMaxTileY());

        // the expanded range stays inside the 8 x 8 tiles
        TileRange expanded = range.expand(100);
        assertEquals(7, expanded.getMaxTileX());
        assertEquals(7, expanded.getMaxTileY());
    }

    @Test
    @Tag("default")
    void geodeticSchemeIsUnchanged() {
        useScheme(TilingSchema.GEODETIC);
        assertEquals(2, GeographicTerrainTileUtils.getTileCountX(0));
        assertEquals(37.5, GeographicTerrainTileUtils.latitudeToMeshY(37.5));
        GeographicExtension tile = tileRectangle(3, 11, 5);
        assertEquals(22.5 * 11 - 180.0, tile.getMinLongitudeDeg());
        assertEquals(-90.0 + 22.5 * 5, tile.getMinLatitudeDeg());
        assertEquals(-90.0 + 22.5 * 6, tile.getMaxLatitudeDeg());
        assertFalse(GeographicTerrainTileUtils.isValidTileIndices(3, 16, 0));
        assertTrue(GeographicTerrainTileUtils.isValidTileIndices(3, 15, 7));
    }
}
