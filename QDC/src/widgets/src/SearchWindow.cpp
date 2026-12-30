// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "SearchWindow.hpp"
#include "PathText.hpp"
#include <QDialog>
#include <QHBoxLayout>
#include <QLabel>
#include <QLineEdit>
#include <QListWidget>
#include <QPointer>
#include <QPushButton>
#include <QVBoxLayout>

using std::function;

namespace qdc::ui {
using app::IFileTasks;
using domain::Location;

using domain::Path;

namespace {
class SearchWindow final : public QDialog {
public:
    SearchWindow(QWidget* parent, IFileTasks& tasks, Location root, bool hidden,
                 function<void(Path)> open)
        : QDialog(parent), tasks_(tasks), root_(std::move(root)), open_(std::move(open)), hidden_(hidden) {
        setObjectName("recursiveSearch");
        setAttribute(Qt::WA_DeleteOnClose);
        setWindowTitle(tr("Find files"));
        resize(fontMetrics().height() * 49, fontMetrics().height() * 29);

        auto* layout = new QVBoxLayout(this);
        auto* folder = new QLabel(displayPath(root_.path));
        folder->setTextFormat(Qt::PlainText);
        folder->setWordWrap(true);
        layout->addWidget(folder);

        auto* controls = new QHBoxLayout;
        pattern_ = new QLineEdit;
        pattern_->setObjectName("searchPattern");
        pattern_->setPlaceholderText(tr("Filename mask, for example *.txt"));
        controls->addWidget(pattern_, 1);

        auto* start = new QPushButton(tr("Search"));
        start->setObjectName("startSearch");
        controls->addWidget(start);

        auto* stop = new QPushButton(tr("Stop"));
        controls->addWidget(stop);
        layout->addLayout(controls);

        results_ = new QListWidget;
        results_->setObjectName("searchResults");
        layout->addWidget(results_, 1);

        status_ = new QLabel;
        status_->setTextFormat(Qt::PlainText);
        layout->addWidget(status_);

        auto* go = new QPushButton(tr("Go to item"));
        go->setObjectName("goToResult");
        go->setEnabled(false);
        go->setAutoDefault(false);
        layout->addWidget(go);

        connect(pattern_, &QLineEdit::returnPressed, this, &SearchWindow::start);
        connect(start, &QPushButton::clicked, this, &SearchWindow::start);
        connect(stop, &QPushButton::clicked, this, [this] {
            // A reply may already be on its way. Ignore it.
            ++revision_;
            stop_.request_stop();
            status_->setText(tr("Search cancelled."));
        });

        connect(results_, &QListWidget::currentItemChanged, this,
                [go](auto* current) { go->setEnabled(current); });
        connect(results_, &QListWidget::itemActivated, this, [this] { goTo(); });
        connect(go, &QPushButton::clicked, this, &SearchWindow::goTo);
        pattern_->setFocus();
    }

    ~SearchWindow() override { stop_.request_stop(); }

private:
    void start() {
        stop_.request_stop();
        results_->clear();
        matches_.clear();
        status_->setText(tr("Searching…"));
        stop_ = tasks_.submit(app::SearchFiles{root_, pattern_->text().toStdString(), hidden_},
            [guard = QPointer(this), revision = ++revision_](app::FileReply reply) {
                if (!guard || (revision != guard->revision_)) {
                    return;
                }
                if (auto* found = std::get_if<app::SearchResults>(&reply)) {
                    guard->matches_ = std::move(found->matches);
                    for (const auto& path : guard->matches_) {
                        guard->results_->addItem(displayPath(path.lexically_relative(guard->root_.path)));
                    }
                    auto text = QObject::tr("%1 results").arg(guard->matches_.size());
                    if (found->unreadable) {
                        text += QObject::tr(" · %1 unreadable folders").arg(found->unreadable);
                    }
                    if (found->limited) {
                        text += QObject::tr(" · Search limit reached");
                    }
                    guard->status_->setText(text);
                    if (!guard->matches_.empty()) {
                        guard->results_->setCurrentRow(0);
                        guard->results_->setFocus();
                    }
                }
                else if (auto* message = std::get_if<std::string>(&reply)) {
                    guard->status_->setText(QString::fromLocal8Bit(message->c_str()));
                }
            });
    }

    void goTo() {
        const int row = results_->currentRow();
        if ((row >= 0) && (row < static_cast<int>(matches_.size()))) {
            open_(matches_[row]);
            accept();
        }
    }

    IFileTasks& tasks_;
    Location root_;
    function<void(Path)> open_;
    bool hidden_;
    QLineEdit* pattern_{};
    QLabel* status_{};
    QListWidget* results_{};
    std::vector<Path> matches_;
    std::stop_source stop_;
    unsigned revision_ = 0;
};
}

void searchFiles(QWidget* parent, IFileTasks& tasks, const Location& root, bool hidden,
                 function<void(Path)> open) {
    (new SearchWindow(parent, tasks, root, hidden, std::move(open)))->show();
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
