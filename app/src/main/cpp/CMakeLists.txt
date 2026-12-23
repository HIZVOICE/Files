cmake_minimum_required(VERSION 3.22.1)
project(filespty)
add_library(filespty SHARED pty.c)
target_link_libraries(filespty log)
