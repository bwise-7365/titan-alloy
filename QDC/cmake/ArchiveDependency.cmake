# Copyright Ben Paul Wise. All Rights Reserved.

if(NOT WIN32)
    find_package(LibArchive 3.6 REQUIRED)
    add_library(qdc_archive_dependency INTERFACE)
    target_link_libraries(qdc_archive_dependency INTERFACE LibArchive::LibArchive)
    return()
endif()

enable_language(C)
include(FetchContent)

function(qdc_bundled_archive)
    set(ZLIB_BUILD_SHARED OFF)
    set(ZLIB_BUILD_STATIC ON)
    set(ZLIB_BUILD_TESTING OFF)
    set(ZLIB_INSTALL OFF)
    FetchContent_Declare(qdc_zlib
        URL https://zlib.net/fossils/zlib-1.4.tar.gz https://zlib.net/zlib-1.4.tar.gz
        URL_HASH SHA256=02dd159783677a749c04adbdd02b55b8a2bcc7e054f51b76b549199a916ad584
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
    FetchContent_MakeAvailable(qdc_zlib)

    # Expose the zlib target to libarchive's configure step before it is built.
    file(WRITE "${CMAKE_FIND_PACKAGE_REDIRECTS_DIR}/zlib-config.cmake"
        "set(ZLIB_FOUND TRUE)\nset(ZLIB_VERSION 1.4)\nset(ZLIB_VERSION_STRING 1.4)\n"
        "set(ZLIB_INCLUDE_DIR \"${qdc_zlib_SOURCE_DIR};${qdc_zlib_BINARY_DIR}\")\n"
        "set(ZLIB_INCLUDE_DIRS \"${qdc_zlib_SOURCE_DIR};${qdc_zlib_BINARY_DIR}\")\n"
        "set(ZLIB_LIBRARIES zlibstatic)\n")
    file(WRITE "${CMAKE_FIND_PACKAGE_REDIRECTS_DIR}/zlib-config-version.cmake"
        "set(PACKAGE_VERSION 1.4)\nset(PACKAGE_VERSION_COMPATIBLE TRUE)\n")
    set(ZLIB_WINAPI OFF)
    set(ZLIB_DLL OFF)
    set(WITHOUT_ZLIB_DLL ON)

    set(BUILD_SHARED_LIBS OFF)
    set(ENABLE_ZLIB ON)
    # The bundled reader does not use regex. Disable its optional library probes.
    set(POSIX_REGEX_LIB NONE CACHE STRING "POSIX regex library for bundled libarchive" FORCE)
    foreach(feature IN ITEMS WERROR OPENSSL MD LIBB2 LZ4 LZO LZMA ZSTD BZip2 LIBXML2 BSDXML
                     EXPAT WIN32_XMLLITE PCREPOSIX PCRE2POSIX LIBGCC CNG
                     TAR CPIO CAT UNZIP XATTR ACL ICONV TEST INSTALL)
        set(ENABLE_${feature} OFF)
    endforeach()
    FetchContent_Declare(qdc_libarchive
        URL https://www.libarchive.org/downloads/libarchive-3.8.12.tar.xz
        URL_HASH SHA256=eee4c0cd98fd69ca77fa1d8aaca8fc5ecbb93551f3f577ab4fa81cee86faa950
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
    FetchContent_MakeAvailable(qdc_libarchive)

    add_library(qdc_archive_dependency INTERFACE)
    target_link_libraries(qdc_archive_dependency INTERFACE archive_static)
    target_compile_definitions(qdc_archive_dependency INTERFACE LIBARCHIVE_STATIC)
    install(FILES "${qdc_libarchive_SOURCE_DIR}/COPYING" DESTINATION share/doc/qdc RENAME libarchive-COPYING)
    install(FILES "${qdc_zlib_SOURCE_DIR}/LICENSE" DESTINATION share/doc/qdc RENAME zlib-LICENSE)
endfunction()

qdc_bundled_archive()

# Copyright Ben Paul Wise. All Rights Reserved.
