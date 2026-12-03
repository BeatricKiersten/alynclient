project(Deps)

add_subdirectory(spdlog)
add_subdirectory(Imgui)
add_subdirectory(Rapidjson)
add_subdirectory(RakNet)
add_subdirectory(Encoding)
add_subdirectory(Opus)
add_subdirectory(Obfuscator)
add_subdirectory(Bass)
# opencv removed: linked but never referenced by any source file (dead weight)

