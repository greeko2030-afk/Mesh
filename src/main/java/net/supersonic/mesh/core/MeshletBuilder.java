package net.supersonic.mesh.core;

/**
 * Splits an indexed triangle list into meshlets: small groups of at most {@link #MAX_VERTICES} vertices and
 * {@link #MAX_TRIANGLES} triangles. This is the data a mesh shader consumes (one workgroup per meshlet).
 *
 * <p>Pure Java, no Minecraft or GPU dependency, so it can be unit tested anywhere.
 * Triangles are packed greedily in input order; chunk geometry is spatially coherent, which keeps the
 * bounding spheres tight.
 */
public final class MeshletBuilder {
    public static final int MAX_VERTICES = 64;
    public static final int INFO_WORDS = 12;       // 48 bytes per meshlet on the GPU
    public static final int MAX_TRIANGLES = 124;   // a multiple of 4, the usual choice (e.g. meshoptimizer)

    private MeshletBuilder() {}

    /** One meshlet: slices of {@link Result#meshletVertices} / {@link Result#meshletTriangles} + culling bounds. */
    public static final class Meshlet {
        public int vertexOffset, vertexCount, triangleOffset, triangleCount;
        /** Bounding sphere. */
        public float cx, cy, cz, radius;
        /** Normal cone for back face culling: axis (unit, or zero when unusable) and cutoff in [0,1] (1 = never cull). */
        public float ax, ay, az, coneCutoff = 1f;
    }

    public static final class Result {
        /** Global vertex index of every meshlet vertex, meshlet after meshlet. */
        public int[] meshletVertices;
        /** Local indices (0..63), three per triangle, meshlet after meshlet. */
        public byte[] meshletTriangles;
        public Meshlet[] meshlets;

        public int triangleCount() {
            return meshletTriangles.length / 3;
        }

        /** One 32 bit word per triangle: a | b << 8 | c << 16 (what PackedTriangles in meshlet.hlsl reads). */
        public int[] packTriangles() {
            int[] out = new int[meshletTriangles.length / 3];
            for (int t = 0; t < out.length; t++) {
                out[t] = (meshletTriangles[t * 3] & 0xFF) | (meshletTriangles[t * 3 + 1] & 0xFF) << 8
                        | (meshletTriangles[t * 3 + 2] & 0xFF) << 16;
            }
            return out;
        }

        /**
         * {@link #INFO_WORDS} words per meshlet, the layout of struct Meshlet in meshlet.hlsl:
         * vertexOffset, vertexCount, triangleOffset (in triangles), triangleCount, centre xyz, radius, axis xyz, cutoff.
         */
        public int[] packInfo() {
            int[] out = new int[meshlets.length * INFO_WORDS];
            for (int i = 0; i < meshlets.length; i++) {
                Meshlet m = meshlets[i];
                int o = i * INFO_WORDS;
                out[o] = m.vertexOffset; out[o + 1] = m.vertexCount;
                out[o + 2] = m.triangleOffset / 3; out[o + 3] = m.triangleCount;
                out[o + 4] = Float.floatToRawIntBits(m.cx); out[o + 5] = Float.floatToRawIntBits(m.cy);
                out[o + 6] = Float.floatToRawIntBits(m.cz); out[o + 7] = Float.floatToRawIntBits(m.radius);
                out[o + 8] = Float.floatToRawIntBits(m.ax); out[o + 9] = Float.floatToRawIntBits(m.ay);
                out[o + 10] = Float.floatToRawIntBits(m.az); out[o + 11] = Float.floatToRawIntBits(m.coneCutoff);
            }
            return out;
        }
    }

