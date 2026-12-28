// Copyright Ben Paul Wise. All Rights Reserved.
#include "MainWindow.h"

#include <algorithm>
#include <utility>

#include <QAction>
#include <QApplication>
#include <QCloseEvent>
#include <QFileDialog>
#include <QGridLayout>
#include <QLabel>
#include <QLineEdit>
#include <QListWidget>
#include <QMenu>
#include <QMenuBar>
#include <QMessageBox>
#include <QSettings>
#include <QStyledItemDelegate>
#include <QTimer>
#include <QVBoxLayout>

#include "ChangeMasterPassphraseDialog.h"
#include "ClipboardUtil.h"
#include "EditSiteEntry.h"
#include "EnterMasterPassphraseDialog.h"
#include "PasswordStore.h"
#include "PreferencesDialog.h"
#include "UiMetrics.h"
#include "UiTheme.h"
#include "ViewSiteEntry.h"

namespace {
constexpr int kIdleMaxSeconds = 3600; // one hour, matches ClearFileCheckMaximum
constexpr int kMinMasterFloor = 6;    // matches the old MinKeyLength

// Gives every site-list row the preferred height, whatever the platform style
// would choose, but never less than the text needs.
class RowHeightDelegate : public QStyledItemDelegate {
public:
    RowHeightDelegate(int rowHeight, QObject* parent)
        : QStyledItemDelegate(parent), m_rowHeight(rowHeight) {}

    QSize sizeHint(const QStyleOptionViewItem& option, const QModelIndex& index) const override {
        QSize size = QStyledItemDelegate::sizeHint(option, index);
        size.setHeight(std::max(m_rowHeight, option.fontMetrics.height()));
        return size;
    }

private:
    int m_rowHeight;
};
} // namespace

MainWindow::MainWindow(const QString& initialPath, QWidget* parent) : QMainWindow(parent) {
    setWindowTitle("QPwdMan");
    resize(280, 450);

    loadPreferences();
    qApp->setStyleSheet(ui::Theme::styleSheet(m_darkMode));

    setupMenus();
    setupCentralWidget();
    updateStatusTiles();

    // Clipboard countdown timer
    m_clipTimer = new QTimer(this);
    m_clipTimer->setSingleShot(true);
    connect(m_clipTimer, &QTimer::timeout, this, &MainWindow::onClipTimerTick);

    // Idle auto-close: reset on any user activity, fire once after the timeout.
    m_idleTimer = new QTimer(this);
    m_idleTimer->setSingleShot(true);
    connect(m_idleTimer, &QTimer::timeout, this, &MainWindow::onIdleTimeout);
    qApp->installEventFilter(this);
    resetIdle();

    if (!initialPath.isEmpty())
        QTimer::singleShot(0, this, [this, initialPath]() { openDatabase(initialPath); });
}

MainWindow::~MainWindow() = default;

// ---------------------------------------------------------------------------
// UI construction
// ---------------------------------------------------------------------------

