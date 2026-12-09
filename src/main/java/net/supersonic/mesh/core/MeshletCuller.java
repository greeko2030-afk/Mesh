package net.supersonic.mesh.core;

/**
 * CPU reference of what the task shader does on the GPU: frustum + back face cone culling per meshlet.
 * The GPU version (milestone 3) must give the same answers; the self test pins them down.
 */
public final class MeshletCuller {
    private final float[] planes = new float[24];             // 6 planes: a,b,c,d (normal points inside)

    /**
     * @param viewProj row-major 4x4 matrix (clip = M * (x,y,z,1)), OpenGL clip space (-w..w)
     */
    public MeshletCuller(float[] viewProj) {
        if (viewProj.length != 16) throw new IllegalArgumentException("need 16 floats");
        float[] m = viewProj;
        set(0, m[12] + m[0], m[13] + m[1], m[14] + m[2], m[15] + m[3]);     // left
        set(1, m[12] - m[0], m[13] - m[1], m[14] - m[2], m[15] - m[3]);     // right
        set(2, m[12] + m[4], m[13] + m[5], m[14] + m[6], m[15] + m[7]);     // bottom
        set(3, m[12] - m[4], m[13] - m[5], m[14] - m[6], m[15] - m[7]);     // top
        set(4, m[12] + m[8], m[13] + m[9], m[14] + m[10], m[15] + m[11]);   // near
        set(5, m[12] - m[8], m[13] - m[9], m[14] - m[10], m[15] - m[11]);   // far
    }

    private void set(int i, float a, float b, float c, float d) {
        float len = (float) Math.sqrt(a * a + b * b + c * c);
        if (len < 1e-12f) len = 1f;
        planes[i * 4] = a / len; planes[i * 4 + 1] = b / len; planes[i * 4 + 2] = c / len; planes[i * 4 + 3] = d / len;
    }

    public boolean sphereVisible(float x, float y, float z, float r) {
        for (int i = 0; i < 6; i++) {
            if (planes[i * 4] * x + planes[i * 4 + 1] * y + planes[i * 4 + 2] * z + planes[i * 4 + 3] < -r) return false;
        }
        return true;
    }

    /** True when every triangle of the meshlet faces away from the camera. */
    public static boolean backFacing(MeshletBuilder.Meshlet m, float camX, float camY, float camZ) {
        if (m.coneCutoff >= 1f) return false;
        float dx = m.cx - camX, dy = m.cy - camY, dz = m.cz - camZ;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        return dx * m.ax + dy * m.ay + dz * m.az >= m.coneCutoff * len + m.radius;
    }

    /**
     * @param visible receives the indices of the meshlets that must be drawn (capacity >= meshlets.length)
     * @return how many meshlets are visible
     */
    public int cull(MeshletBuilder.Result r, float camX, float camY, float camZ, int[] visible) {
        int n = 0;
        for (int i = 0; i < r.meshlets.length; i++) {
            MeshletBuilder.Meshlet m = r.meshlets[i];
            if (!sphereVisible(m.cx, m.cy, m.cz, m.radius)) continue;
            if (backFacing(m, camX, camY, camZ)) continue;
            visible[n++] = i;
        }
        return n;
    }
}
