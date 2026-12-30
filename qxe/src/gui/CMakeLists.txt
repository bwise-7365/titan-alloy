add_library(qxe_gui STATIC
    src/Dialogs.cpp include/qxe/gui/Dialogs.hpp
    src/DocumentPage.cpp include/qxe/gui/DocumentPage.hpp
    src/EditorWidget.cpp include/qxe/gui/EditorWidget.hpp
    src/FindBar.cpp include/qxe/gui/FindBar.hpp
    src/InsertPanel.cpp include/qxe/gui/InsertPanel.hpp
    src/MainWindow.cpp include/qxe/gui/MainWindow.hpp
    src/OutlinePanel.cpp include/qxe/gui/OutlinePanel.hpp
    src/ProblemsModel.cpp include/qxe/gui/ProblemsModel.hpp
    src/Recovery.cpp include/qxe/gui/Recovery.hpp
    src/ReviewPanel.cpp include/qxe/gui/ReviewPanel.hpp
    src/Settings.cpp include/qxe/gui/Settings.hpp
    src/SettingsDialog.cpp include/qxe/gui/SettingsDialog.hpp
    src/XPathPanel.cpp include/qxe/gui/XPathPanel.hpp
    src/XsltPanel.cpp include/qxe/gui/XsltPanel.hpp
    include/qxe/gui/Background.hpp include/qxe/gui/Convert.hpp)
set_target_properties(qxe_gui PROPERTIES AUTOMOC ON)
target_include_directories(qxe_gui PUBLIC include)
target_link_libraries(qxe_gui PUBLIC Qt6::Widgets Qt6::PrintSupport qxe_app qxe_text PRIVATE qxe_qscintilla)
qxe_warnings(qxe_gui)

qt_add_executable(qxe WIN32 main.cpp)
target_link_libraries(qxe PRIVATE qxe_gui)
set(images "${PROJECT_SOURCE_DIR}/images")
qt_add_resources(qxe qxe_images PREFIX "/" BASE "${images}" FILES
    "${images}/qxe.png" "${images}/qxe-48.png" "${images}/qxe-256.png")

if(WIN32)
    # The icon of the program file itself.
    target_sources(qxe PRIVATE "${images}/qxe.rc")
    target_include_directories(qxe PRIVATE "${images}")
endif()
add_dependencies(qxe qxe_data)
qxe_use_compiler_runtime(qxe)
qxe_deploy_qt(qxe)
qxe_warnings(qxe)
