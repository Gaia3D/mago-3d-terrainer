package com.gaia3d.command;

import com.gaia3d.terrain.types.InterpolationType;
import com.gaia3d.terrain.types.PriorityType;
import com.gaia3d.terrain.util.NoDataUtils;
import com.gaia3d.util.CelestialBody;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.io.FileExistsException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.referencing.CRS;
import org.geotools.referencing.crs.DefaultGeographicCRS;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Global options for Gaia3D Tiler.
 */
@Setter
@Getter
@Slf4j
public class GlobalOptions {
    // Constants
    private static final InterpolationType DEFAULT_INTERPOLATION_TYPE = InterpolationType.BILINEAR;
    private static final int DEFAULT_MINIMUM_TILE_DEPTH = 0;
    private static final int DEFAULT_MAXIMUM_TILE_DEPTH = -1;
    private static final int DEFAULT_MOSAIC_SIZE = 8;
    private static final int DEFAULT_MAX_RASTER_SIZE = 4096;
    private static final double DEFAULT_INTENSITY = 4.0;
    private static final double DEFAULT_NO_DATA_VALUE = -9999.0;
    private static final CoordinateReferenceSystem DEFAULT_TARGET_CRS = DefaultGeographicCRS.WGS84;
    private static final CelestialBody DEFAULT_CELESTIAL_BODY = CelestialBody.EARTH;
    private static final TilingSchema DEFAULT_TILING_SCHEMA = TilingSchema.GEODETIC;
    private static final String DEFAULT_TEMP_DIR = "temp";
    // Singleton
    private static GlobalOptions instance = new GlobalOptions();
    private CommandLineConfiguration commandLineConfiguration = new DefaultCommandLineConfiguration();
    // Program information
    private String version;
    private String javaVersionInfo;
    private String programInfo;
    private long startTimeMillis = System.currentTimeMillis();
    private long endTimeMillis = 0;
    private long availableProcessors = Runtime.getRuntime().availableProcessors();
    private long maxHeapMemory = Runtime.getRuntime().maxMemory();

    // Default options
    private String inputPath;
    private List<String> inputPaths = new ArrayList<>();
    private String outputPath;
    private String geoidPath;
    private String logPath;
    private boolean layerJsonGenerate = false;
    private boolean debugMode = false;
    private boolean leaveTemp = false;
    private boolean isContinue = false;
    private boolean skipStandardizationAndResize = false;

    // Tiling options
    private int minimumTileDepth;
    private int maximumTileDepth;
    private InterpolationType interpolationType;
    private PriorityType priorityType;
    private String priorityFilePath;
    private double noDataValue;
    private double intensity;

    // Extensions
    private boolean isCalculateNormalsExtension;
    private boolean isMetaDataExtension;
    private boolean isWaterMaskExtension;

    // Migration options
    private int mosaicSize;
    private int maxRasterSize;

    // Temporary paths for processing
    private String rootTempPath;
    private String geoidTempPath;
    private String standardizeTempPath;
    private String resizedTiffTempPath;
    private String splitTiffTempPath;
    private String tileTempPath;

    private CelestialBody celestialBody;
    private CoordinateReferenceSystem inputCRS = null;
    private CoordinateReferenceSystem outputCRS;
    private TilingSchema tilingSchema;

    private GlobalOptions() {
        // Private constructor for singleton
    }

    public static GlobalOptions getInstance() {
        if (instance.javaVersionInfo == null) {
            initVersionInfo();
        }
        return instance;
    }

    public static void recreateInstance() {
        log.info("[INFO] Recreating GlobalOptions instance.");
        GlobalOptions.instance = new GlobalOptions();
    }

