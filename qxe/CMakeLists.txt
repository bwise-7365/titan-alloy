cmake_minimum_required(VERSION 3.28)
project(QXE VERSION 0.1.0 LANGUAGES C CXX)

if(NOT CMAKE_CONFIGURATION_TYPES AND NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release CACHE STRING "Debug or Release" FORCE)
endif()

set(CMAKE_RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/bin")
include(CTest)

# Any Qt 6 from 6.8 on will do. On Windows, also look among the Online Installer
# kits, newest first. PATHS is searched only after CMAKE_PREFIX_PATH and Qt6_DIR,
# so either of those still wins. On Linux the distribution's Qt is found without
# help.
set(qxe_qt_paths)
if(MINGW)
    file(GLOB qxe_qt_paths "C:/Qt/6.*/mingw_64")
elseif(MSVC)
    file(GLOB qxe_qt_paths "C:/Qt/6.*/msvc[0-9][0-9][0-9][0-9]_64")
endif()
list(SORT qxe_qt_paths COMPARE NATURAL ORDER DESCENDING)
find_package(Qt6 6.8 CONFIG REQUIRED COMPONENTS Core Widgets PrintSupport PATHS ${qxe_qt_paths})

# Third-party code comes before the language settings below, which are ours.
include(cmake/Dependencies.cmake)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

function(qxe_warnings target)
    if(MSVC)
        target_compile_options(${target} PRIVATE /W4 /permissive- /utf-8)
    else()
        target_compile_options(${target} PRIVATE -Wall -Wextra -Wpedantic)
    endif()
endfunction()

include(cmake/WindowsRuntime.cmake)
include(cmake/ProgramData.cmake)

# Lowest layer first. Each may depend only on those before it.
foreach(layer IN ITEMS base xml text app cli gui)
    add_subdirectory(src/${layer})
endforeach()

include(cmake/Packaging.cmake)

if(BUILD_TESTING)
    add_subdirectory(tests)
endif()
