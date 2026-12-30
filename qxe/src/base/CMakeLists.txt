configure_file(src/Version.cpp.in "${CMAKE_CURRENT_BINARY_DIR}/Version.cpp" @ONLY)
add_library(qxe_base STATIC "${CMAKE_CURRENT_BINARY_DIR}/Version.cpp" src/Diagnostic.cpp src/File.cpp)
target_include_directories(qxe_base PUBLIC include)
qxe_warnings(qxe_base)
