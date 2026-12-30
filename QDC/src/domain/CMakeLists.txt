# Copyright Ben Paul Wise. All Rights Reserved.

add_library(qdc_domain STATIC src/Selection.cpp src/Location.cpp)
target_include_directories(qdc_domain PUBLIC include)
qdc_warnings(qdc_domain)

# Copyright Ben Paul Wise. All Rights Reserved.
