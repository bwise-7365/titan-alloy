# Copyright Ben Paul Wise. All Rights Reserved.

add_library(qdc_local STATIC src/LocalDirectoryReader.cpp src/NativeFile.cpp src/LocalCopy.cpp src/TransferJob.cpp src/SourceTree.cpp src/FileCopier.cpp src/TreeCopy.cpp
    src/Move.cpp src/Removal.cpp src/Extraction.cpp src/ArchiveCreation.cpp src/FileTools.cpp src/DirectoryComparison.cpp src/Archive.cpp src/ArchiveWriter.cpp)
target_include_directories(qdc_local PUBLIC include)
target_link_libraries(qdc_local PUBLIC qdc_application PRIVATE Qt6::Core qdc_archive_dependency)
qdc_warnings(qdc_local)

# Copyright Ben Paul Wise. All Rights Reserved.
