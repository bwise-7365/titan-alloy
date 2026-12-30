// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/Entry.hpp>
#include <span>

namespace qdc::local::native {
using domain::FileStamp;
using domain::Path;

// No traversal of final links, junctions, reparse points or special files.
// Missing is distinct from an error trying to inspect an existing path.
std::optional<FileStamp> inspect(const Path&);
FileStamp required(const Path&); // Throws if the path does not exist.
void validateName(const Path&); // Throws unless it is one name that this system allows.
FileStamp directory(const Path&); // Throws unless it is a directory.

// An open file. Its stamp describes the open file itself, even if another one
// has taken over the path.
class File {
public:
    enum class Mode { Read, CreateExclusive };
    File(const Path&, Mode);
    ~File();
    File(const File&) = delete;
    File& operator=(const File&) = delete;

    FileStamp stamp() const;
    std::size_t read(std::span<char>); // Zero at the end.
    std::int64_t seek(std::int64_t offset, int origin);
    void write(std::span<const char>);
    void flush(); // Waits until the bytes are on the disk.
    void close(); // Reports a late write error, which the destructor cannot.
    void closeQuietly() noexcept;

private:
#ifdef _WIN32
    void* handle_ = nullptr;
#else
    int handle_ = -1;
#endif
};

// A new file with a random name, to be filled and then published. The destructor
// deletes it, unless something else has its name by then.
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

// Whether the two paths name one item and differ only in upper and lower case.
bool caseAlias(const Path& source, const Path& target);

// Deletes a file or an empty directory, but only if it is the expected one.
void remove(const Path&, const FileStamp& expected);

// Throws if the file has data that a copy would lose, such as alternate streams.
void requirePlainData(const Path&);

// Tells mounts apart that share a volume. Empty where the system cannot tell.
std::optional<std::uint64_t> mountId(const Path&);
} // namespace qdc::local::native

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
