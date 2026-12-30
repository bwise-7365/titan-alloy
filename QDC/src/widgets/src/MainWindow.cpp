// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/ui/MainWindow.hpp>
#include "PaneWidget.hpp"
#include "Icons.hpp"
#include "CopyPanel.hpp"
#include "DocumentWindow.hpp"
#include "PreferencesDialog.hpp"
#include "SearchWindow.hpp"
#include "ComparisonWindow.hpp"
#include "PathText.hpp"
#include <QCloseEvent>
#include <QClipboard>
#include <QMimeData>
#include <QAction>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QMessageBox>
#include <QPointer>
#include <QHBoxLayout>
#include <QHeaderView>
#include <QLabel>
#include <QInputDialog>
#include <QLineEdit>
#include <QMenu>
#include <QMenuBar>
#include <QScreen>
#include <QSplitter>
#include <QToolBar>
#include <QToolButton>
#include <QVBoxLayout>
#include <algorithm>
#include <array>
#include <map>
#include <span>

using std::size_t;
using std::span;
using std::vector;

using qdc::app::Operation;

namespace qdc::ui {
using app::IFileTasks;
using app::ILauncher;
using app::Navigator;
using app::Preferences;
using app::Session;
using app::Workspace;
using app::opposite;
using domain::Location;
using domain::Path;
using domain::localPath;

using app::Side;

namespace {
enum class Command {
    Back, Forward, Up, Home, Refresh, Hidden, EditPath, Switch,
    NewTab, CloseTab, NextTab, PrevTab, History, Hotlist, LeftDrive, RightDrive,
    Exchange, Equalize, Stack, Search, Filter, SortName, SortExt, SortDate, SortSize,
    FindFiles, CompareDirectories, Settings, Open, ViewCursor, CreateText, EditExternal, CommandHistory, FocusCommand, InsertName, InsertPath,
    Invert, MarkMask, UnmarkMask, Insert, Space, All, Clear, View, Edit, Copy, CopyAs, CreateArchive, Jobs, Move, Rename, NewFolder, Delete, DeleteAlternate, ClipboardCopy, Paste, RecycleDefault, Terminal, Exit
};
constexpr auto commandCount = static_cast<size_t>(Command::Exit) + 1; // Exit stays last.
}

struct MainWindow::Impl : QObject {
    // Pane commands take their shortcuts only while a file list has the focus.
    enum class Kind { Pane, Toggle, Window };

    // Everything that sets one command apart. The rows are in commandTable().
    struct CommandSpec {
        Command id;
        const char* title; // Also the object name, which saved shortcuts refer to.
        std::array<const char*, 2> keys;
        bool (Impl::*available)() const;
        void (*run)(Impl&);
        std::optional<Glyph> glyph{};
        Kind kind = Kind::Pane;
    };

    static span<const CommandSpec> commandTable();
    static constexpr bool listsEachCommandOnce(span<const CommandSpec> table);

    MainWindow& window;
    Workspace& workspace;
    Navigator& navigator;
    CopyPanel* copies = nullptr;
    QSplitter* splitter;
    QLineEdit* prompt;
    QLineEdit* commandInput;
    IFileTasks* files;
    ILauncher* launcher;
    Preferences preferences;
    MainWindow::PreferencesSaver savePreferences;
    vector<Shortcut> shortcuts;
    std::map<Command, QToolButton*> functionButtons;
    PaneWidget* left;
    PaneWidget* right;
    std::map<Command, QAction*> actions;
    QPointer<QMessageBox> driveWarning;

    PaneWidget* pane(Side side) const { return side == Side::Left ? left : right; }
    PaneWidget* active() const { return pane(workspace.active()); }
    const app::TabState& tab() const { return workspace.tab(workspace.active()); }