    public static void init(CommandLine command) throws IOException {
        checkHeapMemory();
        if (command.hasOption(CommandOptions.INPUT.getLongName())) {
            String[] inputValues = command.getOptionValues(CommandOptions.INPUT.getLongName());
            if (inputValues == null || inputValues.length == 0) {
                inputValues = new String[]{command.getOptionValue(CommandOptions.INPUT.getLongName())};
            }
            instance.setInputPaths(new ArrayList<>(Arrays.asList(inputValues)));
            instance.setInputPath(instance.getInputPaths().getFirst());
            for (String inputPath : instance.getInputPaths()) {
                validateInputPath(new File(inputPath).toPath());
            }
        } else {
            throw new IllegalArgumentException("Please enter the value of the input argument.");
        }

        if (command.hasOption(CommandOptions.OUTPUT.getLongName())) {
            String outputPath = command.getOptionValue(CommandOptions.OUTPUT.getLongName());
            validateOutputPath(new File(outputPath).toPath());
            instance.setOutputPath(outputPath);
        } else {
            throw new IllegalArgumentException("Please enter the value of the output argument.");
        }

        if (command.hasOption(CommandOptions.TEMP_PATH.getLongName())) {
            String tempPath = command.getOptionValue(CommandOptions.TEMP_PATH.getLongName());
            String suffix = java.util.UUID.randomUUID().toString();
            File tempFullPath = new File(tempPath, suffix);
            File resizedDir = new File(tempFullPath, "resized");
            File splitDir = new File(tempFullPath, "split");
            File standardizeDir = new File(tempFullPath, "standardization");
            File geoidDir = new File(tempFullPath, "geoid");
            instance.setRootTempPath(tempFullPath.getAbsolutePath());
            instance.setTileTempPath(tempFullPath.getAbsolutePath());
            instance.setResizedTiffTempPath(resizedDir.getAbsolutePath());
            instance.setSplitTiffTempPath(splitDir.getAbsolutePath());
            instance.setStandardizeTempPath(standardizeDir.getAbsolutePath());
            instance.setGeoidTempPath(geoidDir.getAbsolutePath());
        } else {
            File tempDir = new File(instance.getOutputPath(), DEFAULT_TEMP_DIR);
            File resizedDir = new File(tempDir, "resized");
            File splitDir = new File(tempDir, "split");
            File standardizeDir = new File(tempDir, "standardization");
            instance.setRootTempPath(tempDir.getAbsolutePath());
            instance.setTileTempPath(tempDir.getAbsolutePath());
            instance.setResizedTiffTempPath(resizedDir.getAbsolutePath());
            instance.setSplitTiffTempPath(splitDir.getAbsolutePath());
            instance.setStandardizeTempPath(standardizeDir.getAbsolutePath());
            instance.setGeoidTempPath(new File(tempDir, "geoid").getAbsolutePath());
        }

        if (command.hasOption(CommandOptions.GEOID_PATH.getLongName())) {
            instance.setGeoidPath(command.getOptionValue(CommandOptions.GEOID_PATH.getLongName()));
        }

        if (command.hasOption(CommandOptions.GEOID_PATH.getLongName())) {
            String geoidPath = command.getOptionValue(CommandOptions.GEOID_PATH.getLongName());
            if (geoidPath == null || geoidPath.isEmpty() || geoidPath.equalsIgnoreCase("Ellipsoid")) {
                instance.setGeoidPath(null);
            } else if (isBuiltInGeoidModel(geoidPath)) {
                instance.setGeoidPath(extractBuiltInGeoidModel(geoidPath));
            } else {
                instance.setGeoidPath(geoidPath);
            }
        } else {
            instance.setGeoidPath(null);
        }

        if (command.hasOption(CommandOptions.LOG.getLongName())) {
            instance.setLogPath(command.getOptionValue(CommandOptions.LOG.getLongName()));
        }
        instance.setDebugMode(command.hasOption(CommandOptions.DEBUG.getLongName()));
        instance.setLeaveTemp(command.hasOption(CommandOptions.LEAVE_TEMP.getLongName()));
        instance.setContinue(command.hasOption(CommandOptions.CONTINUOUS.getLongName()));
        // Parse celestial body option
        if (command.hasOption(CommandOptions.BODY.getLongName())) {
            String bodyValue = command.getOptionValue(CommandOptions.BODY.getLongName());
            try {
                instance.setCelestialBody(CelestialBody.fromString(bodyValue));
            } catch (IllegalArgumentException e) {
                log.warn("* Invalid celestial body: {}. Defaulting to Earth.", bodyValue);
                instance.setCelestialBody(DEFAULT_CELESTIAL_BODY);
            }
        } else {
            instance.setCelestialBody(DEFAULT_CELESTIAL_BODY);
        }

        // the built-in geoid models (EGM96, EGM2008, EGM84) are models of the Earth
        if (instance.getCelestialBody() != CelestialBody.EARTH && command.hasOption(CommandOptions.GEOID_PATH.getLongName())
                && isBuiltInGeoidModel(command.getOptionValue(CommandOptions.GEOID_PATH.getLongName()))) {
            throw new IllegalArgumentException("The built-in geoid models are Earth models and cannot be used with --body "
                    + instance.getCelestialBody().getDisplayName() + ". Remove --geoid, or use a geoid GeoTIFF of that body.");
        }

        // Set output CRS based on celestial body
        if (instance.getCelestialBody() == CelestialBody.EARTH) {
            instance.setOutputCRS(DEFAULT_TARGET_CRS);
        } else {
            try {
                String crsCode = instance.getCelestialBody().getCrsCode();
                instance.setOutputCRS(CRS.decode(crsCode, true));
                log.info("Using CRS: {} for {}", crsCode, instance.getCelestialBody().getDisplayName());
            } catch (Exception e) {
                log.warn("* Failed to decode CRS for {}. Using WGS84 as carrier CRS.",
                        instance.getCelestialBody().getDisplayName());
                instance.setOutputCRS(DEFAULT_TARGET_CRS);
            }
        }

        if (command.hasOption(CommandOptions.TILING_SCHEMA.getLongName())) {
            instance.setTilingSchema(TilingSchema.fromArgument(command.getOptionValue(CommandOptions.TILING_SCHEMA.getLongName())));
        } else {
            instance.setTilingSchema(DEFAULT_TILING_SCHEMA);
        }

        if (command.hasOption(CommandOptions.MAXIMUM_TILE_DEPTH.getLongName())) {
            int maxDepth = Integer.parseInt(command.getOptionValue(CommandOptions.MAXIMUM_TILE_DEPTH.getLongName()));
            if (maxDepth < 0) {
                maxDepth = 0;
            } else if (maxDepth > 22) {
                maxDepth = 22;
            }
            instance.setMaximumTileDepth(maxDepth);
        } else {
            instance.setMaximumTileDepth(DEFAULT_MAXIMUM_TILE_DEPTH);
        }

        if (command.hasOption(CommandOptions.MINIMUM_TILE_DEPTH.getLongName())) {
            int minDepth = Integer.parseInt(command.getOptionValue(CommandOptions.MINIMUM_TILE_DEPTH.getLongName()));
            if (minDepth < 0) {
                minDepth = 0;
            } else if (minDepth > 22) {
                minDepth = 22;
            } else if (minDepth > instance.getMaximumTileDepth()) {
                minDepth = 0;
            }
            instance.setMinimumTileDepth(minDepth);
        } else {
            instance.setMinimumTileDepth(DEFAULT_MINIMUM_TILE_DEPTH);
        }

        if (command.hasOption(CommandOptions.JSON.getLongName())) {
            instance.setLayerJsonGenerate(true);
        }

        if (instance.getMaximumTileDepth() >= 0 && instance.getMinimumTileDepth() > instance.getMaximumTileDepth()) {
            throw new IllegalArgumentException("Minimum tile depth must be less than or equal to maximum tile depth.");
        }

        if (command.hasOption(CommandOptions.INTERPOLATION_TYPE.getLongName())) {
            String interpolationType = command.getOptionValue(CommandOptions.INTERPOLATION_TYPE.getLongName());
            InterpolationType type;
            try {
                type = InterpolationType.fromString(interpolationType);
            } catch (IllegalArgumentException e) {
                log.warn("* Interpolation type is not valid. Set to bilinear.");
                type = DEFAULT_INTERPOLATION_TYPE;
            }
            instance.setInterpolationType(type);
        } else {
            instance.setInterpolationType(DEFAULT_INTERPOLATION_TYPE);
        }

        if (command.hasOption(CommandOptions.PRIORITY_TYPE.getLongName())) {
            String priorityType = command.getOptionValue(CommandOptions.PRIORITY_TYPE.getLongName());
            PriorityType type;
            try {
                type = PriorityType.fromString(priorityType);
            } catch (IllegalArgumentException e) {
                log.warn("* Priority type is not valid. Set to normal.");
                type = PriorityType.RESOLUTION;
            }
            instance.setPriorityType(type);
        } else {
            instance.setPriorityType(PriorityType.RESOLUTION);
        }
        if (command.hasOption(CommandOptions.PRIORITY_FILE.getLongName())) {
            String priorityFilePath = command.getOptionValue(CommandOptions.PRIORITY_FILE.getLongName());
            if (!new File(priorityFilePath).isFile()) {
                throw new IllegalArgumentException("Priority file does not exist: " + priorityFilePath);
            }
            instance.setPriorityFilePath(priorityFilePath);
            instance.setPriorityType(PriorityType.FILE);
        } else if (instance.getPriorityType() == PriorityType.FILE) {
            log.warn("* Priority type 'file' requires --priorityFile. Set to resolution.");
            instance.setPriorityType(PriorityType.RESOLUTION);
        }

        if (command.hasOption(CommandOptions.TILING_MOSAIC_SIZE.getLongName())) {
            instance.setMosaicSize(Integer.parseInt(command.getOptionValue(CommandOptions.TILING_MOSAIC_SIZE.getLongName())));
        } else {
            instance.setMosaicSize(DEFAULT_MOSAIC_SIZE);
        }

        if (command.hasOption(CommandOptions.RASTER_MAXIMUM_SIZE.getLongName())) {
            instance.setMaxRasterSize(Integer.parseInt(command.getOptionValue(CommandOptions.RASTER_MAXIMUM_SIZE.getLongName())));
        } else {
            instance.setMaxRasterSize(DEFAULT_MAX_RASTER_SIZE);
        }

        if (command.hasOption(CommandOptions.INTENSITY.getLongName())) {
            double intensity = Double.parseDouble(command.getOptionValue(CommandOptions.INTENSITY.getLongName()));
            if (intensity < 1) {
                log.warn("* Intensity value is less than 1. Set to 1.");
                intensity = 1;
            } else if (intensity > 16) {
                log.warn("* Intensity value is greater than 16. Set to 16.");
                intensity = 16;
            }
            instance.setIntensity(intensity);
        } else {
            instance.setIntensity(DEFAULT_INTENSITY);
        }

        if (command.hasOption(CommandOptions.NODATA_VALUE.getLongName())) {
            double noDataValue = NoDataUtils.parseNoDataValue(command.getOptionValue(CommandOptions.NODATA_VALUE.getLongName()));
            instance.setNoDataValue(noDataValue);
        } else {
            instance.setNoDataValue(DEFAULT_NO_DATA_VALUE);
        }

        instance.setCalculateNormalsExtension(!command.hasOption(CommandOptions.EXT_NO_CALCULATE_NORMALS.getLongName()));
        instance.setMetaDataExtension(command.hasOption(CommandOptions.EXT_META_DATA.getLongName()));
        instance.setWaterMaskExtension(command.hasOption(CommandOptions.EXT_WATER_MASK.getLongName()));
        instance.setSkipStandardizationAndResize(command.hasOption(CommandOptions.SKIP_STANDARDIZATION_RESIZE.getLongName()));
        printGlobalOptions();
    }

