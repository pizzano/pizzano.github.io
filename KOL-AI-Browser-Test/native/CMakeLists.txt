cmake_minimum_required(VERSION 3.22)
project(kolpcm LANGUAGES CXX)
add_library(kolpcm SHARED kolpcm.cpp)
target_compile_features(kolpcm PRIVATE cxx_std_17)
