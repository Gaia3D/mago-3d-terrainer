package com.gaia3d.release;

import com.gaia3d.command.GlobalOptions;
import com.gaia3d.command.Mago3DTerrainerMain;
import com.gaia3d.release.sample.TileSetCheck;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Smoke tests of the command line, run on every build. The outputs are checked by {@link ReleaseFeatureTest} with the golden files.
 */
@Tag("default")
class CommandLineTest {
    private static final File RESOURCES = new File("src/test/resources");
    private static final File OUTPUT_ROOT = new File("build/command-line-test");

    private static void execute(String... args) {
        GlobalOptions.recreateInstance();
        Mago3DTerrainerMain.main(args);
    }

    private static TileSetCheck assertValidTileset(String caseName, String... args) throws IOException {
        File output = new File(OUTPUT_ROOT, caseName);
        FileUtils.deleteDirectory(output);
        String[] fullArgs = new String[args.length + 2];
        System.arraycopy(args, 0, fullArgs, 0, args.length);
        fullArgs[args.length] = "-o";
        fullArgs[args.length + 1] = output.getPath();
        execute(fullArgs);

        TileSetCheck check = TileSetCheck.check(output);
        assertTrue(check.getTileCount() > 0, "no tiles");
        assertTrue(check.getErrors().isEmpty(), String.join("\n", check.getErrors()));
        return check;
    }

    @Test
    void noArgumentsPrintsTheHelp() {
        assertDoesNotThrow(() -> execute());
    }

    @Test
    void help() {
        assertDoesNotThrow(() -> execute("--help"));
    }

    @Test
    void sample() throws IOException {
        assertValidTileset("sample", "-i", new File(RESOURCES, "sample/input").getPath(), "-max", "10");
    }

    @Test
    void multipleFiles() throws IOException {
        assertValidTileset("multi-sample", "-i", new File(RESOURCES, "multi-sample/input").getPath(), "-max", "12");
    }

    @Test
    void noInputIsRejected() {
        assertThrows(RuntimeException.class, () -> execute("-o", new File(OUTPUT_ROOT, "no-input").getPath()));
    }

    @Test
    void noOutputIsRejected() {
        assertThrows(RuntimeException.class, () -> execute("-i", new File(RESOURCES, "sample/input").getPath()));
    }

    @Test
    void minDepthAboveMaxDepthFallsBackToZero() throws IOException {
        // the min depth is effectively fixed at 0
        TileSetCheck check = assertValidTileset("min-above-max", "-i", new File(RESOURCES, "sample/input").getPath(), "-min", "12", "-max", "5");
        assertEquals(5, check.getMaxZoom());
        assertTrue(check.getTilesPerDepth().get(0) > 0, "depth 0 must be generated");
    }
}
