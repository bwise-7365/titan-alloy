#include "ArchiveWriter.hpp"
#include "Archive.hpp"
#include <archive.h>
#include <archive_entry.h>
#include <QByteArrayView>
#ifdef _WIN32
#include <QString>
#include <set>
#endif
#include <cerrno>
#include <exception>
#include <stdexcept>

namespace qdc::local {
using namespace domain;

struct ArchiveWriter::Impl {
    Output output;
    std::exception_ptr callbackError;
#ifdef _WIN32
    std::set<QString> foldedNames;
#endif
    struct Free {
        void operator()(archive* writer) const {
            archive_write_fail(writer);
            archive_write_free(writer);
        }
    };
    std::unique_ptr<archive, Free> writer{archive_write_new()};

    Impl(ArchiveFormat format, Output emitBytes) : output(std::move(emitBytes)) {
        if (!writer) {
            throw std::runtime_error("Cannot allocate an archive writer");
        }

        switch (format) {
        case ArchiveFormat::Zip:
            require(archive_write_set_format_zip(writer.get()));
            require(archive_write_set_format_option(writer.get(), "zip", "hdrcharset", "UTF-8"));
            require(archive_write_zip_set_compression_deflate(writer.get()));
            break;
        case ArchiveFormat::Tar:
        case ArchiveFormat::GzipTar:
            require(archive_write_set_format_pax_restricted(writer.get()));
            if (format == ArchiveFormat::GzipTar) {
                require(archive_write_add_filter_gzip(writer.get()));
            }
            break;
        }

        require(archive_write_set_bytes_in_last_block(writer.get(), 1));
        require(archive_write_open(writer.get(), this, nullptr, &writeCallback, nullptr));
    }

    void require(int status) const {
        if (callbackError) {
            std::rethrow_exception(callbackError);
        }

        if (status != ARCHIVE_OK) {
            const auto* message = archive_error_string(writer.get());
            throw std::runtime_error(message ? message : "Cannot write archive");
        }
    }

    static la_ssize_t writeCallback(archive* writer, void* data, const void* buffer, std::size_t size) noexcept {
        auto& self = *static_cast<Impl*>(data);

        try {
            self.output({static_cast<const char*>(buffer), size});
            return static_cast<la_ssize_t>(size);
        }
        catch (...) {
            self.callbackError = std::current_exception();
            archive_set_error(writer, EIO, "Cannot write the staging file");
            return -1;
        }
    }
};

ArchiveWriter::ArchiveWriter(ArchiveFormat format, Output output)
    : impl_(std::make_unique<Impl>(format, std::move(output))) {}
ArchiveWriter::~ArchiveWriter() = default;

void ArchiveWriter::header(const Path& relative, const FileStamp& stamp) {
    const bool directory = stamp.kind == Kind::Directory;
    const auto bytes = relative.generic_u8string();
    const QByteArrayView name(reinterpret_cast<const char*>(bytes.data()), static_cast<qsizetype>(bytes.size()));

    if (name.empty() || (bytes.size() + (directory ? 1 : 0) > archivePathByteLimit) ||
        name.contains(':') || name.contains('\\') || !name.isValidUtf8()) {
        throw std::runtime_error("A selected name cannot be represented safely in the archive");
    }
#ifdef _WIN32

    if (!impl_->foldedNames.insert(QString::fromUtf8(name).toCaseFolded()).second) {
        throw std::runtime_error("Selected archive names differ only by case");
    }
#endif

    const std::unique_ptr<archive_entry, decltype(&archive_entry_free)> entry(archive_entry_new(), archive_entry_free);

    if (!entry) {
        throw std::runtime_error("Cannot allocate an archive entry");
    }

    archive_entry_set_pathname_utf8(entry.get(), reinterpret_cast<const char*>(bytes.c_str()));
    archive_entry_set_filetype(entry.get(), directory ? AE_IFDIR : AE_IFREG);
    archive_entry_set_perm(entry.get(), directory ? 0755 : 0644);
    archive_entry_set_size(entry.get(), directory ? 0 : static_cast<la_int64_t>(stamp.size));
    impl_->require(archive_write_header(impl_->writer.get(), entry.get()));
}

void ArchiveWriter::write(std::span<const char> bytes) {
    const auto written = archive_write_data(impl_->writer.get(), bytes.data(), bytes.size());
    if (written != static_cast<la_ssize_t>(bytes.size())) {
        impl_->require(ARCHIVE_FATAL);
    }
}

void ArchiveWriter::finish() {
    impl_->require(archive_write_close(impl_->writer.get()));
}
} // namespace qdc::local
