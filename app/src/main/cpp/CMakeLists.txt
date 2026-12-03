cmake_minimum_required(VERSION 3.22.1)
project(vrshell_pathway)

add_library(vrshell_pathway SHARED vrshell_pathway.cpp)
find_library(log-lib log)
find_library(android-lib android)
target_compile_features(vrshell_pathway PRIVATE cxx_std_17)
target_compile_options(vrshell_pathway PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(vrshell_pathway PRIVATE ${android-lib} ${log-lib} dl)
