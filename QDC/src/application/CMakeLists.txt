# Copyright Ben Paul Wise. All Rights Reserved.

find_package(Threads REQUIRED)
add_library(qdc_application STATIC src/Workspace.cpp src/Navigator.cpp src/Copy.cpp)
target_include_directories(qdc_application PUBLIC include)
target_link_libraries(qdc_application PUBLIC qdc_domain PRIVATE Threads::Threads)
qdc_warnings(qdc_application)

# Copyright Ben Paul Wise. All Rights Reserved.
