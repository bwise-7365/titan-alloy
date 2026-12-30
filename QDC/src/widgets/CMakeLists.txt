# Copyright Ben Paul Wise. All Rights Reserved.

add_library(qdc_widgets STATIC
    src/MainWindow.cpp src/PaneWidget.cpp src/PaneNavigation.cpp src/FileTableView.cpp
    src/DocumentWindow.cpp src/SearchWindow.cpp src/ComparisonWindow.cpp src/PreferencesDialog.cpp
    src/CopyPanel.cpp src/CopyDialogs.cpp src/EntryModel.cpp src/EntryProxy.cpp src/Icons.cpp
    src/PathText.cpp src/PaneColors.cpp src/CopyNames.cpp)
target_include_directories(qdc_widgets PUBLIC include PRIVATE src)
target_link_libraries(qdc_widgets PUBLIC qdc_application Qt6::Widgets)
qdc_warnings(qdc_widgets)

# Copyright Ben Paul Wise. All Rights Reserved.
