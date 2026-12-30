# Makes the build's bin directory runnable on Windows. On other platforms these
# functions do nothing.
option(QXE_DEPLOY_QT "Place the Qt runtime next to qxe.exe for local runs" ON)

# The compiler's own runtime DLLs go beside the programs. They must come from
# the compiler in use, not from the Qt kit, which may ship an older set.
set(qxe_runtime_libs)
if(MINGW)
    get_filename_component(compiler_bin "${CMAKE_CXX_COMPILER}" DIRECTORY)
    file(GLOB qxe_runtime_libs "${compiler_bin}/libgcc_s_*-1.dll"
         "${compiler_bin}/libwinpthread-1.dll" "${compiler_bin}/libstdc++-6.dll")
endif()
if(qxe_runtime_libs)
    add_custom_target(qxe_mingw_runtime
        COMMAND "${CMAKE_COMMAND}" -E make_directory "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}"
        COMMAND "${CMAKE_COMMAND}" -E copy_if_different ${qxe_runtime_libs} "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}"
        VERBATIM)
endif()

function(qxe_use_compiler_runtime target)
    if(TARGET qxe_mingw_runtime)
        add_dependencies(${target} qxe_mingw_runtime)
    endif()
endfunction()

function(qxe_deploy_qt target)
    if(NOT WIN32 OR NOT QXE_DEPLOY_QT)
        return()
    endif()
    # Only MSVC kits have separate debug DLLs.
    set(flavor --release)
    if(MSVC)
        set(flavor "$<IF:$<CONFIG:Debug>,--debug,--release>")
    endif()
    add_custom_command(TARGET ${target} POST_BUILD
        COMMAND Qt6::windeployqt "${flavor}" --no-translations --no-compiler-runtime
                --dir "$<TARGET_FILE_DIR:${target}>" "$<TARGET_FILE:${target}>"
        COMMENT "Deploying the Qt runtime beside ${target}"
        VERBATIM)
endfunction()