void MainWindow::setupMenus() {
    QMenuBar* bar = menuBar();

    QMenu* fileMenu = bar->addMenu(tr("&File"));
    QAction* newFileAction = fileMenu->addAction(tr("&New"));
    QAction* openAction = fileMenu->addAction(tr("&Open ..."));
    QAction* saveAction = fileMenu->addAction(tr("&Save"));
    QAction* saveAsAction = fileMenu->addAction(tr("Save &As ..."));
    fileMenu->addSeparator();
    QAction* quitAction = fileMenu->addAction(tr("&Quit"));

    newFileAction->setShortcut(QKeySequence::New);
    openAction->setShortcut(QKeySequence::Open);
    saveAction->setShortcut(QKeySequence::Save);
    saveAsAction->setShortcut(QKeySequence::SaveAs);
    quitAction->setShortcut(QKeySequence::Quit);

    connect(newFileAction, &QAction::triggered, this, &MainWindow::onNewFile);
    connect(openAction, &QAction::triggered, this, &MainWindow::onOpen);
    connect(saveAction, &QAction::triggered, this, &MainWindow::onSave);
    connect(saveAsAction, &QAction::triggered, this, &MainWindow::onSaveAs);
    connect(quitAction, &QAction::triggered, this, &MainWindow::close);

    QMenu* editMenu = bar->addMenu(tr("&Edit"));
    QAction* newEntryAction = editMenu->addAction(tr("&New Entry"));
    QAction* editEntryAction = editMenu->addAction(tr("&Edit Entry"));
    QAction* deleteEntryAction = editMenu->addAction(tr("&Delete Entry"));
    connect(newEntryAction, &QAction::triggered, this, &MainWindow::onNewEntry);
    connect(editEntryAction, &QAction::triggered, this, &MainWindow::onEditEntry);
    connect(deleteEntryAction, &QAction::triggered, this, &MainWindow::onDeleteEntry);

    QMenu* toolsMenu = bar->addMenu(tr("&Tools"));
    QAction* sortAction = toolsMenu->addAction(tr("&Sort Sites"));
    QAction* prefsAction = toolsMenu->addAction(tr("&Preferences ..."));
    QAction* changeMpAction = toolsMenu->addAction(tr("&Change Master Passphrase ..."));
    QAction* toggleThemeAction = toolsMenu->addAction(tr("Toggle Theme (Dark/Light)"));
    connect(sortAction, &QAction::triggered, this, &MainWindow::onSortSites);
    connect(prefsAction, &QAction::triggered, this, &MainWindow::onPreferences);
    connect(changeMpAction, &QAction::triggered, this, &MainWindow::onChangeMasterPassphrase);
    connect(toggleThemeAction, &QAction::triggered, this, &MainWindow::onToggleTheme);

    QMenu* helpMenu = bar->addMenu(tr("&Help"));
    connect(helpMenu->addAction(tr("&About")), &QAction::triggered, this, &MainWindow::onAbout);
    connect(helpMenu->addAction(tr("&Usage")), &QAction::triggered, this, &MainWindow::onUsage);
}

void MainWindow::setupCentralWidget() {
    auto* container = new QWidget(this);
    // Named so the theme's frame color reaches the window body: a plain child
    // QWidget would otherwise repaint over the styled QMainWindow background.
    container->setObjectName(ui::Theme::centralObjectName);
    auto* mainLayout = new QVBoxLayout(container);
    mainLayout->setContentsMargins(ui::snugMargins());
    mainLayout->setSpacing(ui::kSpacing);

    m_list = new QListWidget(this);
    m_list->setContextMenuPolicy(Qt::CustomContextMenu);
    connect(m_list, &QListWidget::itemDoubleClicked, this, &MainWindow::onItemDoubleClicked);
    connect(m_list, &QListWidget::customContextMenuRequested, this,
            &MainWindow::onListContextMenu);
    applyListMetrics();
    mainLayout->addWidget(m_list, 1);

    auto* grid = new QGridLayout();
    grid->setHorizontalSpacing(ui::kFormHSpacing);
    grid->setVerticalSpacing(ui::kSpacing);
    grid->setContentsMargins(0, 0, 0, 0);

    m_findLineEdit = new QLineEdit(this);
    grid->addWidget(new QLabel(tr("Find"), this), 0, 0);
    grid->addWidget(m_findLineEdit, 0, 1);

    m_fileLineEdit = new QLineEdit(this);
    m_fileLineEdit->setReadOnly(true);
    grid->addWidget(new QLabel(tr("File"), this), 1, 0);
    grid->addWidget(m_fileLineEdit, 1, 1);

    m_passphraseTile = new QLabel(this);
    m_passphraseTile->setToolTip(tr("Master passphrase status"));
    m_changesTile = new QLabel(this);
    m_changesTile->setToolTip(tr("Unsaved changes status"));
    grid->addWidget(m_passphraseTile, 0, 2, Qt::AlignCenter);
    grid->addWidget(m_changesTile, 1, 2, Qt::AlignCenter);

    m_clipboardTile = new QLabel(this);
    m_clipboardTile->setToolTip(tr("Clipboard auto-clear countdown"));
    m_clipboardTile->setVisible(false);
    grid->addWidget(m_clipboardTile, 2, 0, 1, 3, Qt::AlignRight);

    grid->setColumnStretch(1, 1);
    mainLayout->addLayout(grid, 0);

    connect(m_findLineEdit, &QLineEdit::textChanged, this, &MainWindow::onFindTextChanged);
    connect(m_findLineEdit, &QLineEdit::returnPressed, this, &MainWindow::onFindReturnPressed);

    setCentralWidget(container);
}

