cmake_minimum_required(VERSION 3.22.1)
project(vyvy_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Tắt các phần không cần thiết trên Android để build nhanh và nhẹ
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp ${CMAKE_CURRENT_BINARY_DIR}/llama_build)

add_library(vyvy_llama SHARED
    vyvy_llama.cpp
)

target_include_directories(vyvy_llama PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include
)

find_library(log-lib log)

target_link_libraries(vyvy_llama
    llama
    ${log-lib}
)
