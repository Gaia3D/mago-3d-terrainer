package com.gaia3d.terrain.util;

import com.gaia3d.command.GlobalOptions;
import com.gaia3d.command.TilingSchema;
import com.gaia3d.terrain.structure.GeographicExtension;
import com.gaia3d.terrain.structure.TerrainMesh;
import com.gaia3d.terrain.structure.TerrainVertex;
import com.gaia3d.terrain.tile.core.TileIndices;
import com.gaia3d.terrain.tile.core.TileRange;
import com.gaia3d.util.CelestialBody;
import com.gaia3d.util.GlobeUtils;
import lombok.experimental.UtilityClass;
import org.joml.Vector3d;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The tiling scheme math. The mesh coordinates are (longitude, y, height) in degrees: y is the latitude for the geodetic
 * scheme, and the mercator angle (the Web Mercator y in degrees, -180..180 for the latitudes -85.05..85.05) for the
 * mercator scheme. Both schemes then have square tiles in the mesh coordinates, so the mesh refinement and the split into
 * the 4 children are the same. The tile rasters, the quantized meshes and the world coordinates convert y to the latitude.
 */
@UtilityClass
public class GeographicTerrainTileUtils {
    // the latitude of the mercator angle 180 degrees: atan(sinh(PI))
    public static final double WEB_MERCATOR_MAX_LATITUDE_DEG = 85.05112877980659;

    public static boolean isMercator() {
        return GlobalOptions.getInstance().getTilingSchema() == TilingSchema.MERCATOR;
    }

    /** The number of tiles in longitude at the depth: 2 root tiles for the geodetic scheme, 1 for the mercator scheme. */
    public static int getTileCountX(int depth) {
        return isMercator() ? 1 << depth : 1 << (depth + 1);
    }

    public static int getTileCountY(int depth) {
        return 1 << depth;
    }

    // the half range of the mesh y: 90 (latitude) or 180 (mercator angle)
    private static double getMeshYHalfRange() {
        return isMercator() ? 180.0 : 90.0;
    }

    /** The mesh y of a latitude (the latitudes beyond 85.05 are clamped for the mercator scheme). */
    public static double latitudeToMeshY(double latDeg) {
        if (!isMercator()) {
            return latDeg;
        }
        double clampedLatRad = Math.toRadians(Math.max(-WEB_MERCATOR_MAX_LATITUDE_DEG, Math.min(WEB_MERCATOR_MAX_LATITUDE_DEG, latDeg)));
        return Math.toDegrees(Math.log(Math.tan(Math.PI / 4.0 + clampedLatRad / 2.0)));
    }

    /** The latitude of a mesh y. */
    public static double meshYToLatitude(double meshY) {
        if (!isMercator()) {
            return meshY;
        }
        return Math.toDegrees(Math.atan(Math.sinh(Math.toRadians(meshY))));
    }

    /** The geographic (latitude) extension of an extension in mesh coordinates. */
    public static GeographicExtension toGeographicExtension(GeographicExtension meshExtension) {
        GeographicExtension result = new GeographicExtension();
        result.setDegrees(meshExtension.getMinLongitudeDeg(), meshYToLatitude(meshExtension.getMinLatitudeDeg()), meshExtension.getMinAltitude(),
                meshExtension.getMaxLongitudeDeg(), meshYToLatitude(meshExtension.getMaxLatitudeDeg()), meshExtension.getMaxAltitude());
        return result;
    }

    /** The extension in mesh coordinates of a geographic (latitude) extension. */
    public static GeographicExtension toMeshExtension(GeographicExtension geographicExtension) {
        GeographicExtension result = new GeographicExtension();
        result.setDegrees(geographicExtension.getMinLongitudeDeg(), latitudeToMeshY(geographicExtension.getMinLatitudeDeg()), geographicExtension.getMinAltitude(),
                geographicExtension.getMaxLongitudeDeg(), latitudeToMeshY(geographicExtension.getMaxLatitudeDeg()), geographicExtension.getMaxAltitude());
        return result;
    }

