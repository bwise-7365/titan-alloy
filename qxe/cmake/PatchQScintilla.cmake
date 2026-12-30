# QScintilla crashes when it opens a list at a cursor that is off the screen, as
# in a window that is partly outside. We use the window's own screen then. Runs
# in the source directory.
set(file src/PlatQt.cpp)
file(READ ${file} text)
set(old "    QRect qr = QApplication::screenAt(qpt)->availableGeometry();\n")
set(new "    QScreen *screen = QApplication::screenAt(qpt);\n    QRect qr = (screen ? screen : PWindow(wid)->screen())->availableGeometry();\n")
string(REPLACE "\r\n" "\n" text "${text}")
string(FIND "${text}" "${new}" done)
if(NOT done EQUAL -1)
    return()
endif()
string(FIND "${text}" "${old}" found)
if(found EQUAL -1)
    message(FATAL_ERROR "This version of QScintilla needs another patch")
endif()
string(REPLACE "${old}" "${new}" text "${text}")
file(WRITE ${file} "${text}")
