// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "Extraction.hpp"
#include "Archive.hpp"
#include "NativeFile.hpp"
#include "TreeCopy.hpp"
#include <qdc/local/LocalDirectoryReader.hpp>
#include <algorithm>
#include <stdexcept>

using std::runtime_error;
using std::vector;

namespace qdc::local::transfer {
using app::Result;

namespace {
class ArchiveReader final : public SourceReader {
public:
    explicit ArchiveReader(ArchiveStream& stream) : stream_(stream) {}
    std::size_t read(std::span<char> buffer) override { return stream_.read(buffer); }
    void finish() override {} // recheck() covers the archive as a whole.

private:
    ArchiveStream& stream_;
};

// The members of an archive. Their stamps carry only a kind and a size, because
// the identity that matters is that of the archive file.
class ArchiveSource final : public TransferSource {
public:
    ArchiveSource(const domain::Location& archive, ArchiveCheckpoint checkpoint)
        : stream_(archive, std::move(checkpoint)), shownRoot_(archive.path) {
        for (const auto& container : archive.archive->containers) {
            shownRoot_ /= container;
        }
    }

    Path shown(const Node& node) const override { return shownRoot_ / node.source; }
    void recheck(const Node&) const override { stream_.recheck(); }

    std::unique_ptr<SourceReader> open(const Node& node) override {
        stream_.select(*node.archiveOrdinal);
        return std::make_unique<ArchiveReader>(stream_);
    }

private:
    ArchiveStream stream_;
    Path shownRoot_;
};

// Settles the directories and conflicts first. Then reads the members in
// archive order, so that a TGZ is decompressed in one forward pass.
class Extraction final : public TreeCopy {
public:
    using TreeCopy::TreeCopy;

    void extract(const vector<SelectedItem>& items) {
        for (const auto& item : items) {
            copy(item.node, item.target, job_.destinationRoot);
        }

        std::ranges::sort(pending_, {}, [](const PendingMember& member) { return *member.node->archiveOrdinal; });

        for (const auto& member : pending_) {
            extract(member);
        }
    }

private:
    struct PendingMember {
        const Node* node;
        Destination destination;
        FileStamp parent;
    };

    void copyFile(const Node& node, const Destination& destination, const FileStamp& parent) override {
        pending_.push_back({&node, destination, parent});
    }

    void extract(const PendingMember& member) {
        const auto& target = member.destination.path;
        job_.current = job_.progress.current = source_.shown(*member.node);
        job_.currentTarget = target;

        try {
            written(target, copyBytes(*member.node, member.destination, member.parent));
            job_.add(job_.current, target, Result::Copied);
        }
        catch (const std::exception& error) {
            job_.add(job_.current, target, Result::Failed, error.what());
        }
    }

    vector<PendingMember> pending_;
};

Node memberNode(TransferJob& job, const ArchiveIndex& index, const Path& path) {
    job.check();
    const auto found = index.members.find(path);

    if (found == index.members.end()) {
        throw runtime_error("The selected archive member is unavailable");
    }

    const auto& member = found->second;
    const auto size = member.entry.size.value_or(0);
    Node result{path, {member.entry.kind, 0, 0, size, 0}, {}, size, member.ordinal};
    job.addToTotal(size);

    if (const auto children = index.children.find(path); children != index.children.end()) {
        for (const auto& child : children->second) {
            result.children.push_back(memberNode(job, index, child));
        }
    }

    return result;
}

vector<SelectedItem> selectMembers(TransferJob& job, const ArchiveIndex& index) {
    vector<SelectedItem> selection;
    std::set<Path> requested;

    for (const auto& item : job.plan.items) {
        native::validateName(item.name);
        native::validateName(item.target);

        if (!requested.insert(item.target).second) {
            throw runtime_error("Duplicate destination names in this job");
        }

        selection.push_back({memberNode(job, index, job.plan.source.archive->directory / item.name),
                             job.plan.destination.path / item.target});
    }

    return selection;
}

std::shared_ptr<const ArchiveIndex> readIndex(const domain::Location& archive, const LocalDirectoryReader* reader,
                                              const ArchiveCheckpoint& checkpoint) {
    if (reader) {
        return reader->archiveIndex(archive, checkpoint);
    }

    return std::make_shared<const ArchiveIndex>(ArchiveStream(archive, checkpoint).index());
}
}

void extractItems(TransferJob& job, const LocalDirectoryReader* reader) {
    const auto& archive = job.plan.source;

    if (job.plan.items.empty()) {
        throw runtime_error("Only copying out selected members is supported");
    }

    job.current = archive.path;
    job.currentTarget = job.plan.destination.path;
    const auto checkpoint = [&job] { job.check(); };
    const auto index = readIndex(archive, reader, checkpoint);
    ArchiveSource source(archive, checkpoint);
    const std::set<Identity> sources{key(*archive.archive->container)};
    const auto items = selectMembers(job, *index);
    job.endPlanning();
    Extraction(job, source, sources, true).extract(items);
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
