#include <qxe/gui/MainWindow.hpp>
#include <qxe/app/About.hpp>
#include <qxe/app/Draft.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/Dialogs.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <qxe/gui/FindBar.hpp>
#include <qxe/gui/InsertPanel.hpp>
#include <qxe/gui/OutlinePanel.hpp>
#include <qxe/gui/ProblemsModel.hpp>
#include <qxe/gui/ReviewPanel.hpp>
#include <qxe/gui/XPathPanel.hpp>
#include <qxe/gui/XsltPanel.hpp>
#include <qxe/xml/DtdToSchema.hpp>
#include <qxe/xml/Insert.hpp>
#include <Qsci/qsciglobal.h>
#include <QActionGroup>
#include <QCloseEvent>
#include <QDockWidget>
#include <QGuiApplication>
#include <QHeaderView>
#include <QLabel>
#include <QLineEdit>
#include <QMenuBar>
#include <QMessageBox>
#include <QMimeData>
#include <QPdfWriter>
#include <QStatusBar>
#include <QStyleHints>
#include <QTabWidget>
#include <QTreeView>
#include <QUrl>
#include <QVBoxLayout>
#include <algorithm>

namespace qxe::gui {
namespace {
// Unlike the path alone, this ignores case and links where the system does.
bool sameFile(const base::Path& a, const base::Path& b) {
    std::error_code error;
    return !a.empty() && !b.empty() && ((a == b) || std::filesystem::equivalent(a, b, error));
}

QString tabText(const QString& name) {
    // Otherwise "&" would underline the next letter.
    return QString(name).replace(QLatin1Char('&'), QStringLiteral("&&"));
}
}

MainWindow::MainWindow(Dialogs& dialogs, Settings& settings, QWidget* parent)
    : QMainWindow(parent), dialogs_(dialogs), settings_(settings), preferences_(settings.preferences()),
      recovery_(toPath(settings.folder()) / "recovery"),
      tabs_(new QTabWidget(this)), find_(new FindBar(this)),
      xpath_(new XPathPanel(this)), xslt_(new XsltPanel(dialogs, this)),
      review_(new ReviewPanel(dialogs, settings, this)), outline_(new OutlinePanel(this)),
      problems_(new ProblemsModel(this)) {
    tabs_->setDocumentMode(true);
    tabs_->setTabsClosable(true);
    tabs_->setMovable(true);
    auto* center = new QWidget(this);
    auto* layout = new QVBoxLayout(center);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(0);
    layout->addWidget(tabs_, 1);
    layout->addWidget(find_);
    setCentralWidget(center);
    setAcceptDrops(true);
    resize(1200, 760);

    createMenus();
    createProblems();
    createPanels();
    createStatus();
    newDocument();
    showPage();
    applyPreferences();
    // After a system-wide change between light and dark.
    connect(QGuiApplication::styleHints(), &QStyleHints::colorSchemeChanged, this, [this] {
        for (int i = 0; i < tabs_->count(); ++i) {
            pageAt(i).setPreferences(preferences_, isDark());
        }
    });
    // These do nothing the first time, when there is nothing to restore.
    restoreGeometry(settings_.geometry());
    restoreState(settings_.layout());

    connect(&recovery_, &Recovery::failed, this, [this](const QString& reason) {
        statusBar()->showMessage(tr("Unsaved text is not protected against a crash. %1").arg(reason), 15000);
    });

    connect(tabs_, &QTabWidget::tabCloseRequested, this, &MainWindow::closePage);
    connect(tabs_, &QTabWidget::currentChanged, this, [this](int index) {
        if (index >= 0) {
            showState();
            showCheck();
            showCursor();
            showPage();
            suggestDelay_.start();
            page().setFocus();
        }
    });
}

DocumentPage& MainWindow::page() const {
    return pageAt(tabs_->currentIndex());
}

DocumentPage& MainWindow::pageAt(int index) const {
    return *static_cast<DocumentPage*>(tabs_->widget(index));
}

int MainWindow::pageCount() const {
    return tabs_->count();
}

int MainWindow::indexOf(const base::Path& path) const {
    for (int i = 0; i < tabs_->count(); ++i) {
        if (sameFile(pageAt(i).path(), path)) {
            return i;
        }
    }

    return -1;
}

base::Path MainWindow::nearby() const {
    return page().path().parent_path();
}

void MainWindow::createMenus() {
    // Each acts on whatever tab is in front when it is chosen.
    auto edit = [this](void (EditorWidget::*command)()) { return [this, command] { (page().editor().*command)(); }; };

    auto* file = menuBar()->addMenu(tr("&File"));
    file->addAction(tr("&New"), QKeySequence::New, this, &MainWindow::newDocument);
    file->addAction(tr("&Open..."), QKeySequence::Open, this, [this] {
        for (const auto& path : dialogs_.filesToOpen(this, nearby())) {
            openFile(path);
        }
    });
    recentMenu_ = file->addMenu(tr("Open Re&cent"));
    connect(recentMenu_, &QMenu::aboutToShow, this, &MainWindow::showRecentFiles);
    file->addSeparator();
    file->addAction(tr("&Save"), QKeySequence::Save, this, [this] { save(); });
    file->addAction(tr("Save &As..."), QKeySequence(Qt::CTRL | Qt::SHIFT | Qt::Key_S), this, [this] { saveAs(); });
    file->addAction(tr("Save A&ll"), this, [this] { saveAll(); });
    reload_ = file->addAction(tr("&Reload from Disk"), this, &MainWindow::reload);
    file->addSeparator();
    file->addAction(tr("&Print..."), QKeySequence::Print, this, [this] { print(); });
    file->addAction(tr("&Export as PDF..."), this, &MainWindow::exportPdf);
    file->addSeparator();
    file->addAction(tr("&Close Tab"), QKeySequence(Qt::CTRL | Qt::Key_W), this,
                    [this] { closePage(tabs_->currentIndex()); });
    file->addAction(tr("E&xit"), QKeySequence::Quit, this, &QWidget::close);

    auto* editMenu = menuBar()->addMenu(tr("&Edit"));
    editMenu->addAction(tr("&Undo"), QKeySequence::Undo, this, edit(&EditorWidget::undo));
    editMenu->addAction(tr("&Redo"), QKeySequence::Redo, this, edit(&EditorWidget::redo));
    editMenu->addSeparator();
    editMenu->addAction(tr("Cu&t"), QKeySequence::Cut, this, edit(&EditorWidget::cut));
    editMenu->addAction(tr("&Copy"), QKeySequence::Copy, this, edit(&EditorWidget::copy));
    editMenu->addAction(tr("&Paste"), QKeySequence::Paste, this, edit(&EditorWidget::paste));
    editMenu->addAction(tr("Select &All"), QKeySequence::SelectAll, this, edit(&EditorWidget::selectAll));
    editMenu->addSeparator();
    editMenu->addAction(tr("&Find..."), QKeySequence::Find, this, [this] { find_->start(false); });
    editMenu->addAction(tr("Find &Next"), QKeySequence(Qt::Key_F3), this, [this] { find_->next(); });
    editMenu->addAction(tr("Find Pre&vious"), QKeySequence(Qt::SHIFT | Qt::Key_F3), this, [this] { find_->previous(); });
    // The second key is the one in XML Copy Editor.
    editMenu->addAction(tr("R&eplace..."), this, [this] { find_->start(true); })
        ->setShortcuts({QKeySequence(Qt::CTRL | Qt::Key_H), QKeySequence(Qt::CTRL | Qt::Key_R)});

    editMenu->addSeparator();
    editMenu->addAction(tr("&Settings..."), QKeySequence(Qt::CTRL | Qt::Key_Comma), this, &MainWindow::changeSettings);

    viewMenu_ = menuBar()->addMenu(tr("&View"));
    viewMenu_->addAction(tr("&Fold All"), this, edit(&EditorWidget::foldAll));
    viewMenu_->addAction(tr("&Unfold All"), this, edit(&EditorWidget::unfoldAll));
    viewMenu_->addSeparator();
    viewMenu_->addAction(tr("Zoom &In"), QKeySequence::ZoomIn, this, edit(&EditorWidget::zoomIn));
    viewMenu_->addAction(tr("Zoom &Out"), QKeySequence::ZoomOut, this, edit(&EditorWidget::zoomOut));
    viewMenu_->addAction(tr("&Normal Size"), QKeySequence(Qt::CTRL | Qt::Key_0), this, edit(&EditorWidget::resetZoom));
    viewMenu_->addSeparator();

    // The same keys as in XML Copy Editor.
    auto* views = new QActionGroup(this);
    auto addView = [this, views](const QString& text, const QKeySequence& key, TagView view) {
        auto* action = viewMenu_->addAction(text, key, this, [this, view] { showTags(view); });
        action->setCheckable(true);
        action->setChecked(settings_.tagView() == view);
        views->addAction(action);
    };
    addView(tr("Show &Tags and Attributes"), QKeySequence(Qt::CTRL | Qt::Key_T), TagView::Everything);
    addView(tr("Hide &Attributes Only"), QKeySequence(Qt::CTRL | Qt::SHIFT | Qt::Key_A), TagView::NoAttributes);
    addView(tr("&Hide Tags and Attributes"), QKeySequence(Qt::CTRL | Qt::SHIFT | Qt::Key_T), TagView::NoTags);
    viewMenu_->addSeparator();

    auto* insertMenu = menuBar()->addMenu(tr("&Insert"));
    insertMenu->addAction(tr("&Element..."), QKeySequence(Qt::CTRL | Qt::Key_I), this,
                          [this] { startInserting(Insertion::Element); });
    insertMenu->addAction(tr("&Sibling..."), QKeySequence(Qt::CTRL | Qt::SHIFT | Qt::Key_I), this,
                          [this] { startInserting(Insertion::Sibling); });
    insertMenu->addAction(tr("E&ntity..."), QKeySequence(Qt::CTRL | Qt::Key_E), this,
                          [this] { startInserting(Insertion::Entity); });

    insertMenu->addSeparator();
    insertMenu->addAction(tr("&Complete"), QKeySequence(Qt::CTRL | Qt::Key_Space), this, [this] { page().complete(); });

    xmlMenu_ = menuBar()->addMenu(tr("&XML"));
    xmlMenu_->addAction(tr("&Format Document"), QKeySequence(Qt::CTRL | Qt::SHIFT | Qt::Key_F), this, &MainWindow::format);
    lock_ = xmlMenu_->addAction(tr("&Lock Tags"), QKeySequence(Qt::CTRL | Qt::Key_L), this, [this](bool on) {
        settings_.setTagsLocked(on);
        applyTags();
    });
    lock_->setCheckable(true);
    xmlMenu_->addSeparator();
    xmlMenu_->addAction(tr("&Check Now"), QKeySequence(Qt::Key_F5), this, [this] { page().checkAfresh(); });
    xmlMenu_->addAction(tr("&Validate Against..."), this, &MainWindow::addGrammar);
    declared_ = xmlMenu_->addAction(tr("Validate as &Declared in the Document"));
    declared_->setCheckable(true);
    declared_->setToolTip(tr("Reads the DTD or schema file that the document names"));
    connect(declared_, &QAction::triggered, this, [this](bool on) {
        auto options = page().checkOptions();
        options.declared = on;
        page().setCheckOptions(std::move(options));
    });
    grammarsMenu_ = xmlMenu_->addMenu(tr("&Stop Validating Against"));

    xmlMenu_->addAction(tr("Convert &DTD to Schema..."), this, &MainWindow::convertDtd);

    toolsMenu_ = menuBar()->addMenu(tr("&Tools"));

    auto* help = menuBar()->addMenu(tr("&Help"));
    help->addAction(tr("&About QXE"), this, &MainWindow::showAbout);
}

void MainWindow::createProblems() {
    problemsView_ = new QTreeView(this);
    problemsView_->setModel(problems_);
    problemsView_->setRootIsDecorated(false);
    problemsView_->setUniformRowHeights(true);
    problemsView_->setAlternatingRowColors(true);
    auto* header = problemsView_->header();
    header->setStretchLastSection(false);
    header->setSectionResizeMode(ProblemsModel::Message, QHeaderView::Stretch);
    header->resizeSection(ProblemsModel::Line, 70);
    header->resizeSection(ProblemsModel::File, 180);
    problemsDock_ = addBelow(problemsView_, tr("Problems"), QStringLiteral("problems"));
    auto* xpath = addBelow(xpath_, tr("XPath"), QStringLiteral("xpath"));
    auto* xslt = addBelow(xslt_, tr("XSLT"), QStringLiteral("xslt"));
    auto* review = addBelow(review_, tr("Style and Spelling"), QStringLiteral("review"));
    problemsDock_->raise();
    resizeDocks({problemsDock_}, {180}, Qt::Vertical);

    xmlMenu_->addSeparator();
    xmlMenu_->addAction(tr("Evaluate &XPath..."), QKeySequence(Qt::Key_F9), this, [this, xpath] {
        xpath->show();
        xpath->raise();
        xpath_->startTyping();
    });
    xmlMenu_->addAction(tr("&Transform with XSLT"), QKeySequence(Qt::Key_F8), this, [this, xslt] {
        xslt->show();
        xslt->raise();
        xslt_->run();
    });
    // The same keys as in XML Copy Editor.
    toolsMenu_->addAction(tr("Check &Spelling"), QKeySequence(Qt::Key_F7), this, [this, review] {
        review->show();
        review->raise();
        review_->checkSpelling();
    });
    toolsMenu_->addAction(tr("Check S&tyle"), QKeySequence(Qt::SHIFT | Qt::Key_F7), this, [this, review] {
        review->show();
        review->raise();
        review_->checkStyle();
    });
    connect(xslt_, &XsltPanel::messageChosen, this, &MainWindow::goTo);
    connect(xslt_, &XsltPanel::transformed, this, &MainWindow::showTransformed);

    // Double click and Enter on Windows; a single click where that is the custom.
    connect(problemsView_, &QTreeView::activated, this, [this](const QModelIndex& index) { goToProblem(index.row()); });
}

QDockWidget* MainWindow::addBelow(QWidget* content, const QString& title, const QString& name) {
    auto* dock = new QDockWidget(title, this);
    dock->setObjectName(name);
    dock->setWidget(content);
    addDockWidget(Qt::BottomDockWidgetArea, dock);

    if (problemsDock_) {
        tabifyDockWidget(problemsDock_, dock);
    }

    viewMenu_->addAction(dock->toggleViewAction());
    return dock;
}

void MainWindow::showPage() {
    find_->setEditor(page().editor());
    xpath_->setPage(page());
    xslt_->setPage(page());
    review_->setPage(page());
    outline_->setPage(page());
}

void MainWindow::showTransformed(const app::TextFile& result, const base::Path& stylesheet) {
    // Use the same tab again, unless the user has made something of it.
    if (transformed_ && !transformed_->isModified() && transformed_->path().empty()) {
        tabs_->setCurrentWidget(transformed_);
    }
    else {
        newDocument();
        transformed_ = &page();
    }

    page().load(result);

    if (const int index = indexOf(stylesheet); (index >= 0) && pageAt(index).isModified()) {
        statusBar()->showMessage(tr("%1 has changes that are not saved, so they had no effect")
                                     .arg(pageAt(index).name()), 10000);
    }
}

void MainWindow::createPanels() {
    auto* outline = new QDockWidget(tr("Outline"), this);
    outline->setObjectName(QStringLiteral("outline"));
    outline->setWidget(outline_);
    addDockWidget(Qt::LeftDockWidgetArea, outline);
    viewMenu_->addAction(outline->toggleViewAction());
    setCorner(Qt::BottomLeftCorner, Qt::LeftDockWidgetArea);
    // Beside the problems, not above them.
    setCorner(Qt::BottomRightCorner, Qt::RightDockWidgetArea);
    const std::array titles{tr("Insert Element"), tr("Insert Sibling"), tr("Insert Entity")};
    const std::array names{QStringLiteral("insertElement"), QStringLiteral("insertSibling"),
                           QStringLiteral("insertEntity")};

    for (std::size_t i = 0; i < panels_.size(); ++i) {
        docks_[i] = new QDockWidget(titles[i], this);
        docks_[i]->setObjectName(names[i]);
        panels_[i] = new InsertPanel(docks_[i]);
        docks_[i]->setWidget(panels_[i]);
        addDockWidget(Qt::RightDockWidgetArea, docks_[i]);
        viewMenu_->addAction(docks_[i]->toggleViewAction());
        connect(panels_[i], &InsertPanel::chosen, this,
                [this, i](const QString& name) { insert(static_cast<Insertion>(i), name); });
        connect(panels_[i], &InsertPanel::dismissed, this, [this] { page().setFocus(); });
        connect(docks_[i], &QDockWidget::visibilityChanged, &suggestDelay_, qOverload<>(&QTimer::start));
    }

    resizeDocks({outline, docks_[0]}, {220, 220}, Qt::Horizontal);
    resizeDocks({docks_[0], docks_[1], docks_[2]}, {280, 220, 220}, Qt::Vertical);

    // Finding the place means reading the text up to the cursor, so wait for
    // it to rest.
    suggestDelay_.setSingleShot(true);
    suggestDelay_.setInterval(100);
    connect(&suggestDelay_, &QTimer::timeout, this, &MainWindow::showSuggestions);
}

void MainWindow::createStatus() {
    summary_ = new QLabel(this);
    locked_ = new QLabel(tr("Tags locked"), this);
    encoding_ = new QLabel(this);
    cursor_ = new QLabel(this);
    statusBar()->addWidget(summary_, 1);
    statusBar()->addPermanentWidget(locked_);
    statusBar()->addPermanentWidget(encoding_);
    statusBar()->addPermanentWidget(cursor_);
}

void MainWindow::newDocument() {
    auto* created = new DocumentPage(tabs_);
    created->setPreferences(preferences_, isDark());
    recovery_.watch(*created);
    auto whenCurrent = [this, created](void (MainWindow::*show)()) {
        return [this, created, show] {
            if (tabs_->currentWidget() == created) {
                (this->*show)();
            }
        };
    };
    connect(created, &DocumentPage::stateChanged, this, [this, created] {
        const int index = tabs_->indexOf(created);
        tabs_->setTabText(index, tabText(created->name()) + (created->isModified() ? QStringLiteral(" *") : QString()));
        tabs_->setTabToolTip(index, toQt(created->path()));
    });
    connect(created, &DocumentPage::stateChanged, this, whenCurrent(&MainWindow::showState));
    connect(created, &DocumentPage::checkChanged, this, whenCurrent(&MainWindow::showCheck));
    connect(&created->editor(), &EditorWidget::cursorMoved, this, whenCurrent(&MainWindow::showCursor));
    connect(&created->editor(), &EditorWidget::filesDropped, this, &MainWindow::openFiles);
    connect(&created->editor(), &EditorWidget::refused, this, [this] {
        statusBar()->showMessage(lock_->isEnabled() ? tr("The tags are locked. XML > Lock Tags unlocks them.")
                                                    : tr("Hidden tags are locked. Ctrl+T shows them."),
                                 5000);
    });

    tabs_->setCurrentIndex(tabs_->addTab(created, created->name()));
    applyTags();
    created->check();
    showState();
    showCursor();
    created->setFocus();
}

void MainWindow::recover() {
    struct Found {
        base::Path draft;
        base::Result<app::TextFile> file;
        std::string saved;
    };

    const auto leftovers = recovery_.leftovers();
    std::vector<Found> found;
    QStringList names;

    for (const auto& leftover : leftovers) {
        for (const auto& draft : leftover.drafts) {
            auto file = app::readDraft(draft);
            std::string saved;

            if (file) {
                if (auto original = app::openText(file->path)) {
                    saved = std::move(original->text);
                }

                if (file->text == saved) {
                    // Saved just before the end.
                    continue;
                }
            }

            names << (!file ? toQt(draft) : file->path.empty() ? tr("Untitled") : toQt(file->path));
            found.push_back({draft, std::move(file), std::move(saved)});
        }
    }

    const auto answer = found.empty() ? Dialogs::Unfinished::Discard : dialogs_.unfinished(this, names);

    if (answer == Dialogs::Unfinished::Later) {
        return;
    }

    bool complete = true;

    for (auto& each : (answer == Dialogs::Unfinished::Restore) ? found : std::vector<Found>()) {
        if (!each.file) {
            dialogs_.error(this, toQt(std::string_view(each.file.error())));
            complete = false;
            continue;
        }

        if (!page().isBlank()) {
            newDocument();
        }

        if (indexOf(each.file->path) >= 0) {
            // Two runs had changes to the same file. It can have only one tab.
            each.file->path.clear();
            each.saved.clear();
        }

        page().restore(std::move(*each.file), each.saved);
        recovery_.adopt(page(), each.draft);
    }

    if (complete) {
        std::ranges::for_each(leftovers, &Recovery::remove);
    }
}

bool MainWindow::openFile(const base::Path& name) {
    std::error_code error;
    const auto full = std::filesystem::absolute(name, error);
    const auto path = error ? name : full.lexically_normal();

    if (const int index = indexOf(path); index >= 0) {
        tabs_->setCurrentIndex(index);
        return true;
    }

    auto file = app::openText(path);
    std::optional<app::TextFile> opened;

    if (file) {
        opened = std::move(*file);
    }
    else {
        const auto problem = toQt(std::string_view(file.error()));
        opened = app::openMislabelled(path);

        if (!opened) {
            dialogs_.error(this, problem);
            return false;
        }

        if (!dialogs_.confirm(this,
                              problem + tr("\n\nOpen it as windows-1252 instead? Saving it will then convert it to "
                                           "the encoding that it declares, or UTF-8."),
                              tr("Open as windows-1252"))) {
            return false;
        }
    }

    if (!page().isBlank()) {
        newDocument();
    }

    page().load(std::move(*opened));
    settings_.addRecentFile(toQt(path));
    return true;
}

void MainWindow::openFiles(const QStringList& names) {
    for (const auto& name : names) {
        openFile(toPath(name));
    }
}

bool MainWindow::save() {
    return save(page(), page().path());
}

bool MainWindow::saveAs() {
    return save(page(), {});
}

bool MainWindow::save(DocumentPage& target, base::Path path) {
    if (path.empty()) {
        path = dialogs_.fileToSave(this, target.path().empty() ? base::Path("untitled.xml") : target.path());

        if (path.empty()) {
            return false;
        }

        const int other = indexOf(path);

        if ((other >= 0) && (&pageAt(other) != &target)) {
            dialogs_.error(this, tr("%1 is open in another tab. Close that tab first.").arg(toQt(path)));
            return false;
        }
    }
    else if (target.changedOnDisk() &&
             !dialogs_.confirm(this, tr("%1 has been changed or removed by another program. Save this version over it?")
                                         .arg(toQt(path)),
                               tr("Overwrite"))) {
        return false;
    }

    if (const auto error = target.save(path)) {
        dialogs_.error(this, toQt(std::string_view(error->message)));
        return false;
    }

    settings_.addRecentFile(toQt(path));
    return true;
}

bool MainWindow::saveAll() {
    for (int i = 0; i < tabs_->count(); ++i) {
        auto& each = pageAt(i);

        if (each.isModified() && !save(each, each.path())) {
            return false;
        }
    }

    return true;
}

bool MainWindow::mayClose(DocumentPage& target) {
    if (!target.isModified()) {
        return true;
    }

    // Show what the question is about.
    tabs_->setCurrentWidget(&target);

    switch (dialogs_.unsaved(this, target.name())) {
    case Dialogs::Unsaved::Save:
        return save(target, target.path());
    case Dialogs::Unsaved::Discard:
        return true;
    case Dialogs::Unsaved::Cancel:
        break;
    }

    return false;
}

bool MainWindow::closePage(int index) {
    auto& closing = pageAt(index);

    if (!mayClose(closing)) {
        return false;
    }

    if (tabs_->count() == 1) {
        newDocument();
    }

    tabs_->removeTab(tabs_->indexOf(&closing));
    closing.deleteLater();
    return true;
}

void MainWindow::reload() {
    auto& target = page();

    if (target.path().empty() ||
        (target.isModified() &&
         !dialogs_.confirm(this, tr("Lose the unsaved changes to %1?").arg(target.name()), tr("Reload")))) {
        return;
    }

    auto file = app::openText(target.path());

    if (!file) {
        dialogs_.error(this, toQt(std::string_view(file.error())));
        return;
    }

    const auto cursor = target.editor().cursor();
    target.load(std::move(*file));
    target.editor().goTo(cursor);
}

void MainWindow::print() {
    if (hasText()) {
        if (const auto printer = dialogs_.printer(this)) {
            printer->setDocName(page().name());
            // Both are 0 for all pages.
            print(*printer, std::max(printer->fromPage(), 1), printer->toPage());
        }
    }
}

void MainWindow::exportPdf() {
    if (!hasText()) {
        return;
    }

    auto suggested = page().path().empty() ? base::Path("untitled") : page().path();
    const auto target = dialogs_.pdf(this, suggested.replace_extension(".pdf"));

    if (!target.empty()) {
        QPdfWriter pdf(toQt(target));
        pdf.setTitle(page().name());
        pdf.setCreator(QStringLiteral("QXE"));
        pdf.setPageSize(QPageSize(QLocale().measurementSystem() == QLocale::ImperialUSSystem ? QPageSize::Letter
                                                                                             : QPageSize::A4));
        pdf.setPageMargins(QMarginsF(15, 15, 15, 15), QPageLayout::Millimeter);
        print(pdf, 1, 0);
    }
}

bool MainWindow::hasText() {
    const bool some = !page().editor().text().empty();

    if (!some) {
        statusBar()->showMessage(tr("There is nothing to print"), 5000);
    }

    return some;
}

void MainWindow::print(QPagedPaintDevice& device, int first, int last) {
    QGuiApplication::setOverrideCursor(Qt::WaitCursor);
    const bool printed = page().editor().print(device, page().name(), first, last);
    QGuiApplication::restoreOverrideCursor();

    if (!printed) {
        dialogs_.error(this, tr("%1 could not be printed.").arg(page().name()));
    }
}

void MainWindow::format() {
    if (const auto error = page().format()) {
        dialogs_.error(this, tr("The document has to be well-formed first.\n\n") + toQt(std::string_view(error->message)));
    }
}

void MainWindow::addGrammar() {
    const auto path = dialogs_.grammar(this, nearby());

    if (path.empty()) {
        return;
    }

    auto options = page().checkOptions();

    if (std::ranges::find(options.grammars, path) == options.grammars.end()) {
        options.grammars.push_back(path);
    }

    page().setCheckOptions(std::move(options));
}

void MainWindow::convertDtd() {
    const auto& open = page().path();
    const auto dtd = dialogs_.dtd(this, (open.extension() == ".dtd") ? open : nearby());

    if (dtd.empty()) {
        return;
    }

    const auto target = dialogs_.fileToSave(this, base::Path(dtd).replace_extension(".xsd"));

    if (target.empty()) {
        return;
    }

    const auto converted = xml::convertDtd(dtd, base::toUtf8(target.filename()));

    if (converted.files.empty()) {
        dialogs_.error(this, toQt(std::string_view(base::toText(converted.diagnostics.front()))));
        return;
    }

    // The dialog has only asked about the first file.
    QStringList existing;

    for (const auto& each : converted.files) {
        const auto path = target.parent_path() / base::pathFromUtf8(each.name);
        const bool first = &each == &converted.files.front();
        std::error_code error;

        if (indexOf(first ? target : path) >= 0) {
            dialogs_.error(this, tr("%1 is open in another tab. Close that tab first.").arg(toQt(path)));
            return;
        }

        if (!first && std::filesystem::exists(path, error)) {
            existing << toQt(path);
        }
    }

    if (!existing.isEmpty() &&
        !dialogs_.confirm(this, tr("The schema has a file for each namespace. Replace these?\n\n%1")
                                    .arg(existing.join(QLatin1Char('\n'))),
                          tr("Replace"))) {
        return;
    }

    if (const auto error = xml::writeSchemas(converted, target)) {
        dialogs_.error(this, toQt(std::string_view(error->message)));
        return;
    }

    if (openFile(target)) {
        const auto others = converted.files.size() - 1;
        statusBar()->showMessage(
            (converted.diagnostics.empty() ? tr("Converted") : tr("Converted, with remarks at the top of the schema")) +
                (others > 0 ? tr(". Files for other namespaces beside it: %1").arg(others) : QString()),
            10000);
    }
}

void MainWindow::showRecentFiles() {
    recentMenu_->clear();
    const auto names = settings_.recentFiles();

    for (const auto& name : names) {
        recentMenu_->addAction(tabText(name), this, [this, name] { openFile(toPath(name)); });
    }

    recentMenu_->addSeparator();
    recentMenu_->addAction(tr("&Forget These"), this, [this] { settings_.forgetRecentFiles(); })
        ->setEnabled(!names.isEmpty());
}

void MainWindow::changeSettings() {
    if (const auto chosen = dialogs_.preferences(this, preferences_)) {
        preferences_ = *chosen;
        settings_.setPreferences(preferences_);
        applyPreferences();
    }
}

bool MainWindow::isDark() const {
    return (preferences_.theme == Theme::Dark) ||
           ((preferences_.theme == Theme::System) &&
            (QGuiApplication::styleHints()->colorScheme() == Qt::ColorScheme::Dark));
}

void MainWindow::applyPreferences() {
    QGuiApplication::styleHints()->setColorScheme((preferences_.theme == Theme::Dark)    ? Qt::ColorScheme::Dark
                                                  : (preferences_.theme == Theme::Light) ? Qt::ColorScheme::Light
                                                                                         : Qt::ColorScheme::Unknown);

    for (int i = 0; i < tabs_->count(); ++i) {
        pageAt(i).setPreferences(preferences_, isDark());
    }
}

void MainWindow::showTags(TagView view) {
    settings_.setTagView(view);
    applyTags();
}

void MainWindow::applyTags() {
    const auto view = settings_.tagView();
    // Nobody should change what they cannot see.
    const bool hidden = view != TagView::Everything;
    const bool locked = hidden || settings_.tagsLocked();
    lock_->setChecked(locked);
    lock_->setEnabled(!hidden);
    locked_->setVisible(locked);

    for (int i = 0; i < tabs_->count(); ++i) {
        pageAt(i).editor().setTagView(view);
        pageAt(i).editor().setLocked(locked);
    }
}

void MainWindow::startInserting(Insertion kind) {
    auto* dock = docks_[std::size_t(kind)];
    dock->show();
    dock->raise();
    showSuggestions();
    panel(kind).startTyping();
}

bool MainWindow::insert(Insertion kind, const QString& name) {
    auto& editor = page().editor();
    const auto text = editor.text();
    const auto selection = editor.selection();
    const auto tag = name.toStdString();
    std::optional<xml::Edit> edit;

    if (!xml::isName(tag)) {
        statusBar()->showMessage(tr("\"%1\" is not an XML name").arg(name), 5000);
        return false;
    }

    if (kind == Insertion::Entity) {
        edit = xml::insertEntity(text, selection, tag);
    }
    else {
        const bool sibling = kind == Insertion::Sibling;
        const auto context = xml::contextAt(text, selection.from);
        const auto* guide = page().guide();
        const auto grammars = guide ? guide->grammars : std::vector<xml::Vocabulary>();
        const auto suggestions =
            sibling ? xml::suggestSiblings(grammars, context) : xml::suggestChildren(grammars, context);
        const auto known = std::ranges::find(suggestions, tag, &xml::Suggestion::tag);
        const auto element = (known == suggestions.end()) ? xml::plainElement(tag) : *known;
        edit = sibling ? xml::insertSibling(text, selection.from, element)
                       : xml::insertChild(text, selection, element);
    }

    if (!edit) {
        statusBar()->showMessage(tr("\"%1\" cannot go here").arg(name), 5000);
        return false;
    }

    if (!editor.apply(*edit)) {
        return false;
    }

    page().setFocus();
    return true;
}

void MainWindow::goToProblem(int row) {
    // Opening another file replaces the list, so copy the entry.
    const auto problem = problems_->at(row);
    goTo(problem);
}

void MainWindow::goTo(const base::Diagnostic& problem) {
    if (page().isAbout(problem) || openFile(base::pathFromUtf8(problem.file))) {
        page().editor().goTo(problem.position);
        page().setFocus();
    }
}

void MainWindow::showState() {
    const auto& current = page();
    setWindowTitle(tr("%1[*] - QXE").arg(current.path().empty() ? current.name() : toQt(current.path())));
    setWindowModified(current.isModified());
    reload_->setEnabled(!current.path().empty());
    const auto& encoding = current.encoding();
    encoding_->setText(toQt(std::string_view(encoding.name)) + (encoding.mark ? tr(" with BOM") : QString()));
}

void MainWindow::showCheck() {
    const auto& current = page();
    summary_->setText(current.summary());

    // Keep the last results in view while new ones are on the way.
    if (!current.isChecking()) {
        problems_->show(current.diagnostics());
        suggestDelay_.start();
    }

    const auto& options = current.checkOptions();
    declared_->setChecked(options.declared);
    grammarsMenu_->clear();
    grammarsMenu_->setEnabled(!options.grammars.empty());

    for (const auto& grammar : options.grammars) {
        grammarsMenu_->addAction(tabText(toQt(grammar)), this, [this, grammar] {
            auto changed = page().checkOptions();
            std::erase(changed.grammars, grammar);
            page().setCheckOptions(std::move(changed));
        });
    }
}

void MainWindow::showCursor() {
    const auto position = page().editor().cursor();
    cursor_->setText(tr("Line %1, column %2").arg(position.line).arg(position.column));
    suggestDelay_.start();
}

void MainWindow::showSuggestions() {
    if (std::ranges::none_of(docks_, &QDockWidget::isVisible)) {
        return;
    }

    const auto& current = page();
    const auto context = xml::contextAt(current.editor().text(), current.editor().selection().from);
    const auto* guide = current.guide();
    const auto grammars = guide ? guide->grammars : std::vector<xml::Vocabulary>();
    auto tags = [](const std::vector<xml::Suggestion>& suggestions) {
        QStringList names;

        for (const auto& each : suggestions) {
            names << toQt(std::string_view(each.tag));
        }

        return names;
    };
    auto tag = [](const xml::OpenElement& element) { return toQt(std::string_view(element.tag)); };

    const auto children = tags(xml::suggestChildren(grammars, context));
    const auto place = !context.insertable    ? tr("The cursor is in a tag")
                       : !context.open.empty() ? tr("Inside <%1>").arg(tag(context.open.back()))
                       : context.needsRoot     ? tr("Document element")
                                               : tr("Outside the document");
    // Say when these are only what happens to be there already.
    const bool learned = guide && guide->fromText && !children.isEmpty();
    panel(Insertion::Element).show(learned ? tr("%1, as used so far").arg(place) : place, children);

    panel(Insertion::Sibling)
        .show((context.open.size() < 2) ? tr("No place for a sibling") : tr("After <%1>").arg(tag(context.open.back())),
              tags(xml::suggestSiblings(grammars, context)));

    QStringList entities;

    for (const auto& each : guide ? guide->entities : std::set<std::string>()) {
        entities << toQt(std::string_view(each));
    }

    panel(Insertion::Entity).show(tr("At the cursor"), entities);
}

void MainWindow::closeEvent(QCloseEvent* event) {
    for (int i = 0; i < tabs_->count(); ++i) {
        if (!mayClose(pageAt(i))) {
            event->ignore();
            return;
        }
    }

    recovery_.finish();
    settings_.setWindow(saveGeometry(), saveState());
    event->accept();
}

void MainWindow::dragEnterEvent(QDragEnterEvent* event) {
    if (event->mimeData()->hasUrls()) {
        event->acceptProposedAction();
    }
}

void MainWindow::dropEvent(QDropEvent* event) {
    for (const auto& url : event->mimeData()->urls()) {
        if (url.isLocalFile()) {
            openFile(toPath(url.toLocalFile()));
        }
    }
}

void MainWindow::showAbout() {
    auto report = QString::fromStdString(app::versionReport("QXE"));
    report += QStringLiteral("QScintilla %1\nQt %2\n").arg(QLatin1String(QSCINTILLA_VERSION_STR), QLatin1String(qVersion()));
    QMessageBox::about(this, tr("About QXE"), report);
}
} // namespace qxe::gui
