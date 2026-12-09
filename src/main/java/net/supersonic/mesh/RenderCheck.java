package net.supersonic.mesh;

import net.supersonic.mesh.core.MeshletBuilder;
import net.supersonic.mesh.core.MeshletCuller;

import java.util.Map;

/**
 * Proves that the GPU path really works: renders a test surface through the D3D12 mesh shader pipeline and compares
 * the amplification shader's culling with {@link MeshletCuller} (the CPU reference).
 */
public final class RenderCheck {
    public static final class Outcome {
        public final boolean ok;
        public final String message;

        Outcome(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private static final int WIDTH = 256, HEIGHT = 144;

    private RenderCheck() {}

    /** A flat grid of n x n quads in the XY plane, facing +Z. */
    static float[] gridPositions(int n) {
        float[] p = new float[(n + 1) * (n + 1) * 3];
        for (int y = 0; y <= n; y++) for (int x = 0; x <= n; x++) {
            int i = (y * (n + 1) + x) * 3;
            p[i] = x; p[i + 1] = y;
        }
        return p;
    }

    static int[] gridIndices(int n) {
        int[] idx = new int[n * n * 6];
        int k = 0;
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int a = y * (n + 1) + x, b = a + 1, c = a + (n + 1), d = c + 1;
            idx[k++] = a; idx[k++] = b; idx[k++] = d;
            idx[k++] = a; idx[k++] = d; idx[k++] = c;
        }
        return idx;
    }

    /** Row-major view * projection, camera looking along -Z (or +Z when lookBack), OpenGL clip space. */
    public static float[] viewProj(float cx, float cy, float cz, boolean lookBack) {
        float fov = (float) Math.toRadians(70), aspect = (float) WIDTH / HEIGHT, near = 0.1f, far = 100f;
        float f = (float) (1.0 / Math.tan(fov / 2));
        float[] proj = {
                f / aspect, 0, 0, 0,
                0, f, 0, 0,
                0, 0, (far + near) / (near - far), 2 * far * near / (near - far),
                0, 0, -1, 0};
        float[] view = lookBack
                ? new float[]{-1, 0, 0, cx, 0, 1, 0, -cy, 0, 0, -1, cz, 0, 0, 0, 1}
                : new float[]{1, 0, 0, -cx, 0, 1, 0, -cy, 0, 0, 1, -cz, 0, 0, 0, 1};
        float[] out = new float[16];
        for (int r = 0; r < 4; r++) for (int c = 0; c < 4; c++) {
            float s = 0;
            for (int k = 0; k < 4; k++) s += proj[r * 4 + k] * view[k * 4 + c];
            out[r * 4 + c] = s;
        }
        return out;
    }

    private static Map<String, Object> render(MeshletBuilder.Result r, float[] pos, float[] vp, float[] cam) {
        String json = NativeBridge.renderTest(pos, r.meshletVertices, r.packTriangles(), r.packInfo(), r.meshlets.length,
                vp, cam, WIDTH, HEIGHT);
        return LauncherLink.parseFlat(json);
    }

    private static int num(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number ? ((Number) v).intValue() : -1;
    }

    /** Needs the native library to be loaded. Never throws. */
    public static Outcome run() {
        try {
            int n = 40;                                          // 3200 triangles, about 40 meshlets
            float[] pos = gridPositions(n);
            MeshletBuilder.Result r = MeshletBuilder.build(pos, gridIndices(n));

            // A: camera close to the middle of the surface, looking at it: only part of the grid is inside the view
            float[] camA = {20, 20, 10};
            float[] vpA = viewProj(camA[0], camA[1], camA[2], false);
            int[] visible = new int[r.meshlets.length];
            int cpuA = new MeshletCuller(vpA).cull(r, camA[0], camA[1], camA[2], visible);
            Map<String, Object> a = render(r, pos, vpA, camA);
            if (!Boolean.TRUE.equals(a.get("ok"))) return new Outcome(false, String.valueOf(a.get("error")));
            int gpuA = num(a, "visible"), pixelsA = num(a, "pixels");
            if (Math.abs(gpuA - cpuA) > 1) return new Outcome(false, "GPU culled " + gpuA + " meshlets, CPU " + cpuA);
            if (gpuA == 0 || pixelsA <= 0) return new Outcome(false, "nothing was drawn (visible " + gpuA + ", pixels " + pixelsA + ")");

            // B: the same surface seen from behind: every meshlet is back facing, nothing may be drawn
            float[] camB = {20, 20, -10};
            Map<String, Object> b = render(r, pos, viewProj(camB[0], camB[1], camB[2], true), camB);
            if (!Boolean.TRUE.equals(b.get("ok"))) return new Outcome(false, String.valueOf(b.get("error")));
            if (num(b, "visible") != 0 || num(b, "pixels") != 0)
                return new Outcome(false, "back face culling failed (visible " + num(b, "visible") + ", pixels " + num(b, "pixels") + ")");

            return new Outcome(true, "mesh shader draw OK: " + gpuA + "/" + r.meshlets.length + " meshlets visible, "
                    + pixelsA + " pixels, back face culling OK");
        } catch (Throwable t) {
            return new Outcome(false, "render check crashed: " + t);
        }
    }
}
