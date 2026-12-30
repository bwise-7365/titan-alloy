#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/Background.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <qxe/xml/Format.hpp>
#include <QVBoxLayout>
#include <algorithm>
#include <exception>
#include <memory>

namespace qxe::gui {
DocumentPage::DocumentPage(QWidget* parent) : QWidget(parent), editor_(new EditorWidget(this)) {
    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->addWidget(editor_);
    setFocusProxy(editor_);

    delay_.setSingleShot(true);
    delay_.setInterval(400);
    connect(&delay_, &QTimer::timeout, this, &DocumentPage::check);
    connect(&watcher_, &QFutureWatcherBase::finished, this, &DocumentPage::showResult);
    connect(editor_, &EditorWidget::modifiedChanged, this, &DocumentPage::stateChanged);
    connect(editor_, &EditorWidget::typed, this, &DocumentPage::whenTyped);
    connect(editor_, &EditorWidget::offerTaken, this, &DocumentPage::whenTaken);
    connect(editor_, &EditorWidget::textChanged, this, [this] {
        delay_.start();
        emit checkChanged();
    });
}

DocumentPage::~DocumentPage() {
    // The check has its own copy of everything, so there is no need to wait.
    stop_.request_stop();
}

QString DocumentPage::name() const {
    return file_.path.empty() ? tr("Untitled") : toQt(file_.path.filename());
}

bool DocumentPage::isModified() const {
    return editor_->isModified();
}

bool DocumentPage::isBlank() const {
    return file_.path.empty() && !isModified() && editor_->text().empty();
}

bool DocumentPage::changedOnDisk() const {
    return !file_.path.empty() && app::changedOnDisk(file_);
}

void DocumentPage::setPreferences(const Preferences& preferences, bool dark) {
    preferences_ = preferences;
    editor_->setPreferences(preferences, dark);
}

void DocumentPage::load(app::TextFile file) {
    file_ = std::move(file);
    editor_->load(file_.text);
    // The editor has its own copy now.
    file_.text = {};
    check();
    emit stateChanged();
}

void DocumentPage::restore(app::TextFile file, const std::string& saved) {
    file_ = std::move(file);
    editor_->load(saved, file_.text);
    file_.text = {};
    check();
    emit stateChanged();
}

std::optional<base::Error> DocumentPage::save(const base::Path& path) {
    const bool moved = path != file_.path;
    app::TextFile saved{path, editor_->text(), file_.encoding, {}};

    if (auto error = app::saveText(saved)) {
        return error;
    }

    file_ = std::move(saved);
    file_.text = {};
    editor_->setSaved();

    if (moved) {
        // Relative references now start from somewhere else.
        check();
    }

    emit stateChanged();
    return {};
}

std::optional<base::Error> DocumentPage::format() {
    const auto before = source();
    const auto formatted = xml::format(before, std::string(std::size_t(preferences_.indent), ' '));

    if (!formatted) {
        return base::Error{formatted.error()};
    }

    if (*formatted != before.bytes) {
        editor_->replaceAll(*formatted);
    }

    return {};
}

void DocumentPage::setCheckOptions(app::CheckOptions options) {
    options_ = std::move(options);
    check();
}

xml::Source DocumentPage::source() const {
    return {editor_->text(), file_.path, true};
}

app::TextFile DocumentPage::snapshot() const {
    return {file_.path, editor_->text(), file_.encoding, file_.time};
}

void DocumentPage::check() {
    delay_.stop();
    stop_.request_stop();
    stop_ = {};

    // From here on the watcher ignores any earlier check.
    watcher_.setFuture(
        inBackground([source = source(), options = options_, guide = guide_, stop = stop_.get_token()] {
            Outcome outcome{{}, guide};

            try {
                // An empty document is a beginning, not a mistake.
                if (!source.bytes.empty() && !stop.stop_requested()) {
                    outcome.diagnostics = app::check(source, options, stop);
                }

                if (!stop.stop_requested()) {
                    outcome.guide = app::guide(source, options, guide, stop);
                }
            }
            catch (const std::exception& error) {
                outcome.diagnostics.push_back({base::Severity::Error, error.what(), {}, {}});
            }

            return outcome;
        }));
    emit checkChanged();
}

xml::Completion DocumentPage::completion() const {
    const auto text = editor_->text();
    const auto position = editor_->selection().to;
    return guide_ ? xml::complete(guide_->grammars, guide_->entities, text, position)
                  : xml::complete({}, {}, text, position);
}

void DocumentPage::complete() {
    const auto [from, choices] = completion();
    std::vector<std::string> labels;
    std::ranges::transform(choices, std::back_inserter(labels), &xml::Choice::label);
    editor_->offer(labels, choices.empty() ? 0 : editor_->selection().to - from);
}

void DocumentPage::whenTyped(char32_t character) {
    if ((character == U'>') || (character == U'/')) {
        if (!preferences_.closeTags) {
            return;
        }

        if (const auto edit = xml::closeTag(editor_->text(), editor_->selection().to)) {
            editor_->apply(*edit);
        }
    }
    else if (!preferences_.complete) {
        return;
    }
    else if ((character == U'<') || (character == U'&') || (character == U'"') || (character == U'\'')) {
        complete();
    }
    else if (character == U' ') {
        // Most spaces are not in a tag. Those need no closer look.
        const auto text = editor_->text();
        // Only what comes before the cursor counts.
        const auto last = text.find_last_of("<>", editor_->selection().to - 1);

        if ((last != text.npos) && (text[last] == '<')) {
            complete();
        }
    }
}

void DocumentPage::whenTaken(const std::string& label) {
    // The word may have grown since the list was made.
    const auto [from, choices] = completion();
    const auto choice = std::ranges::find(choices, label, &xml::Choice::label);

    if (choice == choices.end()) {
        return;
    }

    const auto caret = from + choice->caret;
    editor_->apply({{from, editor_->selection().to}, choice->text, {caret, caret}});

    if (choice->caret < choice->text.size()) {
        // Between quotes. There may be a list of values. Wait until the editor
        // has finished with this one, or it would take the new one for it.
        QMetaObject::invokeMethod(this, &DocumentPage::complete, Qt::QueuedConnection);
    }
}

void DocumentPage::checkAfresh() {
    guide_.reset();
    check();
}

bool DocumentPage::isChecking() const {
    return delay_.isActive() || watcher_.isRunning();
}

void DocumentPage::showResult() {
    // If the text has changed since, its own check is on the way, and the
    // lines in this one may be wrong.
    if (delay_.isActive()) {
        return;
    }

    auto outcome = watcher_.result();
    diagnostics_ = std::move(outcome.diagnostics);
    guide_ = std::move(outcome.guide);
    base::Diagnostics own;
    std::ranges::copy_if(diagnostics_, std::back_inserter(own), [this](const auto& each) { return isAbout(each); });
    editor_->showProblems(own);
    emit checkChanged();
}

bool DocumentPage::isAbout(const base::Diagnostic& diagnostic) const {
    return diagnostic.file.empty() || (diagnostic.file == "<input>") ||
           (diagnostic.file == base::toUtf8(file_.path));
}

QString DocumentPage::summary() const {
    if (isChecking()) {
        return tr("Checking...");
    }

    if (!diagnostics_.empty()) {
        return (diagnostics_.size() == 1) ? tr("1 problem") : tr("%1 problems").arg(diagnostics_.size());
    }

    return (options_.declared || !options_.grammars.empty()) ? tr("Valid") : tr("Well-formed");
}
} // namespace qxe::gui
