package com.gaia3d.release.sample;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Checks a terrain tileset without a golden: layer.json, the available tiles against the files, and the structure of every
 * quantized-mesh tile (header, vertices, indices, edge lists, extensions).
 */
public class TileSetCheck {
    private static final int MAX_REPORTED = 10;

    // the warnings do not break the tileset in Cesium (a tile that is never requested, a vertex without triangle)
    private static final Set<String> WARNINGS = Set.of(
            "parent not available (never requested)", "vertex not used by any triangle");

    private final List<String> errors = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private final Map<String, Integer> problemCounts = new TreeMap<>();
    private final SortedMap<Integer, Integer> tilesPerDepth = new TreeMap<>();
    private long totalBytes = 0;
    private int maxZoom = -1;

    public static TileSetCheck check(File tileset) throws IOException {
        TileSetCheck check = new TileSetCheck();
        check.run(tileset.toPath());
        return check;
    }

    public List<String> getErrors() {
        return withTotals(errors, false);
    }

    public List<String> getWarnings() {
        return withTotals(warnings, true);
    }

    private List<String> withTotals(List<String> list, boolean warning) {
        List<String> result = new ArrayList<>(list);
        problemCounts.forEach((kind, count) -> {
            if (count > MAX_REPORTED && WARNINGS.contains(kind) == warning) {
                result.add(kind + ": " + count + " in total");
            }
        });
        return result;
    }

    /** The warning kinds with their counts, for the report. */
    public String getWarningSummary() {
        StringBuilder summary = new StringBuilder();
        problemCounts.forEach((kind, count) -> {
            if (WARNINGS.contains(kind)) {
                summary.append(summary.isEmpty() ? "" : ", ").append(kind).append(" x").append(count);
            }
        });
        return summary.toString();
    }

    public SortedMap<Integer, Integer> getTilesPerDepth() {
        return tilesPerDepth;
    }