// ---------------------------------------------------------------------------
// View helpers
// ---------------------------------------------------------------------------

void MainWindow::applyListMetrics() {
    // A widget-level style sheet adds to the application-wide theme, so the font
    // size survives a light/dark toggle.
    m_list->setStyleSheet(
        QStringLiteral("QListWidget { font-size: %1px; }").arg(m_prefs.listTextHeight));
    // The view does not own its delegate, so delete the one being replaced.
    QAbstractItemDelegate* old = m_list->itemDelegate();
    m_list->setItemDelegate(new RowHeightDelegate(m_prefs.listRowHeight, m_list));
    delete old;
}

void MainWindow::refreshList(int selectRow) {
    m_list->clear();
    for (const auto& e : m_db.entries)
        m_list->addItem(e.Title);
    onFindTextChanged(m_findLineEdit->text());
    if (selectRow >= 0 && selectRow < m_list->count() && !m_list->item(selectRow)->isHidden())
        m_list->setCurrentRow(selectRow);
}

void MainWindow::updateStatusTiles() {
    if (!m_db.passphraseSet()) {
        m_passphraseTile->setText(tr(" MP: None "));
        m_passphraseTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#E53935")));
    } else if (m_db.unsavedMpChange) {
        m_passphraseTile->setText(tr(" MP: Unsaved "));
        m_passphraseTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#FB8C00")));
    } else {
        m_passphraseTile->setText(tr(" MP: Set "));
        m_passphraseTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#1E88E5")));
    }

    if (m_db.unsavedChanges || m_db.unsavedMpChange) {
        m_changesTile->setText(tr(" Unsaved "));
        m_changesTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#E53935")));
    } else {
        m_changesTile->setText(tr(" Saved "));
        m_changesTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#43A047")));
    }

    m_fileLineEdit->setText(m_db.filePath.isEmpty() ? tr("(unsaved)") : m_db.filePath);
    m_fileLineEdit->home(false);
}

void MainWindow::markDirty() {
    m_db.unsavedChanges = true;
    updateStatusTiles();
}

void MainWindow::resetIdle() {
    if (m_idleTimer)
        m_idleTimer->start(kIdleMaxSeconds * 1000);
}

int MainWindow::currentRow() const {
    return m_list->currentRow();
}

SiteEntry* MainWindow::currentEntry() {
    const int row = currentRow();
    if (row < 0 || row >= static_cast<int>(m_db.entries.size()))
        return nullptr;
    return &m_db.entries[row];
}

// ---------------------------------------------------------------------------
// File actions
// ---------------------------------------------------------------------------

void MainWindow::onNewFile() {
    if (!maybeSaveGuard())
        return;
    m_db.reset();
    m_lastFoundRow = -1;
    m_lastSearch.clear();
    refreshList();
    updateStatusTiles();
}

void MainWindow::onOpen() {
    if (!maybeSaveGuard())
        return;
    const QString fn = QFileDialog::getOpenFileName(
        this, tr("Open Password File"), QString(),
        tr("Encrypted files (*.sbc);;All Files (*)"));
    if (fn.isEmpty())
        return;
    openDatabase(fn);
}

