cmake_minimum_required(VERSION 3.22.1)
project(vibeplay_uac2_ndk_fallback C)

# CMake/NDK fallback bridge when building without Rust cargo-ndk on CI or restricted hosts.
add_library(vibeplay_uac2_fallback SHARED
    uac2_ndk_fallback.c
)

find_library(log-lib log)
target_link_libraries(vibeplay_uac2_fallback ${log-lib})
