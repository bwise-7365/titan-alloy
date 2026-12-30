# The "package" target makes an archive with one folder that runs from anywhere.
# "cmake --install" puts the same files into a folder. On Windows this includes
# the Qt and compiler DLLs. Elsewhere the system's Qt is used.
install(TARGETS qxe qxe-cli RUNTIME DESTINATION .)
install(FILES README.md NOTICE DESTINATION .)
install(FILES data/rulesets/Basics.xml DESTINATION rulesets)
install(FILES "${QXE_DICTIONARY_DIR}/en_US.aff" "${QXE_DICTIONARY_DIR}/en_US.dic"
        "${QXE_DICTIONARY_DIR}/README_en_US.txt" DESTINATION dictionaries)

# The licences require that their text goes along.
function(qxe_install_license dependency file name)
    FetchContent_GetProperties(${dependency} SOURCE_DIR source)
    install(FILES "${source}/${file}" DESTINATION licenses RENAME "${name}")
endfunction()

include(FetchContent)
qxe_install_license(qscintilla LICENSE GPL-3.0.txt)
qxe_install_license(libxml2 Copyright libxml2.txt)
qxe_install_license(libxslt Copyright libxslt.txt)
qxe_install_license(xerces LICENSE Xerces-C.txt)
qxe_install_license(xerces NOTICE Xerces-C-NOTICE.txt)
qxe_install_license(pcre2 LICENCE.md PCRE2.md)
qxe_install_license(hunspell COPYING.MPL Hunspell-MPL-1.1.txt)
qxe_install_license(hunspell license.hunspell Hunspell.txt)
qxe_install_license(hunspell license.myspell Hunspell-MySpell.txt)
qxe_install_license(cli11 LICENSE CLI11.txt)

if(MINGW)
    install(FILES ${qxe_runtime_libs} DESTINATION .)
    # Where CLion's MinGW keeps them.
    install(FILES "${compiler_bin}/../licenses/gcc/COPYING.RUNTIME" DESTINATION licenses
            RENAME GCC-runtime-exception.txt OPTIONAL)
    install(FILES "${compiler_bin}/../licenses/winpthreads/COPYING" DESTINATION licenses
            RENAME winpthreads.txt OPTIONAL)
elseif(MSVC)
    set(CMAKE_INSTALL_SYSTEM_RUNTIME_DESTINATION .)
    include(InstallRequiredSystemLibraries)
endif()

if(WIN32)
    # QXE uses no network, no SVG and no OpenGL, so leave out what serves those.
    install(CODE "
        execute_process(
            COMMAND \"$<TARGET_FILE:Qt6::windeployqt>\" \"$<IF:$<AND:$<BOOL:${MSVC}>,$<CONFIG:Debug>>,--debug,--release>\"
                    --no-translations --no-compiler-runtime --no-opengl-sw --no-system-d3d-compiler
                    --skip-plugin-types generic,iconengines,networkinformation,tls
                    --dir \"\${CMAKE_INSTALL_PREFIX}\" \"\${CMAKE_INSTALL_PREFIX}/qxe.exe\"
            OUTPUT_QUIET COMMAND_ERROR_IS_FATAL ANY)")
endif()

set(CPACK_PACKAGE_NAME QXE)
set(CPACK_PACKAGE_VENDOR QXE)
set(CPACK_PACKAGE_DESCRIPTION_SUMMARY "A personal XML editor")
set(CPACK_PACKAGE_CHECKSUM SHA256)
set(CPACK_STRIP_FILES ON)
set(CPACK_VERBATIM_VARIABLES ON)
if(WIN32)
    set(CPACK_GENERATOR ZIP)
else()
    set(CPACK_GENERATOR TGZ)
endif()
include(CPack)