    /**
     * @param positions x,y,z per vertex
     * @param indices   triangle list (3 indices per triangle, counter clockwise = front face)
     */
    public static Result build(float[] positions, int[] indices) {
        if (indices.length % 3 != 0) throw new IllegalArgumentException("indices.length must be a multiple of 3");
        int vertexCount = positions.length / 3;
        for (int idx : indices) {
            if (idx < 0 || idx >= vertexCount) throw new IllegalArgumentException("index out of range: " + idx);
        }

        int[] local = new int[vertexCount];
        java.util.Arrays.fill(local, -1);
        int[] outVertices = new int[indices.length];          // upper bound: 3 per triangle
        byte[] outTriangles = new byte[indices.length];
        java.util.ArrayList<Meshlet> meshlets = new java.util.ArrayList<>();

        int vCount = 0, tCount = 0, vTotal = 0, tTotal = 0;   // counts of the current meshlet / totals so far
        int[] current = new int[MAX_VERTICES];                // global ids of the current meshlet's vertices
        int[] tri = new int[3];

        for (int t = 0; t < indices.length; t += 3) {
            tri[0] = indices[t]; tri[1] = indices[t + 1]; tri[2] = indices[t + 2];
            int fresh = 0;
            for (int k = 0; k < 3; k++) {
                boolean repeated = (k > 0 && tri[k] == tri[0]) || (k > 1 && tri[k] == tri[1]);
                if (local[tri[k]] < 0 && !repeated) fresh++;
            }
            if (vCount + fresh > MAX_VERTICES || tCount + 1 > MAX_TRIANGLES) {
                meshlets.add(finish(positions, outVertices, outTriangles, vTotal, tTotal, vCount, tCount));
                for (int i = 0; i < vCount; i++) local[current[i]] = -1;
                vTotal += vCount; tTotal += tCount * 3;
                vCount = 0; tCount = 0;
            }
            for (int k = 0; k < 3; k++) {
                if (local[tri[k]] < 0) {
                    local[tri[k]] = vCount;
                    current[vCount] = tri[k];
                    outVertices[vTotal + vCount] = tri[k];
                    vCount++;
                }
                outTriangles[tTotal + tCount * 3 + k] = (byte) local[tri[k]];
            }
            tCount++;
        }
        if (tCount > 0) {
            meshlets.add(finish(positions, outVertices, outTriangles, vTotal, tTotal, vCount, tCount));
            vTotal += vCount; tTotal += tCount * 3;
        }

        Result r = new Result();
        r.meshletVertices = java.util.Arrays.copyOf(outVertices, vTotal);
        r.meshletTriangles = java.util.Arrays.copyOf(outTriangles, tTotal);
        r.meshlets = meshlets.toArray(new Meshlet[0]);
        return r;
    }

    /** Fills offsets and culling bounds of the meshlet that was just completed. */
    private static Meshlet finish(float[] p, int[] verts, byte[] tris, int vOff, int tOff, int vCount, int tCount) {
        Meshlet m = new Meshlet();
        m.vertexOffset = vOff; m.vertexCount = vCount; m.triangleOffset = tOff; m.triangleCount = tCount;

        // bounding sphere: centre of the bounding box, radius = farthest vertex
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (int i = 0; i < vCount; i++) {
            int v = verts[vOff + i] * 3;
            minX = Math.min(minX, p[v]); maxX = Math.max(maxX, p[v]);
            minY = Math.min(minY, p[v + 1]); maxY = Math.max(maxY, p[v + 1]);
            minZ = Math.min(minZ, p[v + 2]); maxZ = Math.max(maxZ, p[v + 2]);
        }
        m.cx = (minX + maxX) * 0.5f; m.cy = (minY + maxY) * 0.5f; m.cz = (minZ + maxZ) * 0.5f;
        float r2 = 0;
        for (int i = 0; i < vCount; i++) {
            int v = verts[vOff + i] * 3;
            float dx = p[v] - m.cx, dy = p[v + 1] - m.cy, dz = p[v + 2] - m.cz;
            r2 = Math.max(r2, dx * dx + dy * dy + dz * dz);
        }
        m.radius = (float) Math.sqrt(r2);

        // normal cone: axis = sum of unit triangle normals, cutoff = sqrt(1 - minDot^2)
        float[] nx = new float[tCount], ny = new float[tCount], nz = new float[tCount];
        int used = 0;
        double sx = 0, sy = 0, sz = 0;
        for (int t = 0; t < tCount; t++) {
            int a = verts[vOff + (tris[tOff + t * 3] & 0xFF)] * 3;
            int b = verts[vOff + (tris[tOff + t * 3 + 1] & 0xFF)] * 3;
            int c = verts[vOff + (tris[tOff + t * 3 + 2] & 0xFF)] * 3;
            double ux = p[b] - p[a], uy = p[b + 1] - p[a + 1], uz = p[b + 2] - p[a + 2];
            double wx = p[c] - p[a], wy = p[c + 1] - p[a + 1], wz = p[c + 2] - p[a + 2];
            double x = uy * wz - uz * wy, y = uz * wx - ux * wz, z = ux * wy - uy * wx;
            double len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1e-12) continue;                          // degenerate triangle: draws nothing, ignore
            nx[used] = (float) (x / len); ny[used] = (float) (y / len); nz[used] = (float) (z / len);
            sx += nx[used]; sy += ny[used]; sz += nz[used];
            used++;
        }
        double sl = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (used == 0 || sl < 1e-12) return m;                  // no usable cone: never culled by it
        float ax = (float) (sx / sl), ay = (float) (sy / sl), az = (float) (sz / sl);
        float minDot = 1f;
        for (int i = 0; i < used; i++) minDot = Math.min(minDot, ax * nx[i] + ay * ny[i] + az * nz[i]);
        if (minDot > 0.1f) {                                    // wide cones (minDot <= 0.1) cull almost nothing
            m.ax = ax; m.ay = ay; m.az = az;
            m.coneCutoff = (float) Math.sqrt(1.0 - (double) minDot * minDot);
        }
        return m;
    }
}
