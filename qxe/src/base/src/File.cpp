#include <qxe/base/File.hpp>
#include <fstream>
#include <iterator>
#include <system_error>

namespace fs = std::filesystem;

namespace qxe::base {
Path pathFromUtf8(std::string_view text) {
    return Path(std::u8string(text.begin(), text.end()));
}

std::string toUtf8(const Path& path) {
    const auto text = path.u8string();
    return {text.begin(), text.end()};
}

Result<std::string> readFile(const Path& path) {
    std::error_code error;
    const auto status = fs::status(path, error);

    if (!fs::exists(status)) {
        return Error{"File not found: " + toUtf8(path)};
    }

    if (fs::is_directory(status)) {
        return Error{"Not a file: " + toUtf8(path)};
    }

    std::ifstream file(path, std::ios::binary);
    std::string bytes{std::istreambuf_iterator<char>(file), {}};

    if (!file.is_open() || file.bad()) {
        return Error{"Cannot read " + toUtf8(path)};
    }

    return bytes;
}

std::optional<Error> writeFile(const Path& path, std::string_view bytes) {
    std::error_code error;
    auto target = path;

    // A missing file also sets the error here, but is no obstacle.
    if (fs::is_symlink(path, error)) {
        // Write through the link instead of replacing it.
        target = fs::canonical(path, error);

        if (error) {
            return Error{"Cannot write " + toUtf8(path) + ": " + error.message()};
        }
    }

    if (fs::is_directory(target, error)) {
        return Error{"Cannot write " + toUtf8(path) + ": it is a directory"};
    }

    const auto old = fs::status(target, error);
    auto temporary = target;
    // The same directory keeps the rename on one volume.
    for (int i = 0; i < 100; ++i) {
        temporary = target;
        temporary += ".qxe-" + std::to_string(i) + ".tmp";

        if (!fs::exists(temporary, error)) {
            break;
        }
    }

    {
        std::ofstream file(temporary, std::ios::binary | std::ios::trunc);
        file.write(bytes.data(), std::streamsize(bytes.size()));
        file.close();

        if (!file) {
            fs::remove(temporary, error);
            return Error{"Cannot write " + toUtf8(path)};
        }
    }

    if (fs::exists(old)) {
        fs::permissions(temporary, old.permissions(), error);
    }

    fs::rename(temporary, target, error);

    if (error) {
        const auto reason = error.message();
        fs::remove(temporary, error);
        return Error{"Cannot replace " + toUtf8(path) + ": " + reason};
    }

    return {};
}
} // namespace qxe::base
