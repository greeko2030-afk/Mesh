// Supersonic Mesh - native part (milestone 1): asks the first hardware GPU whether Direct3D 12 mesh shaders
// work (Mesh Shader Tier 1 + Shader Model 6.5) and reports it to Java as a flat JSON object.
// Windows x64 only; other systems get a stub that says so, which keeps the project buildable everywhere.
#include <jni.h>

#include "renderer.h"

#include <algorithm>
#include <cstdio>
#include <string>
#include <vector>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <d3d12.h>
#include <dxgi1_4.h>
#include <wrl/client.h>
using Microsoft::WRL::ComPtr;
#endif

static std::string escape(const std::string& in) {
    std::string out;
    for (unsigned char c : in) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) { char buf[8]; std::snprintf(buf, sizeof buf, "\\u%04x", c); out += buf; }
                else out += static_cast<char>(c);
        }
    }
    return out;
}

static std::string failure(const std::string& why) {
    return "{\"mesh\":false,\"error\":\"" + escape(why) + "\"}";
}

#ifdef _WIN32
static std::string utf8(const wchar_t* wide) {
    int n = WideCharToMultiByte(CP_UTF8, 0, wide, -1, nullptr, 0, nullptr, nullptr);
    if (n <= 1) return "";
    std::string out(static_cast<size_t>(n - 1), '\0');
    WideCharToMultiByte(CP_UTF8, 0, wide, -1, &out[0], n, nullptr, nullptr);
    return out;
}

static std::string probe_gpu() {
    ComPtr<IDXGIFactory4> factory;
    if (FAILED(CreateDXGIFactory1(IID_PPV_ARGS(&factory)))) return failure("DXGI factory could not be created");

    // adapter 0 is the GPU Windows prefers, the one the game most likely renders with
    ComPtr<IDXGIAdapter1> adapter;
    DXGI_ADAPTER_DESC1 desc = {};
    for (UINT i = 0; factory->EnumAdapters1(i, &adapter) != DXGI_ERROR_NOT_FOUND; ++i) {
        adapter->GetDesc1(&desc);
        if (!(desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE)) break;
        adapter.Reset();
    }
    if (!adapter) return failure("no hardware GPU found");

    ComPtr<ID3D12Device> device;
    if (FAILED(D3D12CreateDevice(adapter.Get(), D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&device))))
        return failure("this GPU has no Direct3D 12 driver");

    D3D12_FEATURE_DATA_D3D12_OPTIONS7 o7 = {};
    bool mesh = SUCCEEDED(device->CheckFeatureSupport(D3D12_FEATURE_D3D12_OPTIONS7, &o7, sizeof o7)) &&
                o7.MeshShaderTier >= D3D12_MESH_SHADER_TIER_1;

    D3D12_FEATURE_DATA_SHADER_MODEL sm = {D3D_SHADER_MODEL_6_5};
    bool sm65 = SUCCEEDED(device->CheckFeatureSupport(D3D12_FEATURE_SHADER_MODEL, &sm, sizeof sm)) &&
                sm.HighestShaderModel >= D3D_SHADER_MODEL_6_5;

    std::string json = std::string("{\"mesh\":") + ((mesh && sm65) ? "true" : "false") +
                       ",\"adapter\":\"" + escape(utf8(desc.Description)) + "\"" +
                       ",\"shader_model\":\"" + (sm65 ? "6.5+" : "below 6.5") + "\"";
    if (!mesh) json += ",\"error\":\"GPU has no mesh shader hardware\"";
    else if (!sm65) json += ",\"error\":\"driver is older than Shader Model 6.5\"";
    return json + "}";
}
#else
static std::string probe_gpu() {
    return failure("the Direct3D 12 part only exists on Windows");
}
#endif

extern "C" JNIEXPORT jstring JNICALL Java_net_supersonic_mesh_NativeBridge_probe(JNIEnv* env, jclass) {
    std::string json;
    try {
        json = probe_gpu();
    } catch (...) {
        json = failure("unexpected native error");
    }
    return env->NewStringUTF(json.c_str());
}

template <typename T, typename Array, void (JNIEnv::*Get)(Array, jsize, jsize, T*)>
static bool read_array(JNIEnv* env, Array array, std::vector<T>& out) {
    if (!array) return false;
    jsize n = env->GetArrayLength(array);
    out.resize(static_cast<size_t>(n));
    if (n > 0) (env->*Get)(array, 0, n, out.data());
    return !env->ExceptionCheck();
}

// Draws the meshlets with the real mesh shader pipeline and reads the result back (see renderer.cpp).
extern "C" JNIEXPORT jstring JNICALL Java_net_supersonic_mesh_NativeBridge_renderTest(
        JNIEnv* env, jclass, jfloatArray positions, jintArray meshletVertices, jintArray packedTriangles,
        jintArray meshletInfo, jint meshletCount, jfloatArray viewProj, jfloatArray camera, jint width, jint height) {
    std::vector<float> pos, vp, cam;
    std::vector<jint> mv, tris, info;
    bool ok = read_array<float, jfloatArray, &JNIEnv::GetFloatArrayRegion>(env, positions, pos) &&
              read_array<jint, jintArray, &JNIEnv::GetIntArrayRegion>(env, meshletVertices, mv) &&
              read_array<jint, jintArray, &JNIEnv::GetIntArrayRegion>(env, packedTriangles, tris) &&
              read_array<jint, jintArray, &JNIEnv::GetIntArrayRegion>(env, meshletInfo, info) &&
              read_array<float, jfloatArray, &JNIEnv::GetFloatArrayRegion>(env, viewProj, vp) &&
              read_array<float, jfloatArray, &JNIEnv::GetFloatArrayRegion>(env, camera, cam);
    std::string json;
    if (!ok || vp.size() != 16 || cam.size() != 3 || width <= 0 || height <= 0 || meshletCount < 0 ||
        info.size() != static_cast<size_t>(meshletCount) * 12 || pos.size() % 3 != 0) {
        json = failure("bad arguments");
    } else {
        RenderInput in = {};
        in.positions = pos.data();
        in.vertexCount = pos.size() / 3;
        in.meshletVertices = reinterpret_cast<const uint32_t*>(mv.data());
        in.meshletVertexCount = mv.size();
        in.packedTriangles = reinterpret_cast<const uint32_t*>(tris.data());
        in.triangleCount = tris.size();
        in.meshletInfo = reinterpret_cast<const uint32_t*>(info.data());
        in.meshletCount = static_cast<size_t>(meshletCount);
        std::copy(vp.begin(), vp.end(), in.viewProj);
        std::copy(cam.begin(), cam.end(), in.camera);
        in.width = static_cast<uint32_t>(width);
        in.height = static_cast<uint32_t>(height);
        json = render_test(in);
    }
    return env->NewStringUTF(json.c_str());
}