    Impl(MainWindow& owner, Workspace& state, Navigator& nav, app::CopyQueue* queue,
         IFileTasks* tasks, ILauncher* launch, Preferences settings, MainWindow::PreferencesSaver save)
        : window(owner), workspace(state), navigator(nav), files(tasks), launcher(launch),
          preferences(std::move(settings)), savePreferences(std::move(save)) {
        const int em = window.fontMetrics().height();
        auto* center = new QWidget(&window);
        auto* layout = new QVBoxLayout(center);
        layout->setContentsMargins(em / 3, em / 4, em / 3, em / 3);
        layout->setSpacing(em / 3);
        splitter = new QSplitter(Qt::Horizontal, center);
        splitter->setChildrenCollapsible(false);
        splitter->setHandleWidth(em / 3);
        layout->addWidget(splitter, 1);
        left = new PaneWidget(Side::Left, workspace, navigator, splitter);
        right = new PaneWidget(Side::Right, workspace, navigator, splitter);
        applyAppearance();
        splitter->setSizes({1, 1});
        window.setCentralWidget(center);

        if (queue) {
            copies = new CopyPanel(*queue, workspace, navigator, center);
            copies->selectionChanged = [this] {
                left->table->marksChanged();
                right->table->marksChanged();
            };
            layout->addWidget(copies);
        }

        createActions();
        createBars(layout, em);
        applyShortcuts();

        for (auto side : {Side::Left, Side::Right}) {
            auto* panel = pane(side);
            auto* table = panel->table;
            table->switchPane = [this] { actions.at(Command::Switch)->trigger(); };

            if (copies) {
                table->setDragDropMode(QAbstractItemView::DragDrop);
                table->setDefaultDropAction(Qt::CopyAction);
                table->dragFiles = [this] { return copies->fileUrls(); };
                table->importFiles = [this, side](const auto& urls, const auto& folder) {
                    copies->importFiles(urls, side, folder);
                };
            }

            table->enter = [this, side](const auto& entry) {
                if (entry.kind != domain::Kind::File) {
                    navigator.enter(side, entry);
                }
                else if (!navigator.enterArchive(side, entry) && launcher) {
                    openLocalEntry(side, entry.name);
                }
            };
            table->setContextMenuPolicy(Qt::CustomContextMenu);
            connect(table, &QWidget::customContextMenuRequested, this, [this, table](QPoint point) {
                QMenu menu;
                for (auto id : {Command::Up, Command::NewTab, Command::Refresh, Command::Hotlist,
                                Command::Space, Command::All, Command::Clear, Command::Filter,
                                Command::Open, Command::View, Command::Edit, Command::EditExternal,
                                Command::Copy, Command::CopyAs, Command::CreateArchive, Command::Move, Command::Rename,
                                Command::ClipboardCopy, Command::Paste, Command::Delete}) {
                    menu.addAction(actions.at(id));
                }
                menu.exec(table->viewport()->mapToGlobal(point));
            });
            panel->installEventFilter(this);
            for (auto* child : panel->findChildren<QWidget*>()) {
                child->installEventFilter(this);
            }
        }

        navigator.changed = [this](Side side) {
            pane(side)->sync();
            updateActions();
        };
        navigator.driveLost = [this](Side side, const Location& folder) { leaveLostDrive(side, folder); };
        activate(workspace.active());
        active()->table->setFocus();
    }

    ~Impl() override {
        navigator.changed = {};
        navigator.driveLost = {};
    }

    bool eventFilter(QObject* watched, QEvent* event) override {
        if ((event->type() == QEvent::MouseButtonPress) || (event->type() == QEvent::FocusIn)) {
            auto* widget = qobject_cast<QWidget*>(watched);
            auto side = Side::Right;

            if ((widget == left) || left->isAncestorOf(widget)) {
                side = Side::Left;
            }

            if (side != workspace.active()) {
                activate(side);
            }
        }

        return false;
    }

    void activate(Side side) {
        workspace.activate(side);
        left->setActive(side == Side::Left);
        right->setActive(side == Side::Right);
        updateActions();
    }

    void updateActions() {
        for (const auto& spec : commandTable()) {
            actions.at(spec.id)->setEnabled((this->*spec.available)());
        }

        actions.at(Command::Hidden)->setChecked(tab().view.showHidden);
        commandInput->setEnabled(canLaunch());
        QString text;

        if (tab().location) {
            text = displayLocation(*tab().location) + "  >";
        }

        if (text != prompt->text()) {
            prompt->setText(text);
            prompt->setCursorPosition(text.size());
        }
    }

    // When a command is available. A disabled action cannot be triggered, so
    // these rules also keep handlers away from services that are missing.
    bool always() const { return true; }
    bool hasQueue() const { return copies != nullptr; }
    bool hasLauncher() const { return launcher != nullptr; }
    bool hasLocation() const { return tab().location.has_value(); }
    bool hasParent() const { return tab().location && tab().location->parent(); }
    bool hasSeveralTabs() const { return workspace.pane(workspace.active()).tabs.size() > 1; }
    bool canBack() const { return tab().canBack(); }
    bool canForward() const { return tab().canForward(); }
    bool canRefresh() const { return tab().location || tab().failed; }
    bool canUseFiles() const { return files && tab().readyLocal(); }
    bool canLaunch() const { return launcher && tab().readyLocal(); }
    bool canEditExternally() const { return canLaunch() && !preferences.externalEditor.empty(); }
    bool canChange() const { return copies && tab().readyLocal(); }

    // The source may be an archive, but the destination has to be on disk.
    bool canCopy() const {
        return copies && tab().ready() && workspace.tab(opposite(workspace.active())).readyLocal();
    }

    bool canMove() const { return canCopy() && tab().readyLocal(); }

    bool canCompare() const {
        return files && workspace.tab(Side::Left).readyLocal() && workspace.tab(Side::Right).readyLocal();
    }

    void refresh() {
        if (tab().failed) {
            navigator.retry(workspace.active());
        }
        else {
            navigator.refresh(workspace.active());
        }
    }

    void switchPane() {
        activate(opposite(workspace.active()));
        active()->table->setFocus();
    }