    public int getTileCount() {
        return tilesPerDepth.values().stream().mapToInt(Integer::intValue).sum();
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public int getMaxZoom() {
        return maxZoom;
    }

    private void problem(String kind, String detail) {
        int count = problemCounts.merge(kind, 1, Integer::sum);
        if (count <= MAX_REPORTED) {
            (WARNINGS.contains(kind) ? warnings : errors).add(kind + ": " + detail);
        }
    }

    private void run(Path root) throws IOException {
        Path layerJson = root.resolve("layer.json");
        if (!Files.isRegularFile(layerJson)) {
            problem("no layer.json", root.toString());
            return;
        }
        JsonNode layer = new ObjectMapper().readTree(layerJson.toFile());
        JsonNode available = layer.path("available");
        if (!available.isArray() || available.isEmpty()) {
            problem("no available tiles in layer.json", root.toString());
            return;
        }
        maxZoom = available.size() - 1;
        if (layer.has("maxzoom") && layer.path("maxzoom").asInt() != maxZoom) {
            problem("maxzoom != available levels - 1", "maxzoom " + layer.path("maxzoom").asInt() + ", " + available.size() + " levels");
        }
        boolean metadata = layer.has("metadataAvailability");
        // the geodetic scheme has 2 root tiles, the Web Mercator one has 1
        boolean mercator = "EPSG:3857".equals(layer.path("projection").asText());

        List<Set<Long>> availablePerDepth = new ArrayList<>();
        for (int depth = 0; depth < available.size(); depth++) {
            Set<Long> tiles = new HashSet<>();
            int tileCountX = mercator ? 1 << depth : 2 << depth;
            for (JsonNode range : available.get(depth)) {
                int startX = range.path("startX").asInt(), endX = range.path("endX").asInt();
                int startY = range.path("startY").asInt(), endY = range.path("endY").asInt();
                if (startX < 0 || startY < 0 || endX >= tileCountX || endY >= 1 << depth || startX > endX || startY > endY) {
                    problem("available range outside the tiling scheme", depth + ": " + range);
                    continue;
                }
                for (int x = startX; x <= endX; x++) {
                    for (int y = startY; y <= endY; y++) {
                        tiles.add(key(x, y));
                    }
                }
            }
            availablePerDepth.add(tiles);
        }

        for (int depth = 0; depth < availablePerDepth.size(); depth++) {
            Set<Long> files = new HashSet<>();
            Path depthDir = root.resolve(String.valueOf(depth));
            if (Files.isDirectory(depthDir)) {
                try (DirectoryStream<Path> xDirs = Files.newDirectoryStream(depthDir)) {
                    for (Path xDir : xDirs) {
                        int x = Integer.parseInt(xDir.getFileName().toString());
                        try (DirectoryStream<Path> yFiles = Files.newDirectoryStream(xDir, "*.terrain")) {
                            for (Path yFile : yFiles) {
                                String name = yFile.getFileName().toString();
                                int y = Integer.parseInt(name.substring(0, name.length() - ".terrain".length()));
                                files.add(key(x, y));
                                byte[] bytes = Files.readAllBytes(yFile);
                                totalBytes += bytes.length;
                                checkTile(depth + "/" + x + "/" + y, bytes);
                            }
                        }
                    }
                }
            }
            tilesPerDepth.put(depth, files.size());

            Set<Long> availableTiles = availablePerDepth.get(depth);
            for (long tile : availableTiles) {
                if (!files.contains(tile)) {
                    problem("available but no file", depth + "/" + x(tile) + "/" + y(tile));
                }
            }
            for (long tile : files) {
                // with the metadata extension, layer.json only lists the depth 0
                if (!metadata && !availableTiles.contains(tile)) {
                    problem("file not listed in available", depth + "/" + x(tile) + "/" + y(tile));
                }
                if (!metadata && depth > 0 && !availablePerDepth.get(depth - 1).contains(key(x(tile) >> 1, y(tile) >> 1))) {
                    problem("parent not available (never requested)", depth + "/" + x(tile) + "/" + y(tile));
                }
            }
        }
        if (Files.isDirectory(root.resolve(String.valueOf(availablePerDepth.size())))) {
            problem("tiles deeper than maxzoom", "depth " + availablePerDepth.size());
        }
    }

    private static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xffffffffL);
    }

    private static int x(long key) {
        return (int) (key >> 32);
    }

    private static int y(long key) {
        return (int) key;
    }

    private static int zigZag(int value) {
        return (value >> 1) ^ -(value & 1);
    }

    private void checkTile(String id, byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        try {
            double[] header = new double[12];
            for (int i = 0; i < 3; i++) header[i] = buffer.getDouble();
            header[3] = buffer.getFloat();
            header[4] = buffer.getFloat();
            for (int i = 5; i < 12; i++) header[i] = buffer.getDouble();
            for (double value : header) {
                if (!Double.isFinite(value)) {
                    problem("NaN or infinity in the header", id);
                    return;
                }
            }
            if (header[3] > header[4]) {
                problem("minimum height > maximum height", id);
            }
            if (header[8] <= 0) {
                problem("bounding sphere radius <= 0", id);
            }

            long vertexCount = buffer.getInt() & 0xffffffffL;
            if (vertexCount < 3 || vertexCount * 6 > buffer.remaining()) {
                problem("bad vertex count", id + " " + vertexCount);
                return;
            }
            int count = (int) vertexCount;
            int[][] uvh = new int[3][count];
            for (int[] values : uvh) {
                int value = 0;
                for (int i = 0; i < count; i++) {
                    value += zigZag(buffer.getShort() & 0xffff);
                    if (value < 0 || value > 32767) {
                        problem("vertex value outside 0..32767", id);
                        return;
                    }
                    values[i] = value;
                }
            }
            int[] u = uvh[0], v = uvh[1];

            boolean indices32 = count > 65536;
            int alignment = indices32 ? 4 : 2;
            if (buffer.position() % alignment != 0) {
                buffer.position(buffer.position() + alignment - buffer.position() % alignment);
            }
            long triangleCount = buffer.getInt() & 0xffffffffL;
            if (triangleCount < 1 || triangleCount * 3 * alignment > buffer.remaining()) {
                problem("bad triangle count", id + " " + triangleCount);
                return;
            }
            int highest = 0;
            boolean[] used = new boolean[count];
            for (long i = 0; i < triangleCount * 3; i++) {
                int code = indices32 ? buffer.getInt() : buffer.getShort() & 0xffff;
                if (code > highest) {
                    problem("index high-water mark violated", id);
                    return;
                }
                int index = highest - code;
                if (code == 0) {
                    highest++;
                }
                if (index >= count) {
                    problem("triangle index out of range", id);
                    return;
                }
                used[index] = true;
            }
            for (boolean isUsed : used) {
                if (!isUsed) {
                    problem("vertex not used by any triangle", id);
                    break;
                }
            }

            String[] edgeNames = {"west", "south", "east", "north"};
            for (int edge = 0; edge < 4; edge++) {
                long edgeCount = buffer.getInt() & 0xffffffffL;
                if (edgeCount > count || edgeCount * alignment > buffer.remaining()) {
                    problem("bad edge vertex count", id + " " + edgeNames[edge]);
                    return;
                }
                int onEdge = 0;
                for (int i = 0; i < count; i++) {
                    if (isOnEdge(edge, u[i], v[i])) onEdge++;
                }
                for (long i = 0; i < edgeCount; i++) {
                    int index = indices32 ? buffer.getInt() : buffer.getShort() & 0xffff;
                    if (index >= count || !isOnEdge(edge, u[index], v[index])) {
                        problem("edge list has a vertex not on the edge", id + " " + edgeNames[edge]);
                        return;
                    }
                }
                if (edgeCount != onEdge) {
                    problem("edge list misses vertices on the edge", id + " " + edgeNames[edge] + " " + edgeCount + " of " + onEdge);
                }
            }

            while (buffer.hasRemaining()) {
                if (buffer.remaining() < 5) {
                    problem("trailing bytes", id);
                    return;
                }
                int extensionId = buffer.get() & 0xff;
                long length = buffer.getInt() & 0xffffffffL;
                if (length > buffer.remaining()) {
                    problem("extension longer than the file", id + " extension " + extensionId);
                    return;
                }
                if (extensionId == 1 && length != 2L * count) {
                    problem("normals extension length != 2 x vertex count", id);
                }
                buffer.position(buffer.position() + (int) length);
            }
        } catch (BufferUnderflowException e) {
            problem("truncated tile", id + " " + bytes.length + " bytes");
        }
    }

    private static boolean isOnEdge(int edge, int u, int v) {
        return switch (edge) {
            case 0 -> u == 0;
            case 1 -> v == 0;
            case 2 -> u == 32767;
            default -> v == 32767;
        };
    }
}
