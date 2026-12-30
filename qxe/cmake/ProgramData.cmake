# Dictionaries and rule files go into folders beside the programs, where both
# look for them.
add_custom_target(qxe_data
    COMMAND "${CMAKE_COMMAND}" -E make_directory "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}/dictionaries"
    COMMAND "${CMAKE_COMMAND}" -E copy_if_different
            "${QXE_DICTIONARY_DIR}/en_US.aff" "${QXE_DICTIONARY_DIR}/en_US.dic" "${QXE_DICTIONARY_DIR}/README_en_US.txt"
            "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}/dictionaries"
    COMMAND "${CMAKE_COMMAND}" -E make_directory "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}/rulesets"
    COMMAND "${CMAKE_COMMAND}" -E copy_if_different "${PROJECT_SOURCE_DIR}/data/rulesets/Basics.xml"
            "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}/rulesets"
    VERBATIM)