    void orientPanes() {
        const bool stacked = actions.at(Command::Stack)->isChecked();
        splitter->setOrientation(stacked ? Qt::Vertical : Qt::Horizontal);
    }

    void markByMask(bool marked) {
        auto id = Command::UnmarkMask;

        if (marked) {
            id = Command::MarkMask;
        }

        const auto title = actions.at(id)->text();
        const auto mask = QInputDialog::getText(&window, title,
            tr("Filename patterns separated by ;   (e.g. *.cpp;*.hpp)"), QLineEdit::Normal, "*");

        if (!mask.isEmpty()) {
            active()->table->markMask(mask, marked);
        }
    }

    // The alternate shortcut does the opposite of the "Use Trash by default" setting.
    void remove(bool alternate) {
        const bool recycle = actions.at(Command::RecycleDefault)->isChecked() != alternate;
        copies->begin(recycle ? Operation::Recycle : Operation::Delete);
    }

    void copyToClipboard() {
        const auto urls = copies->fileUrls();

        if (!urls.empty()) {
            auto* data = new QMimeData;
            data->setUrls(urls);
            QApplication::clipboard()->setMimeData(data);
        }
    }

    void paste() {
        if (auto* data = QApplication::clipboard()->mimeData()) {
            copies->importFiles(data->urls(), workspace.active());
        }
    }

    // A file goes to its system association. Anything else opens in the pane.
    void openCurrent() {
        const auto& current = tab();

        if (current.listing && current.selection.cursor) {
            const auto entry = std::ranges::find(*current.listing, *current.selection.cursor, &domain::Entry::name);
            if ((entry != current.listing->end()) && (entry->kind == domain::Kind::File)) {
                openLocalEntry(workspace.active(), entry->name);
                return;
            }
        }

        active()->table->openCurrent();
    }

    void findFiles() {
        const auto side = workspace.active();

        searchFiles(&window, *files, *tab().location, tab().view.showHidden, [this, side](Path path) {
            activate(side);
            pane(side)->table->setFocus();
            navigator.open(side, localPath(path.parent_path()), path.filename());
        });
    }

    void compareDirectories() {
        const auto& leftTab = workspace.tab(Side::Left);
        const auto& rightTab = workspace.tab(Side::Right);

        showComparison(&window, *files, {*leftTab.location, *rightTab.location},
                       [this](Side destination, const Path& path, bool hidden) {
            window.raise();
            window.activateWindow();
            activate(destination);
            pane(destination)->revealItem(path, hidden);
        });
    }

    void editSettings() {
        editPreferences(&window, preferences, actions.at(Command::RecycleDefault)->isChecked(), shortcuts,
                        [this](const auto& draft, bool recycle) { return applyPreferences(draft, recycle); });
    }

    void openTerminal() {
        if (!launcher->terminal(*tab().location)) {
            launchError(tr("Could not start a terminal in the active directory."));
        }
    }

    void insertName() {
        const auto& cursor = tab().selection.cursor;

        if (cursor && (*cursor != "..")) {
            insertCommandText(displayPath(*cursor));
        }
    }

    void openLocalEntry(Side side, const domain::EntryKey& name) {
        const auto tab = workspace.tab(side).readyLocal();
        if (launcher && tab && !launcher->open(tab->location().path / name)) {
            launchError(tr("Could not open the file association."));
        }
    }

    void leaveLostDrive(Side side, const Location& folder) {
        const auto home = localPath(QDir::home().filesystemPath());
        const bool onlyTab = workspace.pane(side).tabs.size() == 1;

        // With home on the lost drive as well, the tab stays and shows the error.
        if (onlyTab && (home.path.root_path() == folder.path.root_path())) {
            return;
        }

        auto message = tr("QDC cannot reach %1 because its drive or network share is no longer available.")
            .arg(displayLocation(folder)) + "\n";

        if (onlyTab) {
            message += tr("This was the only tab in the pane, so it now shows your home folder.");
            navigator.open(side, home);
        }
        else {
            message += tr("Its tab was closed.");
            navigator.closeTab(side);
        }

        // Several tabs may be lost at once. Explain them all in one message.
        if (driveWarning) {
            driveWarning->setText(driveWarning->text() + "\n\n" + message);
            return;
        }

        driveWarning = new QMessageBox(QMessageBox::Warning, tr("Drive not available"), message,
                                       QMessageBox::Ok, &window);
        driveWarning->setTextFormat(Qt::PlainText);
        driveWarning->setAttribute(Qt::WA_DeleteOnClose);
        driveWarning->open();
    }

    void launchError(const QString& message) {
        QMessageBox::warning(&window, tr("Launch failed"), message);
    }

