add_library(qxe_app STATIC src/About.cpp src/Check.cpp src/Draft.cpp src/Guide.cpp src/Review.cpp src/TextFile.cpp)
target_include_directories(qxe_app PUBLIC include)
target_link_libraries(qxe_app PUBLIC qxe_base qxe_xml qxe_text)
qxe_warnings(qxe_app)
