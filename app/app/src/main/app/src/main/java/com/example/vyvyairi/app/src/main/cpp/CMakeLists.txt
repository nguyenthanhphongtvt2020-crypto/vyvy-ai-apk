cmake_minimum_required(VERSION 3.22.1)
project("vyvy_llama")

add_library(
    vyvy_llama
    SHARED
    native-lib.cpp
)

find_library(log-lib log)

target_link_libraries(
    vyvy_llama
    ${log-lib}
)
