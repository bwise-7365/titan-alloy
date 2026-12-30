#include <qxe/gui/FindBar.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <QAction>
#include <QGridLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QLineEdit>
#include <QToolButton>
#include <algorithm>

namespace qxe::gui {
namespace {
// Longer selections, or ones with several lines, are not what to look for.
constexpr std::size_t longestSeed = 200;

QToolButton* button(QWidget* parent, QAction* action) {
    auto* made = new QToolButton(parent);
    made->setDefaultAction(action);
    made->setAutoRaise(true);
    return made;
}
}

FindBar::FindBar(QWidget* parent)
    : QWidget(parent), input_(new QLineEdit(this)), replaceRow_(new QWidget(this)),
      replacement_(new QLineEdit(replaceRow_)), status_(new QLabel(this)),
      matchCase_(addOption(tr("Aa"), tr("Match case"))), wholeWords_(addOption(tr("Word"), tr("Whole words only"))),
      regex_(addOption(tr(".*"), tr("Regular expression, in Perl syntax\n\\R is any line break, and (?s) lets \".\" "
                                    "match one.\nThe new text can use $1, ${name}, \\n and \\t."))) {
    input_->setPlaceholderText(tr("Find"));
    input_->setClearButtonEnabled(true);
    replacement_->setPlaceholderText(tr("Replace with"));
    status_->setTextFormat(Qt::PlainText);
    // A long message must not widen the window.
    status_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);

    auto action = [this](const QString& text, const QString& explanation, void (FindBar::*command)()) {
        auto* made = new QAction(text, this);
        made->setToolTip(explanation);
        connect(made, &QAction::triggered, this, command);
        return made;
    };

    auto* find = new QHBoxLayout;
    find->addWidget(input_, 3);
    find->addWidget(button(this, matchCase_));
    find->addWidget(button(this, wholeWords_));
    find->addWidget(button(this, regex_));
    find->addWidget(button(this, action(QStringLiteral("\u2191"), tr("Previous (Shift+F3)"), &FindBar::previous)));
    find->addWidget(button(this, action(QStringLiteral("\u2193"), tr("Next (F3)"), &FindBar::next)));
    find->addWidget(status_, 2);
    find->addWidget(button(this, action(QStringLiteral("\u2715"), tr("Close (Escape)"), &FindBar::stop)));

    auto* replacing = new QHBoxLayout(replaceRow_);
    replacing->setContentsMargins(0, 0, 0, 0);
    replacing->addWidget(replacement_, 3);
    replacing->addWidget(button(replaceRow_, action(tr("Replace"), tr("Replace this match"), &FindBar::replace)));
    replacing->addWidget(
        button(replaceRow_, action(tr("Replace All"), tr("Replace every match in this document"), &FindBar::replaceAll)));
    replacing->addStretch(2);

    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(6, 4, 6, 4);
    layout->addLayout(find);
    layout->addWidget(replaceRow_);
    setTabOrder(input_, replacement_);

    input_->installEventFilter(this);
    replacement_->installEventFilter(this);
    connect(input_, &QLineEdit::textChanged, this, &FindBar::compile);

    delay_.setSingleShot(true);
    delay_.setInterval(200);
    connect(&delay_, &QTimer::timeout, this, [this] {
        if (refresh()) {
            showStatus();
        }
    });
    hide();
}

QAction* FindBar::addOption(const QString& text, const QString& explanation) {
    auto* made = new QAction(text, this);
    made->setToolTip(explanation);
    made->setCheckable(true);
    connect(made, &QAction::toggled, this, &FindBar::compile);
    return made;
}

QString FindBar::status() const {
    return status_->text();
}

void FindBar::setEditor(EditorWidget& editor) {
    if (editor_ == &editor) {
        return;
    }

    if (editor_) {
        disconnect(editor_, nullptr, this, nullptr);
        editor_->showMatches({});
    }

    editor_ = &editor;
    stale_ = true;
    anchor_ = editor.selection().from;
    connect(&editor, &EditorWidget::textChanged, this, [this] {
        stale_ = true;

        if (isVisible()) {
            delay_.start();
        }
    });
    connect(&editor, &EditorWidget::cursorMoved, this, [this] {
        if (isVisible() && !stale_) {
            showStatus();
        }
    });

    if (isVisible() && refresh()) {
        showStatus();
    }
}

void FindBar::start(bool replacing) {
    const auto selection = editor_->selection();
    anchor_ = selection.from;
    replaceRow_->setVisible(replacing);
    show();

    if ((selection.to > selection.from) && (selection.to - selection.from <= longestSeed)) {
        const auto chosen = editor_->text().substr(selection.from, selection.to - selection.from);

        // Going on with the same search should not turn the pattern into one
        // of the things that it found.
        if ((chosen.find_first_of("\r\n") == chosen.npos) && !(refresh() && selected())) {
            input_->setText(toQt(std::string_view(regex_->isChecked() ? text::Search::quote(chosen) : chosen)));
        }
    }

    if (refresh()) {
        showStatus();
    }

    highlight();
    input_->setFocus();
    input_->selectAll();
}

void FindBar::stop() {
    hide();
    delay_.stop();
    editor_->showMatches({});
    editor_->setFocus();
}

