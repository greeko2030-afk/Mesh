#pragma once
// Direct3D 12 mesh shader renderer (milestone 2): draws meshlets offscreen and reads the result back.
#include <cstddef>
#include <cstdint>
#include <string>

struct RenderInput {
    const float*    positions;        // x,y,z per vertex
    size_t          vertexCount;
    const uint32_t* meshletVertices;  // global vertex index per meshlet vertex
    size_t          meshletVertexCount;
    const uint32_t* packedTriangles;  // a | b << 8 | c << 16, one uint per triangle
    size_t          triangleCount;
    const uint32_t* meshletInfo;      // 12 words per meshlet (see MeshletBuilder.packInfo)
    size_t          meshletCount;
    float           viewProj[16];     // row-major, OpenGL clip space
    float           camera[3];
    uint32_t        width, height;
};

// Flat JSON: {"ok":true,"visible":N,"pixels":P,"width":W,"height":H} or {"ok":false,"error":"..."}.
std::string render_test(const RenderInput& in);
