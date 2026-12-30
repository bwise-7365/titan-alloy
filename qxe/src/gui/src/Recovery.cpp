#include <qxe/gui/Recovery.hpp>
#include <qxe/app/Draft.hpp>
#include <qxe/gui/Background.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <QUuid>
#include <algorithm>

namespace fs = std::filesystem;

namespace qxe::gui {
namespace {
const base::Path extension = ".draft";

std::unique_ptr<QLockFile> lockOf(const base::Path& folder) {
    auto file = folder;
    file += ".lock";
    auto lock = std::make_unique<QLockFile>(toQt(file));
    // Only the end of its process makes a lock stale, not its age.
    lock->setStaleLockTime(0);
    return lock;
}
}

Recovery::Recovery(base::Path folder, QObject* parent) : QObject(parent), folder_(std::move(folder)) {
    // Not started again by each key, so steady typing cannot put it off.
    delay_.setSingleShot(true);
    delay_.setInterval(3000);
    connect(&delay_, &QTimer::timeout, this, &Recovery::write);
    connect(&watcher_, &QFutureWatcherBase::finished, this, &Recovery::whenWritten);
}

Recovery::~Recovery() {
    watcher_.waitForFinished();
}

void Recovery::watch(DocumentPage& page) {
    watched_.push_back({&page, {}, false});
    connect(&page.editor(), &EditorWidget::textChanged, this, [this, &page] { whenChanged(page); });
    connect(&page, &DocumentPage::stateChanged, this, [this, &page] { whenChanged(page); });
    connect(&page, &QObject::destroyed, this, [this, gone = &page] { forget(gone); });
}

void Recovery::whenChanged(const DocumentPage& page) {
    const auto found = std::ranges::find(watched_, &page, &Watched::page);

    if (finished_ || (found == watched_.end())) {
        return;
    }

    if (!page.isModified() && !isRunning()) {
        // Saved, or undone.
        found->changed = false;
        removeDraft(*found);
        return;
    }

    found->changed = true;

    if (!delay_.isActive()) {
        delay_.start();
    }
}

void Recovery::forget(const DocumentPage* page) {
    const auto found = std::ranges::find(watched_, page, &Watched::page);

    if (found == watched_.end()) {
        return;
    }

    if (isRunning()) {
        doomed_.push_back(found->draft);
    }
    else {
        removeDraft(*found);
    }

    watched_.erase(found);
}

void Recovery::removeDraft(Watched& watched) {
    if (!watched.draft.empty()) {
        std::error_code error;
        fs::remove(watched.draft, error);
        watched.draft.clear();
    }
}

bool Recovery::start() {
    if (!own_.empty()) {
        return true;
    }

    std::error_code error;
    fs::create_directories(folder_, error);
    auto own = folder_ / toPath(QUuid::createUuid().toString(QUuid::WithoutBraces));
    // The lock comes first, or another run might take the folder for an old one.
    auto lock = lockOf(own);

    if (!lock->tryLock(0) || !fs::create_directory(own, error)) {
        return false;
    }

    // What someone has not saved is nobody else's business.
    fs::permissions(own, fs::perms::owner_all, error);
    lock_ = std::move(lock);
    own_ = std::move(own);
    return true;
}

base::Path Recovery::newName() {
    auto name = own_ / std::to_string(++names_);
    name += extension;
    return name;
}

void Recovery::write() {
    delay_.stop();

    if (finished_) {
        return;
    }

    if (isRunning()) {
        // A slow disk or a very large document.
        delay_.start();
        return;
    }

    std::vector<std::pair<base::Path, app::TextFile>> work;

    for (auto& each : watched_) {
        if (!each.changed) {
            continue;
        }

        each.changed = false;

        if (!each.page->isModified()) {
            removeDraft(each);
        }
        else if (start()) {
            if (each.draft.empty()) {
                each.draft = newName();
            }

            work.emplace_back(each.draft, each.page->snapshot());
        }
        else if (!reported_) {
            reported_ = true;
            emit failed(tr("Cannot write to %1").arg(toQt(folder_)));
        }
    }

    if (work.empty()) {
        return;
    }

    watcher_.setFuture(inBackground([work = std::move(work)]() -> std::optional<base::Error> {
        std::optional<base::Error> problem;

        for (const auto& [draft, file] : work) {
            try {
                if (auto error = app::writeDraft(draft, file)) {
                    problem = std::move(error);
                }
            }
            catch (const std::exception& error) {
                problem = base::Error{error.what()};
            }
        }

        return problem;
    }));
}

void Recovery::whenWritten() {
    std::error_code error;

    for (const auto& each : std::exchange(doomed_, {})) {
        if (!each.empty()) {
            fs::remove(each, error);
        }
    }

    const auto problem = watcher_.result();

    if (problem && !reported_) {
        emit failed(toQt(std::string_view(problem->message)));
    }

    // Once is enough for the same trouble.
    reported_ = problem.has_value();
}

void Recovery::finish() {
    finished_ = true;
    delay_.stop();
    watcher_.waitForFinished();

    if (!own_.empty()) {
        std::error_code error;
        fs::remove_all(own_, error);
        own_.clear();
        lock_.reset();
    }
}

std::vector<Recovery::Leftover> Recovery::leftovers() const {
    std::vector<Leftover> result;
    std::error_code error;

    for (fs::directory_iterator each(folder_, error), end; !error && (each != end); each.increment(error)) {
        std::error_code unknown;

        if (!each->is_directory(unknown) || (each->path() == own_)) {
            continue;
        }

        Leftover leftover{each->path(), {}, lockOf(each->path())};

        // Otherwise that run is still going, or another one is asking already.
        if (!leftover.lock->tryLock(0)) {
            continue;
        }

        for (fs::directory_iterator file(each->path(), unknown); !unknown && (file != end); file.increment(unknown)) {
            if (file->path().extension() == extension) {
                leftover.drafts.push_back(file->path());
            }
        }

        if (unknown) {
            continue;
        }

        std::ranges::sort(leftover.drafts);

        if (leftover.drafts.empty()) {
            remove(leftover);
        }
        else {
            result.push_back(std::move(leftover));
        }
    }

    return result;
}

void Recovery::adopt(DocumentPage& page, const base::Path& draft) {
    const auto found = std::ranges::find(watched_, &page, &Watched::page);

    if ((found == watched_.end()) || !page.isModified() || !start()) {
        return;
    }

    const auto name = newName();
    std::error_code error;
    fs::rename(draft, name, error);

    if (!error) {
        found->draft = name;
    }
}

void Recovery::remove(const Leftover& leftover) {
    std::error_code error;
    fs::remove_all(leftover.folder, error);
}
} // namespace qxe::gui