    void showPreview(bool cursorOnly) {
        const auto proposal = workspace.proposeCopy(true, cursorOnly);
        vector<Path> paths;

        if (const auto* plan = std::get_if<app::CopyPlan>(&proposal)) {
            for (const auto& item : plan->items) {
                if (item.expected && (item.expected->kind == domain::Kind::File)) {
                    paths.push_back(plan->source.path / item.name);
                }
            }
        }

        if (paths.empty()) {
            QMessageBox::information(&window, tr("View file"), tr("Select an ordinary file. Review any hidden marks."));
            return;
        }

        previewFiles(&window, *files, paths);
    }

    void createTextFile() {
        const auto requested = QInputDialog::getText(&window, tr("New text file"), tr("File name"));

        if (requested.isEmpty()) {
            return;
        }

        const auto name = QFile(requested).filesystemFileName();

        if (name.has_parent_path() || (name == ".") || (name == "..")) {
            QMessageBox::warning(&window, tr("New text file"), tr("Enter a name in the current directory."));
            return;
        }

        // The editor writes the file only when it is saved.
        openEditor(tab().location->path / name, true);
    }

    void editCurrentFile(bool external) {
        const auto path = currentFile();

        if (!path) {
            QMessageBox::information(&window, tr("Edit file"), tr("Select an ordinary file."));
        }
        else if (external) {
            openExternalEditor(*path);
        }
        else {
            openEditor(*path, false);
        }
    }

    // The file under the cursor, whatever is marked.
    std::optional<Path> currentFile() const {
        const auto proposal = workspace.proposeCopy(true, true);
        const auto* plan = std::get_if<app::CopyPlan>(&proposal);

        if (!plan) {
            return {};
        }

        const auto& item = plan->items.front();

        if (!item.expected || (item.expected->kind != domain::Kind::File)) {
            return {};
        }

        return plan->source.path / item.name;
    }

    void openExternalEditor(const Path& path) {
        if (!launcher || !launcher->editor(preferences.externalEditor, path)) {
            launchError(tr("Could not start the external editor. Check Settings."));
        }
    }

    void openEditor(const Path& path, bool create) {
        editFile(&window, *files, path, create, [this](const auto& saved) { refreshFolder(saved.parent_path()); });
    }

    void refreshFolder(const Path& folder) {
        for (auto side : {Side::Left, Side::Right}) {
            const auto visible = workspace.tab(side).readyLocal();
            if (visible && (visible->location().path == folder)) {
                navigator.refresh(side);
            }
        }
    }

    void runCommand() {
        const auto folder = tab().readyLocal();
        const auto input = commandInput->text().trimmed();

        if (!launcher || !folder || input.isEmpty()) {
            return;
        }

        const auto text = input.toStdString();

        if (!launcher->command(folder->location(), text)) {
            launchError(tr("Could not start the command in the active directory."));
            return;
        }

        auto& history = preferences.commandHistory;
        std::erase(history, text);
        history.insert(history.begin(), text);

        if (history.size() > 50) {
            history.resize(50);
        }

        commandInput->clear();
    }

    void showCommands() {
        auto* menu = new QMenu(&window);
        menu->setObjectName("commandHistory");
        menu->setAttribute(Qt::WA_DeleteOnClose);

        for (const auto& item : preferences.commandHistory) {
            const auto text = QString::fromStdString(item);
            const auto caption = menu->fontMetrics().elidedText(text, Qt::ElideRight, fontWidth());
            menu->addAction(QString(caption).replace("&", "&&"), this, [this, text] {
                commandInput->setText(text);
                commandInput->setFocus();
            });
        }

        if (menu->isEmpty()) {
            menu->addAction(tr("No commands in history"))->setEnabled(false);
        }

        menu->popup(commandInput->mapToGlobal(commandInput->rect().bottomLeft()));
    }

    int fontWidth() const { return window.fontMetrics().height() * 40; }

    void insertCommandText(QString text) {
#ifdef Q_OS_WIN
        text.replace("'", "''");
#else
        text.replace("'", "'\\''");
#endif

        if ((commandInput->cursorPosition() == commandInput->text().size()) && !commandInput->text().isEmpty()
            && !commandInput->text().back().isSpace()) {
            text.prepend(" '");
        }
        else {
            text.prepend(QChar(39));
        }

        commandInput->insert(text + "'");
        commandInput->setFocus();
    }

    void applyAppearance() {
        for (auto* panel : {left, right}) {
            panel->table->setAppearance(preferences.filePanels, preferences.fileListFont);
        }
    }

    bool applyPreferences(const Preferences& draft, bool recycle) {
        auto saved = window.session();
        saved.preferences = draft;
        saved.recycleByDefault = recycle;

        // Save first, so that a failure leaves the settings in use unchanged.
        if (savePreferences && !savePreferences(saved)) {
            return false;
        }

        const bool updateHidden = preferences.filePanels.showHiddenByDefault != draft.filePanels.showHiddenByDefault;
        preferences = draft;
        actions.at(Command::RecycleDefault)->setChecked(recycle);
        applyShortcuts();
        applyAppearance();
        if (updateHidden) {
            for (auto side : {Side::Left, Side::Right}) {
                for (auto& tab : workspace.pane(side).tabs) {
                    tab.view.showHidden = preferences.filePanels.showHiddenByDefault;
                }
                pane(side)->refreshVisibility();
            }
        }
        updateActions();
        return true;
    }

