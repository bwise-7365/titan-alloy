add_library(qxe_gui STATIC
    src/MainWindow.cpp include/qxe/gui/MainWindow.hpp
    src/EditorWidget.cpp include/qxe/gui/EditorWidget.hpp)
set_target_properties(qxe_gui PROPERTIES AUTOMOC ON)
target_include_directories(qxe_gui PUBLIC include)
target_link_libraries(qxe_gui PUBLIC Qt6::Widgets PRIVATE qxe_app qxe_qscintilla)
qxe_warnings(qxe_gui)

qt_add_executable(qxe WIN32 main.cpp)
target_link_libraries(qxe PRIVATE qxe_gui qxe_base)
qxe_use_compiler_runtime(qxe)
qxe_deploy_qt(qxe)
qxe_warnings(qxe)
