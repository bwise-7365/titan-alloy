#pragma once

#include <qxe/app/TextFile.hpp>
#include <qxe/base/Diagnostic.hpp>
#include <qxe/gui/Recovery.hpp>
#include <qxe/gui/Settings.hpp>
#include <QMainWindow>
#include <QPointer>
#include <QTimer>
#include <array>

class QAction;
class QDockWidget;
class QLabel;
class QMenu;
class QPagedPaintDevice;
class QTabWidget;
class QTreeView;

namespace qxe::gui {
class Dialogs;
class DocumentPage;
class FindBar;
class InsertPanel;
class OutlinePanel;
class ProblemsModel;
class ReviewPanel;
class XPathPanel;
class XsltPanel;

// What a panel on the right inserts.
enum class Insertion { Element, Sibling, Entity };

class MainWindow final : public QMainWindow {
    Q_OBJECT

public:
    // Both must outlive the window.
    MainWindow(Dialogs& dialogs, Settings& settings, QWidget* parent = nullptr);

    // There is always at least one tab.
    [[nodiscard]] DocumentPage& page() const;
    [[nodiscard]] int pageCount() const;
    [[nodiscard]] const ProblemsModel& problems() const { return *problems_; }

    // Offers the unsaved text of a run that did not end properly.
    void recover();
    [[nodiscard]] Recovery& recovery() { return recovery_; }

    void newDocument();
    // Goes to its tab if the file is open already.
    bool openFile(const base::Path& path);
    // These give false if the user cancels or something fails.
    bool save();
    bool saveAs();
    bool saveAll();
    bool closePage(int index);
    void reload();
    void print();
    void exportPdf();
    void format();
    void addGrammar();
    void convertDtd();
    void changeSettings();
    // Shows where a row of the problems list is.
    void goToProblem(int row);

    [[nodiscard]] XPathPanel& xpath() const { return *xpath_; }
    [[nodiscard]] XsltPanel& xslt() const { return *xslt_; }
    [[nodiscard]] ReviewPanel& review() const { return *review_; }
    [[nodiscard]] OutlinePanel& outline() const { return *outline_; }
    [[nodiscard]] FindBar& findBar() const { return *find_; }

    // False if the name cannot go where the cursor is.
    bool insert(Insertion kind, const QString& name);
    // Shows the panel and puts the keyboard there.
    void startInserting(Insertion kind);
    [[nodiscard]] InsertPanel& panel(Insertion kind) const { return *panels_[std::size_t(kind)]; }

protected:
    void closeEvent(QCloseEvent* event) override;
    void dragEnterEvent(QDragEnterEvent* event) override;
    void dropEvent(QDropEvent* event) override;

private:
    [[nodiscard]] DocumentPage& pageAt(int index) const;
    [[nodiscard]] int indexOf(const base::Path& path) const;
    [[nodiscard]] base::Path nearby() const;
    bool save(DocumentPage& page, base::Path path);
    // Asks about unsaved changes. False means to keep the page.
    bool mayClose(DocumentPage& page);
    void openFiles(const QStringList& names);
    // Says so if there is nothing to print.
    bool hasText();
    void print(QPagedPaintDevice& device, int first, int last);
    void createMenus();
    void createProblems();
    void createPanels();
    // Behind the problems, until someone wants it.
    QDockWidget* addBelow(QWidget* content, const QString& title, const QString& name);
    void goTo(const base::Diagnostic& problem);
    void showTransformed(const app::TextFile& result, const base::Path& stylesheet);
    // Tells the tools which tab is in front.
    void showPage();
    void createStatus();
    void showState();
    void showCheck();
    void showCursor();
    void showSuggestions();
    void showAbout();
    void showRecentFiles();
    void applyPreferences();
    void showTags(TagView view);
    // To every tab.
    void applyTags();
    [[nodiscard]] bool isDark() const;

    Dialogs& dialogs_;
    Settings& settings_;
    Preferences preferences_;
    Recovery recovery_;
    QTabWidget* tabs_;
    FindBar* find_;
    XPathPanel* xpath_;
    XsltPanel* xslt_;
    ReviewPanel* review_;
    OutlinePanel* outline_;
    // The tab with the last result of a transform.
    QPointer<DocumentPage> transformed_;
    ProblemsModel* problems_;
    QTreeView* problemsView_ = nullptr;
    QDockWidget* problemsDock_ = nullptr;
    QMenu* recentMenu_ = nullptr;
    QMenu* viewMenu_ = nullptr;
    QMenu* xmlMenu_ = nullptr;
    QMenu* toolsMenu_ = nullptr;
    QAction* lock_ = nullptr;
    QLabel* locked_ = nullptr;
    QMenu* grammarsMenu_ = nullptr;
    QAction* declared_ = nullptr;
    QAction* reload_ = nullptr;
    std::array<QDockWidget*, 3> docks_{};
    std::array<InsertPanel*, 3> panels_{};
    QTimer suggestDelay_;
    QLabel* summary_ = nullptr;
    QLabel* encoding_ = nullptr;
    QLabel* cursor_ = nullptr;
};
} // namespace qxe::gui
