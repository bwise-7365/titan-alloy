# Copyright Ben Paul Wise. All Rights Reserved.

cmake_minimum_required(VERSION 3.24)

option(QDC_STATIC "Link Qt and the compiler runtime into one stand-alone qdc.exe" OFF)
if(QDC_STATIC)
    include(cmake/StaticBuild.cmake)
endif()

project(QDC VERSION 0.9.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/bin")

if(WIN32)
    enable_language(RC)
endif()

function(qdc_warnings target)
    if(MSVC)
        target_compile_options(${target} PRIVATE "$<$<COMPILE_LANGUAGE:CXX>:/W4;/permissive-;/utf-8>")
    else()
        target_compile_options(${target} PRIVATE "$<$<COMPILE_LANGUAGE:CXX>:-Wall;-Wextra;-Wpedantic>")
    endif()
endfunction()

include(CTest)
# Windows x64 Qt Online Installer kits. PATHS is searched after normal Qt hints.
set(qdc_qt_paths)
if(WIN32 AND CMAKE_SIZEOF_VOID_P EQUAL 8 AND NOT CMAKE_CROSSCOMPILING
   AND NOT CMAKE_SYSTEM_PROCESSOR MATCHES "^(ARM64|arm64|aarch64)$")
    if(MINGW)
        file(GLOB qdc_qt_paths "C:/Qt/6.*/mingw_64")
    elseif(MSVC)
        file(GLOB qdc_qt_paths "C:/Qt/6.*/msvc[0-9][0-9][0-9][0-9]_64")
    endif()
    list(SORT qdc_qt_paths COMPARE NATURAL ORDER DESCENDING)
endif()

find_package(Qt6 6.4 CONFIG REQUIRED COMPONENTS Core Widgets PATHS ${qdc_qt_paths})
include(cmake/ArchiveDependency.cmake)
foreach(module IN ITEMS domain application local runtime platform widgets bootstrap)
    add_subdirectory(src/${module})
endforeach()
if(BUILD_TESTING)
    find_package(Qt6 REQUIRED COMPONENTS Test)
    add_subdirectory(tests)
endif()

install(FILES README.md docs/parity.md DESTINATION share/doc/qdc)
set(CPACK_PACKAGE_NAME QDC)
set(CPACK_PACKAGE_VERSION "${PROJECT_VERSION}")
if(WIN32)
    set(CPACK_GENERATOR ZIP)
else()
    set(CPACK_GENERATOR TGZ)
endif()
include(CPack)

# Copyright Ben Paul Wise. All Rights Reserved.