    void applyShortcuts() {
        // The saved file may hold shortcuts that clash. Go back to the defaults.
        if (!validShortcuts(shortcuts, preferences)) {
            preferences.shortcuts.clear();
        }

        for (const auto& shortcut : shortcuts) {
            auto* action = window.findChild<QAction*>(shortcut.name);
            action->setShortcuts(keysFor(shortcut, preferences));
        }

        for (const auto& [id, button] : functionButtons) {
            auto* action = actions.at(id);
            const auto key = action->shortcut().toString(QKeySequence::NativeText);
            auto caption = action->text();

            if (!key.isEmpty()) {
                caption.prepend(key + "  ");
            }

            action->setIconText(caption);
            button->setToolTip(action->iconText());
        }
    }

    void createActions() {
        for (const auto& spec : commandTable()) {
            auto* action = new QAction(tr(spec.title), &window);
            actions.emplace(spec.id, action);
            action->setObjectName(spec.title);
            action->setCheckable(spec.kind == Kind::Toggle);

            if (spec.glyph) {
                action->setIcon(icon(*spec.glyph));
            }

            QList<QKeySequence> keys;
            for (const auto* key : spec.keys) {
                if (key) {
                    keys.append(QKeySequence(key));
                }
            }
            action->setShortcuts(keys);

            if (spec.kind == Kind::Window) {
                window.addAction(action);
            }
            else {
                action->setShortcutContext(Qt::WidgetShortcut);
                left->table->addAction(action);
                right->table->addAction(action);
            }

            // Tab always switches panes, so Settings does not offer it.
            if ((spec.id != Command::Switch) && !keys.empty()) {
                shortcuts.push_back({action->objectName(), action->text(), keys});
            }

            // Ask again here, in case the state changed since updateActions().
            connect(action, &QAction::triggered, this, [this, &spec] {
                if ((this->*spec.available)()) {
                    spec.run(*this);
                }
            });
        }
    }

    void createBars(QVBoxLayout* layout, int em) {
        auto menu = [this](const char* name, std::initializer_list<Command> ids) {
            auto* group = window.menuBar()->addMenu(tr(name));
            for (auto id : ids) {
                group->addAction(actions.at(id));
            }
        };

        menu("&Files", {Command::Open, Command::View, Command::ViewCursor, Command::Edit, Command::CreateText,
                        Command::EditExternal, Command::Copy, Command::CopyAs, Command::CreateArchive, Command::Move,
                        Command::Rename, Command::NewFolder, Command::Delete, Command::DeleteAlternate,
                        Command::ClipboardCopy, Command::Paste, Command::RecycleDefault, Command::Exit});

        menu("&Mark", {Command::Insert, Command::Space, Command::All, Command::Clear,
                       Command::Invert, Command::MarkMask, Command::UnmarkMask});

        menu("&Commands", {Command::Back, Command::Forward, Command::Up, Command::Home,
                           Command::EditPath, Command::Switch, Command::Exchange, Command::Equalize,
                           Command::History, Command::Hotlist, Command::LeftDrive, Command::RightDrive,
                           Command::Jobs, Command::FindFiles, Command::CompareDirectories, Command::Terminal, Command::CommandHistory,
                           Command::FocusCommand, Command::InsertName, Command::InsertPath});

        menu("C&onfiguration", {Command::Settings});
        menu("&Tabs", {Command::NewTab, Command::CloseTab, Command::NextTab, Command::PrevTab});
        menu("&Show", {Command::Refresh, Command::Hidden, Command::Search, Command::Filter,
                       Command::SortName, Command::SortExt, Command::SortDate, Command::SortSize,
                       Command::Stack});

        auto* toolbar = window.addToolBar(tr("Navigation"));
        toolbar->setMovable(false);
        toolbar->setIconSize(QSize(em, em));
        toolbar->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);

        for (auto id : {Command::Back, Command::Forward, Command::Up, Command::Home,
                        Command::Refresh, Command::Hidden, Command::Switch, Command::Exchange}) {
            if ((id == Command::Refresh) || (id == Command::Switch)) {
                toolbar->addSeparator();
            }
            toolbar->addAction(actions.at(id));
        }

        auto* spacer = new QWidget(toolbar);
        spacer->setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Preferred);
        toolbar->addWidget(spacer);

        if (copies) {
            toolbar->addAction(actions.at(Command::Jobs));
        }

        prompt = new QLineEdit();
        prompt->setReadOnly(true);
        prompt->setFocusPolicy(Qt::NoFocus);
        prompt->setObjectName("activePrompt");
        prompt->setAccessibleName(tr("Active directory"));
        prompt->setToolTip(tr("Working directory for the command"));

        auto* commandBar = new QHBoxLayout;
        commandBar->addWidget(prompt, 2);

