cmake_minimum_required(VERSION 3.22.1)
project(vrshell_pathway LANGUAGES C CXX)

set(HQB_RUST_LIBRARY
    "${CMAKE_CURRENT_SOURCE_DIR}/../rust/target/aarch64-linux-android/release/libhqb_core.a")
if(NOT EXISTS "${HQB_RUST_LIBRARY}")
    message(FATAL_ERROR "Rust core is missing. Build app/src/main/rust for aarch64-linux-android before Gradle.")
endif()

add_library(hqb_core STATIC IMPORTED GLOBAL)
set_target_properties(hqb_core PROPERTIES IMPORTED_LOCATION "${HQB_RUST_LIBRARY}")

add_library(vrshell_pathway SHARED vrshell_pathway.cpp)
find_library(log-lib log)
find_library(android-lib android)
target_compile_features(vrshell_pathway PRIVATE cxx_std_17)
target_compile_options(vrshell_pathway PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(vrshell_pathway PRIVATE hqb_core ${android-lib} ${log-lib} dl)
