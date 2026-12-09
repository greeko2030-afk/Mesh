cmake_minimum_required(VERSION 3.16)
project(ssm_native CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(JNI REQUIRED)

set(GEN_DIR ${CMAKE_CURRENT_BINARY_DIR}/generated)
file(MAKE_DIRECTORY ${GEN_DIR})

if(WIN32)
    # dxc (DirectX Shader Compiler) turns meshlet.hlsl into signed DXIL; the bytes are embedded in the DLL.
    # Windows SDK 10.0.20348+ ships dxc.exe + dxil.dll. DXC_PATH (a folder) can point to another copy.
    set(_dxc_dirs "")
    if(DXC_PATH)
        file(TO_CMAKE_PATH "${DXC_PATH}" _dxc_given)
        list(APPEND _dxc_dirs "${_dxc_given}")
    endif()
    set(_sdk_roots "C:/Program Files (x86)/Windows Kits/10/bin" "C:/Program Files/Windows Kits/10/bin")
    foreach(_root IN LISTS _sdk_roots)
        file(GLOB _found "${_root}/*/x64/dxc.exe")
        list(SORT _found)
        list(REVERSE _found)                       # newest SDK first
        foreach(_file IN LISTS _found)
            get_filename_component(_dir "${_file}" DIRECTORY)
            list(APPEND _dxc_dirs "${_dir}")
        endforeach()
    endforeach()
    find_program(DXC_EXE NAMES dxc dxc.exe HINTS ${_dxc_dirs})
    if(NOT DXC_EXE)
        message(FATAL_ERROR "dxc.exe not found (looked in: ${_dxc_dirs}). Install the Windows 10/11 SDK (10.0.20348 or newer) or pass -DDXC_PATH=<folder of dxc.exe>.")
    endif()
    message(STATUS "Using dxc: ${DXC_EXE}")

    set(HLSL ${CMAKE_CURRENT_SOURCE_DIR}/shaders/meshlet.hlsl)
    add_custom_command(
        OUTPUT ${GEN_DIR}/shaders_dxil.h
        COMMAND ${DXC_EXE} -nologo -T as_6_5 -E ASMain -O3 -Fo ${GEN_DIR}/as.cso ${HLSL}
        COMMAND ${DXC_EXE} -nologo -T ms_6_5 -E MSMain -O3 -Fo ${GEN_DIR}/ms.cso ${HLSL}
        COMMAND ${DXC_EXE} -nologo -T ps_6_5 -E PSMain -O3 -Fo ${GEN_DIR}/ps.cso ${HLSL}
        COMMAND ${CMAKE_COMMAND} -DOUT=${GEN_DIR}/shaders_dxil.h "-DNAMES=as|ms|ps"
                "-DFILES=${GEN_DIR}/as.cso|${GEN_DIR}/ms.cso|${GEN_DIR}/ps.cso"
                -P ${CMAKE_CURRENT_SOURCE_DIR}/cmake/embed.cmake
        DEPENDS ${HLSL} ${CMAKE_CURRENT_SOURCE_DIR}/cmake/embed.cmake
        COMMENT "Compiling meshlet.hlsl (as_6_5, ms_6_5, ps_6_5)"
        VERBATIM)
    set_source_files_properties(renderer.cpp PROPERTIES OBJECT_DEPENDS ${GEN_DIR}/shaders_dxil.h)
endif()

add_library(ssm_native SHARED ssm_native.cpp renderer.cpp)
target_include_directories(ssm_native PRIVATE ${JNI_INCLUDE_DIRS} ${CMAKE_CURRENT_SOURCE_DIR} ${GEN_DIR})
set_target_properties(ssm_native PROPERTIES PREFIX "")        # ssm_native.dll, same name on every OS

if(WIN32)
    target_link_libraries(ssm_native PRIVATE d3d12 dxgi)
    if(MSVC)
        target_compile_options(ssm_native PRIVATE /W4 /EHsc)
        set_property(TARGET ssm_native PROPERTY MSVC_RUNTIME_LIBRARY "MultiThreaded")   # no VC++ redistributable needed
    endif()
endif()
