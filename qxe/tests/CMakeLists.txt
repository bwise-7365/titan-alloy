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

qxe_test(insert_tests Insert.cpp GTest::gtest_main qxe_app)
gtest_discover_tests(insert_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(complete_tests Complete.cpp GTest::gtest_main qxe_xml)
gtest_discover_tests(complete_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(lock_tests Lock.cpp GTest::gtest_main qxe_xml)
gtest_discover_tests(lock_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(structure_tests Structure.cpp GTest::gtest_main qxe_xml)
gtest_discover_tests(structure_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(dtd_tests DtdToSchema.cpp GTest::gtest_main qxe_xml)
gtest_discover_tests(dtd_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(search_tests Search.cpp GTest::gtest_main qxe_text)
gtest_discover_tests(search_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(process_tests Process.cpp GTest::gtest_main qxe_xml)
gtest_discover_tests(process_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(review_tests Review.cpp GTest::gtest_main qxe_app)
target_compile_definitions(review_tests PRIVATE
    QXE_DICTIONARY="${QXE_DICTIONARY_DIR}/en_US.dic" QXE_RULES="${PROJECT_SOURCE_DIR}/data/rulesets/Basics.xml")
gtest_discover_tests(review_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

qxe_test(app_tests About.cpp GTest::gtest_main qxe_app)
target_sources(app_tests PRIVATE TextFile.cpp)
gtest_discover_tests(app_tests DISCOVERY_MODE PRE_TEST PROPERTIES TIMEOUT 30)

# Building qxe first puts the Qt DLLs beside this test on Windows.
qxe_test(gui_tests MainWindow.cpp GTest::gtest qxe_gui)
add_dependencies(gui_tests qxe)
# These wait for timers, so let CTest run them side by side.
set(shards 4)
math(EXPR last_shard "${shards} - 1")
foreach(shard RANGE ${last_shard})
    add_test(NAME gui_tests_${shard} COMMAND gui_tests)
    set_tests_properties(gui_tests_${shard} PROPERTIES TIMEOUT 30
        ENVIRONMENT "QT_QPA_PLATFORM=offscreen;GTEST_TOTAL_SHARDS=${shards};GTEST_SHARD_INDEX=${shard}")
    if(WIN32 AND TARGET Qt6::QOffscreenIntegrationPlugin)
        # windeployqt copies only the normal platform plugin.
        set_property(TEST gui_tests_${shard} APPEND PROPERTY ENVIRONMENT
            "QT_QPA_PLATFORM_PLUGIN_PATH=$<TARGET_FILE_DIR:Qt6::QOffscreenIntegrationPlugin>"
            "QT_QPA_FONTDIR=$ENV{WINDIR}/Fonts")
    endif()
endforeach()

add_test(NAME cli_version COMMAND qxe-cli --version)
set_tests_properties(cli_version PROPERTIES TIMEOUT 30
    PASS_REGULAR_EXPRESSION "qxe-cli ${PROJECT_VERSION}.*XML Copy Editor.*libxml2 2")
add_test(NAME cli_commands
    COMMAND "${CMAKE_COMMAND}" "-DCLI=$<TARGET_FILE:qxe-cli>" "-DDIR=${CMAKE_CURRENT_BINARY_DIR}/cli"
            -P "${CMAKE_CURRENT_SOURCE_DIR}/CliCommands.cmake")
set_tests_properties(cli_commands PROPERTIES TIMEOUT 60)
add_test(NAME layering
    COMMAND "${CMAKE_COMMAND}" "-DSRC=${PROJECT_SOURCE_DIR}/src" -P "${CMAKE_CURRENT_SOURCE_DIR}/Layering.cmake")
add_test(NAME package
    COMMAND "${CMAKE_COMMAND}" "-DBUILD=${CMAKE_BINARY_DIR}" "-DCONFIG=$<CONFIG>" "-DOBJDUMP=${CMAKE_OBJDUMP}"
            "-DDIR=${CMAKE_CURRENT_BINARY_DIR}/package" -P "${CMAKE_CURRENT_SOURCE_DIR}/Package.cmake")
set_tests_properties(package PROPERTIES TIMEOUT 120)