        commandInput = new QLineEdit;
        commandInput->setObjectName("commandInput");
        commandInput->setMaxLength(8192);
#ifdef Q_OS_WIN
        commandInput->setPlaceholderText(tr("PowerShell command"));
#else
        commandInput->setPlaceholderText(tr("Shell command"));
#endif
        commandInput->setToolTip(tr("Enter runs the typed command in a terminal. Alt+F8 shows history."));

        connect(commandInput, &QLineEdit::returnPressed, this, &Impl::runCommand);
        commandBar->addWidget(commandInput, 3);

        if (!launcher) {
            commandInput->hide();
        }

        layout->addLayout(commandBar);

        auto* strip = new QHBoxLayout();
        strip->setSpacing(em / 5);

        for (auto id : {Command::View, Command::Edit, Command::Copy, Command::Move,
                        Command::NewFolder, Command::Delete, Command::Terminal, Command::Exit}) {
            auto* action = actions.at(id);
            action->setIconText(action->shortcut().toString(QKeySequence::NativeText) + "  " + action->text());
            auto* button = new QToolButton();
            button->setDefaultAction(action);
            functionButtons.emplace(id, button);
            button->setFocusPolicy(Qt::NoFocus);
            button->setToolButtonStyle(Qt::ToolButtonTextOnly);
            button->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
            button->setMinimumHeight(2 * em);
            strip->addWidget(button, id == Command::Move ? 3 : 2);
        }

        layout->addLayout(strip);
    }
};

constexpr bool MainWindow::Impl::listsEachCommandOnce(span<const CommandSpec> table) {
    std::array<bool, commandCount> seen{};

    for (const auto& spec : table) {
        auto& listed = seen[static_cast<size_t>(spec.id)];
        if (listed) {
            return false;
        }
        listed = true;
    }

    return table.size() == commandCount;
}

