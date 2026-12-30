# QXE

A personal XML editor written in C++20 with Qt 6 Widgets, plus a command-line program, `qxe-cli`, built on the same lower layers. Inspired by [XML Copy Editor](https://sourceforge.net/projects/xml-copy-editor/); see [NOTICE](NOTICE).

Both work. Spelling, style rules and packaging are still to come.

## Editor

Files open in tabs with highlighting and folding, and can be dropped on the window or named on the command line. Shortly after each change, a background check updates the list of problems; double-click one to go to it. The XML menu adds validation against a chosen schema, or the one that the document names, for that tab. It also re-indents the document, as `qxe-cli format` does.

The panels on the right follow the cursor. They list the elements that may go inside the current element, those that may follow it, and the entities, as XML Copy Editor does. The names come from the schema in use or, without one, from the document so far. Double-click a name, or press Ctrl+I, Ctrl+Shift+I or Ctrl+E and type part of it. A new element gets its required attributes, and goes around the selected text if there is any. The lists show everything that the schema allows somewhere in the element, not only at that point in the order.

Names are also suggested while typing: elements after `<`, attributes and their values inside a tag, and entities after `&`. Ctrl+Space asks for the list. A `>` that ends a start tag adds the end tag if it is missing, and `</` completes itself.

Ctrl+F finds and Ctrl+H (or Ctrl+R) replaces, as plain text or with Perl-style regular expressions. F3 and Shift+F3 go to the next and previous match. One undo takes back a Replace All. A pattern that would take too long is refused instead of freezing the window.

F9 evaluates XPath 1.0 on the current document; double-click a result to go to it. A default namespace has no prefix in XPath, so QXE gives it `d`, as in `//d:title`. F8 transforms the document with an XSLT 1.0 stylesheet and opens the result in a new tab. It reads the stylesheet from disk, so save that first.

Edit > Settings has the theme (light, dark or the system's), font, indentation, line wrapping, and switches for the help while typing. These are kept with the recent files and window layout in `QXE/QXE.ini`, under `%APPDATA%` on Windows and `~/.config` on Linux.

A file is saved in the encoding that it declares, with its byte order mark and line ends as they were. Saving fails, leaving the file alone, if that encoding lacks a character in the text.

## Command line

```
qxe-cli validate --schema book.xsd *.xml       # also .rng and .dtd; --declared uses what the file names
qxe-cli format --in-place book.xml
qxe-cli xpath "//h:title" --ns h=urn:books book.xml
qxe-cli xslt --param lang=en page.xsl book.xml -o page.html
```

Without a file, or with `-`, a command reads standard input. `validate` and `xpath` can print JSON with `--format json`. Exit codes: 0 success, 1 problems in the document (or no XPath match), 2 bad options or unusable files. `qxe-cli <command> --help` lists the rest.

Nothing is ever fetched from the network; `--catalog` maps identifiers to local files instead. A document's own references to other local files are ignored unless `--allow-external` is given (`--declared` implies it). Stylesheets cannot write files.

Documents may be in UTF-8, UTF-16, ASCII, ISO-8859 or an encoding that the system can convert, such as windows-1251 or Shift_JIS. XSLT output is limited to the first four and windows-1252.

## Windows 11 and CLion

Open this directory as a CMake project. CLion's bundled MinGW toolchain works as it is. The usual two profiles need only a build type and directory:

| Profile | Build type | Build directory |
| --- | --- | --- |
| Debug | Debug | `cmake-build-debug` |
| Release | Release | `cmake-build-release` |

Select the `qxe` or `qxe-cli` target to run. Programs and the DLLs they need are placed in the build directory's `bin`. Run the tests with CTest.

Any Qt 6 from 6.8 on will do. CMake looks under `C:\Qt\6.*\mingw_64`, newest first. Set `CMAKE_PREFIX_PATH` or `Qt6_DIR` to use another kit. The first configure of each build directory downloads the other libraries as pinned, checksummed source archives and compiles them. Versions are in [cmake/Dependencies.cmake](cmake/Dependencies.cmake).

## Linux

Not built there yet. It should need CMake 3.28+, a C++20 compiler with `std::format` (GCC 13+), and Qt 6.8+ development packages.

## Layers

Each layer is a static library and a namespace, and may use only the ones above it. The `layering` test enforces this.

| Layer | Contents |
| --- | --- |
| `qxe::base` | Results, diagnostics, files and UTF-8 paths; standard library only |
| `qxe::xml` | Validation, formatting, XPath, XSLT and catalogs, with libxml2, libxslt and Xerces-C |
| `qxe::text` | Search and replace with PCRE2; Hunspell, not used yet |
| `qxe::app` | Checks, text files and what to suggest, apart from any user interface |
| `cli` | `qxe-cli` |
| `qxe::gui` | `qxe`; the only layer that uses Qt |
