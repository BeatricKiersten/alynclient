project(Alyn_SAMPMOBILE)

set(CMAKE_CXX_STANDARD 20)

if (${ANDROID_ABI} STREQUAL "armeabi-v7a")
    add_definitions(-DVER_x32=true)
elseif (${ANDROID_ABI} STREQUAL "arm64-v8a")
    add_definitions(-DVER_x32=false)
endif ()

file(GLOB INCLUDE_FILES
        *.h
        Game/*.h
        Game/**/*.h
        Java/*.h
        Net/*.h
        UI/*.h
        UI/**/*.h
        UI/**/**/*.h
        Voice/*.h
        Voice/**/*.h
        Voice/**/**/*.h
)

file(GLOB SOURCE_FILES
        *.cpp
        Game/*.cpp
        Game/**/*.cpp
        Java/*.cpp
        Net/*.cpp
        UI/*.cpp
        UI/**/*.cpp
        UI/**/**/*.cpp
        Voice/*.cpp
        Voice/**/*.cpp
        Voice/**/**/*.cpp
)

# Explicit: the offscreen HTML HUD experiment. Named here so an incremental
# build picks it up even if CMake does not re-glob new files.
list(FILTER SOURCE_FILES EXCLUDE REGEX "UI/HudTexture\\.cpp$")
list(APPEND SOURCE_FILES
        UI/HudTexture.cpp)

# Explicit: distance culling helper. New file, so name it for incremental builds.
list(FILTER SOURCE_FILES EXCLUDE REGEX "Game/Cull\\.cpp$")
list(APPEND SOURCE_FILES
        Game/Cull.cpp)

add_library(${PROJECT_NAME} SHARED
        ${INCLUDE_FILES}
        ${SOURCE_FILES})

target_link_libraries(${PROJECT_NAME} PRIVATE
        android
        EGL
        GLESv2
        Memory
        GameSA
        imgui
        rapidjson
        RakNet
        Encoding
        opus
        obfuscator
        bass
        spdlog::spdlog)

target_compile_options(${PROJECT_NAME} PRIVATE
        -w # Disable warnings
        -O3 # Optimize
        -flto=thin # Link-time optimization (cross-TU inlining)
        -ffunction-sections # Enable dead code elimination
        -fdata-sections # Enable dead code elimination
        -fexceptions # Enable exceptions
        -fstack-protector # Stack protector
#        -fvisibility=hidden # Hide symbols
#        -fvisibility-inlines-hidden # Hide inline symbols
)

target_link_options(${PROJECT_NAME} PRIVATE
        -flto=thin
        -Wl,--gc-sections
)

# All armeabi-v7a devices capable of running GTA:SA have NEON; safe to use it for autovectorization
if (${ANDROID_ABI} STREQUAL "armeabi-v7a")
    target_compile_options(${PROJECT_NAME} PRIVATE -mfpu=neon)
endif ()

target_compile_definitions(${PROJECT_NAME} PRIVATE RAKSAMP_CLIENT)

add_subdirectory(Memory)
add_subdirectory(Deps)
add_subdirectory(GameSA)