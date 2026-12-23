cmake_minimum_required(VERSION 3.21)
project(geometry_sample CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

add_library(geometry STATIC
    src/square.cpp
    src/circle.cpp
    src/standalone.cpp
    src/report.cpp)
target_include_directories(geometry PUBLIC include)

add_executable(sample_tests tests/sample_tests.cpp)
target_link_libraries(sample_tests PRIVATE geometry)

enable_testing()
add_test(NAME square_area COMMAND sample_tests square_area)
add_test(NAME circle_area COMMAND sample_tests circle_area)
add_test(NAME standalone_value COMMAND sample_tests standalone_value)
