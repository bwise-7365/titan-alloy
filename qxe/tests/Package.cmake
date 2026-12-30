cmake_minimum_required(VERSION 3.28)
# Installs QXE into an empty folder and runs it there, as on a computer without
# Qt or a compiler.
file(REMOVE_RECURSE "${DIR}")
execute_process(COMMAND "${CMAKE_COMMAND}" --install "${BUILD}" --config "${CONFIG}" --prefix "${DIR}"
    OUTPUT_QUIET COMMAND_ERROR_IS_FATAL ANY)

foreach(name IN ITEMS README.md NOTICE licenses/GPL-3.0.txt rulesets/Basics.xml dictionaries/README_en_US.txt)
    if(NOT EXISTS "${DIR}/${name}")
        message(SEND_ERROR "${name} is missing")
    endif()
endforeach()

if(NOT WIN32 AND NOT EXISTS "${DIR}/qxe")
    message(SEND_ERROR "qxe is missing")
endif()

if(WIN32)
    foreach(name IN ITEMS qxe.exe Qt6Widgets.dll platforms/qwindows.dll)
        if(NOT EXISTS "${DIR}/${name}")
            message(SEND_ERROR "${name} is missing")
        endif()
    endforeach()

    # Every DLL that a program or plugin asks for is here or part of Windows.
    file(GLOB_RECURSE binaries "${DIR}/*.exe" "${DIR}/*.dll")
    if(OBJDUMP)
        foreach(binary IN LISTS binaries)
            execute_process(COMMAND "${OBJDUMP}" -p "${binary}" OUTPUT_VARIABLE headers COMMAND_ERROR_IS_FATAL ANY)
            string(REGEX MATCHALL "DLL Name: [^\r\n]+" needed "${headers}")
            foreach(each IN LISTS needed)
                string(REPLACE "DLL Name: " "" each "${each}")
                if(NOT EXISTS "${DIR}/${each}" AND NOT EXISTS "$ENV{SystemRoot}/System32/${each}"
                   AND NOT each MATCHES "^(api|ext)-ms-")
                    message(SEND_ERROR "${binary} needs ${each}")
                endif()
            endforeach()
        endforeach()
    endif()
    set(ENV{PATH} "$ENV{SystemRoot}\\System32")
endif()

file(WRITE "${DIR}/t.xml" "<t>This is is a wrod.</t>")
foreach(command IN ITEMS spell style)
    execute_process(COMMAND "${DIR}/qxe-cli" ${command} t.xml WORKING_DIRECTORY "${DIR}"
        RESULT_VARIABLE result OUTPUT_VARIABLE output ERROR_VARIABLE errors)
    if(NOT result EQUAL 1 OR NOT output MATCHES "t.xml:1:")
        message(SEND_ERROR "qxe-cli ${command}: ${result}\n${output}\n${errors}")
    endif()
endforeach()
