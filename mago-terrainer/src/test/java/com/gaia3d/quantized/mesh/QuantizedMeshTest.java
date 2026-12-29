package com.gaia3d.quantized.mesh;

import com.gaia3d.io.LittleEndianDataInputStream;
import com.gaia3d.io.LittleEndianDataOutputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("default")
class QuantizedMeshTest {
    @Test
    void keepsUnsignedEdgeIndicesAtThe16BitLimit() throws IOException {
        checkIndices(65536);
    }

    @Test
    void aligns32BitIndicesAfterAnOddVertexCount() throws IOException {
        checkIndices(65537);
    }

    @Test
    void doesNotPadAlreadyAligned32BitIndices() throws IOException {
        checkIndices(65538);
    }

    private void checkIndices(int vertexCount) throws IOException {
        QuantizedMesh tile = new QuantizedMesh();
        tile.setVertexCount(vertexCount);
        tile.setUBuffer(new short[vertexCount]);
        tile.setVBuffer(new short[vertexCount]);
        tile.setHeightBuffer(new short[vertexCount]);
        tile.setTriangleCount(2);
        tile.setTriangleIndices(new int[]{0, 1, 2, 2, 1, 3});

        int[] edge = {0, 32768, vertexCount - 1};
        tile.setWestVertexCount(edge.length);
        tile.setWestIndices(edge);
        tile.setSouthVertexCount(edge.length);
        tile.setSouthIndices(edge);
        tile.setEastVertexCount(edge.length);
        tile.setEastIndices(edge);
        tile.setNorthVertexCount(edge.length);
        tile.setNorthIndices(edge);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (LittleEndianDataOutputStream out = new LittleEndianDataOutputStream(bytes)) {
            tile.saveDataOutputStream(out, false);
        }

        // Check the wire layout independently of the reader (88-byte header and a 4-byte vertex count).
        byte[] data = bytes.toByteArray();
        int indexSize = vertexCount > 65536 ? 4 : 2;
        int vertexEnd = 92 + 6 * vertexCount;
        int indexStart = (vertexEnd + indexSize - 1) / indexSize * indexSize;
        ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2, buffer.getInt(indexStart));
        assertEquals(indexStart + 4 + 6 * indexSize + 4 * (4 + edge.length * indexSize), data.length);

        QuantizedMesh copy = new QuantizedMesh();
        try (LittleEndianDataInputStream in = new LittleEndianDataInputStream(new ByteArrayInputStream(data))) {
            copy.loadDataInputStream(in);
        }
        assertArrayEquals(tile.getTriangleIndices(), copy.getTriangleIndices());
        assertArrayEquals(edge, copy.getWestIndices());
        assertArrayEquals(edge, copy.getSouthIndices());
        assertArrayEquals(edge, copy.getEastIndices());
        assertArrayEquals(edge, copy.getNorthIndices());
    }
}