    protected static void printGlobalOptions() {
        log.info("Java Version Info: {}", instance.javaVersionInfo);
        log.info("Program Info: {}", instance.programInfo);
        log.info("Available Processors: {}", instance.availableProcessors);
        log.info("Max Heap Memory: {} MB", instance.maxHeapMemory / (1024 * 1024));
        checkHeapMemory();

        Mago3DTerrainerMain.drawLine();

        if (instance.getInputPaths().size() == 1) {
            log.info("Input Path: {}", instance.getInputPath());
        } else {
            log.info("Input Paths: {}", instance.getInputPaths());
        }
        log.info("Output Path: {}", instance.getOutputPath());
        log.info("Temp Path: {}", instance.getTileTempPath());
        if (instance.getLogPath() != null) {
            log.info("Log Path: {}", instance.getLogPath());
        }
        if (instance.getGeoidPath() != null) {
            log.info("Geoid Model(Height Reference): {}", instance.getGeoidPath());
        } else {
            log.info("Geoid Model(Height Reference): Ellipsoid");
        }
        log.info("SKIP Standardization and Resize: {}", instance.isSkipStandardizationAndResize());
        Mago3DTerrainerMain.drawLine();
        log.info("Celestial Body: {}", instance.getCelestialBody().getDisplayName());
        log.info("Layer Json Generate: {}", instance.isLayerJsonGenerate());
        log.info("Tiling Schema: {}", instance.getTilingSchema());
        log.info("Minimum Tile Depth: {}", instance.getMinimumTileDepth());
        if (instance.getMaximumTileDepth() == -1) {
            log.info("Maximum Tile Depth: Unlimited");
        } else {
            log.info("Maximum Tile Depth: {}", instance.getMaximumTileDepth());
        }
        log.info("Interpolation Type: {}", instance.getInterpolationType());
        log.info("Refine Intensity: {}", instance.getIntensity());
        log.info("Priority Type: {}", instance.getPriorityType());
        log.info("NODATA Value: {}", instance.getNoDataValue());
        log.info("Extension Calculate Normals: {}", instance.isCalculateNormalsExtension());
        log.info("Extension Meta Data: {}", instance.isMetaDataExtension());
        log.info("Extension Water Mask: {}", instance.isWaterMaskExtension());
        Mago3DTerrainerMain.drawLine();
        log.info("Tiling Mosaic Size: {}", instance.getMosaicSize());
        log.info("Tiling Max Raster Size: {}", instance.getMaxRasterSize());
        log.info("Layer Json Generate: {}", instance.isLayerJsonGenerate());
        log.info("Leave Temp: {}", instance.isLeaveTemp());
        log.info("Debug Mode: {}", instance.isDebugMode());
        Mago3DTerrainerMain.drawLine();
    }