void MainWindow::openDatabase(const QString& path) {
    for (;;) {
        EnterMasterPassphraseDialog dlg(
            tr("Enter the master passphrase for:\n%1").arg(path), this);
        if (dlg.exec() != QDialog::Accepted)
            return;
        const QString pass = dlg.passphrase();
        try {
            std::vector<SiteEntry> entries = pwstore::openFile(path, pass);
            m_db.entries = std::move(entries);
            m_db.filePath = path;
            m_db.passphrase = pass;
            m_db.unsavedChanges = false;
            m_db.unsavedMpChange = false;
            m_lastFoundRow = -1;
            m_lastSearch.clear();
            refreshList();
            updateStatusTiles();
            return;
        } catch (const pwstore::WrongPassphrase&) {
            QMessageBox::warning(this, tr("Wrong passphrase"),
                                 tr("That passphrase did not decrypt the file. Try again."));
            // loop and re-prompt
        } catch (const pwstore::CorruptFile&) {
            QMessageBox::critical(this, tr("Unreadable file"),
                                  tr("The file could not be decrypted (corrupt or not a "
                                     "password file)."));
            return;
        } catch (const pwstore::IoError& e) {
            QMessageBox::critical(this, tr("Error"), e.message);
            return;
        }
    }
}

void MainWindow::onSave() {
    if (m_db.filePath.isEmpty())
        onSaveAs();
    else
        doSave(m_db.filePath);
}

void MainWindow::onSaveAs() {
    QString fn = QFileDialog::getSaveFileName(this, tr("Save As"), QString(),
                                              tr("Encrypted files (*.sbc);;All Files (*)"));
    if (fn.isEmpty())
        return;
    if (!fn.endsWith(".sbc", Qt::CaseInsensitive))
        fn += ".sbc";
    doSave(fn);
}

bool MainWindow::ensurePassphraseForSave() {
    if (m_db.passphraseSet())
        return true;
    ChangeMasterPassphraseDialog dlg(/*requireCurrent=*/false,
                                     std::max(kMinMasterFloor, m_prefs.minMasterLength), this);
    if (dlg.exec() != QDialog::Accepted)
        return false;
    m_db.passphrase = dlg.newPassphrase();
    m_db.unsavedMpChange = false; // it will be written now
    return true;
}

bool MainWindow::doSave(const QString& path) {
    if (!ensurePassphraseForSave())
        return false;
    try {
        pwstore::saveFile(path, m_db.passphrase, m_db.entries);
    } catch (const pwstore::IoError& e) {
        QMessageBox::critical(this, tr("Error"),
                              tr("Could not write the file: %1").arg(e.message));
        return false;
    } catch (const pwstore::Error&) {
        QMessageBox::critical(this, tr("Error"), tr("Encryption failed."));
        return false;
    }
    m_db.filePath = path;
    m_db.unsavedChanges = false;
    m_db.unsavedMpChange = false;
    updateStatusTiles();
    return true;
}

// ---------------------------------------------------------------------------
// Entry actions
// ---------------------------------------------------------------------------

void MainWindow::onNewEntry() {
    SiteEntry entry;
    EditSiteEntry dlg(&entry, m_prefs.pwMode, m_prefs.suggestedSiteLength, this);
    if (dlg.exec() == QDialog::Accepted) {
        m_db.entries.push_back(entry);
        markDirty();
        refreshList(static_cast<int>(m_db.entries.size()) - 1);
    }
}

void MainWindow::onEditEntry() {
    SiteEntry* entry = currentEntry();
    if (!entry)
        return;
    EditSiteEntry dlg(entry, m_prefs.pwMode, m_prefs.suggestedSiteLength, this);
    if (dlg.exec() == QDialog::Accepted) {
        markDirty();
        refreshList(currentRow());
    }
}