    /** The world (ECEF) coordinates of a position in mesh coordinates. */
    public static Vector3d meshToCartesian(Vector3d meshPosition, CelestialBody body) {
        double[] result = GlobeUtils.geographicToCartesian(meshPosition.x, meshYToLatitude(meshPosition.y), meshPosition.z, body);
        return new Vector3d(result[0], result[1], result[2]);
    }

    public static double getTileSizeInMetersByDepth(int depth) {
        double angDeg = GeographicTerrainTileUtils.selectTileAngleRangeByDepth(depth);
        double angRad = angDeg * Math.PI / 180.0;
        return angRad * GlobalOptions.getInstance().getCelestialBody().getEquatorialRadius();
    }

    public static int getMaxTileDepthByPixelSizeMeters(double pixelSizeMeters) {
        int depth = 0;
        double currTileSizeMeters = pixelSizeMeters * 256.0;
        while (true) {
            double tileSizeMeters = GeographicTerrainTileUtils.getTileSizeInMetersByDepth(depth);
            if (tileSizeMeters <= currTileSizeMeters) {
                depth++;
                break;
            }
            depth++;
            if (depth > 28) {
                depth = 28;
                break;
            }
        }
        return depth;
    }

    public static void clampVerticesInToTile(TerrainMesh mesh, TileIndices tileIndices, String imaginaryType, boolean originIsLeftUp) {
        // clamp the vertices in to the tile
        // Obtain the geographicExtension by tileIndices
        GeographicExtension geographicExtension = GeographicTerrainTileUtils.getGeographicExtentOfTileLXY(tileIndices.getL(), tileIndices.getX(), tileIndices.getY(), null, imaginaryType, originIsLeftUp);
        if (geographicExtension == null) {
            return;
        }
        double minLonDeg = geographicExtension.getMinLongitudeDeg();
        double maxLonDeg = geographicExtension.getMaxLongitudeDeg();
        double minLatDeg = geographicExtension.getMinLatitudeDeg();
        double maxLatDeg = geographicExtension.getMaxLatitudeDeg();

        // south vertices
        List<TerrainVertex> downVertices = mesh.getDownVerticesSortedLeftToRight();
        for (TerrainVertex vertex : downVertices) {
            double latDeg = vertex.getPosition().y;
            if (latDeg != minLatDeg) {
                vertex.getPosition().y = minLatDeg;
            }
        }

        // north vertices
        List<TerrainVertex> upVertices = mesh.getUpVerticesSortedRightToLeft();
        for (TerrainVertex vertex : upVertices) {
            double latDeg = vertex.getPosition().y;
            if (latDeg != maxLatDeg) {
                vertex.getPosition().y = maxLatDeg;
            }
        }

        // west vertices
        List<TerrainVertex> leftVertices = mesh.getLeftVerticesSortedUpToDown();
        for (TerrainVertex vertex : leftVertices) {
            double lonDeg = vertex.getPosition().x;
            if (lonDeg != minLonDeg) {
                vertex.getPosition().x = minLonDeg;
            }
        }

        // east vertices
        List<TerrainVertex> rightVertices = mesh.getRightVerticesSortedDownToUp();
        for (TerrainVertex vertex : rightVertices) {
            double lonDeg = vertex.getPosition().x;
            if (lonDeg != maxLonDeg) {
                vertex.getPosition().x = maxLonDeg;
            }
        }
    }

