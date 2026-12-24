cmake_minimum_required(VERSION 3.24)

project(PonyChaosDesktop VERSION 0.1.1 LANGUAGES CXX)

if(NOT WIN32)
    message(FATAL_ERROR "Pony Chaos Desktop currently targets Windows 10/11.")
endif()

add_executable(PonyChaosDesktop WIN32 src/main.cpp)
target_compile_features(PonyChaosDesktop PRIVATE cxx_std_17)
target_compile_definitions(PonyChaosDesktop PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX)
target_link_libraries(PonyChaosDesktop PRIVATE d2d1 dwrite windowscodecs ole32 shell32 shlwapi advapi32 propsys)

if(MSVC)
    target_compile_options(PonyChaosDesktop PRIVATE /W4 /permissive- /EHsc /Zc:__cplusplus /utf-8)
    # Link the MSVC runtime statically so the portable ZIP does not depend on
    # a separately installed Visual C++ Redistributable.
    set_property(TARGET PonyChaosDesktop PROPERTY
        MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>"
    )
endif()

set_target_properties(PonyChaosDesktop PROPERTIES
    OUTPUT_NAME "PonyChaosDesktop"
    RUNTIME_OUTPUT_DIRECTORY "package"
    RUNTIME_OUTPUT_DIRECTORY_RELEASE "package"
    RUNTIME_OUTPUT_DIRECTORY_RELWITHDEBINFO "package"
)
