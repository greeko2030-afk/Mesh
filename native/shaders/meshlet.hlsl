// Supersonic Mesh - meshlet pipeline (Shader Model 6.5)
//   amplification shader : one group handles 32 meshlets, culls them (frustum + back face cone) and launches
//                          one mesh shader group per surviving meshlet
//   mesh shader          : one group per meshlet, writes up to 64 vertices / 124 triangles
//   pixel shader         : flat colour per meshlet (test output)
//
// The culling maths is the same as core/MeshletCuller.java; keep both in sync.
// The matrix uses the OpenGL clip convention (z in -w..w, same as Minecraft); the vertex stage remaps z to the
// Direct3D range (0..w). Front faces are counter clockwise.

struct Meshlet
{
    uint   vertexOffset;      // into MeshletVertices
    uint   vertexCount;
    uint   triangleOffset;    // into PackedTriangles (one uint per triangle)
    uint   triangleCount;
    float3 center;            // bounding sphere
    float  radius;
    float3 axis;              // normal cone axis (zero when unused)
    float  cutoff;            // 1 = never cull by the cone
};

cbuffer Constants : register(b0)
{
    row_major float4x4 ViewProj;
    float3 Camera;
    uint   MeshletCount;
};

StructuredBuffer<float3>   Vertices        : register(t0);
StructuredBuffer<uint>     MeshletVertices : register(t1);
StructuredBuffer<uint>     PackedTriangles : register(t2);   // a | b << 8 | c << 16
StructuredBuffer<Meshlet>  Meshlets        : register(t3);
RWStructuredBuffer<uint>   Stats           : register(u0);   // Stats[0] = meshlets that survived culling

struct Payload
{
    uint meshlets[32];
};

struct VertexOut
{
    float4 position : SV_Position;
    nointerpolation float3 color : COLOR0;
};

bool SphereVisible(float3 c, float r)
{
    float4 planes[6];
    planes[0] = ViewProj[3] + ViewProj[0];   // left
    planes[1] = ViewProj[3] - ViewProj[0];   // right
    planes[2] = ViewProj[3] + ViewProj[1];   // bottom
    planes[3] = ViewProj[3] - ViewProj[1];   // top
    planes[4] = ViewProj[3] + ViewProj[2];   // near
    planes[5] = ViewProj[3] - ViewProj[2];   // far

    [unroll]
    for (uint i = 0; i < 6; i++)
    {
        float len = length(planes[i].xyz);
        if (len < 1e-12) len = 1.0;
        if ((dot(planes[i].xyz, c) + planes[i].w) / len < -r)
            return false;
    }
    return true;
}

bool BackFacing(Meshlet m)
{
    if (m.cutoff >= 1.0)
        return false;
    float3 d = m.center - Camera;
    return dot(d, m.axis) >= m.cutoff * length(d) + m.radius;
}

groupshared Payload s_payload;
groupshared uint    s_count;

// Not wave intrinsics on purpose: Intel iGPUs run a 32 thread group as several smaller waves,
// where WavePrefixCountBits would count wrongly. A groupshared counter is correct everywhere.
[numthreads(32, 1, 1)]
void ASMain(uint gtid : SV_GroupIndex, uint dtid : SV_DispatchThreadID)
{
    if (gtid == 0)
        s_count = 0;
    GroupMemoryBarrierWithGroupSync();

    if (dtid < MeshletCount)
    {
        Meshlet m = Meshlets[dtid];
        if (SphereVisible(m.center, m.radius) && !BackFacing(m))
        {
            uint slot;
            InterlockedAdd(s_count, 1, slot);
            s_payload.meshlets[slot] = dtid;
        }
    }
    GroupMemoryBarrierWithGroupSync();

    if (gtid == 0 && s_count > 0)
    {
        uint ignored;
        InterlockedAdd(Stats[0], s_count, ignored);
    }
    DispatchMesh(s_count, 1, 1, s_payload);
}

[outputtopology("triangle")]
[numthreads(128, 1, 1)]
void MSMain(uint gtid : SV_GroupIndex,
            uint gid : SV_GroupID,
            in payload Payload payload,
            out vertices VertexOut verts[64],
            out indices uint3 tris[124])
{
    uint mi = payload.meshlets[gid];
    Meshlet m = Meshlets[mi];
    SetMeshOutputCounts(m.vertexCount, m.triangleCount);

    if (gtid < m.vertexCount)
    {
        float3 p = Vertices[MeshletVertices[m.vertexOffset + gtid]];
        float4 clip = mul(ViewProj, float4(p, 1.0));
        clip.z = 0.5 * (clip.z + clip.w);                       // OpenGL depth range -> Direct3D range
        verts[gtid].position = clip;
        verts[gtid].color = float3(frac(mi * 0.61803) * 0.8 + 0.2,
                                   frac(mi * 0.31337 + 0.3) * 0.8 + 0.2,
                                   frac(mi * 0.70711 + 0.6) * 0.8 + 0.2);
    }
    if (gtid < m.triangleCount)
    {
        uint t = PackedTriangles[m.triangleOffset + gtid];
        tris[gtid] = uint3(t & 0xFF, (t >> 8) & 0xFF, (t >> 16) & 0xFF);
    }
}

float4 PSMain(VertexOut input) : SV_Target
{
    return float4(input.color, 1.0);
}
