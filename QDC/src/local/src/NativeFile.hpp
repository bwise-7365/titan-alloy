#pragma once

#include <qdc/domain/Entry.hpp>
#include <span>

namespace qdc::local::native {
using domain::FileStamp;
using domain::Path;

// No traversal of final links, junctions, reparse points or special files.
// Missing is distinct from an error trying to inspect an existing path.
std::optional<FileStamp> inspect(const Path&);
FileStamp required(const Path&);
void validateName(const Path&);
FileStamp directory(const Path&);

class File {
public:
    enum class Mode { Read, CreateExclusive };
    File(const Path&, Mode);
    ~File();
    File(const File&) = delete;
    File& operator=(const File&) = delete;

    FileStamp stamp() const;
    std::size_t read(std::span<char>);
    std::int64_t seek(std::int64_t offset, int origin);
    void write(std::span<const char>);
    void flush();
    void close();
    void closeQuietly() noexcept;

private:
#ifdef _WIN32
    void* handle_ = nullptr;
#else
    int handle_ = -1;
#endif
};

class StagedFile {
public:
    explicit StagedFile(const Path& parent);
    ~StagedFile();
    Path path;
    File file;
    FileStamp identity;
};

// Never open the final destination for writing. Move the staged directory
// entry atomically, failing if an unexpected target would be replaced.
void publish(const Path& temporary, const Path& target, bool replace);
// False means the OS requires a cross-volume copy. Other errors are reported.
bool rename(const Path& source, const Path& target, bool replace);
bool caseAlias(const Path& source, const Path& target);
void remove(const Path&, const FileStamp& expected);
void requirePlainData(const Path&);
std::optional<std::uint64_t> mountId(const Path&);
} // namespace qdc::local::native
