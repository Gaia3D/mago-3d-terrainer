package com.gaia3d.terrain.tile.raster;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

public final class TerrainRasterReader {
    private static final int FLOATS_PER_CHUNK = 65536;

    public TerrainRasterData read(Path path) throws IOException {
        // the header and the payload are read from one open file
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            TerrainRasterMetadata metadata = readMetadata(path, channel);
            int sampleCount = Math.toIntExact((long) metadata.width() * metadata.height());
            float[] elevations = readPayload(path, channel, sampleCount);

            return TerrainRasterData.takeOwnership(metadata.width(), metadata.height(), metadata.originalWidth(), metadata.originalHeight(),
                    metadata.minLongitude(), metadata.minLatitude(), metadata.maxLongitude(), metadata.maxLatitude(),
                    metadata.noDataValue(), elevations);
        }
    }

    public TerrainRasterMetadata readMetadata(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            return readMetadata(path, channel);
        }
    }

    private TerrainRasterMetadata readMetadata(Path path, FileChannel channel) throws IOException {
        long fileSize = channel.size();
        if (fileSize < TerrainRasterFormat.HEADER_SIZE_BYTES) {
            throw new IOException("Terrain raster file is smaller than the header: " + path);
        }

        ByteBuffer header = ByteBuffer.allocate(TerrainRasterFormat.HEADER_SIZE_BYTES).order(TerrainRasterFormat.BYTE_ORDER);
        readFully(channel, header, "Terrain raster header is truncated: " + path);
        header.flip();

        byte[] magic = new byte[TerrainRasterFormat.MAGIC.length];
        header.get(magic);
        if (!Arrays.equals(TerrainRasterFormat.MAGIC, magic)) {
            throw new IOException("Invalid terrain raster magic: " + path);
        }

        int version = header.getInt();
        if (version != TerrainRasterFormat.VERSION) {
            throw new IOException("Unsupported terrain raster version: " + version);
        }

        int headerSize = header.getInt();
        if (headerSize != TerrainRasterFormat.HEADER_SIZE_BYTES) {
            throw new IOException("Unsupported terrain raster header size: " + headerSize);
        }

        int width = header.getInt();
        int height = header.getInt();
        double minLongitude = header.getDouble();
        double minLatitude = header.getDouble();
        double maxLongitude = header.getDouble();
        double maxLatitude = header.getDouble();
        float noDataValue = header.getFloat();
        int originalWidth = header.getInt();
        int originalHeight = header.getInt();

        long sampleCount = (long) width * (long) height;
        if (width <= 0 || height <= 0 || sampleCount > Integer.MAX_VALUE) {
            throw new IOException("Invalid terrain raster dimensions: width=" + width + ", height=" + height);
        }

        long expectedSize = TerrainRasterFormat.HEADER_SIZE_BYTES + Math.multiplyExact(sampleCount, (long) TerrainRasterFormat.FLOAT_BYTES);
        if (fileSize != expectedSize) {
            throw new IOException("Invalid terrain raster file size: expected=" + expectedSize + ", actual=" + fileSize);
        }

        return new TerrainRasterMetadata(width, height, originalWidth, originalHeight,
                minLongitude, minLatitude, maxLongitude, maxLatitude, noDataValue);
    }

    private float[] readPayload(Path path, FileChannel channel, int sampleCount) throws IOException {
        float[] elevations = new float[sampleCount];
        ByteBuffer payload = ByteBuffer.allocate(FLOATS_PER_CHUNK * TerrainRasterFormat.FLOAT_BYTES).order(TerrainRasterFormat.BYTE_ORDER);

        channel.position(TerrainRasterFormat.HEADER_SIZE_BYTES);
        int offset = 0;
        while (offset < sampleCount) {
            int floatsToRead = Math.min(FLOATS_PER_CHUNK, sampleCount - offset);
            payload.clear();
            payload.limit(floatsToRead * TerrainRasterFormat.FLOAT_BYTES);
            readFully(channel, payload, "Terrain raster payload is truncated: " + path);
            payload.flip();
            payload.asFloatBuffer().get(elevations, offset, floatsToRead);
            offset += floatsToRead;
        }

        return elevations;
    }

    private static void readFully(FileChannel channel, ByteBuffer buffer, String truncatedMessage) throws IOException {
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) < 0) {
                throw new IOException(truncatedMessage);
            }
        }
    }
}
