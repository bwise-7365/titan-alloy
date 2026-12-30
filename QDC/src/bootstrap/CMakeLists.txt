# Copyright Ben Paul Wise. All Rights Reserved.

qt_add_executable(qdc WIN32 main.cpp)
set(qdc_icon "${PROJECT_SOURCE_DIR}/images/qdc.png")
set(qdc_icon_resources "${qdc_icon}")
if(WIN32)
    set(qdc_windows_icon "${PROJECT_SOURCE_DIR}/images/qdc.ico")
    list(APPEND qdc_icon_resources "${qdc_windows_icon}")
endif()
qt_add_resources(qdc "qdc_app_icon"
    PREFIX "/qdc"
    BASE "${PROJECT_SOURCE_DIR}/images"
    FILES ${qdc_icon_resources})
target_link_libraries(qdc PRIVATE qdc_widgets qdc_runtime qdc_local qdc_platform Qt6::Widgets)
qdc_warnings(qdc)

install(TARGETS qdc RUNTIME DESTINATION bin)

if(WIN32)
    set(qdc_windows_resource "${CMAKE_CURRENT_BINARY_DIR}/qdc.rc")
    configure_file("${PROJECT_SOURCE_DIR}/resources/qdc.rc.in" "${qdc_windows_resource}" @ONLY)
    set_source_files_properties("${qdc_windows_resource}" PROPERTIES OBJECT_DEPENDS "${qdc_windows_icon}")
    target_sources(qdc PRIVATE "${qdc_windows_resource}")
endif()

# A static qdc.exe has no DLLs to place beside it.
if(WIN32 AND NOT QDC_STATIC)
    option(QDC_DEPLOY_QT "Place the Qt runtime next to qdc.exe for local runs" ON)
    set(deploy_flavor --release)
    set(deploy_runtime --compiler-runtime)
    if(MINGW)
        # Keep the runtime compatible with the compiler used by CLion.
        get_filename_component(compiler_bin "${CMAKE_CXX_COMPILER}" DIRECTORY)
        file(GLOB runtime_libs "${compiler_bin}/libgcc_s_*-1.dll"
             "${compiler_bin}/libwinpthread-1.dll" "${compiler_bin}/libstdc++-6.dll")
        if(runtime_libs)
            set(deploy_runtime --no-compiler-runtime)
            install(FILES ${runtime_libs} DESTINATION bin)
            if(QDC_DEPLOY_QT)
                add_custom_target(qdc_mingw_runtime
                    COMMAND "${CMAKE_COMMAND}" -E make_directory "$<TARGET_FILE_DIR:qdc>"
                    COMMAND "${CMAKE_COMMAND}" -E copy_if_different ${runtime_libs} "$<TARGET_FILE_DIR:qdc>"
                    VERBATIM)
                add_dependencies(qdc qdc_mingw_runtime)
            endif()
        endif()
    elseif(MSVC)
        set(deploy_flavor "$<IF:$<CONFIG:Debug>,--debug,--release>")
    endif()

    if(QDC_DEPLOY_QT)
        add_custom_command(TARGET qdc POST_BUILD
            COMMAND Qt6::windeployqt "${deploy_flavor}" --no-translations "${deploy_runtime}"
                    --dir "$<TARGET_FILE_DIR:qdc>" "$<TARGET_FILE:qdc>"
            COMMENT "Deploying Qt libraries and Windows platform plugin beside qdc.exe"
            VERBATIM)
    endif()

    set(windows_install [[
        set(bin "$ENV{DESTDIR}${CMAKE_INSTALL_PREFIX}/bin")
        execute_process(
            COMMAND "$<TARGET_FILE:Qt6::windeployqt>" "@deploy_flavor@" --no-translations "@deploy_runtime@"
                    --dir "${bin}" "${bin}/qdc.exe"
            COMMAND_ERROR_IS_FATAL ANY
        )
    ]])
    string(CONFIGURE "${windows_install}" windows_install @ONLY)
    install(CODE "${windows_install}")
elseif(UNIX AND NOT APPLE)
    install(FILES "${PROJECT_SOURCE_DIR}/resources/qdc.desktop" DESTINATION share/applications)
    install(FILES "${qdc_icon}" DESTINATION share/icons/hicolor/256x256/apps)
endif()

# Copyright Ben Paul Wise. All Rights Reserved.
