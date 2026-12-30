# QXE

A personal XML editor written in C++20 with Qt 6 Widgets, plus a command-line program, `qxe-cli`, built on the same lower layers. Inspired by [XML Copy Editor](https://sourceforge.net/projects/xml-copy-editor/); see [NOTICE](NOTICE).

The command-line program works. The window holds an editor but cannot open files yet.

## Command line

```
qxe-cli validate --schema book.xsd *.xml       # also .rng and .dtd; --declared uses what the file names
qxe-cli format --in-place book.xml
qxe-cli xpath "//h:title" --ns h=urn:books book.xml
qxe-cli xslt --param lang=en page.xsl book.xml -o page.html
```

Without a file, or with `-`, a command reads standard input. `validate` and `xpath` can print JSON with `--format json`. Exit codes: 0 success, 1 problems in the document (or no XPath match), 2 bad options or unusable files. `qxe-cli <command> --help` lists the rest.

Nothing is ever fetched from the network; `--catalog` maps identifiers to local files instead. A document's own references to other local files are ignored unless `--allow-external` is given (`--declared` implies it). Stylesheets cannot write files.

Not supported yet: encodings other than UTF-8, UTF-16, ASCII, ISO-8859 and windows-1252.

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
| `qxe::text` | PCRE2, Hunspell |
| `qxe::app` | What both programs share |
| `cli` | `qxe-cli` |
| `qxe::gui` | `qxe`; the only layer that uses Qt |
