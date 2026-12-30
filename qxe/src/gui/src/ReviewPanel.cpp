#include <qxe/gui/ReviewPanel.hpp>
#include <qxe/gui/Background.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/Dialogs.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <qxe/gui/Settings.hpp>
#include <qxe/xml/Prose.hpp>
#include <QComboBox>
#include <QCoreApplication>
#include <QGridLayout>
#include <QHeaderView>
#include <QLabel>
#include <QLineEdit>
#include <QPushButton>
#include <QSignalBlocker>
#include <QTreeWidget>
#include <algorithm>

namespace qxe::gui {
namespace {
// Enough to work through. The rest move up as these are dealt with.
constexpr std::size_t mostRows = 1000;

QString besideProgram(const QString& name) {
    return QCoreApplication::applicationDirPath() + QLatin1Char('/') + name;
}

QString standardRules() {
    return QDir::toNativeSeparators(besideProgram(QStringLiteral("rulesets/Basics.xml")));
}

// Moves the places along with a change in the text, and drops those that it
// touches. False if there was nothing to drop.
bool follow(std::vector<app::Remark>& remarks, std::string_view before, std::string_view after) {
    const auto most = std::min(before.size(), after.size());
    const auto same = std::size_t(std::mismatch(before.begin(), before.begin() + std::ptrdiff_t(most), after.begin()).first -
                                  before.begin());
    std::size_t rest = 0;

    while ((rest < most - same) && (before[before.size() - 1 - rest] == after[after.size() - 1 - rest])) {
        ++rest;
    }

    const auto end = before.size() - rest;
    const auto dropped = std::erase_if(
        remarks, [&](const app::Remark& each) { return (each.place.to >= same) && (each.place.from <= end); });

    for (auto& each : remarks) {
        if (each.place.from > end) {
            each.place.from = each.place.from - before.size() + after.size();
            each.place.to = each.place.to - before.size() + after.size();
        }
    }

    return dropped != 0;
}
}

ReviewPanel::ReviewPanel(Dialogs& dialogs, Settings& settings, QWidget* parent)
    : QWidget(parent), dialogs_(dialogs), settings_(settings), rules_(new QLineEdit(this)),
      dictionary_(new QComboBox(this)), list_(new QTreeWidget(this)), replacement_(new QComboBox(this)),
      replace_(new QPushButton(tr("&Replace"), this)), ignore_(new QPushButton(tr("I&gnore"), this)),
      addWord_(new QPushButton(tr("Add &Word"), this)), status_(new QLabel(this)) {
    auto* browse = new QPushButton(tr("Browse..."), this);
    auto* style = new QPushButton(tr("Check Style"), this);
    auto* spelling = new QPushButton(tr("Check Spelling"), this);
    rules_->setPlaceholderText(tr("Rule file"));
    rules_->setText(settings_.rules().isEmpty() ? standardRules() : settings_.rules());
    listDictionaries();
    replacement_->setEditable(true);
    replacement_->setInsertPolicy(QComboBox::NoInsert);
    replacement_->setMinimumContentsLength(16);
    ignore_->setToolTip(tr("Leaves out everything like this until QXE is closed"));
    addWord_->setToolTip(tr("Accepts this word from now on"));
    status_->setTextFormat(Qt::PlainText);
    status_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    list_->setHeaderLabels({tr("Line"), tr("Found"), tr("Suggestion"), tr("Remark")});
    list_->setRootIsDecorated(false);
    list_->setUniformRowHeights(true);
    list_->setAlternatingRowColors(true);
    list_->header()->resizeSection(0, 70);
    list_->header()->resizeSection(1, 180);
    list_->header()->resizeSection(2, 180);

    auto* layout = new QGridLayout(this);
    layout->setContentsMargins(4, 4, 4, 4);
    layout->addWidget(rules_, 0, 0);
    layout->addWidget(browse, 0, 1);
    layout->addWidget(style, 0, 2);
    layout->addWidget(dictionary_, 0, 3);
    layout->addWidget(spelling, 0, 4);
    // In one row, so that the panel can be low.
    auto* actions = new QHBoxLayout;
    actions->addWidget(status_, 1);
    actions->addWidget(replacement_);
    actions->addWidget(replace_);
    actions->addWidget(ignore_);
    actions->addWidget(addWord_);
    layout->addLayout(actions, 1, 0, 1, 5);
    layout->addWidget(list_, 2, 0, 1, 5);
    layout->setColumnStretch(0, 1);

    connect(browse, &QPushButton::clicked, this, [this] {
        if (const auto path = dialogs_.rules(this, toPath(rules_->text())); !path.empty()) {
            rules_->setText(toQt(path));
        }
    });
    connect(style, &QPushButton::clicked, this, &ReviewPanel::checkStyle);
    connect(rules_, &QLineEdit::returnPressed, this, &ReviewPanel::checkStyle);
    connect(spelling, &QPushButton::clicked, this, &ReviewPanel::checkSpelling);
    connect(replace_, &QPushButton::clicked, this, &ReviewPanel::replace);
    connect(replacement_->lineEdit(), &QLineEdit::returnPressed, this, &ReviewPanel::replace);
    connect(replacement_, &QComboBox::editTextChanged, this,
            [this](const QString& text) { replace_->setEnabled((row() >= 0) && !text.isEmpty()); });
    connect(ignore_, &QPushButton::clicked, this, &ReviewPanel::ignore);
    connect(addWord_, &QPushButton::clicked, this, &ReviewPanel::addWord);
    connect(list_, &QTreeWidget::currentItemChanged, this, [this] { showRemark(row()); });
    connect(list_, &QTreeWidget::itemClicked, this, [this] { showRemark(row()); });
    connect(list_, &QTreeWidget::itemActivated, this, [this] {
        if (page_) {
            page_->setFocus();
        }
    });
    connect(&watcher_, &QFutureWatcherBase::finished, this, &ReviewPanel::showResult);
    showRemark(-1);
}

ReviewPanel::~ReviewPanel() {
    stop_.request_stop();
}

void ReviewPanel::listDictionaries() {
    std::vector<base::Path> folders{toPath(settings_.folder() + QStringLiteral("/dictionaries")),
                                    toPath(besideProgram(QStringLiteral("dictionaries")))};
#ifndef _WIN32
    folders.emplace_back("/usr/share/hunspell");
#endif

    for (const auto& [name, path] : app::dictionariesIn(folders)) {
        dictionary_->addItem(toQt(std::string_view(name)), toQt(path));
    }

    const auto last = settings_.dictionary();
    const int index = dictionary_->findText(last.isEmpty() ? QStringLiteral("en_US") : last);
    dictionary_->setCurrentIndex(std::max(index, dictionary_->count() > 0 ? 0 : -1));
}

QString ReviewPanel::status() const {
    return status_->text();
}

int ReviewPanel::row() const {
    return list_->indexOfTopLevelItem(list_->currentItem());
}

void ReviewPanel::setPage(DocumentPage& page) {
    if (page_ == &page) {
        return;
    }

    if (page_) {
        disconnect(&page_->editor(), nullptr, this, nullptr);
        page_->editor().showRemarks({});
    }

    page_ = &page;
    connect(&page.editor(), &EditorWidget::textChanged, this, &ReviewPanel::whenTextChanged);
    clear();
    status_->clear();
}

void ReviewPanel::clear() {
    stop_.request_stop();
    watcher_.setFuture({});
    remarks_.clear();
    problems_.clear();
    spelling_.reset();
    refresh(-1);
    showRemark(-1);
}

template <typename Work>
void ReviewPanel::start(Work work) {
    clear();
    stop_ = {};
    status_->setText(tr("Checking..."));
    watcher_.setFuture(inBackground([work = std::move(work), text = page_->editor().text(), stop = stop_.get_token()]() mutable {
        Outcome outcome;

        try {
            outcome = work(text, stop);
        }
        catch (const std::exception& error) {
            outcome.review.problems.emplace_back(error.what());
        }

        outcome.text = text;
        return outcome;
    }));
}

void ReviewPanel::checkStyle() {
    const auto name = rules_->text().trimmed();

    if (!page_ || name.isEmpty()) {
        return;
    }

    // The standard one moves with the program.
    settings_.setRules((name == standardRules()) ? QString() : name);
    start([path = toPath(name)](const std::string& text, const std::stop_token& stop) {
        const auto rules = app::StyleRules::load(path);
        return rules ? Outcome{rules->check(text, stop), {}, {}} : Outcome{{{}, {rules.error()}}, {}, {}};
    });
}

void ReviewPanel::checkSpelling() {
    if (!page_) {
        return;
    }

    if (dictionary_->currentIndex() < 0) {
        clear();
        status_->setText(tr("There is no dictionary. Put a .dic and .aff file into %1")
                             .arg(QDir::toNativeSeparators(settings_.folder() + QStringLiteral("/dictionaries"))));
        return;
    }

    const auto name = dictionary_->currentData().toString();
    settings_.setDictionary(dictionary_->currentText());

    if (name != loadedName_) {
        loaded_.reset();
        loadedName_ = name;
    }

    start([path = toPath(name), spelling = loaded_, words = settings_.words()](const std::string& text,
                                                                              const std::stop_token& stop) mutable {
        if (!spelling) {
            auto loaded = app::Spelling::load(path);

            if (!loaded) {
                return Outcome{{{}, {loaded.error()}}, {}, {}};
            }

            spelling = *loaded;

            for (const auto& word : words) {
                spelling->add(word.toStdString());
            }
        }

        return Outcome{spelling->check(text, stop), {}, spelling};
    });
}

void ReviewPanel::showResult() {
    if ((watcher_.future().resultCount() == 0) || !page_) {
        return;
    }

    auto outcome = watcher_.result();
    remarks_ = std::move(outcome.review.remarks);
    problems_ = std::move(outcome.review.problems);
    text_ = std::move(outcome.text);
    spelling_ = outcome.spelling;

    if (spelling_) {
        loaded_ = spelling_;
    }

    std::erase_if(remarks_,
                  [this](const app::Remark& each) { return ignored_.contains({each.message, each.found}); });
    // The user may have gone on typing.
    whenTextChanged();
    select(0);
}

void ReviewPanel::whenTextChanged() {
    if (remarks_.empty()) {
        return;
    }

    auto now = page_->editor().text();

    if (now == text_) {
        return;
    }

    const auto lines = std::ranges::count(text_, '\n');
    const bool dropped = follow(remarks_, text_, now);
    const bool moved = lines != std::ranges::count(now, '\n');
    text_ = std::move(now);

    if (dropped || moved) {
        refresh(row());
    }
}

void ReviewPanel::refresh(int row) {
    const QSignalBlocker quiet(list_);
    list_->clear();
    QList<QTreeWidgetItem*> items;
    std::vector<xml::Range> places;

    for (const auto& each : remarks_) {
        if (places.size() == mostRows) {
            break;
        }

        items << new QTreeWidgetItem({QString::number(page_->editor().lineAt(each.place.from)),
                                      toQt(std::string_view(each.found)).simplified(),
                                      each.replacement ? toQt(std::string_view(*each.replacement)) : QString(),
                                      toQt(std::string_view(each.message))});
        places.push_back(each.place);
    }

    list_->addTopLevelItems(items);
    list_->setCurrentItem(list_->topLevelItem(std::min(row, int(items.size()) - 1)));

    if (page_) {
        page_->editor().showRemarks(places);
    }

    showStatus();
}

void ReviewPanel::showStatus() {
    QString text = remarks_.empty()                ? tr("Nothing to remark")
                   : (remarks_.size() == 1)        ? tr("1 remark")
                   : (remarks_.size() <= mostRows) ? tr("%1 remarks").arg(remarks_.size())
                                                   : tr("%1 remarks, of which the first %2").arg(remarks_.size()).arg(mostRows);
    QStringList all;

    for (const auto& each : problems_) {
        all << toQt(std::string_view(each));
    }

    if (!all.isEmpty()) {
        text = (remarks_.empty() ? QString() : text + QStringLiteral(". ")) + all.front() +
               (all.size() > 1 ? tr(" (and %1 more)").arg(all.size() - 1) : QString());
    }

    status_->setText(text);
    status_->setToolTip(all.join(QLatin1Char('\n')));
}

void ReviewPanel::select(int row) {
    refresh(row);
    showRemark(this->row());
}

void ReviewPanel::showRemark(int row) {
    const bool any = (row >= 0) && page_;
    replacement_->clear();
    replacement_->setEnabled(any);
    ignore_->setEnabled(any);
    addWord_->setEnabled(any && spelling_);

    if (any) {
        const auto& remark = remarks_[std::size_t(row)];
        page_->editor().select(remark.place);

        if (remark.replacement) {
            replacement_->addItem(toQt(std::string_view(*remark.replacement)));
        }
        else if (spelling_) {
            for (const auto& each : spelling_->suggest(remark.found)) {
                replacement_->addItem(toQt(std::string_view(each)));
            }
        }
    }

    replace_->setEnabled(any && !replacement_->currentText().isEmpty());
}

void ReviewPanel::replace() {
    const int current = row();

    if ((current < 0) || replacement_->currentText().isEmpty()) {
        return;
    }

    const auto remark = remarks_[std::size_t(current)];
    const auto place = remark.place;
    const auto text = xml::escapeText(replacement_->currentText().toStdString());
    remarks_.erase(remarks_.begin() + current);
    // The other places move when the editor reports the change.
    if (!page_->editor().apply({place, text, {place.from, place.from + text.size()}})) {
        remarks_.insert(remarks_.begin() + current, remark);
    }

    select(current);
}

void ReviewPanel::ignore() {
    const int current = row();

    if (current >= 0) {
        const auto [place, found, replacement, message, tentative] = remarks_[std::size_t(current)];
        ignored_.emplace(message, found);
        std::erase_if(remarks_,
                      [&](const app::Remark& each) { return (each.message == message) && (each.found == found); });
        select(current);
    }
}

void ReviewPanel::addWord() {
    const int current = row();

    if ((current >= 0) && spelling_) {
        const auto word = remarks_[std::size_t(current)].found;
        spelling_->add(word);
        settings_.addWord(toQt(std::string_view(word)));
        std::erase_if(remarks_, [&](const app::Remark& each) { return each.found == word; });
        select(current);
    }
}
} // namespace qxe::gui
