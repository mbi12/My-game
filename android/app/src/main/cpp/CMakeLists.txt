cmake_minimum_required(VERSION 3.22.1)

project(seedzero LANGUAGES C CXX)

# Keep both debug-signed and release APK native code optimized. The Gradle APK variant
# controls signing/Java resources; it must not silently select an unoptimized ggml build.
set(CMAKE_BUILD_TYPE Release CACHE STRING "NOVA native optimization profile" FORCE)
set_property(CACHE CMAKE_BUILD_TYPE PROPERTY STRINGS Release)
set(CMAKE_C_FLAGS_RELEASE "-O3 -DNDEBUG" CACHE STRING "Optimized NOVA C flags" FORCE)
set(CMAKE_CXX_FLAGS_RELEASE "-O3 -DNDEBUG" CACHE STRING "Optimized NOVA C++ flags" FORCE)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON CACHE BOOL "Export actual native compiler commands" FORCE)
add_compile_options(-O3 -DNDEBUG)

if(ANDROID AND NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "NOVA currently supports the arm64-v8a Android ABI only; got ${ANDROID_ABI}")
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

# Use the mandatory ARMv8-A/NEON baseline. Do not compile arm64-v8a code that
# assumes dotprod/i8mm: those optional instructions require per-device dispatch.
# llama.cpp/ggml retain their quantized ARM NEON kernels and runtime feature checks.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
set(GGML_CPU_AARCH64 ON CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_RPC OFF CACHE BOOL "" FORCE)
set(GGML_SYCL OFF CACHE BOOL "" FORCE)

message(STATUS "NOVA native configuration: CMAKE_BUILD_TYPE=${CMAKE_BUILD_TYPE}; ABI=${ANDROID_ABI}; Release -O3 -DNDEBUG; ARMv8-A NEON baseline; optional GPU backends disabled")

if(NOT EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    message(FATAL_ERROR "Pinned llama.cpp source is missing. Run the Android build workflow's source setup step.")
endif()

add_subdirectory(llama.cpp)

add_library(seedzero SHARED native_engine.cpp)
target_compile_options(seedzero PRIVATE -O3 -DNDEBUG -fexceptions -frtti)
target_link_options(seedzero PRIVATE "-Wl,-z,max-page-size=16384")
target_include_directories(seedzero PRIVATE
    llama.cpp/include
    llama.cpp/ggml/include
)
target_link_libraries(seedzero PRIVATE llama android log)