    public static double getMaxDiffBetweenGeoTiffSampleAndTrianglePlane(int depth) {
        double tileSize = GeographicTerrainTileUtils.getTileSizeInMetersByDepth(depth);
        double result;
        if (depth < 5) {
            result = tileSize * 0.01;
        } else if (depth <= 8) {
            result = tileSize * 0.015;
        } else if (depth == 9) {
            result = tileSize * 0.02;
        } else if (depth == 10) {
            result = tileSize * 0.03;
        } else if (depth == 11) {
            result = tileSize * 0.04;
        } else if (depth == 12) {
            result = tileSize * 0.05;
        } else if (depth == 13) {
            result = tileSize * 0.06;
        } else if (depth == 14) {
            result = tileSize * 0.06;
        } else if (depth == 15) {
            result = tileSize * 0.06;
        } else if (depth == 16) {
            result = tileSize * 0.065;
        } else if (depth == 17) {
            result = tileSize * 0.07;
        } else if (depth == 18) {
            result = tileSize * 0.07;
        } else {
            result = tileSize * 0.07;
        }
        return result / GlobalOptions.getInstance().getIntensity();
    }

    public static double selectTileAngleRangeByDepth(int depth) {
        // given tile depth, this function returns the angle range of the (square) tile in mesh coordinates
        if (depth < 0 || depth > 28) {
            return -1.0;
        }

        return 2.0 * getMeshYHalfRange() / Math.pow(2, depth);
    }

    public static int getRefinementIterations(int depth) {
        if (depth < 0 || depth > 28) {
            return 5;
        }

        if (depth < 6) {
            return 15;
        } else if (depth < 10) {
            return 15;
        } else if (depth < 20) {
            return 15;
        } else {
            return 15;
        }
    }


    public static TileIndices selectTileIndices_original(int depth, double longitude, double latitude, TileIndices resultTileIndices, boolean originIsLeftUp) {
        // Given a geographic point (longitude, latitude) & a depth, this function returns the tileIndices for the specific depth.**
        double angRange = GeographicTerrainTileUtils.selectTileAngleRangeByDepth(depth);

        if (resultTileIndices == null) {
            resultTileIndices = new TileIndices();
        }

        if (originIsLeftUp) {
            double xMin = -180.0;
            double yMin = 90.0;

            int xIndex = (int) Math.floor((longitude - xMin) / angRange);
            int yIndex = (int) Math.floor((yMin - latitude) / angRange);

            resultTileIndices.set(xIndex, yIndex, depth);
        } else {
            double xMin = -180.0;
            double yMin = -90.0;

            int xIndex = (int) Math.floor((longitude - xMin) / angRange);
            int yIndex = (int) Math.floor((latitude - yMin) / angRange);

            resultTileIndices.set(xIndex, yIndex, depth);
        }

        return resultTileIndices;
    }

    /**
     * The tile of a point in mesh coordinates (for the mercator scheme, meshY is the mercator angle, not the latitude).
     */
    public static TileIndices selectTileIndices(int depth, double longitude, double meshY, TileIndices out, boolean originIsLeftUp) {

        if (out == null) {
            out = new TileIndices();
        }

        int tilesX = getTileCountX(depth); // geodetic 2,4,8,... mercator 1,2,4,...
        int tilesY = getTileCountY(depth); // 1,2,4,...

        double yHalfRange = getMeshYHalfRange();
        double angRangeLon = 360.0 / tilesX;
        double angRangeLat = 2.0 * yHalfRange / tilesY;

        int x = (int) Math.floor((longitude + 180.0) / angRangeLon);
        int y;

        if (originIsLeftUp) {
            y = (int) Math.floor((yHalfRange - meshY) / angRangeLat);
        } else {
            y = (int) Math.floor((meshY + yHalfRange) / angRangeLat);
        }

        // Clamp (CRITICAL para 180 / 90)
        x = Math.max(0, Math.min(x, tilesX - 1));
        y = Math.max(0, Math.min(y, tilesY - 1));

        out.set(x, y, depth);
        return out;
    }

