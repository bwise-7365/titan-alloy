#include <qdc/ui/MainWindow.hpp>
#include "PaneWidget.hpp"
#include "Icons.hpp"
#include "CopyPanel.hpp"
#include "DocumentWindow.hpp"
#include "PreferencesDialog.hpp"
#include "SearchWindow.hpp"
#include "ComparisonWindow.hpp"
#include <QCloseEvent>
#include <QClipboard>
#include <QMimeData>
#include <QAction>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QMessageBox>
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
#include <map>

using qdc::app::Operation;

namespace qdc::ui {
using app::Side;
namespace {
enum class Command {
    Back, Forward, Up, Home, Refresh, Hidden, EditPath, Switch,
    NewTab, CloseTab, NextTab, PrevTab, History, Hotlist, LeftDrive, RightDrive,
    Exchange, Equalize, Stack, Search, Filter, SortName, SortExt, SortDate, SortSize,
    FindFiles, CompareDirectories, Settings, Open, ViewCursor, CreateText, EditExternal, CommandHistory, FocusCommand, InsertName, InsertPath,
    Invert, MarkMask, UnmarkMask, Insert, Space, All, Clear, View, Edit, Copy, CopyAs, CreateArchive, Jobs, Move, Rename, NewFolder, Delete, DeleteAlternate, ClipboardCopy, Paste, RecycleDefault, Terminal, Exit
};
}

struct MainWindow::Impl : QObject {
    MainWindow& window;
    app::Workspace& workspace;
    app::Navigator& navigator;
    CopyPanel* copies = nullptr;
    QSplitter* splitter;
    QLineEdit* prompt;
    QLineEdit* commandInput;
    app::IFileTasks* files;
    app::ILauncher* launcher;
    app::Preferences preferences;
    MainWindow::PreferencesSaver savePreferences;
    std::vector<Shortcut> shortcuts;
    std::map<Command, QToolButton*> functionButtons;
    PaneWidget* left;
    PaneWidget* right;
    std::map<Command, QAction*> actions;

    PaneWidget* pane(Side side) const { return side == Side::Left ? left : right; }
    PaneWidget* active() const { return pane(workspace.active()); }

    Impl(MainWindow& owner, app::Workspace& state, app::Navigator& nav, app::CopyQueue* queue,
         app::IFileTasks* tasks, app::ILauncher* launch, app::Preferences settings, MainWindow::PreferencesSaver save)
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

