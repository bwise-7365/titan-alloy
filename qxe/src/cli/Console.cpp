#include "Console.hpp"
#include <algorithm>
#include <iostream>
#include <iterator>
#include <memory>

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <fcntl.h>
#include <io.h>
#include <shellapi.h>
#include <shlwapi.h>
#endif

namespace qxe::cli {
ConsoleSetup::ConsoleSetup() {
#ifdef _WIN32
    previous_ = GetConsoleOutputCP();
    SetConsoleOutputCP(CP_UTF8);
    _setmode(_fileno(stdin), _O_BINARY);
    _setmode(_fileno(stdout), _O_BINARY);
#endif
}

ConsoleSetup::~ConsoleSetup() {
#ifdef _WIN32
    std::cout.flush();

    if (previous_ != 0) {
        SetConsoleOutputCP(previous_);
    }
#endif
}

std::vector<std::string> arguments(int argc, char** argv) {
#ifdef _WIN32
    static_cast<void>(argv);
    const std::unique_ptr<LPWSTR, decltype(&LocalFree)> wide(CommandLineToArgvW(GetCommandLineW(), &argc), &LocalFree);
    std::vector<std::string> result;

    for (int i = 1; wide && (i < argc); ++i) {
        const std::wstring_view text(wide.get()[i]);
        const int size = WideCharToMultiByte(CP_UTF8, 0, text.data(), int(text.size()), nullptr, 0, nullptr, nullptr);
        std::string converted(std::size_t(size), '\0');
        WideCharToMultiByte(CP_UTF8, 0, text.data(), int(text.size()), converted.data(), size, nullptr, nullptr);
        result.push_back(std::move(converted));
    }

    return result;
#else
    return {argv + std::min(argc, 1), argv + argc};
#endif
}

base::Path programFolder() {
#ifdef _WIN32
    std::wstring name(32768, L'\0');
    name.resize(GetModuleFileNameW(nullptr, name.data(), DWORD(name.size())));
    return base::Path(name).parent_path();
#else
    std::error_code error;
    return std::filesystem::read_symlink("/proc/self/exe", error).parent_path();
#endif
}

base::Result<xml::Source> openInput(const std::string& name) {
    if (name != "-") {
        return app::open(base::pathFromUtf8(name));
    }

    std::string bytes{std::istreambuf_iterator<char>(std::cin), {}};

    if (std::cin.bad()) {
        return base::Error{"Cannot read standard input"};
    }

    return xml::Source{std::move(bytes), {}};
}

std::vector<std::string> expandWildcards(const std::vector<std::string>& names) {
#ifdef _WIN32
    std::vector<std::string> result;

    for (const auto& name : names) {
        const auto path = base::pathFromUtf8(name);
        const auto pattern = path.filename().wstring();
        std::vector<std::string> found;

        if (pattern.find_first_of(L"*?") != pattern.npos) {
            const auto directory = path.has_parent_path() ? path.parent_path() : base::Path(".");
            std::error_code error;

            for (std::filesystem::directory_iterator each(directory, error), end; !error && (each != end);
                 each.increment(error)) {
                if (each->is_regular_file(error) &&
                    PathMatchSpecW(each->path().filename().c_str(), pattern.c_str())) {
                    found.push_back(base::toUtf8(path.parent_path() / each->path().filename()));
                }
            }

            std::ranges::sort(found);
        }

        if (found.empty()) {
            // Reported as missing when it is opened.
            found.push_back(name);
        }

        result.insert(result.end(), found.begin(), found.end());
    }

    return result;
#else
    return names;
#endif
}
} // namespace qxe::cli
