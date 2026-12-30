# Outline: The Architecture of QXE

**Reader.** A C++ developer who is about to read, debug or change QXE. The headers
remain the reference for each class.

**Result for the reader.** After reading the document, the developer can name the
layer in which a given behavior is implemented, follow one edit through the
program, and choose a first breakpoint.

**Sources.** The prolog and the figure styles come from `CPVI/shared-tex`. The
prose follows `CPVI/style-instructions.md` and `CPVI/writing-guide.md`.

## 1. Purpose and Scope
- What QXE does, and what it does not do.
- The requirements that explain the design: a responsive window, no loss of text,
  no access to the network, rules that can be tested without a window.
- Table: terms used in the document and in the source.

## 2. Basic Usage
- The window (screenshot: main window with a problem in the document).
- Checking and validation.
- Inserting and completing (screenshot: completion list).
- Finding and replacing (screenshot: find bar).
- XPath and XSLT (two screenshots).
- Settings (screenshots: dialog and dark theme).
- The command-line program.

## 3. Layers
- **Figure: the layers and their main types.**
- The purpose of each layer, and the third-party libraries that each one hides.
- How the build and the `layering` test enforce the structure.

## 4. The Layers in Detail
One subsection for each layer, with a simplified figure of its main types.
- 4.1 `base` (**figure**): results, diagnostics, files.
- 4.2 `xml`, processing (**figure**): from a source to diagnostics; the loader that
  decides about every file; the libraries behind each function.
- 4.3 `xml`, help with editing (**figure**): vocabulary, context, edit.
- 4.4 `text` (**figure**): search and replacement.
- 4.5 `app` (**figure**): check, guide, text file.
- 4.6 `cli` (**figure**): commands, input, exit codes.
- 4.7 `gui` (**figure**): window, page, editor, panels.

## 5. From an Edit to the List of Problems
- **Figure: the path of one edit**, across the two threads.
- Copies for the worker, and how a late result is ignored.
- What to expect of a cancellation.

## 6. Completing a Name
- **Figure: from a typed character to the inserted text.**
- Why the text need not be well-formed.

## 7. Text, Encodings and Files
- UTF-8 in memory; the declared encoding on disk; byte offsets.
- Why a failed save leaves the old file unchanged.

## 8. Debugging
- Building and running in CLion.
- Table: symptom, first place to look, suggested breakpoint.
- Table: test programs and what each covers.
- Reproducing a fault without the window.

## 9. Common Changes
- A new menu command, a new setting, a new kind of check, a new library.

## 10. Limits
- Table: fixed limits.
- What is not finished or not verified.