// One row for each command: title, shortcuts, when it is available, what it
// does, then an icon and a kind where they differ from the usual. To add a
// command, add its name to Command and a row here. Settings lists the
// shortcuts in this order.
span<const MainWindow::Impl::CommandSpec> MainWindow::Impl::commandTable() {
    static constexpr CommandSpec table[] = {
        {Command::Back, "Back", {"Alt+Left"}, &Impl::canBack,
         [](Impl& m) { m.navigator.back(m.workspace.active()); }, Glyph::Back},
        {Command::Forward, "Forward", {"Alt+Right"}, &Impl::canForward,
         [](Impl& m) { m.navigator.forward(m.workspace.active()); }, Glyph::Forward},
        {Command::Up, "Up", {"Backspace", "Ctrl+PgUp"}, &Impl::hasParent,
         [](Impl& m) { m.navigator.up(m.workspace.active()); }, Glyph::Up},
        {Command::Home, "Home", {"Alt+Home"}, &Impl::always,
         [](Impl& m) { m.navigator.open(m.workspace.active(), localPath(QDir::home().filesystemPath())); }, Glyph::Home},
        {Command::Refresh, "Refresh", {"Ctrl+R"}, &Impl::canRefresh,
         [](Impl& m) { m.refresh(); }, Glyph::Refresh},
        {Command::Hidden, "Hidden files", {"Ctrl+."}, &Impl::always,
         [](Impl& m) { m.active()->toggleHidden(); }, Glyph::Eye, Kind::Toggle},
        {Command::EditPath, "Edit path", {"Ctrl+L"}, &Impl::always,
         [](Impl& m) { m.active()->editPath(); }, Glyph::Edit},
        {Command::Switch, "Switch pane", {"Tab"}, &Impl::always,
         [](Impl& m) { m.switchPane(); }, Glyph::SwapFocus},
        {Command::Insert, "Toggle and advance", {"Ins"}, &Impl::always,
         [](Impl& m) { m.active()->table->toggle(true); }},
        {Command::Space, "Toggle mark", {"Space"}, &Impl::always,
         [](Impl& m) { m.active()->table->toggle(false); }},
        {Command::All, "Mark all", {"Ctrl+A"}, &Impl::always,
         [](Impl& m) { m.active()->table->markAll(true); }},
        {Command::Clear, "Clear marks", {"Ctrl+Num+-"}, &Impl::always,
         [](Impl& m) { m.active()->table->markAll(false); }},
        {Command::NewTab, "New tab", {"Ctrl+T"}, &Impl::always,
         [](Impl& m) { m.navigator.cloneTab(m.workspace.active()); }},
        {Command::CloseTab, "Close tab", {"Ctrl+W"}, &Impl::hasSeveralTabs,
         [](Impl& m) { m.navigator.closeTab(m.workspace.active()); }},
        {Command::NextTab, "Next tab", {"Ctrl+Tab"}, &Impl::hasSeveralTabs,
         [](Impl& m) { m.active()->cycle(1); }},
        {Command::PrevTab, "Previous tab", {"Ctrl+Shift+Tab"}, &Impl::hasSeveralTabs,
         [](Impl& m) { m.active()->cycle(-1); }},
        {Command::History, "Directory history", {"Ctrl+H"}, &Impl::always,
         [](Impl& m) { m.active()->showHistory(); }},
        {Command::Hotlist, "Directory hotlist", {"Ctrl+D"}, &Impl::always,
         [](Impl& m) { m.active()->showHotlist(); }},
        {Command::LeftDrive, "Left drive", {"Alt+F1"}, &Impl::always,
         [](Impl& m) { m.left->showDrives(); }},
        {Command::RightDrive, "Right drive", {"Alt+F2"}, &Impl::always,
         [](Impl& m) { m.right->showDrives(); }},
        {Command::Exchange, "Exchange", {"Ctrl+U"}, &Impl::always,
         [](Impl& m) { m.navigator.exchange(); }},
        {Command::Equalize, "Match inactive pane", {"Alt+Z"}, &Impl::hasLocation,
         [](Impl& m) { m.navigator.equalize(opposite(m.workspace.active())); }},
        {Command::Stack, "Stack panes", {}, &Impl::always,
         [](Impl& m) { m.orientPanes(); }, {}, Kind::Toggle},
        {Command::Search, "Quick search", {"Ctrl+S"}, &Impl::always,
         [](Impl& m) { m.active()->search(); }},
        {Command::Filter, "Quick filter", {"Ctrl+F"}, &Impl::always,
         [](Impl& m) { m.active()->filter(); }},
        {Command::SortName, "Sort by name", {"Ctrl+F3"}, &Impl::always,
         [](Impl& m) { m.active()->sort(EntryModel::Name); }},
        {Command::SortExt, "Sort by extension", {"Ctrl+F4"}, &Impl::always,
         [](Impl& m) { m.active()->sort(EntryModel::Extension); }},
        {Command::SortDate, "Sort by date", {"Ctrl+F5"}, &Impl::always,
         [](Impl& m) { m.active()->sort(EntryModel::Date); }},
        {Command::SortSize, "Sort by size", {"Ctrl+F6"}, &Impl::always,
         [](Impl& m) { m.active()->sort(EntryModel::Size); }},
        {Command::Invert, "Invert marks", {"Num+*"}, &Impl::always,
         [](Impl& m) { m.active()->table->invert(); }},
        {Command::MarkMask, "Mark by mask", {"Num++"}, &Impl::always,
         [](Impl& m) { m.markByMask(true); }},
        {Command::UnmarkMask, "Unmark by mask", {"Num+-"}, &Impl::always,
         [](Impl& m) { m.markByMask(false); }},
        {Command::View, "View", {"F3"}, &Impl::canUseFiles,
         [](Impl& m) { m.showPreview(false); }},
        {Command::ViewCursor, "View current file", {"Shift+F3"}, &Impl::canUseFiles,
         [](Impl& m) { m.showPreview(true); }},
        {Command::Edit, "Edit", {"F4"}, &Impl::canUseFiles,
         [](Impl& m) { m.editCurrentFile(m.preferences.preferExternalEditor); }},
        {Command::CreateText, "New text file", {"Shift+F4"}, &Impl::canUseFiles,
         [](Impl& m) { m.createTextFile(); }},
        {Command::EditExternal, "Edit in external program", {}, &Impl::canEditExternally,
         [](Impl& m) { m.editCurrentFile(true); }},
        {Command::Open, "Open with default application", {}, &Impl::canLaunch,
         [](Impl& m) { m.openCurrent(); }},
        {Command::FindFiles, "Find files", {"Alt+F7"}, &Impl::canUseFiles,
         [](Impl& m) { m.findFiles(); }},
        {Command::CompareDirectories, "Compare directories", {"Shift+F2"}, &Impl::canCompare,
         [](Impl& m) { m.compareDirectories(); }},
        {Command::Settings, "Settings", {}, &Impl::always,
         [](Impl& m) { m.editSettings(); }},
        {Command::CommandHistory, "Command history", {"Alt+F8"}, &Impl::hasLauncher,
         [](Impl& m) { m.showCommands(); }, {}, Kind::Window},
        {Command::FocusCommand, "Focus command line", {"Ctrl+Shift+P"}, &Impl::canLaunch,
         [](Impl& m) { m.commandInput->setFocus(); }},
        {Command::InsertName, "Insert filename in command", {"Ctrl+Return"}, &Impl::canLaunch,
         [](Impl& m) { m.insertName(); }},
        {Command::InsertPath, "Insert path in command", {"Ctrl+P"}, &Impl::canLaunch,
         [](Impl& m) { m.insertCommandText(displayPath(m.tab().location->path)); }},
        {Command::Copy, "Copy", {"F5"}, &Impl::canCopy,
         [](Impl& m) { m.copies->begin(Operation::Copy); }},
        {Command::CopyAs, "Copy here as…", {"Shift+F5"}, &Impl::canChange,
         [](Impl& m) { m.copies->begin(Operation::Copy, true); }},
        {Command::CreateArchive, "Create archive…", {"Alt+F5"}, &Impl::canChange,
         [](Impl& m) { m.copies->begin(Operation::CreateArchive); }},
        {Command::Jobs, "File operations", {"Alt+V"}, &Impl::hasQueue,
         [](Impl& m) { m.copies->showJobs(); }, {}, Kind::Window},
        {Command::Move, "Move/Rename", {"F6"}, &Impl::canMove,
         [](Impl& m) { m.copies->begin(Operation::Move); }},
        {Command::Rename, "Rename in place", {"F2", "Shift+F6"}, &Impl::canChange,
         [](Impl& m) { m.copies->begin(Operation::Rename); }},
        {Command::NewFolder, "Directory", {"F7"}, &Impl::canChange,
         [](Impl& m) { m.copies->begin(Operation::MakeDirectory); }},
        {Command::Delete, "Delete", {"F8", "Delete"}, &Impl::canChange,
         [](Impl& m) { m.remove(false); }},
        {Command::DeleteAlternate, "Delete using alternate mode", {"Shift+F8", "Shift+Delete"}, &Impl::canChange,
         [](Impl& m) { m.remove(true); }},
        {Command::ClipboardCopy, "Copy files to clipboard", {"Ctrl+C"}, &Impl::canChange,
         [](Impl& m) { m.copyToClipboard(); }},
        {Command::Paste, "Paste files", {"Ctrl+V"}, &Impl::canChange,
         [](Impl& m) { m.paste(); }},
        // Only its check mark matters. remove() and session() read it.
        {Command::RecycleDefault, "Use Trash by default", {}, &Impl::hasQueue,
         [](Impl&) {}, {}, Kind::Toggle},
        {Command::Terminal, "Terminal", {"F9"}, &Impl::canLaunch,
         [](Impl& m) { m.openTerminal(); }},
        {Command::Exit, "Exit", {"Alt+X"}, &Impl::always,
         [](Impl& m) { m.window.close(); }, {}, Kind::Window},
    };

    static_assert(listsEachCommandOnce(table), "Every command needs exactly one row");

    return table;
}

