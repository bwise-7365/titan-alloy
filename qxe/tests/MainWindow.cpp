#include <qxe/gui/EditorWidget.hpp>
#include <qxe/gui/MainWindow.hpp>
#include <gtest/gtest.h>
#include <QApplication>

TEST(MainWindow, HoldsUnicodeXmlInTheEditor) {
    qxe::gui::MainWindow window;
    window.show();
    QApplication::processEvents();

    const auto text = QStringLiteral("<a>\u00e9\u4e2d\n  <b/>\n</a>\n");
    window.editor().setText(text);
    QApplication::processEvents();
    EXPECT_EQ(window.editor().text(), text);
}

int main(int argc, char** argv) {
    testing::InitGoogleTest(&argc, argv);
    QApplication application(argc, argv);
    return RUN_ALL_TESTS();
}
