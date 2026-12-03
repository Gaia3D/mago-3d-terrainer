package com.gaia3d.release.sample;

import com.gaia3d.command.GlobalOptions;
import com.gaia3d.command.Mago3DTerrainerMain;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Release sample cases: real-size inputs (5 m, 1 m, 25 cm, overlaps, multi-resolution, antimeridian, global, moon...) that are
 * too large for the repository. Each case is converted and the output is checked without a golden (see {@link TileSetCheck}).
 * <pre>
 * ./gradlew :mago-terrainer:test -PincludeSampleTests --tests "com.gaia3d.release.sample.ReleaseSampleTest"
 *   -PsampleRoot=D:/data/mago-terrain-sample   the case folders (default)
 *   -PsampleCases=01,08                        only the cases whose folder name starts with these prefixes
 *   -PsampleOutput=E:/sample-output            the output folder (default: build/sample-test)
 *   -PtestMaxHeap=16g                          the heap of the test JVM (the conversion runs in it)
 * </pre>
 * A case is a folder with {@code case.properties} and the input rasters in {@code input/}:
 * <pre>
 * description=1 m DEM in EPSG:5186
 * args=-max 14 -geoid {case}/geoid/geoid.tif   (optional, {case} is the case folder; "-i {case}/input" is added without -i)
 * expect.maxzoom=18                             (optional)
 * </pre>
 * The results are written to {@code report.md} in the output folder.
 */
@Tag("sample")
class ReleaseSampleTest {
    private static final File SAMPLE_ROOT = new File(System.getProperty("mago.sample.root", "D:/data/mago-terrain-sample"));
    private static final File OUTPUT_ROOT = new File(System.getProperty("mago.sample.output", "build/sample-test"));
    private static final List<String> CASE_FILTER = Arrays.stream(System.getProperty("mago.sample.cases", "").split(","))
            .map(String::trim).filter(s -> !s.isEmpty()).toList();
    private static final List<String> REPORT = new ArrayList<>();

    @TestFactory
    Stream<DynamicTest> sampleCases() {
        Assumptions.assumeTrue(SAMPLE_ROOT.isDirectory(), "No sample folder: " + SAMPLE_ROOT);
        File[] folders = SAMPLE_ROOT.listFiles(folder -> new File(folder, "case.properties").isFile());
        assertNotNull(folders);
        return Arrays.stream(folders)
                .sorted(Comparator.comparing(File::getName))
                .filter(folder -> CASE_FILTER.isEmpty() || CASE_FILTER.stream().anyMatch(folder.getName()::startsWith))
                .map(folder -> DynamicTest.dynamicTest(folder.getName(), () -> runCase(folder)));
    }

    private static void runCase(File caseFolder) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(new File(caseFolder, "case.properties").toPath(), StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        String name = caseFolder.getName();
        File output = new File(OUTPUT_ROOT, name);
        FileUtils.deleteDirectory(output);

        List<String> args = new ArrayList<>();
        for (String arg : properties.getProperty("args", "").trim().split("\\s+")) {
            if (!arg.isEmpty()) {
                args.add(arg.replace("{case}", caseFolder.getAbsolutePath()));
            }
        }
        if (!args.contains("-i") && !args.contains("--input")) {
            args.addAll(0, List.of("-i", new File(caseFolder, "input").getAbsolutePath()));
        }
        args.addAll(List.of("-o", output.getAbsolutePath(), "-l", new File(OUTPUT_ROOT, name + ".log").getAbsolutePath()));

        long start = System.nanoTime();
        String status = "FAIL";
        TileSetCheck check = null;
        try {
            GlobalOptions.recreateInstance();
            Mago3DTerrainerMain.main(args.toArray(new String[0]));
            check = TileSetCheck.check(output);
            List<String> problems = new ArrayList<>(check.getErrors());
            if (check.getTileCount() == 0) {
                problems.add("no tiles");
            }
            String expectedMaxZoom = properties.getProperty("expect.maxzoom");
            if (expectedMaxZoom != null && Integer.parseInt(expectedMaxZoom.trim()) != check.getMaxZoom()) {
                problems.add("maxzoom " + check.getMaxZoom() + ", expected " + expectedMaxZoom.trim());
            }
            if (problems.isEmpty()) {
                status = "OK";
            }
            assertTrue(problems.isEmpty(), "[" + name + "] " + String.join("\n", problems));
        } finally {
            double minutes = (System.nanoTime() - start) / 60.0e9;
            REPORT.add(String.format("| %s | %s | %.1f | %s | %s | %s | %s | %s |", name, status, minutes,
                    check == null ? "-" : check.getMaxZoom(),
                    check == null ? "-" : check.getTileCount(),
                    check == null ? "-" : String.format("%.1f", check.getTotalBytes() / 1048576.0),
                    check == null || check.getWarningSummary().isEmpty() ? "-" : check.getWarningSummary(),
                    properties.getProperty("description", "")));
            if (check != null && !check.getWarnings().isEmpty()) {
                System.out.println("[" + name + "] warnings:\n  " + String.join("\n  ", check.getWarnings()));
            }
        }
    }

    @AfterAll
    static void writeReport() throws IOException {
        if (REPORT.isEmpty()) {
            return;
        }
        List<String> lines = new ArrayList<>();
        lines.add("# Release sample cases");
        lines.add("");
        lines.add("- date: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        lines.add("- samples: " + SAMPLE_ROOT.getAbsolutePath());
        lines.add("- java: " + System.getProperty("java.version") + ", max heap: " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB");
        lines.add("");
        lines.add("| Case | Result | Minutes | Max zoom | Tiles | Size (MB) | Warnings | Description |");
        lines.add("|---|---|---:|---:|---:|---:|---|---|");
        lines.addAll(REPORT);
        Files.createDirectories(OUTPUT_ROOT.toPath());
        Files.write(new File(OUTPUT_ROOT, "report.md").toPath(), lines, StandardCharsets.UTF_8);
    }
}
