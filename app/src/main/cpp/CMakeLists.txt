cmake_minimum_required(VERSION 3.22.1)
project("netlimiter_engine")

add_library(netlimiter_engine SHARED
        traffic_engine.cpp)

find_library(log-lib log)

target_link_libraries(netlimiter_engine
        ${log-lib})
        
