# Copyright Ben Paul Wise. All Rights Reserved.

# Settings for QDC_STATIC. Included before project(), since they choose the compiler.
# docs/static-build.md tells how to build the static Qt.
if(NOT CMAKE_HOST_WIN32)
    message(FATAL_ERROR "QDC_STATIC is for Windows only. Elsewhere, use the system's Qt packages.")
endif()

set(QDC_QT_STATIC_DIR "C:/Qt/6.12.1-static" CACHE PATH "Static Qt, used when QDC_STATIC is ON")
set(QDC_STATIC_COMPILER_DIR "C:/Qt/Tools/mingw1510_64/bin" CACHE PATH
    "MinGW that built the static Qt, used when QDC_STATIC is ON")

if(NOT EXISTS "${QDC_QT_STATIC_DIR}/lib/cmake/Qt6/Qt6Config.cmake")
    message(FATAL_ERROR "There is no static Qt at ${QDC_QT_STATIC_DIR}. "
        "Build it as docs/static-build.md describes, or set QDC_QT_STATIC_DIR.")
endif()

# Static libraries need the compiler that made them. The MinGW bundled with
# CLion also fails to link its own runtime statically.
if(NOT CMAKE_CXX_COMPILER)
    set(CMAKE_C_COMPILER "${QDC_STATIC_COMPILER_DIR}/gcc.exe")
    set(CMAKE_CXX_COMPILER "${QDC_STATIC_COMPILER_DIR}/g++.exe")
endif()

set(CMAKE_PREFIX_PATH "${QDC_QT_STATIC_DIR}")
add_link_options(-static "$<$<CONFIG:Release>:-s>")

# Copyright Ben Paul Wise. All Rights Reserved.