        for (auto* panel : {left, right}) {
            panel->table->switchPane = [this] { actions.at(Command::Switch)->trigger(); };
            auto* table = panel->table;
            if (copies) {
                table->setDragDropMode(QAbstractItemView::DragDrop);
                table->setDefaultDropAction(Qt::CopyAction);
                const auto side = panel == left ? Side::Left : Side::Right;
                table->dragFiles = [this] { return copies->fileUrls(); };
                table->importFiles = [this, side](const auto& urls, const auto& folder) {
                    copies->importFiles(urls, side, folder);
                };
            }
            const auto side = panel == left ? Side::Left : Side::Right;
            table->enter = [this, side](const auto& entry) {
                if (entry.kind != domain::Kind::File) {
                    navigator.enter(side, entry);
                } else if (!navigator.enterArchive(side, entry) && launcher) {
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
        activate(workspace.active());
        active()->table->setFocus();
    }

    ~Impl() override { navigator.changed = {}; }

    bool eventFilter(QObject* watched, QEvent* event) override {
        if ((event->type() == QEvent::MouseButtonPress) || (event->type() == QEvent::FocusIn)) {
            auto* widget = qobject_cast<QWidget*>(watched);
            const auto side = (widget == left) || left->isAncestorOf(widget) ? Side::Left : Side::Right;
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
        const auto& tab = workspace.tab(workspace.active());

        for (auto id : {Command::View, Command::ViewCursor, Command::Edit, Command::CreateText, Command::FindFiles}) {
            actions.at(id)->setEnabled(files && readyLocal(tab));
        }

        actions.at(Command::CompareDirectories)->setEnabled(files && readyLocal(workspace.tab(Side::Left)) &&
                                                            readyLocal(workspace.tab(Side::Right)));
        actions.at(Command::Open)->setEnabled(launcher && readyLocal(tab));
        actions.at(Command::Terminal)->setEnabled(launcher && readyLocal(tab));
        actions.at(Command::EditExternal)->setEnabled(launcher && !preferences.externalEditor.empty() && readyLocal(tab));
        actions.at(Command::InsertName)->setEnabled(launcher && readyLocal(tab));
        actions.at(Command::InsertPath)->setEnabled(launcher && readyLocal(tab));
        actions.at(Command::FocusCommand)->setEnabled(launcher && readyLocal(tab));
        commandInput->setEnabled(launcher && readyLocal(tab));

        for (auto id : {Command::CopyAs, Command::CreateArchive, Command::Rename, Command::NewFolder, Command::Delete,
                        Command::DeleteAlternate, Command::ClipboardCopy, Command::Paste}) {
            actions.at(id)->setEnabled(copies && readyLocal(tab));
        }

        actions.at(Command::Copy)->setEnabled(copies && ready(tab) &&
                                             readyLocal(workspace.tab(app::opposite(workspace.active()))));
        actions.at(Command::Move)->setEnabled(readyLocal(tab) && actions.at(Command::Copy)->isEnabled());
        actions.at(Command::Up)->setEnabled(tab.location && tab.location->parent());
        actions.at(Command::Back)->setEnabled(tab.canBack());
        actions.at(Command::Forward)->setEnabled(tab.canForward());
        actions.at(Command::Refresh)->setEnabled(tab.location.has_value() || tab.failed.has_value());
        actions.at(Command::Hidden)->setChecked(tab.view.showHidden);
        const bool multiple = workspace.pane(workspace.active()).tabs.size() > 1;

        for (auto id : {Command::CloseTab, Command::NextTab, Command::PrevTab}) {
            actions.at(id)->setEnabled(multiple);
        }

        actions.at(Command::Equalize)->setEnabled(tab.location.has_value());
        const auto text = tab.location ? displayLocation(*tab.location) + "  >" : QString{};

        if (text != prompt->text()) {
            prompt->setText(text);
            prompt->setCursorPosition(text.size());
        }
    }

    void dispatch(Command command) {
        const auto side = workspace.active();
        auto& tab = workspace.tab(side);
        auto* table = active()->table;

        switch (command) {
        case Command::Up: navigator.up(side); break;
        case Command::Back: navigator.back(side); break;
        case Command::Forward: navigator.forward(side); break;
        case Command::Home: navigator.open(side, domain::localPath(QDir::home().filesystemPath())); break;
        case Command::Refresh:
            if (tab.failed) {
                navigator.retry(side);
            }
            else {
                navigator.refresh(side);
            }
            break;
        case Command::EditPath: active()->editPath(); break;
        case Command::Hidden: active()->toggleHidden(); break;
        case Command::Switch:
            activate(app::opposite(side));
            active()->table->setFocus();
            break;
        case Command::NewTab: navigator.cloneTab(side); break;
        case Command::CloseTab: navigator.closeTab(side); break;
        case Command::NextTab: active()->cycle(1); break;
        case Command::PrevTab: active()->cycle(-1); break;
        case Command::History: active()->showHistory(); break;
        case Command::Hotlist: active()->showHotlist(); break;
        case Command::LeftDrive: left->showDrives(); break;
        case Command::RightDrive: right->showDrives(); break;
        case Command::Exchange: navigator.exchange(); break;
        case Command::Equalize: navigator.equalize(app::opposite(side)); break;
        case Command::Stack:
            splitter->setOrientation(actions.at(command)->isChecked() ? Qt::Vertical : Qt::Horizontal);
            break;
        case Command::Search: active()->search(); break;
        case Command::Filter: active()->filter(); break;
        case Command::SortName: active()->sort(EntryModel::Name); break;
        case Command::SortExt: active()->sort(EntryModel::Extension); break;
        case Command::SortDate: active()->sort(EntryModel::Date); break;
        case Command::SortSize: active()->sort(EntryModel::Size); break;
        case Command::Invert: table->invert(); break;
        case Command::MarkMask:
        case Command::UnmarkMask: {
            const auto mask = QInputDialog::getText(&window, actions.at(command)->text(),
                tr("Filename patterns separated by ;   (e.g. *.cpp;*.hpp)"), QLineEdit::Normal, "*");
            if (!mask.isEmpty()) {
                table->markMask(mask, command == Command::MarkMask);
            }
            break;
        }
        case Command::Insert: table->toggle(true); break;
        case Command::Space: table->toggle(false); break;
        case Command::All: table->markAll(true); break;
        case Command::Clear: table->markAll(false); break;
        case Command::Copy:
        case Command::CopyAs: copies->begin(Operation::Copy, command == Command::CopyAs); break;
        case Command::CreateArchive: copies->begin(Operation::CreateArchive); break;
        case Command::Move: copies->begin(Operation::Move); break;
        case Command::Rename: copies->begin(Operation::Rename); break;
        case Command::NewFolder: copies->begin(Operation::MakeDirectory); break;
        case Command::Delete:
        case Command::DeleteAlternate: {
            const bool recycle = actions.at(Command::RecycleDefault)->isChecked() ^
                                 (command == Command::DeleteAlternate);
            copies->begin(recycle ? Operation::Recycle : Operation::Delete);
            break;
        }
        case Command::ClipboardCopy: {
            auto urls = copies->fileUrls();
            if (!urls.empty()) {
                auto* data = new QMimeData;
                data->setUrls(urls);
                QApplication::clipboard()->setMimeData(data);
            }
            break;
        }
        case Command::Paste:
            if (auto* data = QApplication::clipboard()->mimeData()) {
                copies->importFiles(data->urls(), side);
            }
            break;
        case Command::RecycleDefault: break;
        case Command::Jobs: copies->showJobs(); break;
        case Command::View: showPreview(false); break;
        case Command::ViewCursor: showPreview(true); break;
        case Command::Edit: showEditor(false, preferences.preferExternalEditor); break;
        case Command::CreateText: showEditor(true, false); break;
        case Command::EditExternal: showEditor(false, true); break;
        case Command::Open:
            if (tab.listing && tab.selection.cursor) {
                const auto entry = std::ranges::find(*tab.listing, *tab.selection.cursor, &domain::Entry::name);
                if ((entry != tab.listing->end()) && (entry->kind == domain::Kind::File)) {
                    openLocalEntry(side, entry->name);
                    break;
                }
            }
            table->openCurrent();
            break;
        case Command::FindFiles:
            if (readyLocal(tab)) {
                searchFiles(&window, *files, *tab.location, tab.view.showHidden,
                            [this, side](domain::Path path) {
                    activate(side);
                    pane(side)->table->setFocus();
                    navigator.open(side, domain::localPath(path.parent_path()), path.filename());
                });
            }
            break;
        case Command::CompareDirectories: {
            const auto& leftTab = workspace.tab(Side::Left);
            const auto& rightTab = workspace.tab(Side::Right);
            if (files && readyLocal(leftTab) && readyLocal(rightTab)) {
                showComparison(&window, *files, {*leftTab.location, *rightTab.location},
                               [this](Side destination, const domain::Path& path, bool hidden) {
                    window.raise();
                    window.activateWindow();
                    activate(destination);
                    pane(destination)->revealItem(path, hidden);
                });
            }
            break;
        }
        case Command::Settings:
            editPreferences(&window, preferences, actions.at(Command::RecycleDefault)->isChecked(), shortcuts,
                            [this](const auto& draft, bool recycle) { return applyPreferences(draft, recycle); });
            break;
        case Command::Terminal:
            if (!launcher->terminal(*tab.location)) {
                launchError(tr("Could not start a terminal in the active directory."));
            }
            break;
        case Command::CommandHistory: showCommands(); break;
        case Command::FocusCommand: commandInput->setFocus(); break;
        case Command::InsertName:
            if (tab.selection.cursor && (*tab.selection.cursor != "..")) {
                insertCommandText(displayPath(*tab.selection.cursor));
            }
            break;
        case Command::InsertPath: insertCommandText(displayPath(tab.location->path)); break;
        case Command::Exit: window.close(); break;
        default: break; // Unavailable commands never reach a file or process service.
        }
    }

    static bool ready(const app::TabState& state) {
        return state.location && !state.error && !state.pending;
    }

    static bool readyLocal(const app::TabState& state) {
        return ready(state) && state.location->local();
    }

    void openLocalEntry(Side side, const domain::EntryKey& name) {
        const auto& tab = workspace.tab(side);
        if (launcher && readyLocal(tab) && !launcher->open(tab.location->path / name)) {
            launchError(tr("Could not open the file association."));
        }
    }

    void launchError(const QString& message) {
        QMessageBox::warning(&window, tr("Launch failed"), message);
    }

    void showPreview(bool cursorOnly) {
        const auto plan = workspace.proposeCopy(true, cursorOnly);
        std::vector<domain::Path> paths;

        if (plan) {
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

    void showEditor(bool create, bool external) {
        const auto& tab = workspace.tab(workspace.active());
        domain::Path path;

        if (create) {
            const auto requested = QInputDialog::getText(&window, tr("New text file"), tr("File name"));
            if (requested.isEmpty()) {
                return;
            }
            const auto name = QFile(requested).filesystemFileName();
            if (name.has_parent_path() || (name == ".") || (name == "..")) {
                QMessageBox::warning(&window, tr("New text file"), tr("Enter a name in the current directory."));
                return;
            }
            path = tab.location->path / name;
        } else if (auto plan = workspace.proposeCopy(true, true);
                   plan && plan->items.front().expected && (plan->items.front().expected->kind == domain::Kind::File)) {
            path = plan->source.path / plan->items.front().name;
        }

        if (path.empty()) {
            QMessageBox::information(&window, tr("Edit file"), tr("Select an ordinary file."));
            return;
        }

        if (external) {
            if (!launcher || !launcher->editor(preferences.externalEditor, path)) {
                launchError(tr("Could not start the external editor. Check Settings."));
            }
            return;
        }

        editFile(&window, *files, path, create, [this](const auto& saved) {
            for (auto side : {Side::Left, Side::Right}) {
                const auto& visible = workspace.tab(side);
                if (readyLocal(visible) && (visible.location->path == saved.parent_path())) {
                    navigator.refresh(side);
                }
            }
        });
    }

    void runCommand() {
        const auto& tab = workspace.tab(workspace.active());
        const auto input = commandInput->text().trimmed();

        if (!launcher || !readyLocal(tab) || input.isEmpty()) {
            return;
        }

        const auto text = input.toStdString();

        if (!launcher->command(*tab.location, text)) {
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

    bool applyPreferences(const app::Preferences& draft, bool recycle) {
        auto saved = window.session();
        saved.preferences = draft;
        saved.recycleByDefault = recycle;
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
            const auto title = action->text();
            action->setIconText(key.isEmpty() ? title : key + "  " + title);
            button->setToolTip(action->iconText());
        }
    }

    void createActions() {
        auto add = [this](Command id, const char* title, const char* binding,
                          std::optional<Glyph> glyph = {}, bool enabled = true) {
            auto* action = new QAction(tr(title), &window);
            actions.emplace(id, action);
            action->setObjectName(title);
            action->setEnabled(enabled);
            if (glyph) {
                action->setIcon(icon(*glyph));
            }
            if ((id == Command::Hidden) || (id == Command::Stack) || (id == Command::RecycleDefault)) {
                action->setCheckable(true);
            }
            action->setShortcut(QKeySequence(binding));
            if (id == Command::Up) {
                action->setShortcuts({QKeySequence(Qt::Key_Backspace), QKeySequence("Ctrl+PgUp")});
            }
            if (id == Command::Rename) {
                action->setShortcuts({QKeySequence(Qt::Key_F2), QKeySequence("Shift+F6")});
            }
            if (id == Command::Delete) {
                action->setShortcuts({QKeySequence(Qt::Key_F8), QKeySequence(Qt::Key_Delete)});
            }
            if (id == Command::DeleteAlternate) {
                action->setShortcuts({QKeySequence("Shift+F8"), QKeySequence("Shift+Delete")});
            }
            if ((id == Command::Exit) || (id == Command::Jobs) || (id == Command::CommandHistory)) {
                window.addAction(action);
            } else {
                action->setShortcutContext(Qt::WidgetShortcut);
                left->table->addAction(action);
                right->table->addAction(action);
            }
            if ((id != Command::Switch) && !action->shortcuts().empty()) {
                shortcuts.push_back({action->objectName(), action->text(), action->shortcuts()});
            }
            connect(action, &QAction::triggered, this, [this, id] { dispatch(id); });
        };
        add(Command::Back, "Back", "Alt+Left", Glyph::Back);
        add(Command::Forward, "Forward", "Alt+Right", Glyph::Forward);
        add(Command::Up, "Up", "Backspace", Glyph::Up);
        add(Command::Home, "Home", "Alt+Home", Glyph::Home);
        add(Command::Refresh, "Refresh", "Ctrl+R", Glyph::Refresh);
        add(Command::Hidden, "Hidden files", "Ctrl+.", Glyph::Eye);
        add(Command::EditPath, "Edit path", "Ctrl+L", Glyph::Edit);
        add(Command::Switch, "Switch pane", "Tab", Glyph::SwapFocus);
        add(Command::Insert, "Toggle and advance", "Ins");
        add(Command::Space, "Toggle mark", "Space");
        add(Command::All, "Mark all", "Ctrl+A");
        add(Command::Clear, "Clear marks", "Ctrl+Num+-");
        add(Command::NewTab, "New tab", "Ctrl+T");
        add(Command::CloseTab, "Close tab", "Ctrl+W");
        add(Command::NextTab, "Next tab", "Ctrl+Tab");
        add(Command::PrevTab, "Previous tab", "Ctrl+Shift+Tab");
        add(Command::History, "Directory history", "Ctrl+H");
        add(Command::Hotlist, "Directory hotlist", "Ctrl+D");
        add(Command::LeftDrive, "Left drive", "Alt+F1");
        add(Command::RightDrive, "Right drive", "Alt+F2");
        add(Command::Exchange, "Exchange", "Ctrl+U");
        add(Command::Equalize, "Match inactive pane", "Alt+Z");
        add(Command::Stack, "Stack panes", "");
        add(Command::Search, "Quick search", "Ctrl+S");
        add(Command::Filter, "Quick filter", "Ctrl+F");
        add(Command::SortName, "Sort by name", "Ctrl+F3");
        add(Command::SortExt, "Sort by extension", "Ctrl+F4");
        add(Command::SortDate, "Sort by date", "Ctrl+F5");
        add(Command::SortSize, "Sort by size", "Ctrl+F6");
        add(Command::Invert, "Invert marks", "Num+*");
        add(Command::MarkMask, "Mark by mask", "Num++");
        add(Command::UnmarkMask, "Unmark by mask", "Num+-");
        add(Command::View, "View", "F3", {}, files != nullptr);
        add(Command::ViewCursor, "View current file", "Shift+F3", {}, files != nullptr);
        add(Command::Edit, "Edit", "F4", {}, files != nullptr);
        add(Command::CreateText, "New text file", "Shift+F4", {}, files != nullptr);
        add(Command::EditExternal, "Edit in external program", "", {}, launcher != nullptr);
        add(Command::Open, "Open with default application", "", {}, launcher != nullptr);
        add(Command::FindFiles, "Find files", "Alt+F7", {}, files != nullptr);
        add(Command::CompareDirectories, "Compare directories", "Shift+F2", {}, files != nullptr);
        add(Command::Settings, "Settings", "");
        add(Command::CommandHistory, "Command history", "Alt+F8", {}, launcher != nullptr);
        add(Command::FocusCommand, "Focus command line", "Ctrl+Shift+P", {}, launcher != nullptr);
        add(Command::InsertName, "Insert filename in command", "Ctrl+Return", {}, launcher != nullptr);
        add(Command::InsertPath, "Insert path in command", "Ctrl+P", {}, launcher != nullptr);
        add(Command::Copy, "Copy", "F5", {}, copies != nullptr);
        add(Command::CopyAs, "Copy here as…", "Shift+F5", {}, copies != nullptr);
        add(Command::CreateArchive, "Create archive…", "Alt+F5", {}, copies != nullptr);
        add(Command::Jobs, "File operations", "Alt+V", {}, copies != nullptr);
        add(Command::Move, "Move/Rename", "F6", {}, copies != nullptr);
        add(Command::Rename, "Rename in place", "F2", {}, copies != nullptr);
        add(Command::NewFolder, "Directory", "F7", {}, copies != nullptr);
        add(Command::Delete, "Delete", "F8", {}, copies != nullptr);
        add(Command::DeleteAlternate, "Delete using alternate mode", "Shift+F8", {}, copies != nullptr);
        add(Command::ClipboardCopy, "Copy files to clipboard", "Ctrl+C", {}, copies != nullptr);
        add(Command::Paste, "Paste files", "Ctrl+V", {}, copies != nullptr);
        add(Command::RecycleDefault, "Use Trash by default", "", {}, copies != nullptr);
        add(Command::Terminal, "Terminal", "F9", {}, launcher != nullptr);
        add(Command::Exit, "Exit", "Alt+X");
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

MainWindow::MainWindow(app::Workspace& workspace, app::Navigator& navigator,
                       domain::Location left, domain::Location right)
    : MainWindow(workspace, navigator, app::Session{}) {
    navigator.open(Side::Left, std::move(left));
    navigator.open(Side::Right, std::move(right));
}

MainWindow::MainWindow(app::Workspace& workspace, app::Navigator& navigator, const app::Session& saved,
                       app::CopyQueue* copies, app::IFileTasks* files, app::ILauncher* launcher,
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
    impl_->splitter->setOrientation(saved.stacked ? Qt::Vertical : Qt::Horizontal);
    const auto first = qRound(saved.split * 10000);
    impl_->splitter->setSizes({first, 10000 - first});

    for (auto side : {Side::Left, Side::Right}) {
        auto* table = impl_->pane(side)->table;
        const auto& widths = saved.panes[static_cast<std::size_t>(side)].widths;
        for (int i = 0; i < 4; ++i) {
            if (widths[i]) {
                table->setColumnWidth(i + 1, widths[i]);
            }
        }
        navigator.selectTab(side, workspace.pane(side).selected);
    }
}

void MainWindow::setDrives(const std::vector<app::Drive>& drives) {
    impl_->left->setDrives(drives);
    impl_->right->setDrives(drives);
}

app::Session MainWindow::session() const {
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
        auto& widths = saved.panes[static_cast<std::size_t>(side)].widths;
        for (int i = 0; i < 4; ++i) {
            widths[i] = impl_->pane(side)->table->columnWidth(i + 1);
        }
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