    public static void selectTileIndicesArray(int depth, double minLon, double maxLon, double minLat, double maxLat, TileRange tilesRange, boolean originIsLeftUp) {
        // Given a geographic rectangle (minLon, minLat, maxLon, maxLat) & a depth, this function returns all
        // tilesIndices intersected by the rectangle for the specific depth.**
        // the rectangle is in latitudes, the tiles are selected in mesh coordinates
        minLat = latitudeToMeshY(minLat);
        maxLat = latitudeToMeshY(maxLat);
        TileIndices leftDownTileName = GeographicTerrainTileUtils.selectTileIndices(depth, minLon, minLat, null, originIsLeftUp);
        TileIndices rightDownTileName = GeographicTerrainTileUtils.selectTileIndices(depth, maxLon, minLat, null, originIsLeftUp);
        TileIndices rightUpTileName = GeographicTerrainTileUtils.selectTileIndices(depth, maxLon, maxLat, null, originIsLeftUp);

        int minX = leftDownTileName.getX();
        int maxX = rightDownTileName.getX();
        int maxY = leftDownTileName.getY(); // origin is left-up.
        int minY = rightUpTileName.getY();

        if (depth == 0) {
            if (tilesRange != null) {
                tilesRange.setTileDepth(depth);
                tilesRange.setMinTileX(minX);
                tilesRange.setMaxTileX(maxX);
                tilesRange.setMinTileY(minY);
                tilesRange.setMaxTileY(maxY);
            }
            return;
        }

        double xMin = -180.0;
        double yMin = -getMeshYHalfRange();

        double angRange = GeographicTerrainTileUtils.selectTileAngleRangeByDepth(depth);
        int xIndexMax = (int) Math.round((maxLon - xMin) / angRange);
        int yIndexMax = (int) Math.round((maxLat - yMin) / angRange);

        int xIndexMin = (int) Math.round((minLon - xMin) / angRange);
        int yIndexMin = (int) Math.round((minLat - yMin) / angRange);

        if (!originIsLeftUp) {
            maxY = rightUpTileName.getY();
            minY = leftDownTileName.getY();
        }

        if (maxX < xIndexMax) {
            maxX = xIndexMax;
        }

        if (maxY < yIndexMax) {
            maxY = yIndexMax;
        }

        if (minX > xIndexMin) {
            minX = xIndexMin;
        }

        if (minY > yIndexMin) {
            minY = yIndexMin;
        }

        // Clamp maxX/maxY to the last valid tile index at this depth.
        // xIndexMax/yIndexMax are computed as exclusive boundary indices (tile count),
        // so when the extent hits an exact tile boundary they are 1 too large.
        int maxValidX = getTileCountX(depth) - 1;
        int maxValidY = getTileCountY(depth) - 1;
        if (maxX > maxValidX) {maxX = maxValidX;}
        if (maxY > maxValidY) {maxY = maxValidY;}

        // the "tilesRange" is optional
        if (tilesRange != null) {
            tilesRange.setTileDepth(depth);
            tilesRange.setMinTileX(minX);
            tilesRange.setMaxTileX(maxX);
            tilesRange.setMinTileY(minY);
            tilesRange.setMaxTileY(maxY);
        }
    }

    public static String getTileFileName(int X, int Y, int L) {
        return "L" + L + "_X" + X + "_Y" + Y + ".til";
    }

    public static String getTileFolderNameL(int L) {
        return "L" + L;
    }

    public static String getTileFolderNameX(int X) {
        return "X" + X;
    }

    public static String getTileFilePath(int X, int Y, int L) {
        return getTileFolderNameL(L) + File.separator + getTileFolderNameX(X) + File.separator + getTileFileName(X, Y, L);
    }

