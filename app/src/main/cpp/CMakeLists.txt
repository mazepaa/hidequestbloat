cmake_minimum_required(VERSION 3.22.1)
project(vrshell_pathway LANGUAGES CXX)

set(HQB_RUST_LIBRARY
    "${CMAKE_CURRENT_SOURCE_DIR}/../rust/target/aarch64-linux-android/release/libhqb_core.a")
if(NOT EXISTS "${HQB_RUST_LIBRARY}")
    message(FATAL_ERROR "Rust core is missing. Build app/src/main/rust for aarch64-linux-android before Gradle.")
endif()

add_library(hqb_core STATIC IMPORTED GLOBAL)
set_target_properties(hqb_core PROPERTIES IMPORTED_LOCATION "${HQB_RUST_LIBRARY}")

# Release v1.4.39 transition hook: patches the FBCLAY scene from VrShell.
include(FetchContent)
set(ZSTD_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(ZSTD_BUILD_STATIC ON CACHE BOOL "" FORCE)
set(ZSTD_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ZSTD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(ZSTD_BUILD_CONTRIB OFF CACHE BOOL "" FORCE)
set(ZSTD_MULTITHREAD_SUPPORT OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    zstd
    GIT_REPOSITORY https://github.com/facebook/zstd.git
    GIT_TAG v1.5.7
    GIT_SHALLOW TRUE
)
FetchContent_GetProperties(zstd)
if(NOT zstd_POPULATED)
    FetchContent_Populate(zstd)
endif()
add_subdirectory(${zstd_SOURCE_DIR}/build/cmake ${zstd_BINARY_DIR} EXCLUDE_FROM_ALL)

add_library(vrshell_pathway SHARED vrshell_pathway.cpp vrshell_transition.cpp guardian_colors.cpp)
find_library(log-lib log)
find_library(android-lib android)
target_compile_features(vrshell_pathway PRIVATE cxx_std_17)
target_compile_options(vrshell_pathway PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(vrshell_pathway PRIVATE hqb_core ${android-lib} ${log-lib} dl libzstd_static)