    protected static void validateInputPath(Path path) throws IOException {
        File output = path.toFile();
        if (!output.exists()) {
            throw new FileExistsException(String.format("%s Path is not exist.", path));
        } else if (!output.canWrite()) {
            throw new IOException(String.format("%s path is not writable.", path));
        }
    }

    protected static void validateOutputPath(Path path) throws IOException {
        File output = path.toFile();
        if (!output.exists()) {
            boolean isSuccess = output.mkdirs();
            if (!isSuccess) {
                throw new FileExistsException(String.format("%s Path is not exist.", path));
            } else {
                log.info("Created new output directory: {}", path);
            }
        } else if (!output.isDirectory()) {
            throw new NotDirectoryException(String.format("%s Path is not directory.", path));
        } else if (!output.canWrite()) {
            throw new IOException(String.format("%s path is not writable.", path));
        }
    }

    private static boolean isBuiltInGeoidModel(String geoidModel) {
        return resolveBuiltInGeoidModel(geoidModel) != null;
    }

    private static String extractBuiltInGeoidModel(String geoidModel) {
        BuiltInGeoidModel builtInGeoidModel = resolveBuiltInGeoidModel(geoidModel);
        if (builtInGeoidModel == null) {
            throw new IllegalArgumentException("Unsupported built-in geoid model: " + geoidModel);
        }

        log.info("Using built-in geoid model: {}", builtInGeoidModel.displayName());
        ClassLoader classLoader = GlobalOptions.class.getClassLoader();
        try (InputStream in = classLoader.getResourceAsStream(builtInGeoidModel.resourcePath())) {
            if (in == null) {
                throw new IllegalArgumentException(
                        builtInGeoidModel.displayName() + " geoid model not found in resources: "
                                + builtInGeoidModel.resourcePath());
            }
            Path tmp = Files.createTempFile(builtInGeoidModel.tempPrefix(), ".tif");
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            tmp.toFile().deleteOnExit();
            return tmp.toAbsolutePath().toString();
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Failed to extract " + builtInGeoidModel.displayName() + " geoid model from classpath", e);
        }
    }