void MainWindow::onDeleteEntry() {
    SiteEntry* entry = currentEntry();
    if (!entry)
        return;
    const int row = currentRow();
    const SiteEntry& e = *entry;
    const auto answer = QMessageBox::question(
        this, tr("Delete entry"),
        tr("Delete \"%1\" (%2)?").arg(e.Title, e.Site),
        QMessageBox::Yes | QMessageBox::No, QMessageBox::No);
    if (answer != QMessageBox::Yes)
        return;
    m_db.entries.erase(m_db.entries.begin() + row);
    markDirty();
    refreshList(std::min(row, static_cast<int>(m_db.entries.size()) - 1));
}

// ---------------------------------------------------------------------------
// Tools
// ---------------------------------------------------------------------------

void MainWindow::onSortSites() {
    std::sort(m_db.entries.begin(), m_db.entries.end(),
              [](const SiteEntry& a, const SiteEntry& b) {
                  return a.Title.compare(b.Title, Qt::CaseInsensitive) < 0;
              });
    markDirty();
    refreshList();
}

void MainWindow::onPreferences() {
    PreferencesDialog dlg(m_prefs, this);
    if (dlg.exec() == QDialog::Accepted) {
        m_prefs = dlg.preferences();
        savePreferences();
        applyListMetrics();
    }
}

// Preferences persist across runs in QSettings (per-user; no passwords are stored
// there). Unknown/first-run keys fall back to the struct's compiled-in defaults.
void MainWindow::loadPreferences() {
    QSettings settings;
    settings.beginGroup("preferences");
    const Preferences d; // defaults
    m_prefs.searchFullEntry = settings.value("searchFullEntry", d.searchFullEntry).toBool();
    m_prefs.pwMode = static_cast<PasswordGenerator::Mode>(
        settings.value("pwMode", static_cast<int>(d.pwMode)).toInt());
    m_prefs.minSiteLength = settings.value("minSiteLength", d.minSiteLength).toInt();
    m_prefs.suggestedSiteLength =
        settings.value("suggestedSiteLength", d.suggestedSiteLength).toInt();
    m_prefs.minMasterLength = settings.value("minMasterLength", d.minMasterLength).toInt();
    m_prefs.clipboardClearSeconds =
        settings.value("clipboardClearSeconds", d.clipboardClearSeconds).toInt();
    m_prefs.listRowHeight = settings.value("listRowHeight", d.listRowHeight).toInt();
    m_prefs.listTextHeight = settings.value("listTextHeight", d.listTextHeight).toInt();
    m_darkMode = settings.value("darkMode", false).toBool();
    settings.endGroup();
}

void MainWindow::savePreferences() const {
    QSettings settings;
    settings.beginGroup("preferences");
    settings.setValue("searchFullEntry", m_prefs.searchFullEntry);
    settings.setValue("pwMode", static_cast<int>(m_prefs.pwMode));
    settings.setValue("minSiteLength", m_prefs.minSiteLength);
    settings.setValue("suggestedSiteLength", m_prefs.suggestedSiteLength);
    settings.setValue("minMasterLength", m_prefs.minMasterLength);
    settings.setValue("clipboardClearSeconds", m_prefs.clipboardClearSeconds);
    settings.setValue("listRowHeight", m_prefs.listRowHeight);
    settings.setValue("listTextHeight", m_prefs.listTextHeight);
    settings.setValue("darkMode", m_darkMode);
    settings.endGroup();
}

void MainWindow::onChangeMasterPassphrase() {
    const int minLen = std::max(kMinMasterFloor, m_prefs.minMasterLength);
    if (!m_db.passphraseSet()) {
        ChangeMasterPassphraseDialog dlg(/*requireCurrent=*/false, minLen, this);
        if (dlg.exec() == QDialog::Accepted) {
            m_db.passphrase = dlg.newPassphrase();
            m_db.unsavedMpChange = true;
            updateStatusTiles();
        }
        return;
    }
    ChangeMasterPassphraseDialog dlg(/*requireCurrent=*/true, minLen, this);
    if (dlg.exec() != QDialog::Accepted)
        return;
    if (dlg.currentPassphrase() != m_db.passphrase) {
        QMessageBox::warning(this, tr("Wrong passphrase"),
                             tr("The current master passphrase is incorrect."));
        return;
    }
    m_db.passphrase = dlg.newPassphrase();
    m_db.unsavedMpChange = true; // takes effect on the next Save
    updateStatusTiles();
}

