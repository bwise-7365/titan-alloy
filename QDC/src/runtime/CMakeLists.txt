# Copyright Ben Paul Wise. All Rights Reserved.

add_library(qdc_runtime STATIC src/QtExecutor.cpp src/QtFileTasks.cpp src/DirectoryWatch.cpp src/SessionStore.cpp)
target_include_directories(qdc_runtime PUBLIC include)
target_link_libraries(qdc_runtime PUBLIC qdc_application Qt6::Core)
qdc_warnings(qdc_runtime)

# Copyright Ben Paul Wise. All Rights Reserved.
