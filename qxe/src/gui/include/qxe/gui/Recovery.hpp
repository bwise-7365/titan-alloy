#pragma once

#include <qxe/app/TextFile.hpp>
#include <QFutureWatcher>
#include <QLockFile>
#include <QObject>
#include <QTimer>
#include <memory>
#include <optional>
#include <vector>

namespace qxe::gui {
class DocumentPage;

// Keeps drafts of unsaved text on disk while QXE runs, and finds those that an
// earlier run left behind. Each run has a folder of its own and a lock file
// beside it, so that several can work at the same time.
class Recovery final : public QObject {
    Q_OBJECT

public:
    // What a run that ended badly has left. It holds the lock of that run.
    struct Leftover {
        base::Path folder;
        std::vector<base::Path> drafts;
        std::unique_ptr<QLockFile> lock;
    };

    explicit Recovery(base::Path folder, QObject* parent = nullptr);
    // Without a call to finish(), as after a crash, the drafts stay.
    ~Recovery() override;

    void watch(DocumentPage& page);
    // Writes what has changed, in the background. Happens by itself soon after
    // each change.
    void write();
    [[nodiscard]] bool isRunning() const { return watcher_.isRunning(); }
    // Nothing is left to recover: QXE ends as it should.
    void finish();

    [[nodiscard]] std::vector<Leftover> leftovers() const;
    // Makes an old draft the draft of this page. No moment is without one.
    void adopt(DocumentPage& page, const base::Path& draft);
    static void remove(const Leftover& leftover);

signals:
    void failed(const QString& reason);

private:
    struct Watched {
        const DocumentPage* page;
        // Empty until there is one.
        base::Path draft;
        bool changed = false;
    };

    void whenChanged(const DocumentPage& page);
    void forget(const DocumentPage* page);
    void whenWritten();
    void removeDraft(Watched& watched);
    // False if this run has no folder and cannot make one.
    bool start();
    [[nodiscard]] base::Path newName();

    base::Path folder_;
    // Of this run. Empty until something has to be written.
    base::Path own_;
    std::unique_ptr<QLockFile> lock_;
    std::vector<Watched> watched_;
    // Of closed pages, while a write may still bring them back.
    std::vector<base::Path> doomed_;
    int names_ = 0;
    bool finished_ = false;
    bool reported_ = false;
    QTimer delay_;
    QFutureWatcher<std::optional<base::Error>> watcher_;
};
} // namespace qxe::gui
