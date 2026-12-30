#include <qxe/app/Draft.hpp>
#include <format>
#include <sstream>

namespace qxe::app {
namespace {
constexpr std::string_view signature = "QXE-draft-1";
}

std::optional<base::Error> writeDraft(const base::Path& draft, const TextFile& file) {
    const auto path = base::toUtf8(file.path);
    // The sizes allow any character in the names, and show if a part is missing.
    auto bytes = std::format("{} {} {} {} {} {} {}\n", signature, file.time.time_since_epoch().count(),
                             int(file.encoding.mark), int(file.encoding.bigEndian), path.size(),
                             file.encoding.name.size(), file.text.size());
    bytes.append(path).append(file.encoding.name).append(file.text);
    return base::writeFile(draft, bytes);
}

base::Result<TextFile> readDraft(const base::Path& draft) {
    const auto bytes = base::readFile(draft);

    if (!bytes) {
        return base::Error{bytes.error()};
    }

    const base::Error damaged{base::toUtf8(draft) + " is damaged"};
    const auto end = bytes->find('\n');

    if (end == bytes->npos) {
        return damaged;
    }

    std::istringstream header(bytes->substr(0, end));
    std::string word;
    std::filesystem::file_time_type::rep time = 0;
    bool mark = false;
    bool bigEndian = false;
    std::size_t pathSize = 0;
    std::size_t nameSize = 0;
    std::size_t textSize = 0;
    header >> word >> time >> mark >> bigEndian >> pathSize >> nameSize >> textSize;
    auto rest = std::string_view(*bytes).substr(end + 1);

    if (!header || (word != signature) || (pathSize > rest.size()) || (nameSize > rest.size() - pathSize) ||
        (textSize != rest.size() - pathSize - nameSize)) {
        return damaged;
    }

    TextFile file;
    file.path = base::pathFromUtf8(rest.substr(0, pathSize));
    file.encoding.name = rest.substr(pathSize, nameSize);
    file.encoding.mark = mark;
    file.encoding.bigEndian = bigEndian;
    file.text = rest.substr(pathSize + nameSize);
    file.time = std::filesystem::file_time_type(std::filesystem::file_time_type::duration(time));
    return file;
}
} // namespace qxe::app
