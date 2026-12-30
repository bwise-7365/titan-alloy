include(GoogleTest)

function(qxe_test target source)
    add_executable(${target} ${source})
    target_link_libraries(${target} PRIVATE ${ARGN})
    qxe_use_compiler_runtime(${target})
    qxe_warnings(${target})
endfunction()

# Proves that each third-party library works in this build, not just links.
qxe_test(dependency_tests Dependencies.cpp GTest::gtest_main
    LibXml2::LibXml2 LibXslt::LibXslt xerces-c pcre2-8 hunspell)
gtest_discover_tests(dependency_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(base_tests Base.cpp GTest::gtest_main qxe_base)
gtest_discover_tests(base_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(validate_tests Validate.cpp GTest::gtest_main qxe_app)
gtest_discover_tests(validate_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(process_tests Process.cpp GTest::gtest_main qxe_xml)
gtest_discover_tests(process_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(app_tests About.cpp GTest::gtest_main qxe_app)
gtest_discover_tests(app_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

# Building qxe first puts the Qt DLLs beside this test on Windows.
qxe_test(gui_tests MainWindow.cpp GTest::gtest qxe_gui)
add_dependencies(gui_tests qxe)
add_test(NAME gui_tests COMMAND gui_tests)
set_tests_properties(gui_tests PROPERTIES TIMEOUT 30 ENVIRONMENT "QT_QPA_PLATFORM=offscreen")
if(WIN32 AND TARGET Qt6::QOffscreenIntegrationPlugin)
    # windeployqt copies only the normal platform plugin.
    set_property(TEST gui_tests APPEND PROPERTY ENVIRONMENT
        "QT_QPA_PLATFORM_PLUGIN_PATH=$<TARGET_FILE_DIR:Qt6::QOffscreenIntegrationPlugin>"
        "QT_QPA_FONTDIR=$ENV{WINDIR}/Fonts")
endif()

add_test(NAME cli_version COMMAND qxe-cli --version)
set_tests_properties(cli_version PROPERTIES TIMEOUT 30
    PASS_REGULAR_EXPRESSION "qxe-cli ${PROJECT_VERSION}.*XML Copy Editor.*libxml2 2")
add_test(NAME cli_commands
    COMMAND "${CMAKE_COMMAND}" "-DCLI=$<TARGET_FILE:qxe-cli>" "-DDIR=${CMAKE_CURRENT_BINARY_DIR}/cli"
            -P "${CMAKE_CURRENT_SOURCE_DIR}/CliCommands.cmake")
set_tests_properties(cli_commands PROPERTIES TIMEOUT 60)
add_test(NAME layering
    COMMAND "${CMAKE_COMMAND}" "-DSRC=${PROJECT_SOURCE_DIR}/src" -P "${CMAKE_CURRENT_SOURCE_DIR}/Layering.cmake")
