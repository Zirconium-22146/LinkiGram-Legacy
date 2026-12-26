cmake_minimum_required(VERSION 3.22)
project(LiteTdlib LANGUAGES C CXX)
if(NOT ANDROID OR NOT TD_ANDROID_JSON_JAVA)
  message(FATAL_ERROR "Expected the Android JSONJava cross-build")
endif()
add_subdirectory("${TD_SOURCE}/example/android" jni)
target_sources(tdjni PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/route_guard.c"
                             "${CMAKE_CURRENT_SOURCE_DIR}/route_probe.c")
target_link_options(tdjni PRIVATE
    "LINKER:--wrap=socket" "LINKER:--wrap=connect" "LINKER:--wrap=getaddrinfo")
