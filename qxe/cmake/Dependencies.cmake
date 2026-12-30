# Third-party libraries, compiled from pinned source archives into static
# libraries. Qt is the exception: it is the installed kit.
#
# EXCLUDE_FROM_ALL keeps their tools, samples and install rules out of our
# build. SYSTEM silences warnings from their headers.

include(FetchContent)

function(qxe_declare name url sha256)
    FetchContent_Declare(${name} URL "${url}" URL_HASH SHA256=${sha256}
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE EXCLUDE_FROM_ALL SYSTEM ${ARGN})
endfunction()

function(qxe_fetch_dependencies)
    # Let the plain variables below override options in older projects.
    set(CMAKE_POLICY_DEFAULT_CMP0077 NEW)
    set(CMAKE_POLICY_DEFAULT_CMP0126 NEW)
    set(BUILD_SHARED_LIBS OFF)
    set(BUILD_TESTING OFF)

    # --- libxml2: parsing, DTD, RELAX NG, XPath, catalogs ---------------------
    # Without iconv it still handles UTF-8, UTF-16, ASCII and ISO-8859-x, and
    # behaves the same on every platform.
    set(LIBXML2_WITH_ICONV OFF)
    set(LIBXML2_WITH_MODULES OFF)
    set(LIBXML2_WITH_PROGRAMS OFF)
    set(LIBXML2_WITH_TESTS OFF)
    qxe_declare(LibXml2
        https://download.gnome.org/sources/libxml2/2.15/libxml2-2.15.4.tar.xz
        98087fd181d9070724f3fbc65c7377db03038eb92bd882374daff44940138821)
    FetchContent_MakeAvailable(LibXml2)

    # --- libxslt: XSLT 1.0. It uses the LibXml2 target defined above. ---------
    set(LIBXSLT_WITH_PROGRAMS OFF)
    set(LIBXSLT_WITH_PYTHON OFF)
    set(LIBXSLT_WITH_TESTS OFF)
    qxe_declare(libxslt
        https://download.gnome.org/sources/libxslt/1.1/libxslt-1.1.45.tar.xz
        9acfe68419c4d06a45c550321b3212762d92f41465062ca4ea19e632ee5d216e)
    FetchContent_MakeAvailable(libxslt)

    # --- Xerces-C: XML Schema only. Built without any network code. -----------
    set(network OFF)
    set(message-loader inmemory)
    # Otherwise it would use ICU where that happens to be installed.
    set(CMAKE_DISABLE_FIND_PACKAGE_ICU ON)
    qxe_declare(xerces
        https://archive.apache.org/dist/xerces/c/3/sources/xerces-c-3.3.0.tar.gz
        9555f1d06f82987fbb4658862705515740414fd34b4db6ad2ed76a2dc08d3bde
        PATCH_COMMAND "${CMAKE_COMMAND}" -P "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/PatchXerces.cmake")
    FetchContent_MakeAvailable(xerces)

    # --- PCRE2: Perl-syntax regular expressions -------------------------------
    set(PCRE2_BUILD_PCRE2GREP OFF)
    set(PCRE2_BUILD_TESTS OFF)
    set(PCRE2_SHOW_REPORT OFF)
    set(PCRE2_SUPPORT_JIT ON)
    qxe_declare(pcre2
        https://github.com/PCRE2Project/pcre2/releases/download/pcre2-10.50/pcre2-10.50.tar.gz
        6b82c13aec938cc8187e31d067277160ebd2262524c3ecd2dbf392511d623e4d)
    FetchContent_MakeAvailable(pcre2)

    # --- CLI11: command-line parsing (headers only) ---------------------------
    qxe_declare(cli11
        https://github.com/CLIUtils/CLI11/archive/refs/tags/v2.7.2.tar.gz
        46eef3101da70852ec7af026e09d485ccee81813331c8c6052d39344443b83da)
    FetchContent_MakeAvailable(cli11)

    # --- Hunspell: spelling ---------------------------------------------------
    qxe_declare(hunspell
        https://github.com/hunspell/hunspell/releases/download/v1.7.6/hunspell-1.7.6.tar.gz
        9c650ace31d4d8cc1da925a9507c3de1d50f1a54857af2f72429f517d5d53467
        PATCH_COMMAND "${CMAKE_COMMAND}" -P "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/PatchHunspell.cmake")
    FetchContent_MakeAvailable(hunspell)

    # --- An American English dictionary for it, made from SCOWL. Data only. ---
    qxe_declare(dictionary
        https://downloads.sourceforge.net/project/wordlist/speller/2020.12.07/hunspell-en_US-2020.12.07.zip
        616348ad645a716d91c8a6645065e710f15e9dda3ffef60cdf7ec8a4e27975af)
    FetchContent_MakeAvailable(dictionary)
    set(QXE_DICTIONARY_DIR "${dictionary_SOURCE_DIR}" PARENT_SCOPE)

    # --- QScintilla: the editor component. It uses qmake, so this is ours. ----
    # Source lists follow src/qscintilla.pro.
    qxe_declare(qscintilla
        https://www.riverbankcomputing.com/static/Downloads/QScintilla/2.14.1/QScintilla_src-2.14.1.tar.gz
        dfe13c6acc9d85dfcba76ccc8061e71a223957a6c02f3c343b30a9d43a4cdd4d
        PATCH_COMMAND "${CMAKE_COMMAND}" -P "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/PatchQScintilla.cmake")
    FetchContent_MakeAvailable(qscintilla)
    set(qsci "${qscintilla_SOURCE_DIR}/src")
    set(scintilla "${qscintilla_SOURCE_DIR}/scintilla")
    file(GLOB qsci_sources
        "${qsci}/*.cpp" "${qsci}/*.h" "${qsci}/Qsci/*.h"
        "${scintilla}/lexers/*.cpp" "${scintilla}/lexlib/*.cpp" "${scintilla}/src/*.cpp")
    add_library(qxe_qscintilla STATIC EXCLUDE_FROM_ALL ${qsci_sources})
    set_target_properties(qxe_qscintilla PROPERTIES AUTOMOC ON CXX_STANDARD 17)
    target_include_directories(qxe_qscintilla
        SYSTEM PUBLIC "${qsci}"
        PRIVATE "${scintilla}/include" "${scintilla}/lexlib" "${scintilla}/src")
    target_compile_definitions(qxe_qscintilla PRIVATE SCINTILLA_QT SCI_LEXER INCLUDE_DEPRECATED_FEATURES)
    target_link_libraries(qxe_qscintilla PUBLIC Qt6::Widgets Qt6::PrintSupport)
    if(NOT MSVC)
        target_compile_options(qxe_qscintilla PRIVATE -w)
    endif()

    # --- GoogleTest. The cached value is the user's; ours above is for deps. --
    if($CACHE{BUILD_TESTING})
        set(gtest_force_shared_crt ON)
        set(INSTALL_GTEST OFF)
        set(BUILD_GMOCK OFF)
        qxe_declare(googletest
            https://github.com/google/googletest/releases/download/v1.18.0/googletest-1.18.0.tar.gz
            6e3191c1455468b3fc35a417fb565c1c5071aee1b7e7f85e30cf48a98d37d8b5)
        FetchContent_MakeAvailable(googletest)
    endif()
endfunction()

qxe_fetch_dependencies()
