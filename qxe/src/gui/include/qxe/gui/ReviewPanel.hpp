#pragma once

#include <qxe/app/Review.hpp>
#include <QFutureWatcher>
#include <QPointer>
#include <QWidget>
#include <set>
#include <stop_token>
#include <utility>

class QComboBox;
class QLabel;
class QLineEdit;
class QPushButton;
class QTreeWidget;

namespace qxe::gui {
class Dialogs;
class DocumentPage;
class Settings;

// Checks the style or spelling of the document in the current tab, and goes
// through the results with the user.
class ReviewPanel final : public QWidget {
    Q_OBJECT

public:
    // Both must outlive the panel.
    ReviewPanel(Dialogs& dialogs, Settings& settings, QWidget* parent = nullptr);
    ~ReviewPanel() override;

    // Forgets the results if it is another page.
    void setPage(DocumentPage& page);
    void checkStyle();
    void checkSpelling();
    [[nodiscard]] bool isRunning() const { return watcher_.isRunning(); }

    // The places follow the text while it is edited. Those that the user
    // changes are dropped.
    [[nodiscard]] const std::vector<app::Remark>& remarks() const { return remarks_; }
    // Selects the place in the text as well.
    void select(int row);
    void replace();
    // Also those like it, now and in later checks, until QXE ends.
    void ignore();
    void addWord();

    [[nodiscard]] QLineEdit& rules() const { return *rules_; }
    [[nodiscard]] QComboBox& dictionary() const { return *dictionary_; }
    // What replace() will put there.
    [[nodiscard]] QComboBox& replacement() const { return *replacement_; }
    [[nodiscard]] QString status() const;

private:
    struct Outcome {
        app::Review review;
        // What was checked.
        std::string text;
        std::shared_ptr<app::Spelling> spelling;
    };

    void listDictionaries();
    template <typename Work>
    void start(Work work);
    void showResult();
    void clear();
    void whenTextChanged();
    // Fills the list again, without moving the cursor in the text.
    void refresh(int row);
    void showRemark(int row);
    void showStatus();
    [[nodiscard]] int row() const;

    Dialogs& dialogs_;
    Settings& settings_;
    QPointer<DocumentPage> page_;
    QLineEdit* rules_;
    QComboBox* dictionary_;
    QTreeWidget* list_;
    QComboBox* replacement_;
    QPushButton* replace_;
    QPushButton* ignore_;
    QPushButton* addWord_;
    QLabel* status_;
    QFutureWatcher<Outcome> watcher_;
    std::stop_source stop_;

    std::vector<app::Remark> remarks_;
    std::vector<std::string> problems_;
    // The text that the places refer to.
    std::string text_;
    // By message and text.
    std::set<std::pair<std::string, std::string>> ignored_;
    // Set if the results are about spelling.
    std::shared_ptr<app::Spelling> spelling_;
    // Kept, as a dictionary takes a while to read.
    std::shared_ptr<app::Spelling> loaded_;
    QString loadedName_;
};
} // namespace qxe::gui
