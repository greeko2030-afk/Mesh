package net.supersonic.mesh;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * Loads the native Direct3D 12 part (ssm_native.dll, built from /native) and exposes it through JNI.
 * Windows x64 only; on every other system {@link #load()} returns false and the mod stays in fallback mode.
 */
public final class NativeBridge {
    private static boolean loaded;

    private NativeBridge() {}

    /** Asks the first hardware GPU about D3D12 mesh shader support. Returns a flat JSON object. */
    public static native String probe();

    /**
     * Draws the meshlets with the real D3D12 mesh shader pipeline into a small offscreen target and reads it back.
     * Returns {"ok":true,"visible":N,"pixels":P,...} or {"ok":false,"error":"..."}.
     *
     * @param meshletInfo {@link net.supersonic.mesh.core.MeshletBuilder.Result#packInfo()}
     * @param viewProj    row-major 4x4, OpenGL clip space
     * @param camera      x,y,z
     */
    public static native String renderTest(float[] positions, int[] meshletVertices, int[] packedTriangles,
                                           int[] meshletInfo, int meshletCount, float[] viewProj, float[] camera,
                                           int width, int height);

    public static synchronized boolean load() {
        if (loaded) return true;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win") || !(arch.equals("amd64") || arch.equals("x86_64"))) return false;
        try (InputStream in = NativeBridge.class.getResourceAsStream("/natives/windows-x64/ssm_native.dll")) {
            if (in == null) return false;                       // jar built without the DLL
            Path dir = Files.createTempDirectory("supersonic-mesh");
            Path dll = dir.resolve("ssm_native.dll");
            Files.copy(in, dll, StandardCopyOption.REPLACE_EXISTING);
            dll.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            System.load(dll.toAbsolutePath().toString());
            loaded = true;
        } catch (IOException | UnsatisfiedLinkError | SecurityException e) {
            loaded = false;
        }
        return loaded;
    }
}
