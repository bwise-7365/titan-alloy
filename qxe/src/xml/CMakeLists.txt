add_library(qxe_xml STATIC
    src/Backends.cpp src/Catalog.cpp src/Format.cpp src/LibXml.cpp src/Transform.cpp
    src/Uri.cpp src/Validate.cpp src/ValidateSchema.cpp src/XPath.cpp)
target_include_directories(qxe_xml PUBLIC include PRIVATE src)
target_link_libraries(qxe_xml PUBLIC qxe_base
    PRIVATE LibXml2::LibXml2 LibXslt::LibXslt LibXslt::LibExslt xerces-c)
qxe_warnings(qxe_xml)
