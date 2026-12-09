package net.supersonic.mesh;

import net.supersonic.mesh.core.MeshletBuilder;
import net.supersonic.mesh.core.MeshletCuller;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Plain self test: {@code gradle selfTest}. Exits with 1 on the first failure. */
public final class SelfTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            System.err.println("FAILED: " + what);
            System.exit(1);
        }
    }

    /** A grid of n*n quads in the XY plane, facing +Z, 2 triangles per quad. */
    private static float[] gridPositions(int n) {
        float[] p = new float[(n + 1) * (n + 1) * 3];
        for (int y = 0; y <= n; y++) for (int x = 0; x <= n; x++) {
            int i = (y * (n + 1) + x) * 3;
            p[i] = x; p[i + 1] = y; p[i + 2] = 0;
        }
        return p;
    }

    private static int[] gridIndices(int n) {
        int[] idx = new int[n * n * 6];
        int k = 0;
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int a = y * (n + 1) + x, b = a + 1, c = a + (n + 1), d = c + 1;
            idx[k++] = a; idx[k++] = b; idx[k++] = d;           // counter clockwise seen from +Z
            idx[k++] = a; idx[k++] = d; idx[k++] = c;
        }
        return idx;
    }

    private static List<String> triangleSet(int[] indices) {
        List<String> out = new ArrayList<>();
        for (int t = 0; t < indices.length; t += 3) out.add(indices[t] + "," + indices[t + 1] + "," + indices[t + 2]);
        out.sort(null);
        return out;
    }

    private static void builder() {
        int n = 50;                                              // 5000 triangles
        float[] pos = gridPositions(n);
        int[] idx = gridIndices(n);
        MeshletBuilder.Result r = MeshletBuilder.build(pos, idx);

        check(r.triangleCount() == idx.length / 3, "every triangle ends up in a meshlet");
        int vSum = 0, tSum = 0;
        for (MeshletBuilder.Meshlet m : r.meshlets) {
            check(m.vertexCount >= 1 && m.vertexCount <= MeshletBuilder.MAX_VERTICES, "vertex limit");
            check(m.triangleCount >= 1 && m.triangleCount <= MeshletBuilder.MAX_TRIANGLES, "triangle limit");
            check(m.vertexOffset == vSum && m.triangleOffset == tSum * 3, "offsets are contiguous");
            vSum += m.vertexCount; tSum += m.triangleCount;
        }
        check(vSum == r.meshletVertices.length, "vertex array size");

        // rebuild the original triangles from the meshlets: must be the same set, same winding
        int[] rebuilt = new int[idx.length];
        int k = 0;
        for (MeshletBuilder.Meshlet m : r.meshlets) {
            for (int t = 0; t < m.triangleCount; t++) for (int c = 0; c < 3; c++) {
                int local = r.meshletTriangles[m.triangleOffset + t * 3 + c] & 0xFF;
                check(local < m.vertexCount, "local index inside the meshlet");
                rebuilt[k++] = r.meshletVertices[m.vertexOffset + local];
            }
        }
        check(Arrays.equals(rebuilt, idx), "meshlets reproduce the input exactly (order and winding)");
        check(triangleSet(rebuilt).equals(triangleSet(idx)), "same triangle set");

        // bounding sphere contains every vertex of its meshlet
        for (MeshletBuilder.Meshlet m : r.meshlets) {
            for (int i = 0; i < m.vertexCount; i++) {
                int v = r.meshletVertices[m.vertexOffset + i] * 3;
                double d = Math.sqrt(Math.pow(pos[v] - m.cx, 2) + Math.pow(pos[v + 1] - m.cy, 2) + Math.pow(pos[v + 2] - m.cz, 2));
                check(d <= m.radius + 1e-4, "bounding sphere contains the vertices");
            }
        }
        // a flat surface facing +Z has a perfectly narrow cone
        check(r.meshlets[0].az > 0.99f && r.meshlets[0].coneCutoff < 0.01f, "flat meshlet: axis +Z, cutoff ~0");

        // edge cases
        check(MeshletBuilder.build(new float[0], new int[0]).meshlets.length == 0, "empty input");
        MeshletBuilder.Result one = MeshletBuilder.build(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, new int[]{0, 1, 2});
        check(one.meshlets.length == 1 && one.meshlets[0].vertexCount == 3, "single triangle");
        MeshletBuilder.Result degenerate = MeshletBuilder.build(new float[]{0, 0, 0, 1, 0, 0}, new int[]{0, 0, 1});
        check(degenerate.meshlets.length == 1 && degenerate.meshlets[0].vertexCount == 2
                && degenerate.meshlets[0].coneCutoff == 1f, "degenerate triangle: no cone, shared vertices counted once");
        boolean threw = false;
        try { MeshletBuilder.build(new float[9], new int[]{0, 1, 3}); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "bad index rejected");
        // 64 distinct vertices per meshlet limit: a triangle fan needs a new meshlet after 62 triangles
        float[] fan = new float[(100 + 1) * 3];
        int[] fi = new int[99 * 3];
        for (int i = 1; i <= 99; i++) { fan[i * 3] = i; fan[i * 3 + 1] = i % 3; }
        for (int i = 0; i < 99; i++) { fi[i * 3] = 0; fi[i * 3 + 1] = i + 1; fi[i * 3 + 2] = i + 2 > 99 ? 1 : i + 2; }
        for (MeshletBuilder.Meshlet m : MeshletBuilder.build(fan, fi).meshlets) check(m.vertexCount <= 64, "fan vertex limit");
    }

    private static void packing() {
        MeshletBuilder.Result r = MeshletBuilder.build(gridPositions(20), gridIndices(20));
        int[] tris = r.packTriangles();
        int[] info = r.packInfo();
        check(tris.length == r.triangleCount(), "one word per triangle");
        check(info.length == r.meshlets.length * MeshletBuilder.INFO_WORDS && MeshletBuilder.INFO_WORDS == 12, "12 words per meshlet");
        for (int i = 0; i < r.meshlets.length; i++) {
            MeshletBuilder.Meshlet m = r.meshlets[i];
            int o = i * 12;
            check(info[o] == m.vertexOffset && info[o + 1] == m.vertexCount, "info: vertex slice");
            check(info[o + 2] * 3 == m.triangleOffset && info[o + 3] == m.triangleCount, "info: triangle offset is counted in triangles");
            check(Float.intBitsToFloat(info[o + 4]) == m.cx && Float.intBitsToFloat(info[o + 7]) == m.radius, "info: sphere");
            check(Float.intBitsToFloat(info[o + 10]) == m.az && Float.intBitsToFloat(info[o + 11]) == m.coneCutoff, "info: cone");
            for (int t = 0; t < m.triangleCount; t++) {
                int w = tris[m.triangleOffset / 3 + t];
                for (int c = 0; c < 3; c++)
                    check(((w >> (8 * c)) & 0xFF) == (r.meshletTriangles[m.triangleOffset + t * 3 + c] & 0xFF), "packed triangle");
                check((w >>> 24) == 0, "top byte unused");
            }
        }
        // the HLSL reads uint words: Java ints reinterpreted as unsigned must keep the vertex indices intact
        for (MeshletBuilder.Meshlet m : r.meshlets) check(m.vertexCount <= 64 && m.triangleCount <= 124, "limits the HLSL arrays rely on");
    }

    /** Right handed perspective camera at (cx,cy,cz) looking at -Z, row-major view*projection. */
    private static float[] viewProj(float cx, float cy, float cz) {
        return viewProj(cx, cy, cz, false);
    }

    /** lookBack = the camera looks towards +Z instead of -Z (rotated 180 degrees around Y). */
    private static float[] viewProj(float cx, float cy, float cz, boolean lookBack) {
        float fov = (float) Math.toRadians(70), aspect = 16f / 9f, near = 0.1f, far = 100f;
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

    private static void culler() {
        MeshletCuller cull = new MeshletCuller(viewProj(0, 0, 10));     // camera 10 units in front of the XY plane
        check(cull.sphereVisible(0, 0, 0, 1), "sphere in front of the camera is visible");
        check(!cull.sphereVisible(0, 0, 50, 1), "sphere behind the camera is culled");
        check(!cull.sphereVisible(0, 0, -200, 1), "sphere beyond the far plane is culled");
        check(!cull.sphereVisible(500, 0, 0, 1), "sphere far to the side is culled");
        check(cull.sphereVisible(500, 0, 0, 600), "a huge sphere reaching the view is visible");

        MeshletBuilder.Result r = MeshletBuilder.build(gridPositions(4), gridIndices(4));
        int[] visible = new int[r.meshlets.length];
        // grid spans (0..4, 0..4, 0); camera looks along -Z from +Z side: the surface faces the camera
        MeshletCuller front = new MeshletCuller(viewProj(2, 2, 10));
        check(front.cull(r, 2, 2, 10, visible) == r.meshlets.length, "front facing, inside the view: all visible");
        // same surface seen from behind: inside the view, so only the normal cone can remove it
        MeshletCuller behind = new MeshletCuller(viewProj(2, 2, -10, true));
        for (MeshletBuilder.Meshlet m : r.meshlets) {
            check(behind.sphereVisible(m.cx, m.cy, m.cz, m.radius), "seen from behind: still inside the frustum");
            check(MeshletCuller.backFacing(m, 2, 2, -10), "seen from behind: back facing");
            check(!MeshletCuller.backFacing(m, 2, 2, 10), "seen from the front: not back facing");
        }
        check(behind.cull(r, 2, 2, -10, visible) == 0, "seen from behind: back face culled");
        check(new MeshletCuller(viewProj(2000, 2000, 10)).cull(r, 2000, 2000, 10, visible) == 0, "outside the frustum: nothing drawn");
    }

    private static void link() {
        Map<String, Object> m = LauncherLink.parseFlat(
                "{ \"version\": 1, \"mode\": \"mesh\", \"gpu\": \"RTX \\\"4060\\\"\", \"uma\": null, \"ok\": true, \"x\": -2.5e1 }");
        check("mesh".equals(m.get("mode")) && "RTX \"4060\"".equals(m.get("gpu")), "strings and escapes");
        check(Double.valueOf(1).equals(m.get("version")) && m.containsKey("uma") && m.get("uma") == null, "numbers and null");
        check(Boolean.TRUE.equals(m.get("ok")) && Double.valueOf(-25).equals(m.get("x")), "booleans and exponents");
        Map<String, Object> again = LauncherLink.parseFlat(LauncherLink.toJson(m));
        check(again.equals(m), "round trip");
        check(LauncherLink.parseFlat("{}").isEmpty(), "empty object");
        boolean threw = false;
        try { LauncherLink.parseFlat("{\"a\" 1}"); } catch (RuntimeException e) { threw = true; }
        check(threw, "garbage rejected");
        check(LauncherLink.readRequest().isEmpty(), "no -D argument: empty request");
        check(!NativeBridge.load() || System.getProperty("os.name").toLowerCase().contains("win"), "native library only on Windows");
    }

    public static void main(String[] args) {
        builder();
        packing();
        culler();
        link();
        System.out.println("SelfTest OK (" + checks + " checks)");
    }
}
