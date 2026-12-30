// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/platform/Launcher.hpp>
#include <QFile>
#include <QProcess>
#include <QStandardPaths>
#ifdef _WIN32
#include <windows.h>
#include <shellapi.h>
#endif

namespace qdc::platform {
using domain::Location;
using domain::Path;

namespace {
QString name(const Path& path) { return QFile(path).fileName(); }

#ifdef _WIN32
bool console(const QStringList& args, const Location& folder) {
    const auto root = qEnvironmentVariable("SystemRoot");

    if (root.isEmpty()) {
        return false;
    }

    QProcess process;
    process.setProgram(root + "/System32/WindowsPowerShell/v1.0/powershell.exe");
    process.setArguments(args);
    process.setWorkingDirectory(name(folder.path));
    process.setCreateProcessArgumentsModifier([](QProcess::CreateProcessArguments* data) {
        data->flags |= CREATE_NEW_CONSOLE;

        // Let the new console supply its own input and output.
        data->startupInfo->dwFlags &= ~STARTF_USESTDHANDLES;
    });
    return process.startDetached();
}

// PowerShell takes base64 of UTF-16 here, which avoids any quoting.
QString encodedCommand(const std::string& input) {
    auto text = QString::fromStdString(input);
    QByteArray bytes;
    bytes.reserve(text.size() * 2);

    for (const auto ch : text) {
        const auto unit = ch.unicode();
        bytes.append(static_cast<char>(unit & 255));
        bytes.append(static_cast<char>(unit >> 8));
    }

    return QString::fromLatin1(bytes.toBase64());
}
#else
bool console(const QStringList& command, const Location& folder) {
    for (const auto candidate : {"x-terminal-emulator", "konsole", "xterm"}) {
        const auto executable = QStandardPaths::findExecutable(candidate);
        if (executable.isEmpty()) {
            continue;
        }
        auto args = command;
        if (!args.empty()) {
            args.prepend("-e");
        }
        return QProcess::startDetached(executable, args, name(folder.path));
    }

    return false;
}
#endif
}

bool Launcher::open(const Path& path) const {
#ifdef _WIN32
    const auto parent = path.parent_path();
    const auto result = ShellExecuteW(nullptr, L"open", path.c_str(), nullptr,
                                     parent.c_str(), SW_SHOWNORMAL);

    // ShellExecuteW reports errors as values up to 32.
    return reinterpret_cast<INT_PTR>(result) > 32;
#else
    const auto launcher = QStandardPaths::findExecutable("xdg-open");
    return !launcher.isEmpty() &&
           QProcess::startDetached(launcher, {name(path)}, name(path.parent_path()));
#endif
}

bool Launcher::editor(const Path& program, const Path& file) const {
    return program.is_absolute() &&
           QProcess::startDetached(name(program), {name(file)}, name(file.parent_path()));
}

bool Launcher::terminal(const Location& folder) const {
#ifdef _WIN32
    return console({"-NoLogo", "-NoProfile"}, folder);
#else
    return console({}, folder);
#endif
}

bool Launcher::command(const Location& folder, const std::string& text) const {
#ifdef _WIN32
    return console({"-NoLogo", "-NoProfile", "-NoExit", "-EncodedCommand", encodedCommand(text)}, folder);
#else

    // Pass the command and its arguments separately to the terminal. Keep its
    // output available until the user closes the terminal or presses Enter.
    return console({"/bin/sh", "-c",
                    "/bin/sh -c \"$1\"; code=$?; printf '\\nExit %s · Press Enter to close ' \"$code\"; read -r ignored",
                    "qdc", QString::fromStdString(text)}, folder);
#endif
}
} // namespace qdc::platform

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
