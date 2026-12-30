# QXE

A personal XML editor written in C++20 with Qt 6 Widgets, plus a command-line program, `qxe-cli`, built on the same lower layers. Inspired by [XML Copy Editor](https://sourceforge.net/projects/xml-copy-editor/); see [NOTICE](NOTICE).

Both work.

## Editor

Files open in tabs with highlighting and folding, and can be dropped on the window or named on the command line. Shortly after each change, a background check updates the list of problems; double-click one to go to it. The XML menu adds validation against a chosen schema, or the one that the document names, for that tab. It also re-indents the document, as `qxe-cli format` does.

The outline on the left shows the elements as a tree, each with its `id`, `name` or `key`, or else the beginning of its text. Click one to go to it. It also marks where the cursor is, and it works for text that is not well-formed. View hides it, like every panel.

The panels on the right follow the cursor. They list the elements that may go inside the current element, those that may follow it, and the entities, as XML Copy Editor does. The names come from the schema in use or, without one, from the document so far. Double-click a name, or press Ctrl+I, Ctrl+Shift+I or Ctrl+E and type part of it. A new element gets its required attributes, and goes around the selected text if there is any. The lists show everything that the schema allows somewhere in the element, not only at that point in the order.

Names are also suggested while typing: elements after `<`, attributes and their values inside a tag, and entities after `&`. Ctrl+Space asks for the list. A `>` that ends a start tag adds the end tag if it is missing, and `</` completes itself.

Ctrl+F finds and Ctrl+H (or Ctrl+R) replaces, as plain text or with Perl-style regular expressions. F3 and Shift+F3 go to the next and previous match. One undo takes back a Replace All. A pattern that would take too long is refused instead of freezing the window.

F9 evaluates XPath 1.0 on the current document; double-click a result to go to it. A default namespace has no prefix in XPath, so QXE gives it `d`, as in `//d:title`. F8 transforms the document with an XSLT 1.0 stylesheet and opens the result in a new tab. It reads the stylesheet from disk, so save that first.

F7 checks the spelling and Shift+F7 the style of the text, leaving out tags, comments and CDATA sections. Each remark can be replaced, ignored until QXE closes or, for a word, added to your own list. Style rules are files in the format of XML Copy Editor, so its rule files work here (their word lists are skipped). QXE comes with a small one, `rulesets/Basics.xml`, and an American English dictionary. For other languages, put Hunspell `.dic` and `.aff` files into a `dictionaries` folder beside `QXE.ini`. Elements that `xml:lang` marks as another language are not checked for spelling. Attribute values are not checked at all.

XML > Lock Tags (Ctrl+L) protects all markup: tags, comments, CDATA sections and declarations. Only the text between them can be edited then, and what you type is always text, so `<` becomes `&lt;`. Deleting a selection leaves its tags in place. View can also hide the attributes (Ctrl+Shift+A) or all markup (Ctrl+Shift+T), and Ctrl+T shows everything again. Hidden tags are always locked, and copying then leaves them out. Undo can still take back changes to tags from before they were locked.

XML > Convert DTD to Schema writes an XML Schema that accepts the same documents. A schema file covers one namespace, so a DTD with attributes such as `xml:lang` gives a second file beside the first. A schema cannot declare entities. The first file starts with a comment about anything that was lost. If the DTD uses a prefix without saying what it stands for, use `qxe-cli dtd2xsd` with `--ns`.

Edit > Settings has the theme (light, dark or the system's), font, indentation, line wrapping, and switches for the help while typing. These are kept with the recent files and window layout in `QXE/QXE.ini`, under `%APPDATA%` on Windows and `~/.config` on Linux.

Ctrl+P prints the document as it is in view, with hidden tags left out, but always on white. File > Export as PDF writes the same pages to a file without needing a printer.

While a document has unsaved changes, QXE writes a draft of it every few seconds, in a `recovery` folder beside `QXE.ini`. If QXE or the computer stops unexpectedly, the next start offers to restore the changes. Undo then goes back to the version on disk. The drafts are plain text, and are deleted when the document is saved or closed.

A file is saved in the encoding that it declares, with its byte order mark and line ends as they were. Saving fails, leaving the file alone, if that encoding lacks a character in the text.

## Command line

```
qxe-cli validate --schema book.xsd *.xml       # also .rng and .dtd; --declared uses what the file names
qxe-cli format --in-place book.xml
qxe-cli xpath "//h:title" --ns h=urn:books book.xml
qxe-cli xslt --param lang=en page.xsl book.xml -o page.html
qxe-cli dtd2xsd book.dtd -o book.xsd
qxe-cli spell --dictionary en_US book.xml
qxe-cli style --rules rules.xml book.xml
```

Without a file, or with `-`, a command reads standard input. All but `format`, `xslt` and `dtd2xsd` can print JSON with `--format json`. Exit codes: 0 success, 1 problems or remarks in the document (or no XPath match), 2 bad options or unusable files. `qxe-cli <command> --help` lists the rest.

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

## Packaging

Build the `package` target, in CLion or with `cmake --build cmake-build-release --target package`. It makes `QXE-<version>-win64.zip` in the build directory, with a checksum beside it. Unpack that anywhere and run `qxe.exe`; nothing has to be installed. It holds Qt, the compiler's DLLs, the dictionary, the rule file and the licences. `cmake --install cmake-build-release --prefix <folder>` puts the same files into a folder.

A package that you give to others falls under GPL-3.0, because of QScintilla. They must be able to get the source code too.

## Linux

Not built there yet. It should need CMake 3.28+, a C++20 compiler with `std::format` (GCC 13+), and Qt 6.8+ development packages. Debian 13 and Ubuntu 26.04 have a new enough Qt; Ubuntu 24.04 does not. On those two, this should be enough:

```sh
sudo apt install build-essential cmake ninja-build qt6-base-dev
cmake -S . -B cmake-build-linux -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build cmake-build-linux
ctest --test-dir cmake-build-linux --output-on-failure -j 8
```

The `package` target makes a `.tar.gz` there, which uses the Qt of the system.

## Layers

Each layer is a static library and a namespace, and may use only the ones above it. The `layering` test enforces this.

| Layer | Contents |
| --- | --- |
| `qxe::base` | Results, diagnostics, files and UTF-8 paths; standard library only |
| `qxe::xml` | Validation, formatting, XPath, XSLT and catalogs, with libxml2, libxslt and Xerces-C |
| `qxe::text` | Search and replace with PCRE2; dictionaries with Hunspell |
| `qxe::app` | Checks, style and spelling, text files and what to suggest, apart from any user interface |
| `cli` | `qxe-cli` |
| `qxe::gui` | `qxe`; the only layer that uses Qt |
