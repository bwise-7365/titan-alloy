# Xerces-C always adds its docs, tests and samples, and its tests would then
# show up (unbuilt, so failing) in our ctest run. Runs in the source directory.
file(READ CMakeLists.txt text)
foreach(dir IN ITEMS doc tests samples)
    string(REPLACE "\nadd_subdirectory(${dir})" "\n# add_subdirectory(${dir})" text "${text}")
endforeach()
file(WRITE CMakeLists.txt "${text}")
