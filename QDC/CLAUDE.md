Copyright Ben Paul Wise. All Rights Reserved.

# QDC conventions

QDC is a two-pane file manager in C++20 and Qt 6 Widgets. The [README](README.md) covers use and
building. The [architecture document](doc/current/architecture/qdc-architecture.tex) covers the
design and its reasons. Read the relevant part before changing how modules work together.

## Build and test

QDC must build and run on Windows 11 and Debian. On this Windows machine:

```powershell
cmake --preset qt-debug
cmake --build --preset qt-debug --parallel 8
ctest --preset qt-debug
```

- Run every suite before calling a change done. Say so if a suite could not be run.
- A new rule or a fixed bug gets a test. A test must not touch the user's own files or settings.
- Say plainly when code for Debian was changed but could not be compiled.

## Modules

| Module | Holds | May use |
| --- | --- | --- |
| `domain` | Locations, entries, selections | Standard library only |
| `application` | Tabs, plans, the job queue, interfaces | `domain` |
| `local` | Files and archives on disk | `application`, Qt Core, libarchive |
| `runtime` | Threads, watching, saved settings | `application`, Qt Core |
| `platform` | Trash, drives, other programs | `application`, Qt, system APIs |
| `widgets` | Everything on the screen | `application`, Qt Widgets |
| `bootstrap` | `main()`, which connects the rest | All of them |

- `local`, `runtime`, `platform` and `widgets` do not use each other. They meet through the
  interfaces in `application`.
- Keep calculations in plain functions of their own, apart from the widgets, as in `PaneColors` and
  `CopyNames`. Then they can be tested without a window.

## Safety of the user's files

- Never open a destination for writing. Fill a `StagedFile`, check it, then `publish` it.
- Compare the `FileStamp` again before replacing or deleting anything.
- Delete a source only after its copy has been verified.
- Never overwrite a settings file that could not be read. Set it aside.

## Design

- **No silent defaults.** Do not hide bad input or a bad state behind a fallback value. Report it,
  or throw. Use `throw` rather than `assert`.
- Give each state its own type, so that a wrong combination cannot be written. `Refusal`, `ReadyTab`
  and the action types show how.
- Switch over every value of our own enums without a `default`, so that the compiler reports a new
  value.
- Prefer small immutable values and functions without side effects.
- No huge functions or files. Split a function that does more than one thing.

## Style

`.clang-format` describes the layout. Use it for new code. Do not reformat whole files, since that
buries the real change.

- Every `.cpp` and `.hpp` file starts and ends with this banner. A CMake file has the middle line
  after a `#`, first and last.

  ```cpp
  // ----------------------------------------------
  // Copyright Ben Paul Wise. All Rights Reserved.
  // ----------------------------------------------
  ```

- Put braces round every body, also a single statement. `else` and `catch` start a new line.
- Separate the phases of a function with blank lines.
- Put parentheses round each comparison beside `&&` or `||`: `(a == b) && (c < d)`.
- Write `if` and `else` for a decision. Keep `?:` for a plain choice between two values that fits on
  one line, and never nest it or put it inside a longer expression.
- Return early to reject a case at the top of a function. After that, let the main path run to its
  end.
- In a `.cpp` file, import a name that is used three times or more with a `using` declaration. In a
  header, write the namespace. Always write `std::move` and `std::forward` in full.
- Use `#pragma once`.

## Comments

- Say why, or what the caller must know: a limit, an order that matters, what an empty result means.
  Do not repeat what the code says.
- Each class, and each function whose name leaves a question open, gets a comment in the header.
- Use short, plain sentences.

Copyright Ben Paul Wise. All Rights Reserved.