    public static List<TileRange> subDivideTileRange(TileRange tilesRange, int maxCol, int maxRow, List<TileRange> resultSubDividedTilesRanges) {
        if (resultSubDividedTilesRanges == null) {
            resultSubDividedTilesRanges = new ArrayList<>();
        }

        int colsCount = tilesRange.getMaxTileX() - tilesRange.getMinTileX() + 1;
        int rowsCount = tilesRange.getMaxTileY() - tilesRange.getMinTileY() + 1;

        if (colsCount <= maxCol && rowsCount <= maxRow) {
            resultSubDividedTilesRanges.add(tilesRange);
            return resultSubDividedTilesRanges;
        }

        int colsSubDividedCount = 1;
        int rowsSubDividedCount = 1;

        if (colsCount > maxCol) {
            colsSubDividedCount = (int) Math.ceil((double) colsCount / (double) maxCol);
        }

        if (rowsCount > maxRow) {
            rowsSubDividedCount = (int) Math.ceil((double) rowsCount / (double) maxRow);
        }

        double colsSubDividedSize = (double) colsCount / (double) colsSubDividedCount;
        double rowsSubDividedSize = (double) rowsCount / (double) rowsSubDividedCount;

        for (int i = 0; i < colsSubDividedCount; i++) {
            for (int j = 0; j < rowsSubDividedCount; j++) {
                TileRange subDividedTilesRange = new TileRange();
                subDividedTilesRange.setTileDepth(tilesRange.getTileDepth());
                subDividedTilesRange.setMinTileX(tilesRange.getMinTileX() + (int) (i * colsSubDividedSize));
                subDividedTilesRange.setMaxTileX(tilesRange.getMinTileX() + (int) ((i + 1) * colsSubDividedSize) - 1);
                subDividedTilesRange.setMinTileY(tilesRange.getMinTileY() + (int) (j * rowsSubDividedSize));
                subDividedTilesRange.setMaxTileY(tilesRange.getMinTileY() + (int) ((j + 1) * rowsSubDividedSize) - 1);

                resultSubDividedTilesRanges.add(subDividedTilesRange);
            }
        }

        return resultSubDividedTilesRanges;
    }

    public static boolean isValidTileIndices(int L, int X, int Y) {
        // calculate the minX & minY, maxX & maxY for the tile depth(L)
        if (L < 0 || L > 28) {
            return false;
        }
        int numTilesX = getTileCountX(L);
        int numTilesY = getTileCountY(L);

        if (X < 0 || X >= numTilesX) {
            return false;
        }

        return Y >= 0 && Y < numTilesY;
    }

    public static GeographicExtension getGeographicExtentOfTileLXY(int L, int X, int Y, GeographicExtension resultGeoExtend, String imageryType, boolean originIsLeftUp) {
        if (resultGeoExtend == null) {
            resultGeoExtend = new GeographicExtension();
        }

        if (isMercator()) {
            // square tiles in mesh coordinates: the mercator angle (-180..180) as y, the Y index from the south (TMS)
            double angRange = GeographicTerrainTileUtils.selectTileAngleRangeByDepth(L);
            double minLon = angRange * (double) X - 180.0;
            double maxLon = angRange * ((double) X + 1.0) - 180.0;
            double minY = -180.0 + angRange * ((double) Y);
            double maxY = -180.0 + angRange * ((double) Y + 1.0);

            if (originIsLeftUp) {
                minY = 180.0 - angRange * ((double) Y + 1.0);
                maxY = 180.0 - angRange * ((double) Y);
            }

            resultGeoExtend.setDegrees(minLon, minY, 0, maxLon, maxY, 0);
            return resultGeoExtend;
        }

        if (imageryType.equals("CRS84")) {
            double angRange = GeographicTerrainTileUtils.selectTileAngleRangeByDepth(L);
            double minLon = angRange * (double) X - 180.0;
            double maxLon = angRange * ((double) X + 1.0) - 180.0;
            double minLat = 90.0 - angRange * ((double) Y + 1.0);
            double maxLat = 90.0 - angRange * ((double) Y);

            if (!originIsLeftUp) {
                minLat = -90.0 + angRange * ((double) Y);
                maxLat = -90.0 + angRange * ((double) Y + 1.0);
            }

            resultGeoExtend.setDegrees(minLon, minLat, 0, maxLon, maxLat, 0);
            return resultGeoExtend;
        }
        return null;
    }
}
