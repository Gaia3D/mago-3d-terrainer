package com.gaia3d.terrain.tile.core;

import com.gaia3d.command.GlobalOptions;
import com.gaia3d.terrain.structure.*;
import com.gaia3d.terrain.tile.elevation.TerrainElevationData;
import com.gaia3d.terrain.tile.elevation.TerrainElevationModeler;
import com.gaia3d.terrain.tile.generation.TerrainTilesetGenerator;
import com.gaia3d.terrain.util.GeographicTerrainTileUtils;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Getter
@Setter
public class GeographicTerrainTileRaster {
    private static final int RASTER_RELEASE_ROW_BLOCK_SIZE = 32;
    private static final int RASTER_RELEASE_COLUMN_BLOCK_SIZE = 32;
    private static final double ANTIMERIDIAN_EPSILON_DEG = 1.0e-8;
    private static final double ANTIMERIDIAN_CANDIDATE_BAND_DEG = 1.0;
    private static final int WATER_MASK_SIZE = 256;
    private static final byte LAND = 0;
    private static final byte WATER = (byte) 255;
    // the first raster with data at a point gives its height: the priority rank, then the highest resolution.
    // the equal rasters (e.g. the split parts of one source) are ordered by their bounds, so the result does not depend
    // on the order of the file listing (OS dependent) or on the file names (they contain a random UUID)
    private static final Comparator<TerrainElevationData> PRIORITY_ORDER = Comparator
            .comparingInt(TerrainElevationData::getPriorityRank)
            .thenComparingDouble(TerrainElevationData::getPixelArea)
            .thenComparingDouble(data -> data.getGeographicExtension().getMinLongitudeDeg())
            .thenComparingDouble(data -> data.getGeographicExtension().getMinLatitudeDeg())
            .thenComparingDouble(data -> data.getGeographicExtension().getMaxLongitudeDeg())
            .thenComparingDouble(data -> data.getGeographicExtension().getMaxLatitudeDeg());
    private static final double[] LONGITUDE_SHIFTS = {-360.0, 360.0};

    private TerrainTilesetGenerator manager = null;
    private TileIndices tileIndices = null;
    private GeographicExtension geographicExtension = null;
    private float[] elevations = null;
    // true where a raster has data, only with the water mask extension (the areas without data are water)
    private boolean[] dataMask = null;
    private int rasterWidth = 0;
    private int rasterHeight = 0;
    private double deltaLonDeg = 0;
    private double deltaLatDeg = 0;

    GeographicTerrainTileRaster() {
        // Used by focused raster interpolation tests.
    }

    public GeographicTerrainTileRaster(TileIndices tileIndices, TerrainTilesetGenerator manager) {
        this.tileIndices = tileIndices;
        this.manager = manager;

        String imageryType = manager.getImaginaryType();
        boolean originIsLeftUp = manager.isOriginIsLeftUp();
        this.geographicExtension = GeographicTerrainTileUtils.getGeographicExtentOfTileLXY(tileIndices.getL(), tileIndices.getX(), tileIndices.getY(), null, imageryType, originIsLeftUp);
    }

    public int getColumn(double lonDeg) {
        lonDeg = normalizeLongitude(lonDeg);
        double minLonDeg = this.geographicExtension.getMinLongitudeDeg();

        // Clamp longitude to valid bounds instead of returning -1
        // This handles floating-point precision errors at tile boundaries
        double clampedLonDeg = Math.max(minLonDeg, Math.min(this.geographicExtension.getMaxLongitudeDeg(), lonDeg));

        int col = (int) ((clampedLonDeg - minLonDeg) / deltaLonDeg);

        // Ensure column is within valid raster range
        return Math.max(0, Math.min(rasterWidth - 1, col));
    }

    private double normalizeLongitude(double lonDeg) {
        return lonDeg + getLongitudeShift(lonDeg);
    }

