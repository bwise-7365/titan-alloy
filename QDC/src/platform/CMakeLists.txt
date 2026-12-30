# Copyright Ben Paul Wise. All Rights Reserved.

add_library(qdc_platform STATIC src/DriveMonitor.cpp src/Trash.cpp src/Launcher.cpp)
target_include_directories(qdc_platform PUBLIC include)
target_link_libraries(qdc_platform PUBLIC qdc_application Qt6::Core)
if(WIN32)
    target_link_libraries(qdc_platform PRIVATE ole32 shell32 uuid)
endif()
qdc_warnings(qdc_platform)

# Copyright Ben Paul Wise. All Rights Reserved.