MainWindow::MainWindow(Workspace& workspace, Navigator& navigator,
                       Location left, Location right)
    : MainWindow(workspace, navigator, Session{}) {
    navigator.open(Side::Left, std::move(left));
    navigator.open(Side::Right, std::move(right));
}

MainWindow::MainWindow(Workspace& workspace, Navigator& navigator, const Session& saved,
                       app::CopyQueue* copies, IFileTasks* files, ILauncher* launcher,
                       PreferencesSaver savePreferences)
    : impl_(std::make_unique<Impl>(*this, workspace, navigator, copies, files, launcher, saved.preferences,
                                   std::move(savePreferences))) {
    setWindowTitle(tr("QDC — Dual-pane file browser"));
    const int em = fontMetrics().height();
    resize(QSize(em * 80, em * 44).boundedTo(screen()->availableGeometry().size() * 0.9));

    if (!saved.geometry.empty()) {
        restoreGeometry(QByteArray::fromStdString(saved.geometry));
    }

    impl_->actions.at(Command::Stack)->setChecked(saved.stacked);
    impl_->actions.at(Command::RecycleDefault)->setChecked(saved.recycleByDefault);
    impl_->orientPanes();
    const auto first = qRound(saved.split * 10000);
    impl_->splitter->setSizes({first, 10000 - first});

    for (auto side : {Side::Left, Side::Right}) {
        auto* table = impl_->pane(side)->table;
        table->restoreColumnWidths(saved.panes[static_cast<size_t>(side)].widths);
        navigator.selectTab(side, workspace.pane(side).selected);
    }
}

void MainWindow::setDrives(const vector<app::Drive>& drives) {
    impl_->left->setDrives(drives);
    impl_->right->setDrives(drives);
}

Session MainWindow::session() const {
    auto saved = impl_->workspace.snapshot();
    saved.preferences = impl_->preferences;
    saved.recycleByDefault = impl_->actions.at(Command::RecycleDefault)->isChecked();
    saved.geometry = saveGeometry().toStdString();
    saved.stacked = impl_->splitter->orientation() == Qt::Vertical;
    const auto sizes = impl_->splitter->sizes();

    if ((sizes.size() == 2) && (sizes[0] + sizes[1] > 0)) {
        saved.split = double(sizes[0]) / (sizes[0] + sizes[1]);
    }

    for (auto side : {Side::Left, Side::Right}) {
        saved.panes[static_cast<size_t>(side)].widths = impl_->pane(side)->table->columnWidths();
    }

    return saved;
}

void MainWindow::closeEvent(QCloseEvent* event) {
    if (impl_->copies && !impl_->copies->allowClose()) {
        event->ignore();
        return;
    }

    if (!closeDocumentWindows(this)) {
        event->ignore();
        return;
    }

    QMainWindow::closeEvent(event);
}

MainWindow::~MainWindow() = default;
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