    private static BuiltInGeoidModel resolveBuiltInGeoidModel(String geoidModel) {
        if (geoidModel == null) {
            return null;
        }

        String normalized = geoidModel.trim()
                .replace("-", "")
                .replace("_", "")
                .replace("'", "")
                .replace(".", "")
                .toUpperCase();
        return switch (normalized) {
            case "EGM96", "EGM9615" -> new BuiltInGeoidModel("EGM96 15'", "geoid/egm96_15.tif", "egm96_15-");
            case "EGM8430", "EGM84" -> new BuiltInGeoidModel("EGM84 30'", "geoid/egm84_30.tif", "egm84_30-");
            case "EGM2008", "EGM200825", "EGM20082M5", "EGM200825MIN" -> new BuiltInGeoidModel("EGM2008 2.5'", "geoid/egm2008_2_5.tif", "egm2008_2_5-");
            default -> null;
        };
    }

    protected static void initVersionInfo() {
        String javaVersion = System.getProperty("java.version");
        String javaVendor = System.getProperty("java.vendor");
        String javaVersionInfo = "JAVA Version : " + javaVersion + " (" + javaVendor + ") ";
        String version = Mago3DTerrainerMain.class.getPackage().getImplementationVersion();
        String title = Mago3DTerrainerMain.class.getPackage().getImplementationTitle();
        String vendor = Mago3DTerrainerMain.class.getPackage().getImplementationVendor();
        version = version == null ? "dev-version" : version;
        title = title == null ? "mago-3d-terrainer" : title;
        vendor = vendor == null ? "Gaia3D, Inc." : vendor;
        String programInfo = title + "(" + version + ") by " + vendor;

        instance.setStartTimeMillis(System.currentTimeMillis());
        instance.setProgramInfo(programInfo);
        instance.setJavaVersionInfo(javaVersionInfo);
    }

    protected static void checkHeapMemory() {
        long maxMemory = Runtime.getRuntime().maxMemory();
        long recommendedMemory = 16L * 1024 * 1024 * 1024; // 16GB
        if (maxMemory < recommendedMemory) {
            log.warn("Maximum memory is less than the recommended 16GB. Current max memory: {} GB. Consider allocating more memory for better performance.", maxMemory / (1024 * 1024 * 1024));
        }
    }

    public long getProcessTimeMillis() {
        long endTimeMillis = System.currentTimeMillis();
        long processTimeMillis = endTimeMillis - startTimeMillis;
        this.endTimeMillis = endTimeMillis;
        return processTimeMillis;
    }

    private record BuiltInGeoidModel(String displayName, String resourcePath, String tempPrefix) {
    }
}