void MainWindow::onAbout() {
    QMessageBox::about(
        this, tr("About qpwdman"),
        tr("<b>qpwdman</b><br>"
           "Version %1.%2<br>"
           "Copyright &copy; Ben Paul Wise. All Rights Reserved.<br><br>"
           "A Qt password manager.<br><br>"
           "Reads legacy SBC-encrypted (.sbc) files and writes a modern, salted, "
           "authenticated container. Each entry holds a title, site, user ID, "
           "password, and comments.")
            .arg(kVersionMajor)
            .arg(kVersionMinor));
}

void MainWindow::onUsage() {
    QMessageBox::information(
        this, tr("Usage"),
        tr("Open a .sbc file (old or new) with its master passphrase, or start a "
           "new database and set a passphrase when you first save.\n\n"
           "Edit -> New Entry adds a site; double-click an entry to view it; "
           "right-click for Copy Password. Find searches your entries; Tools -> "
           "Preferences controls the find scope, generated-password style, and the "
           "row and text height of the site list.\n\n"
           "The database auto-closes after one hour of inactivity."));
}

// ---------------------------------------------------------------------------
// List / find / clipboard
// ---------------------------------------------------------------------------

void MainWindow::onFindTextChanged(const QString& text) {
    const int total = static_cast<int>(m_db.entries.size());
    for (int i = 0; i < total && i < m_list->count(); ++i) {
        if (text.isEmpty()) {
            m_list->item(i)->setHidden(false);
        } else {
            const SiteEntry& e = m_db.entries[i];
            bool hit = e.Title.contains(text, Qt::CaseInsensitive);
            if (!hit && m_prefs.searchFullEntry) {
                hit = e.Site.contains(text, Qt::CaseInsensitive) ||
                      e.UserID.contains(text, Qt::CaseInsensitive) ||
                      e.Password.contains(text, Qt::CaseInsensitive) ||
                      e.Comment.contains(text, Qt::CaseInsensitive);
            }
            m_list->item(i)->setHidden(!hit);
        }
    }
}

void MainWindow::onFindReturnPressed() {
    const QString term = m_findLineEdit->text();
    if (term.isEmpty())
        return;

    if (term != m_lastSearch) {
        m_lastFoundRow = -1;
        m_lastSearch = term;
    }

    const int total = static_cast<int>(m_db.entries.size());
    if (total == 0)
        return;

    const int start = (m_lastFoundRow + 1) % total;
    for (int i = 0; i < total; ++i) {
        const int row = (start + i) % total;
        const SiteEntry& e = m_db.entries[row];
        bool hit = e.Title.contains(term, Qt::CaseInsensitive);
        if (!hit && m_prefs.searchFullEntry) {
            hit = e.Site.contains(term, Qt::CaseInsensitive) ||
                  e.UserID.contains(term, Qt::CaseInsensitive) ||
                  e.Password.contains(term, Qt::CaseInsensitive) ||
                  e.Comment.contains(term, Qt::CaseInsensitive);
        }
        if (hit) {
            m_lastFoundRow = row;
            m_list->setCurrentRow(row);
            m_list->setFocus();
            return;
        }
    }
}

void MainWindow::onItemDoubleClicked() {
    SiteEntry* entry = currentEntry();
    if (!entry)
        return;
    ViewSiteEntry dlg(entry, m_prefs.clipboardClearSeconds * 1000, this);
    dlg.exec();
}

