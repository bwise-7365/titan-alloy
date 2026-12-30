#include <qxe/app/TextFile.hpp>

namespace qxe::app {
namespace {
std::filesystem::file_time_type timeOf(const base::Path& path) {
    std::error_code error;
    const auto time = std::filesystem::last_write_time(path, error);
    return error ? std::filesystem::file_time_type::min() : time;
}

base::Result<TextFile> read(const base::Path& path, const std::string& encoding) {
    // Taken first, so that a change during the read is noticed later.
    const auto time = timeOf(path);
    const auto bytes = base::readFile(path);

    if (!bytes) {
        return base::Error{bytes.error()};
    }

    auto decoded = xml::decode(*bytes, encoding);

    if (!decoded) {
        return base::Error{base::toUtf8(path) + ": " + decoded.error()};
    }

    return TextFile{path, std::move(decoded->text), std::move(decoded->encoding), time};
}
}

base::Result<TextFile> openText(const base::Path& path) {
    return read(path, {});
}

std::optional<TextFile> openMislabelled(const base::Path& path) {
    const auto bytes = base::readFile(path);

    if (!bytes || !xml::isSupported(xml::declaredEncoding(*bytes)) || xml::decode(*bytes)) {
        return {};
    }

    auto file = read(path, "windows-1252");
    return file ? std::optional(std::move(*file)) : std::nullopt;
}

base::Result<TextFile> textOf(std::string_view bytes, const std::string& encoding) {
    // A mark or a declaration is the better source, if there is one.
    auto decoded = xml::decode(bytes);

    if (!decoded && !encoding.empty()) {
        decoded = xml::decode(bytes, encoding);
    }

    if (!decoded) {
        return base::Error{decoded.error()};
    }

    return TextFile{{}, std::move(decoded->text), std::move(decoded->encoding), {}};
}

std::optional<base::Error> saveText(TextFile& file) {
    auto encoding = xml::encodingFor(file.text, file.encoding);
    const auto bytes = xml::encode(file.text, encoding);

    if (!bytes) {
        return base::Error{bytes.error()};
    }

    if (auto error = base::writeFile(file.path, *bytes)) {
        return error;
    }

    file.encoding = std::move(encoding);
    file.time = timeOf(file.path);
    return {};
}

bool changedOnDisk(const TextFile& file) {
    return timeOf(file.path) != file.time;
}
} // namespace qxe::app
