package net.supersonic.mesh;

import net.fabricmc.api.ClientModInitializer;

import java.util.Map;
import java.util.logging.Logger;

/**
 * Entry point: handshake with the launcher + proof that the D3D12 mesh shader pipeline works on this GPU.
 * Nothing is drawn into the game yet (chunk meshlet rendering is milestone 3), so the game looks and performs
 * exactly as without it; the state file tells the launcher whether the mesh path is usable.
 */
public final class SupersonicMesh implements ClientModInitializer {
    private static final Logger LOG = Logger.getLogger("supersonic-mesh");

    @Override
    public void onInitializeClient() {
        try {
            Map<String, Object> request = LauncherLink.readRequest();
            if (!"mesh".equals(request.get("mode"))) {
                String why = request.isEmpty() ? "started without the Supersonic launcher"
                        : String.valueOf(request.getOrDefault("reason", "launcher chose the normal renderer"));
                LOG.info("Mesh shader path off: " + why);
                LauncherLink.writeState("fallback", why, false);
                return;
            }
            if (!NativeBridge.load()) {
                LOG.warning("Mesh shader path off: native library could not be loaded");
                LauncherLink.writeState("failed", "native library could not be loaded", false);
                return;
            }
            Map<String, Object> probe = LauncherLink.parseFlat(NativeBridge.probe());
            if (!Boolean.TRUE.equals(probe.get("mesh"))) {
                String why = String.valueOf(probe.getOrDefault("error", "GPU reports no mesh shader support"));
                LOG.warning("Mesh shader path off: " + why);
                LauncherLink.writeState("failed", why, true);
                return;
            }
            LOG.info("Mesh shaders reported by " + probe.get("adapter") + ". Running the render check in the background.");
            // The render check builds a D3D12 pipeline (can take a moment): never delay the game start with it.
            Thread check = new Thread(() -> {
                RenderCheck.Outcome o = RenderCheck.run();
                LOG.info("Mesh shader render check: " + o.message);
                LauncherLink.writeState(o.ok ? "active" : "failed", o.ok ? "" : o.message, true);
            }, "supersonic-mesh-check");
            check.setDaemon(true);
            check.start();
        } catch (Throwable t) {                                 // never break the game start
            LOG.warning("Mesh shader path off: " + t);
            LauncherLink.writeState("failed", String.valueOf(t), false);
        }
    }
}