void FindBar::compile() {
    search_.reset();
    matches_.clear();
    stale_ = true;
    editor_->showMatches({});
    const auto pattern = input_->text().toStdString();

    if (pattern.empty()) {
        report({});
        return;
    }

    auto compiled = text::Search::compile(
        pattern, {matchCase_->isChecked(), wholeWords_->isChecked(), regex_->isChecked()});

    if (!compiled) {
        report(toQt(std::string_view(compiled.error())), true);
        return;
    }

    search_ = std::move(*compiled);

    if (!refresh()) {
        return;
    }

    // Follow what is being typed, always from the same place.
    const auto found = std::ranges::lower_bound(matches_, anchor_, {}, &text::Match::from);

    if (!matches_.empty()) {
        const auto index = (found == matches_.end()) ? 0 : std::size_t(found - matches_.begin());
        const auto& match = matches_[index];
        editor_->select({match.from, match.to});
    }

    showStatus();
}

bool FindBar::refresh() {
    if (!search_) {
        return false;
    }

    if (stale_) {
        delay_.stop();
        auto found = search_->all(editor_->text());
        matches_ = found ? std::move(*found) : std::vector<text::Match>();
        highlight();

        if (!found) {
            report(toQt(std::string_view(found.error())), true);
            return false;
        }

        stale_ = false;
    }

    return true;
}

void FindBar::highlight() {
    if (isVisible()) {
        editor_->showMatches(matches_);
    }
}

std::optional<std::size_t> FindBar::selected() const {
    const auto selection = editor_->selection();
    const auto found = std::ranges::lower_bound(matches_, selection.from, {}, &text::Match::from);

    // An empty match may share its start with the one after it.
    for (auto each = found; (each != matches_.end()) && (each->from == selection.from); ++each) {
        if (each->to == selection.to) {
            return std::size_t(each - matches_.begin());
        }
    }

    return {};
}

void FindBar::go(std::size_t index) {
    const auto match = matches_[index];
    editor_->select({match.from, match.to});
    anchor_ = match.from;
    showStatus();
}

void FindBar::next() {
    if (input_->text().isEmpty()) {
        start(false);
        return;
    }

    if (!refresh() || matches_.empty()) {
        return;
    }

    if (const auto current = selected()) {
        go((*current + 1) % matches_.size());
        return;
    }

    const auto found = std::ranges::lower_bound(matches_, editor_->selection().from, {}, &text::Match::from);
    go((found == matches_.end()) ? 0 : std::size_t(found - matches_.begin()));
}

void FindBar::previous() {
    if (input_->text().isEmpty()) {
        start(false);
        return;
    }

    if (!refresh() || matches_.empty()) {
        return;
    }

    const auto current = selected();
    const auto found = std::ranges::lower_bound(matches_, editor_->selection().from, {}, &text::Match::from);
    const auto index = current ? *current : std::size_t(found - matches_.begin());
    go((index == 0) ? matches_.size() - 1 : index - 1);
}

void FindBar::replace() {
    if (!refresh()) {
        return;
    }

    const auto current = selected();

    if (!current) {
        next();
        return;
    }

    const auto match = matches_[*current];
    const auto result = search_->replace(editor_->text(), replacement_->text().toStdString(), match);

    if (!result) {
        report(toQt(std::string_view(result.error())), true);
        return;
    }

    const auto end = match.from + result->text.size();

    if (!editor_->apply({{match.from, match.to}, result->text, {end, end}})) {
        report(tr("The tags are locked"), true);
        return;
    }

    if (!refresh() || matches_.empty()) {
        showStatus();
        return;
    }

    // Never look inside the new text. An empty match right after it would be
    // the same place again.
    const auto found = std::ranges::find_if(matches_, [&](const text::Match& each) {
        return (match.from == match.to) ? (each.from > end) : (each.from >= end);
    });
    go((found == matches_.end()) ? 0 : std::size_t(found - matches_.begin()));
}

void FindBar::replaceAll() {
    if (!search_) {
        return;
    }

    const auto result = search_->replace(editor_->text(), replacement_->text().toStdString());

    if (!result) {
        report(toQt(std::string_view(result.error())), true);
        return;
    }

    if (result->count > 0) {
        const auto cursor = editor_->cursor();
        const auto& [replaced, text, count] = *result;

        if (!editor_->apply({{replaced.from, replaced.to}, text, {replaced.from, replaced.from}})) {
            report(tr("Some of these are in the tags, which are locked"), true);
            return;
        }

        editor_->goTo(cursor);
        refresh();
        delay_.stop();
    }

    report(tr("%n replaced", nullptr, int(result->count)));
}

void FindBar::showStatus() {
    if (!search_ || stale_) {
        return;
    }

    if (matches_.empty()) {
        report(tr("No matches"));
    }
    else if (const auto current = selected()) {
        report(tr("%1 of %2").arg(*current + 1).arg(matches_.size()));
    }
    else {
        report((matches_.size() == 1) ? tr("1 match") : tr("%1 matches").arg(matches_.size()));
    }
}

void FindBar::report(const QString& text, bool problem) {
    status_->setText(text);
    status_->setToolTip(text);
    status_->setStyleSheet(problem ? QStringLiteral("color: #e04040") : QString());
}

bool FindBar::eventFilter(QObject* watched, QEvent* event) {
    if (event->type() == QEvent::KeyPress) {
        const auto* press = static_cast<QKeyEvent*>(event);
        const bool enter = (press->key() == Qt::Key_Return) || (press->key() == Qt::Key_Enter);

        if (press->key() == Qt::Key_Escape) {
            stop();
            return true;
        }

        if (enter && (watched == replacement_)) {
            replace();
            return true;
        }

        if (enter) {
            (press->modifiers() & Qt::ShiftModifier) ? previous() : next();
            return true;
        }
    }

    return QWidget::eventFilter(watched, event);
}
} // namespace qxe::gui
