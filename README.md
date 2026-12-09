# Supersonic Mesh Shader (mod + native part)

Mesh shader style rendering for the Supersonic Client. Works together with the launcher (`mesh.py`), the same way
the D3D12 mod does. **Milestone 2** (this version): a real D3D12 mesh shader pipeline (amplification + mesh + pixel shader) that is
proven at start-up by an offscreen test render. It does **not draw into the game yet**, so FPS is unchanged.
Chunk rendering through meshlets is milestone 3.

## What is in here
| Part | What it does |
|---|---|
| `core/MeshletBuilder` | Splits triangle meshes into meshlets (<= 64 vertices, <= 124 triangles) with bounding sphere + normal cone |
| `core/MeshletCuller` | CPU reference of the task shader: frustum + back face culling per meshlet |
| `LauncherLink` | Reads `mesh_request.json` from the launcher, writes `mesh_state.json` back |
| `NativeBridge` + `native/ssm_native.cpp` | JNI + Direct3D 12 check: Mesh Shader Tier 1 and Shader Model 6.5 |
| `native/shaders/meshlet.hlsl` | Amplification shader (32 meshlets per group, frustum + cone culling), mesh shader (64 vertices / 124 triangles), pixel shader |
| `native/renderer.cpp` | Device, root signature, mesh pipeline state, buffers, `DispatchMesh`, offscreen target + readback |
| `RenderCheck` | Renders a test surface on the GPU and compares the GPU culling with `MeshletCuller` (front: part visible, behind: nothing) |
| `SupersonicMesh` | Fabric/Quilt client entry point (touches no Minecraft class, so one jar fits 1.21+ and 26.x) |

## Build (GitHub Actions does everything)
1. Create the repo `greeko2030-afk/SupersonicMesh`, push this folder.
2. Actions builds the DLL (MSVC) and the jar and runs the self test.
3. Tag a release (`git tag v0.1.0 && git push --tags`): the jar `supersonic-mesh-0.1.0.jar` is attached to the release.
4. The launcher downloads `mesh_mod_url` (Settings default in `backend.py`:
   `.../SupersonicMesh/releases/latest/download/supersonic-mesh-0.1.0.jar`). When you release another version,
   change that URL (or keep the file name).

Local: `./gradlew build` (needs `native/build/Release/ssm_native.dll` copied to `src/main/resources/natives/windows-x64/`
for the Direct3D part; without the DLL the mod reports "failed" and the launcher falls back).

## How the launcher decides
1. Launcher asks Windows (DXGI + D3D12, ctypes) about the GPU: mesh shader tier, Shader Model, UMA.
2. Supported + Settings "Mesh Shader = Auto": the jar is installed, `mesh_request.json` is written, `-Dsupersonic.mesh.request=...`
   and `-Dsupersonic.mesh.state=...` are added to the JVM arguments.
3. Not supported (older Intel Xe iGPU, old driver, no Windows...): the jar is removed, the normal renderer runs.
4. After the game: the launcher reads `mesh_state.json`. Two `failed` runs in a row switch the mesh path off
   until you press Settings > Check GPU.

## What is verified, what is not
Verified without a GPU: the Java core (23,789 self test checks), the JNI symbols, `renderer.cpp` type-checked against
Microsoft's DirectX-Headers, the CMake dxc + embed chain (with a fake compiler), the Java/launcher handshake.
**Not verified:** the HLSL has never been compiled and the pipeline never ran on a GPU (no Windows/GPU/dxc where it was
written). The first CI run compiles the HLSL with the Windows SDK dxc (a shader error fails the build with the line number);
the first run on a mesh-shader GPU shows the result in `latest.log`: `Mesh shader render check: ...`.
If you get an HLSL or D3D12 error, send the message and it is fixed from that.

## Roadmap
- M2 (done): native D3D12 mesh shader pipeline + render check
- M3: chunk geometry -> meshlets -> GPU culling + draw, with the normal renderer as fallback
- M4: Settings, shader cache integration, NeoForge, more Minecraft versions
