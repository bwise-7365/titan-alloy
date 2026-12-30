add_library(qxe_xml STATIC
    src/Backends.cpp src/Catalog.cpp src/Codepage.cpp src/Complete.cpp src/DtdToSchema.cpp src/Encoding.cpp src/Format.cpp src/Insert.cpp src/LibXml.cpp src/Lock.cpp src/Markup.cpp src/Prose.cpp src/Ruleset.cpp src/Structure.cpp src/Transform.cpp
    src/Uri.cpp src/Vocabulary.cpp src/VocabularyRelaxNg.cpp src/Validate.cpp src/ValidateSchema.cpp src/XPath.cpp)
target_include_directories(qxe_xml PUBLIC include PRIVATE src)
target_link_libraries(qxe_xml PUBLIC qxe_base
    PRIVATE LibXml2::LibXml2 LibXslt::LibXslt LibXslt::LibExslt xerces-c)
qxe_warnings(qxe_xml)