    /**
     * Returns the shift (-360, 0 or +360) that moves the longitude into the frame of this raster.
     * A mesh connected across the antimeridian can temporarily represent the +180 side in the -180
     * coordinate frame (or vice versa). The shift that brings the longitude closest to the raster
     * extent is chosen, so a longitude exactly on the antimeridian is also mapped correctly when the
     * raster is 180 degrees wide (depth 0).
     */
    public double getLongitudeShift(double lonDeg) {
        double bestShift = 0.0;
        double bestDistance = getDistanceToLongitudeRange(lonDeg);
        for (double shift : LONGITUDE_SHIFTS) {
            double distance = getDistanceToLongitudeRange(lonDeg + shift);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestShift = shift;
            }
        }
        return bestShift;
    }

    private double getDistanceToLongitudeRange(double lonDeg) {
        double minLonDeg = this.geographicExtension.getMinLongitudeDeg();
        double maxLonDeg = this.geographicExtension.getMaxLongitudeDeg();
        if (lonDeg < minLonDeg) {
            return minLonDeg - lonDeg;
        } else if (lonDeg > maxLonDeg) {
            return lonDeg - maxLonDeg;
        }
        return 0.0;
    }

    public int getRow(double latDeg) {
        double minLatDeg = this.geographicExtension.getMinLatitudeDeg();
        double maxLatDeg = this.geographicExtension.getMaxLatitudeDeg();

        // Clamp latitude to valid bounds instead of returning -1
        // This handles floating-point precision errors at tile boundaries
        double clampedLatDeg = Math.max(minLatDeg, Math.min(maxLatDeg, latDeg));

        int row = (int) ((clampedLatDeg - minLatDeg) / deltaLatDeg);

        // Ensure row is within valid raster range
        return Math.max(0, Math.min(rasterHeight - 1, row));
    }

    public double getLonDeg(int col) {
        double minLonDeg = this.geographicExtension.getMinLongitudeDeg();
        return minLonDeg + col * deltaLonDeg;
    }

    public double getLatDeg(int row) {
        double minLatDeg = this.geographicExtension.getMinLatitudeDeg();
        return minLatDeg + row * deltaLatDeg;
    }

    public float getElevation(int col, int row) {
        if (col < 0 || col >= rasterWidth || row < 0 || row >= rasterHeight) {
            return Float.NaN;
        }

        int idx = row * rasterWidth + col;
        return elevations[idx];
    }

    public float getElevationBilinear(double lonDeg, double latDeg) {
        // Keep the interpolation fraction in the raster's longitude frame as well as
        // the column lookup. Using a translated longitude (for example -180.5 for an
        // east-antimeridian raster at 179.5) here produces an enormous extrapolation.
        lonDeg = normalizeLongitude(lonDeg);
        int col = getColumn(lonDeg);
        int row = getRow(latDeg);

        // getColumn/getRow now always return valid indices (clamped)
        // but add safety check just in case
        if (col < 0 || col >= rasterWidth || row < 0 || row >= rasterHeight) {
            log.error("getElevationBilinear: unexpected out of range after clamping. col = {}, row = {}", col, row);
            // Return edge elevation instead of NaN
            col = Math.max(0, Math.min(rasterWidth - 1, col));
            row = Math.max(0, Math.min(rasterHeight - 1, row));
            return getElevation(col, row);
        }

        // Handle edge case: if at the last column/row, use same pixel for interpolation
        int col1 = Math.min(col + 1, rasterWidth - 1);
        int row1 = Math.min(row + 1, rasterHeight - 1);

        double lon0 = getLonDeg(col);
        double lat0 = getLatDeg(row);

        double lon1 = getLonDeg(col1);
        double lat1 = getLatDeg(row1);

        // Avoid division by zero when at edge pixels
        double dx = (lon1 - lon0) > 0 ? (lonDeg - lon0) / (lon1 - lon0) : 0.0;
        double dy = (lat1 - lat0) > 0 ? (latDeg - lat0) / (lat1 - lat0) : 0.0;

        float z00 = getElevation(col, row);
        float z01 = getElevation(col, row1);
        float z10 = getElevation(col1, row);
        float z11 = getElevation(col1, row1);

        float z0 = z00 + (z01 - z00) * (float) dy;
        float z1 = z10 + (z11 - z10) * (float) dy;

        return z0 + (z1 - z0) * (float) dx;
    }

    public void deleteObjects() {
        this.geographicExtension = null;
        this.elevations = null;
        this.dataMask = null;
    }

    public void generateElevations(TerrainElevationModeler terrainElevationModeler, int rasterWidth, int rasterHeight) {
        this.rasterWidth = rasterWidth;
        this.rasterHeight = rasterHeight;

        int elevationsCount = rasterWidth * rasterHeight;
        this.elevations = new float[elevationsCount];
        this.dataMask = GlobalOptions.getInstance().isWaterMaskExtension() ? new boolean[elevationsCount] : null;

        double minLonDeg = this.geographicExtension.getMinLongitudeDeg();
        double minLatDeg = this.geographicExtension.getMinLatitudeDeg();

        double maxLonDeg = this.geographicExtension.getMaxLongitudeDeg();
        double maxLatDeg = this.geographicExtension.getMaxLatitudeDeg();

        // TODO : must check if the rasterWidth and rasterHeight are valid values. In low definition geoTiff files is possible that the
        // columns count and rows count are less than rasterWidth and rasterHeight.

        deltaLonDeg = (maxLonDeg - minLonDeg) / (rasterWidth - 1);
        deltaLatDeg = (maxLatDeg - minLatDeg) / (rasterHeight - 1);

        // make intersected terrainElevationDataList
        // the raster grid is in mesh coordinates, the source rasters are in latitudes (different for the mercator scheme)
        GeographicExtension geoExtension = GeographicTerrainTileUtils.toGeographicExtension(this.getGeographicExtension());
        List<TerrainElevationData> resultTerrainElevDataArray = this.manager.getTerrainElevationDataList();
        terrainElevationModeler.collectTerrainElevationData(geoExtension, resultTerrainElevDataArray);
        resultTerrainElevDataArray.sort(PRIORITY_ORDER);
        terrainElevationModeler.preloadTerrainElevationRasters(resultTerrainElevDataArray);

        double[] longitudes = new double[rasterWidth];
        for (int col = 0; col < rasterWidth; col++) {
            longitudes[col] = minLonDeg + col * deltaLonDeg;
        }

        GeographicExtension activeBlock = new GeographicExtension();
        List<TerrainElevationData> blockTerrainElevDataArray = new ArrayList<>(resultTerrainElevDataArray.size());
        for (int rowStart = 0; rowStart < rasterHeight; rowStart += RASTER_RELEASE_ROW_BLOCK_SIZE) {
            int rowEndExclusive = Math.min(rowStart + RASTER_RELEASE_ROW_BLOCK_SIZE, rasterHeight);
            for (int colStart = 0; colStart < rasterWidth; colStart += RASTER_RELEASE_COLUMN_BLOCK_SIZE) {
                int colEndExclusive = Math.min(colStart + RASTER_RELEASE_COLUMN_BLOCK_SIZE, rasterWidth);

                double blockMinLatDeg = GeographicTerrainTileUtils.meshYToLatitude(minLatDeg + rowStart * deltaLatDeg);
                double blockMaxLatDeg = GeographicTerrainTileUtils.meshYToLatitude(minLatDeg + (rowEndExclusive - 1) * deltaLatDeg);
                if (blockMinLatDeg > blockMaxLatDeg) {
                    double swap = blockMinLatDeg;
                    blockMinLatDeg = blockMaxLatDeg;
                    blockMaxLatDeg = swap;
                }

                double blockMinLonDeg = longitudes[colStart];
                double blockMaxLonDeg = longitudes[colEndExclusive - 1];
                if (blockMinLonDeg > blockMaxLonDeg) {
                    double swap = blockMinLonDeg;
                    blockMinLonDeg = blockMaxLonDeg;
                    blockMaxLonDeg = swap;
                }

                activeBlock.setDegrees(blockMinLonDeg, blockMinLatDeg, 0.0, blockMaxLonDeg, blockMaxLatDeg, 0.0);
                terrainElevationModeler.releaseTerrainElevationRastersOutsideGeographicExtension(resultTerrainElevDataArray, activeBlock);
                filterTerrainElevationDataForBlock(resultTerrainElevDataArray, activeBlock, blockTerrainElevDataArray);

                for (int row = rowStart; row < rowEndExclusive; row++) {
                    double latDeg = GeographicTerrainTileUtils.meshYToLatitude(minLatDeg + row * deltaLatDeg);
                    int rowOffset = row * rasterWidth;
                    for (int col = colStart; col < colEndExclusive; col++) {
                        double lonDeg = longitudes[col];
                        elevations[rowOffset + col] = (float) terrainElevationModeler.getElevation(lonDeg, latDeg, blockTerrainElevDataArray);
                        if (dataMask != null) {
                            dataMask[rowOffset + col] = terrainElevationModeler.isLastSampleIntersected();
                        }
                    }
                }
            }
        }

        reconcileAntimeridianFrontier(terrainElevationModeler);

    }

    private void reconcileAntimeridianFrontier(TerrainElevationModeler terrainElevationModeler) {
        double minLonDeg = geographicExtension.getMinLongitudeDeg();
        double maxLonDeg = geographicExtension.getMaxLongitudeDeg();
        boolean westFrontier = Math.abs(minLonDeg + 180.0) <= ANTIMERIDIAN_EPSILON_DEG;
        boolean eastFrontier = Math.abs(maxLonDeg - 180.0) <= ANTIMERIDIAN_EPSILON_DEG;
        if (!westFrontier && !eastFrontier) {
            return;
        }

        // The opposite frontier is normally outside this tile's local DEM candidate list.
        // Query both full-height frontier lines and de-duplicate rasters before the final pass.
        Map<TerrainElevationData, TerrainElevationData> seamDataMap = new LinkedHashMap<>();
        GeographicExtension westSeam = new GeographicExtension();
        westSeam.setDegrees(-180.0, -90.0, 0.0,
                -180.0 + ANTIMERIDIAN_CANDIDATE_BAND_DEG, 90.0, 0.0);
        GeographicExtension eastSeam = new GeographicExtension();
        eastSeam.setDegrees(180.0 - ANTIMERIDIAN_CANDIDATE_BAND_DEG, -90.0, 0.0,
                180.0, 90.0, 0.0);
        terrainElevationModeler.collectTerrainElevationData(westSeam, seamDataMap);
        terrainElevationModeler.collectTerrainElevationData(eastSeam, seamDataMap);

        List<TerrainElevationData> seamData = new ArrayList<>(seamDataMap.keySet());
        seamData.sort(PRIORITY_ORDER);

        int frontierColumn = westFrontier ? 0 : rasterWidth - 1;
        double minLatDeg = geographicExtension.getMinLatitudeDeg();
        for (int row = 0; row < rasterHeight; row++) {
            double latDeg = GeographicTerrainTileUtils.meshYToLatitude(minLatDeg + row * deltaLatDeg);
            elevations[row * rasterWidth + frontierColumn] =
                    (float) terrainElevationModeler.getAntimeridianElevation(latDeg, seamData);
            if (dataMask != null) {
                dataMask[row * rasterWidth + frontierColumn] = terrainElevationModeler.isLastSampleIntersected();
            }
        }
    }

    /**
     * Creates the water mask of the quantized-mesh water mask extension: the areas without data are water.
     * @return 1 byte (0 = all land, 255 = all water), or 256 x 256 bytes from the north-west corner, row by row to the south
     */
    public byte[] createWaterMask() {
        if (dataMask == null) {
            return new byte[]{0};
        }
        byte[] mask = new byte[WATER_MASK_SIZE * WATER_MASK_SIZE];
        // CesiumJS maps the water mask linearly in the latitude (like v), so the rows are uniform in the latitude
        GeographicExtension tileRectangle = GeographicTerrainTileUtils.toGeographicExtension(geographicExtension);
        double minLonDeg = tileRectangle.getMinLongitudeDeg();
        double maxLatDeg = tileRectangle.getMaxLatitudeDeg();
        double stepLonDeg = tileRectangle.getLongitudeRangeDegree() / WATER_MASK_SIZE;
        double stepLatDeg = tileRectangle.getLatitudeRangeDegree() / WATER_MASK_SIZE;
        boolean hasLand = false;
        boolean hasWater = false;
        for (int maskRow = 0; maskRow < WATER_MASK_SIZE; maskRow++) {
            int row = getRow(GeographicTerrainTileUtils.latitudeToMeshY(maxLatDeg - (maskRow + 0.5) * stepLatDeg));
            for (int maskCol = 0; maskCol < WATER_MASK_SIZE; maskCol++) {
                int col = getColumn(minLonDeg + (maskCol + 0.5) * stepLonDeg);
                boolean water = !dataMask[row * rasterWidth + col];
                mask[maskRow * WATER_MASK_SIZE + maskCol] = water ? WATER : LAND;
                hasLand |= !water;
                hasWater |= water;
            }
        }
        if (!hasWater) {
            return new byte[]{LAND};
        }
        if (!hasLand) {
            return new byte[]{WATER};
        }
        return mask;
    }

    /**
     * @deprecated use {@link #generateElevations(TerrainElevationModeler, int, int)}
     */
    @Deprecated
    public void makeElevations(TerrainElevationModeler terrainElevationModeler, int rasterWidth, int rasterHeight) {
        generateElevations(terrainElevationModeler, rasterWidth, rasterHeight);
    }

    private void filterTerrainElevationDataForBlock(List<TerrainElevationData> sourceTerrainElevDataArray, GeographicExtension activeBlock, List<TerrainElevationData> resultTerrainElevDataArray) {
        resultTerrainElevDataArray.clear();
        for (TerrainElevationData terrainElevationData : sourceTerrainElevDataArray) {
            if (activeBlock.intersects(terrainElevationData.getGeographicExtension())) {
                resultTerrainElevDataArray.add(terrainElevationData);
            }
        }
    }

    public RasterTriangle getRasterTriangle(TerrainTriangle triangle) {
        RasterTriangle rasterTriangle = new RasterTriangle();
        populateRasterTriangle(triangle, null, new ArrayList<>(), rasterTriangle);
        return rasterTriangle;
    }

    public void populateRasterTriangle(TerrainTriangle triangle, List<TerrainVertex> vertices, List<TerrainHalfEdge> listHalfEdges, RasterTriangle rasterTriangle) {
        if (vertices == null) {
            vertices = new ArrayList<>();
        }

        vertices.clear();
        listHalfEdges.clear();
        vertices = triangle.getVertices(vertices, listHalfEdges);

        Vector3d pos0 = vertices.get(0).getPosition();
        Vector3d pos1 = vertices.get(1).getPosition();
        Vector3d pos2 = vertices.get(2).getPosition();

        rasterTriangle.setVertices(getColumn(pos0.x), getRow(pos0.y), getColumn(pos1.x), getRow(pos1.y), getColumn(pos2.x), getRow(pos2.y));
    }

}
