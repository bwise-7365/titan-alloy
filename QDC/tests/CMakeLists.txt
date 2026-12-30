# Copyright Ben Paul Wise. All Rights Reserved.

function(qdc_test target source)
    add_executable(${target} ${source})
    target_link_libraries(${target} PRIVATE ${ARGN})
    qdc_warnings(${target})
    if(QDC_STATIC)
        # A static Qt cannot load the headless plugin at run time, so link it.
        qt_import_plugins(${target} INCLUDE Qt6::QOffscreenIntegrationPlugin)
    endif()
    if(TARGET qdc_mingw_runtime)
        add_dependencies(${target} qdc_mingw_runtime)
    endif()
    add_test(NAME ${target} COMMAND ${target})
    set_tests_properties(${target} PROPERTIES TIMEOUT 30)
endfunction()

qdc_test(domain_tests domain/Domain.cpp qdc_domain)
qdc_test(application_tests application/Navigation.cpp qdc_application)
qdc_test(copy_tests local/Copy.cpp qdc_local Qt6::Test)
qdc_test(local_tests local/Reader.cpp qdc_local Qt6::Test)
qdc_test(widget_tests widgets/Browser.cpp qdc_widgets qdc_runtime qdc_local Qt6::Test)
qdc_test(copy_ui_tests widgets/CopyWorkflow.cpp qdc_widgets qdc_runtime qdc_local Qt6::Test)
qdc_test(local_features_tests widgets/LocalFeatures.cpp qdc_widgets qdc_runtime qdc_local Qt6::Test)
qdc_test(archive_tests widgets/Archives.cpp qdc_widgets qdc_runtime qdc_local qdc_archive_dependency Qt6::Test)
qdc_test(comparison_tests widgets/Comparison.cpp qdc_widgets qdc_runtime qdc_local Qt6::Test)
qdc_test(settings_tests widgets/Settings.cpp qdc_widgets qdc_runtime qdc_local Qt6::Test)
qdc_test(daily_tests widgets/Daily.cpp qdc_widgets qdc_runtime qdc_local qdc_platform Qt6::Test)
qdc_test(calculation_tests widgets/Calculations.cpp qdc_widgets Qt6::Test)
target_include_directories(calculation_tests PRIVATE "${PROJECT_SOURCE_DIR}/src/widgets/src")
set_target_properties(calculation_tests copy_tests local_tests widget_tests daily_tests copy_ui_tests local_features_tests archive_tests comparison_tests settings_tests PROPERTIES AUTOMOC ON)
set_tests_properties(widget_tests daily_tests copy_ui_tests local_features_tests archive_tests comparison_tests settings_tests PROPERTIES ENVIRONMENT "QT_QPA_PLATFORM=offscreen")

# windeployqt stages qwindows alongside the application. Resolve the headless
# test plugin from the development kit even when Qt loads from that directory.
if(WIN32 AND TARGET Qt6::QOffscreenIntegrationPlugin)
    set_property(TEST widget_tests daily_tests copy_ui_tests local_features_tests archive_tests comparison_tests settings_tests APPEND PROPERTY ENVIRONMENT
        "QT_QPA_PLATFORM_PLUGIN_PATH=$<TARGET_FILE_DIR:Qt6::QOffscreenIntegrationPlugin>")
endif()

if(WIN32 AND IS_DIRECTORY "$ENV{WINDIR}/Fonts")
    # The offscreen Windows backend uses a directory-based font database.
    set_property(TEST settings_tests APPEND PROPERTY ENVIRONMENT "QT_QPA_FONTDIR=$ENV{WINDIR}/Fonts")
endif()

if(WIN32)
    set_property(TEST calculation_tests copy_tests local_tests widget_tests daily_tests copy_ui_tests local_features_tests archive_tests comparison_tests settings_tests APPEND PROPERTY ENVIRONMENT_MODIFICATION
        "PATH=path_list_prepend:$<TARGET_FILE_DIR:Qt6::Test>")
endif()

# Copyright Ben Paul Wise. All Rights Reserved.