void MainWindow::onCopyPassword() {
    SiteEntry* entry = currentEntry();
    if (!entry)
        return;
    cliputil::copySensitive(entry->Password, m_prefs.clipboardClearSeconds * 1000);
    m_clipRemainingSecs = m_prefs.clipboardClearSeconds;
    if (m_clipRemainingSecs > 0) {
        m_clipboardTile->setText(tr(" Clipboard: %1s ").arg(m_clipRemainingSecs));
        m_clipboardTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#8E24AA")));
        m_clipboardTile->setVisible(true);
        if (m_clipTimer)
            m_clipTimer->start(1000);
    }
}

void MainWindow::onClipTimerTick() {
    m_clipRemainingSecs--;
    if (m_clipRemainingSecs > 0) {
        m_clipboardTile->setText(tr(" Clipboard: %1s ").arg(m_clipRemainingSecs));
        if (m_clipTimer)
            m_clipTimer->start(1000);
    } else {
        m_clipboardTile->setText(tr(" Clipboard Cleared "));
        m_clipboardTile->setStyleSheet(ui::Theme::badgeStyle(QStringLiteral("#757575")));
        QTimer::singleShot(2000, this, [this]() {
            if (m_clipRemainingSecs <= 0 && m_clipboardTile)
                m_clipboardTile->setVisible(false);
        });
    }
}

void MainWindow::onToggleTheme() {
    m_darkMode = !m_darkMode;
    qApp->setStyleSheet(ui::Theme::styleSheet(m_darkMode));
    updateStatusTiles();
    savePreferences();
}

void MainWindow::onListContextMenu(const QPoint& pos) {
    if (currentRow() < 0)
        return;
    QMenu menu(this);
    QAction* copyAction = menu.addAction(tr("Copy Password"));
    QAction* viewAction = menu.addAction(tr("View"));
    QAction* editAction = menu.addAction(tr("Edit"));
    QAction* deleteAction = menu.addAction(tr("Delete"));
    QAction* chosen = menu.exec(m_list->viewport()->mapToGlobal(pos));
    if (chosen == copyAction)
        onCopyPassword();
    else if (chosen == viewAction)
        onItemDoubleClicked();
    else if (chosen == editAction)
        onEditEntry();
    else if (chosen == deleteAction)
        onDeleteEntry();
}

// ---------------------------------------------------------------------------
// Unsaved-changes guard, idle close
// ---------------------------------------------------------------------------

bool MainWindow::maybeSaveGuard() {
    if (!m_db.unsavedChanges && !m_db.unsavedMpChange)
        return true;
    const auto answer = QMessageBox::warning(
        this, tr("Unsaved changes"),
        tr("There are unsaved changes. Save them?"),
        QMessageBox::Save | QMessageBox::Discard | QMessageBox::Cancel, QMessageBox::Save);
    if (answer == QMessageBox::Save) {
        onSave();
        // If the save was cancelled or failed, the flags remain set.
        return !(m_db.unsavedChanges || m_db.unsavedMpChange);
    }
    return answer == QMessageBox::Discard;
}

void MainWindow::onIdleTimeout() {
    m_idleQuitting = true; // bypass the guard: closing decrypted data is the point
    close();
}

bool MainWindow::eventFilter(QObject* watched, QEvent* event) {
    switch (event->type()) {
    case QEvent::KeyPress:
    case QEvent::MouseButtonPress:
    case QEvent::MouseMove:
        resetIdle();
        break;
    default:
        break;
    }
    return QMainWindow::eventFilter(watched, event);
}

void MainWindow::closeEvent(QCloseEvent* event) {
    if (m_idleQuitting) {
        cliputil::clearIfOurs(); // don't leave a copied password on the clipboard
        event->accept();
        return;
    }
    if (maybeSaveGuard()) {
        cliputil::clearIfOurs();
        event->accept();
    } else {
        event->ignore();
    }
}
// Copyright Ben Paul Wise. All Rights Reserved.
