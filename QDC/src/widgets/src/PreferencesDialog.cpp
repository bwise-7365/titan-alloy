#include "PreferencesDialog.hpp"
#include "PathText.hpp"
#include "FileTableView.hpp"
#include <QCheckBox>
#include <QColorDialog>
#include <QComboBox>
#include <QDialog>
#include <QFile>
#include <QFileDialog>
#include <QFontComboBox>
#include <QFontDatabase>
#include <QFontInfo>
#include <QFormLayout>
#include <QHBoxLayout>
#include <QHeaderView>
#include <QKeySequenceEdit>
#include <QLabel>
#include <QLineEdit>
#include <QPixmap>
#include <QPushButton>
#include <QSignalBlocker>
#include <QSpinBox>
#include <QTableWidget>
#include <QTabWidget>
#include <QVBoxLayout>

namespace qdc::ui {
QList<QKeySequence> keysFor(const Shortcut& shortcut, const app::Preferences& settings) {
    const auto found = settings.shortcuts.find(shortcut.name.toStdString());

    if (found == settings.shortcuts.end()) {
        return shortcut.defaults;
    }

    if (found->second.empty()) {
        return {};
    }

    return {QKeySequence::fromString(QString::fromStdString(found->second), QKeySequence::PortableText)};
}

bool validShortcuts(const std::vector<Shortcut>& shortcuts, const app::Preferences& settings) {
    QList<QKeySequence> used;

    for (const auto& shortcut : shortcuts) {
        for (const auto& key : keysFor(shortcut, settings)) {
            if ((key.count() != 1) || key.isEmpty() || used.contains(key) ||
                (key == QKeySequence(Qt::Key_Tab)) || (key == QKeySequence(Qt::Key_Return)) ||
                (key == QKeySequence(Qt::Key_Enter)) || (key == QKeySequence(Qt::Key_Escape))) {
                return false;
            }
            used.append(key);
        }
    }

    return true;
}

namespace {
using namespace app;

// One step below the smallest size stands for the system's own size.
constexpr int systemSize = fileListFontMinPoints - 1;

QCheckBox* checkbox(const QString& text, const char* name) {
    auto* control = new QCheckBox(text);
    control->setObjectName(name);
    return control;
}

class ColorChoice final : public QWidget {
public:
    ColorChoice(const QString& title, const char* name, QPalette::ColorRole role) {
        auto* layout = new QHBoxLayout(this);
        layout->setContentsMargins(0, 0, 0, 0);
        choose_->setObjectName(name);
        choose_->setAccessibleName(title);
        layout->addWidget(choose_, 1);
        layout->addWidget(reset_);
        setFocusProxy(choose_);

        connect(choose_, &QPushButton::clicked, this, [this, title, role] {
            const auto initial = value_ ? QColor::fromRgb(*value_) : palette().color(role);
            const auto selected = QColorDialog::getColor(initial, this, title, QColorDialog::DontUseNativeDialog);
            if (selected.isValid()) {
                setValue(selected.rgb() & 0x00ffffffu);
            }
        });
        connect(reset_, &QPushButton::clicked, this, [this] { setValue(std::nullopt); });
    }

    std::optional<std::uint32_t> value() const { return value_; }

    void setValue(std::optional<std::uint32_t> value) {
        value_ = value;
        reset_->setEnabled(value.has_value());
        if (value) {
            const auto color = QColor::fromRgb(*value);
            QPixmap swatch(choose_->iconSize());
            swatch.fill(color);
            choose_->setIcon(QIcon(swatch));
            choose_->setText(color.name());
        }
        else {
            choose_->setIcon({});
            choose_->setText(tr("Automatic"));
        }
    }

private:
    QPushButton* choose_ = new QPushButton;
    QPushButton* reset_ = new QPushButton(tr("Use automatic"));
    std::optional<std::uint32_t> value_;
};

class SettingsDialog final : public QDialog {
public:
    using Apply = std::function<bool(const Preferences&, bool)>;
    SettingsDialog(QWidget* owner, const Preferences& settings, bool recycleByDefault,
                   const std::vector<Shortcut>& shortcuts, Apply apply)
        : QDialog(owner), initial_{settings, recycleByDefault}, applied_(initial_),
          shortcuts_(shortcuts), apply_(std::move(apply)) {
        setObjectName("preferences");
        setWindowTitle(tr("Settings"));
        const int em = fontMetrics().height();
        resize(em * 48, em * 31);
        auto* layout = new QVBoxLayout(this);
        tabs_ = new QTabWidget;
        tabs_->setObjectName("settingsTabs");
        layout->addWidget(tabs_, 1);
        addFilePanelsTab();
        addFontsTab();
        addBehaviorTab();
        addShortcutsTab();
        for (const auto tab : {FilePanels, Fonts, Behavior, Shortcuts}) {
            loadTab(tab, initial_);
        }

        status_ = new QLabel;
        status_->setObjectName("settingsStatus");
        status_->setTextFormat(Qt::PlainText);
        status_->setWordWrap(true);
        layout->addWidget(status_);
        auto* buttons = new QHBoxLayout;
        layout->addLayout(buttons);
        const auto addButton = [buttons](const QString& label, const char* name) {
            auto* button = new QPushButton(label);
            button->setObjectName(name);
            buttons->addWidget(button);
            return button;
        };
        auto* defaults = addButton(tr("Default"), "settingsDefault");
        buttons->addStretch(1);
        auto* cancel = addButton(tr("Cancel"), "settingsCancel");
        auto* applyButton = addButton(tr("Apply"), "settingsApply");
        auto* dismiss = addButton(tr("Dismiss"), "settingsDismiss");
        applyButton->setDefault(true);
        cancel->setToolTip(tr("Restore and save this tab's settings from when the dialog opened."));
        defaults->setToolTip(tr("Restore and save this tab's default settings."));
        dismiss->setToolTip(tr("Close Settings without saving any pending edits."));
        connect(applyButton, &QPushButton::clicked, this, [this] { commitTab(); });
        connect(cancel, &QPushButton::clicked, this, [this] { commitTab(&initial_); });
        connect(defaults, &QPushButton::clicked, this, [this] {
            const Values defaults;
            commitTab(&defaults);
        });
        connect(dismiss, &QPushButton::clicked, this, &QDialog::reject);
        connect(tabs_, &QTabWidget::currentChanged, status_, &QLabel::clear);
    }

private:
    enum Tab { FilePanels, Fonts, Behavior, Shortcuts };

    struct Values {
        Preferences preferences;
        bool recycleByDefault = Session{}.recycleByDefault;
    };

    const Values initial_;
    Values applied_;
    const std::vector<Shortcut>& shortcuts_;
    Apply apply_;
    std::map<std::string, std::string> editedShortcuts_;
    QTabWidget* tabs_;
    QLabel* status_;
    QCheckBox *hidden_, *rows_, *columns_, *striping_, *systemFamily_, *preferEditor_, *remember_, *recycle_;
    QComboBox *inactive_, *style_;
    ColorChoice *activeColor_, *inactiveColor_, *textColor_;
    QFontComboBox* family_;
    QSpinBox* size_;
    QLineEdit* editor_;
    QTableWidget* keys_;

    QFormLayout* addFormTab(const QString& title) {
        auto* page = new QWidget;
        tabs_->addTab(page, title);
        return new QFormLayout(page);
    }

    void addFilePanelsTab() {
        auto* form = addFormTab(tr("File Panels"));
        hidden_ = checkbox(tr("Show hidden files and folders"), "showHiddenByDefault");
        rows_ = checkbox(tr("Horizontal row lines"), "horizontalLines");
        columns_ = checkbox(tr("Vertical column lines"), "verticalLines");
        striping_ = checkbox(tr("Alternate row colors"), "alternatingRows");

        for (auto* option : {hidden_, rows_, columns_, striping_}) {
            form->addRow(option);
        }

        inactive_ = new QComboBox;
        inactive_->setObjectName("inactiveBackground");
        inactive_->addItem(tr("Pale orange"), static_cast<int>(InactiveBackground::PaleOrange));
        inactive_->addItem(tr("Match active pane"), static_cast<int>(InactiveBackground::MatchActive));
        inactive_->addItem(tr("Muted"), static_cast<int>(InactiveBackground::Muted));
        form->addRow(tr("Automatic inactive background"), inactive_);
        const auto activeColor = tr("Active pane color");
        const auto inactiveColor = tr("Inactive pane color");
        activeColor_ = new ColorChoice(activeColor, "activePaneColor", QPalette::Base);
        inactiveColor_ = new ColorChoice(inactiveColor, "inactivePaneColor", QPalette::Base);
        form->addRow(activeColor, activeColor_);
        form->addRow(inactiveColor, inactiveColor_);
    }

    void addFontsTab() {
        auto* form = addFormTab(tr("Fonts"));
        systemFamily_ = checkbox(tr("Use system font family"), "systemFileListFont");
        form->addRow(systemFamily_);
        family_ = new QFontComboBox;
        family_->setObjectName("fileListFontFamily");
        family_->setFontFilters(QFontComboBox::ScalableFonts);
        form->addRow(tr("File-list font family"), family_);
        connect(systemFamily_, &QCheckBox::toggled, this, [this](bool useSystem) {
            if (useSystem) {
                family_->setCurrentFont(QFont(QFontInfo(resolvedFileListFont({})).family()));
            }
            family_->setEnabled(!useSystem);
        });

        size_ = new QSpinBox;
        size_->setObjectName("fileListFontSize");
        size_->setRange(systemSize, fileListFontMaxPoints);
        const auto points = QFontInfo(resolvedFileListFont({})).pointSize();
        size_->setSpecialValueText(points > 0 ? tr("System (%1 pt)").arg(points) : tr("System"));
        size_->setSuffix(tr(" pt"));
        form->addRow(tr("Point size"), size_);
        style_ = new QComboBox;
        style_->setObjectName("fileListFontStyle");
        style_->addItem(tr("Normal"), static_cast<int>(FileListFontStyle::Normal));
        style_->addItem(tr("Bold"), static_cast<int>(FileListFontStyle::Bold));
        style_->addItem(tr("Italic"), static_cast<int>(FileListFontStyle::Italic));
        form->addRow(tr("Style"), style_);
        const auto textColor = tr("File-list text color");
        textColor_ = new ColorChoice(textColor, "fileListTextColor", QPalette::Text);
        textColor_->setToolTip(tr("QDC uses a higher-contrast text color when needed."));
        form->addRow(textColor, textColor_);
    }

    void addBehaviorTab() {
        auto* form = addFormTab(tr("Behavior"));
        editor_ = new QLineEdit;
        editor_->setObjectName("externalEditor");
        auto* picker = new QPushButton(tr("Browse…"));
        auto* row = new QHBoxLayout;
        row->addWidget(editor_, 1);
        row->addWidget(picker);
        form->addRow(tr("External editor"), row);
        connect(picker, &QPushButton::clicked, this, [this] {
            const auto path = QFileDialog::getOpenFileName(this, tr("Select editor executable"), editor_->text());
            if (!path.isEmpty()) {
                editor_->setText(path);
            }
        });
        preferEditor_ = checkbox(tr("Use the external editor for F4"), "preferExternalEditor");
        remember_ = checkbox(tr("Keep command history across sessions"), "rememberCommands");
        remember_->setToolTip(tr("Commands are saved as plain text in your QDC preferences."));
        recycle_ = checkbox(tr("Use Trash by default"), "recycleByDefault");

        for (auto* option : {preferEditor_, remember_, recycle_}) {
            form->addRow(option);
        }
    }

    void addShortcutsTab() {
        auto* page = new QWidget;
        tabs_->addTab(page, tr("Shortcuts"));
        auto* layout = new QVBoxLayout(page);
        keys_ = new QTableWidget(static_cast<int>(shortcuts_.size()), 2);
        keys_->setObjectName("settingsShortcuts");
        keys_->setHorizontalHeaderLabels({tr("Command"), tr("Shortcut")});
        keys_->horizontalHeader()->setSectionResizeMode(QHeaderView::Stretch);
        keys_->verticalHeader()->hide();
        layout->addWidget(keys_, 1);

        for (int row = 0; row < keys_->rowCount(); ++row) {
            const auto& shortcut = shortcuts_[row];
            auto* label = new QTableWidgetItem(shortcut.title);
            label->setFlags(Qt::ItemIsEnabled | Qt::ItemIsSelectable);
            keys_->setItem(row, 0, label);
            auto* key = new QKeySequenceEdit;
            key->setClearButtonEnabled(true);
            keys_->setCellWidget(row, 1, key);
            connect(key, &QKeySequenceEdit::keySequenceChanged, this, [this, name = shortcut.name.toStdString()](const auto& value) {
                editedShortcuts_[name] = value.toString(QKeySequence::PortableText).toStdString();
            });
        }

        auto* hint = new QLabel(tr("Use one key combination per command. Tab, Enter and Esc are reserved."));
        hint->setWordWrap(true);
        layout->addWidget(hint);
    }

    void loadPanels(const FilePanelPreferences& panels) {
        hidden_->setChecked(panels.showHiddenByDefault);
        rows_->setChecked(panels.horizontalLines);
        columns_->setChecked(panels.verticalLines);
        striping_->setChecked(panels.alternatingRows);
        inactive_->setCurrentIndex(inactive_->findData(static_cast<int>(panels.inactiveBackground)));
        activeColor_->setValue(panels.activeColor);
        inactiveColor_->setValue(panels.inactiveColor);
    }

    void loadFont(const FileListFont& font) {
        const auto family = QString::fromStdString(font.family);
        const bool useSystem = family.isEmpty() || !QFontDatabase::isScalable(family);
        systemFamily_->setChecked(useSystem);
        family_->setEnabled(!useSystem);
        family_->setCurrentFont(QFont(QFontInfo(resolvedFileListFont(font)).family()));
        size_->setValue(font.pointSize.value_or(systemSize));
        style_->setCurrentIndex(style_->findData(static_cast<int>(font.style)));
        textColor_->setValue(font.textColor);
    }

    void loadBehavior(const Preferences& settings, bool recycleByDefault) {
        editor_->setText(displayPath(settings.externalEditor));
        preferEditor_->setChecked(settings.preferExternalEditor);
        remember_->setChecked(settings.rememberCommands);
        recycle_->setChecked(recycleByDefault);
    }

    void loadTab(Tab tab, const Values& values) {
        const auto& prefs = values.preferences;
        switch (tab) {
        case FilePanels: loadPanels(prefs.filePanels); break;
        case Fonts: loadFont(prefs.fileListFont); break;
        case Behavior: loadBehavior(prefs, values.recycleByDefault); break;
        case Shortcuts:
            for (int row = 0; row < keys_->rowCount(); ++row) {
                auto* key = qobject_cast<QKeySequenceEdit*>(keys_->cellWidget(row, 1));
                QSignalBlocker block(key);
                key->setKeySequence(keysFor(shortcuts_[row], prefs).value(0));
            }
            editedShortcuts_ = prefs.shortcuts;
            break;
        }
    }

    FilePanelPreferences panelEdits() const {
        return {hidden_->isChecked(), rows_->isChecked(), columns_->isChecked(), striping_->isChecked(),
                static_cast<InactiveBackground>(inactive_->currentData().toInt()),
                activeColor_->value(), inactiveColor_->value()};
    }

    FileListFont fontEdits() const {
        return {systemFamily_->isChecked() ? std::string{} : family_->currentFont().family().toStdString(),
                size_->value() == systemSize ? std::optional<int>{} : std::optional{size_->value()},
                static_cast<FileListFontStyle>(style_->currentData().toInt()), textColor_->value()};
    }

    void commitTab(const Values* restore = nullptr) {
        const auto tab = static_cast<Tab>(tabs_->currentIndex());
        auto draft = applied_;
        auto& prefs = draft.preferences;
        switch (tab) {
        case FilePanels:
            prefs.filePanels = restore ? restore->preferences.filePanels : panelEdits();
            break;
        case Fonts:
            prefs.fileListFont = restore ? restore->preferences.fileListFont : fontEdits();
            break;
        case Behavior:
            if (restore) {
                prefs.externalEditor = restore->preferences.externalEditor;
                prefs.preferExternalEditor = restore->preferences.preferExternalEditor;
                prefs.rememberCommands = restore->preferences.rememberCommands;
                draft.recycleByDefault = restore->recycleByDefault;
            }
            else {
                prefs.externalEditor = editor_->text().isEmpty() ? domain::Path{} : QFile(editor_->text()).filesystemFileName();
                prefs.preferExternalEditor = preferEditor_->isChecked();
                prefs.rememberCommands = remember_->isChecked();
                draft.recycleByDefault = recycle_->isChecked();
                if ((!prefs.externalEditor.empty() || prefs.preferExternalEditor) && !prefs.externalEditor.is_absolute()) {
                    status_->setText(tr("Choose the absolute path of an editor executable."));
                    return;
                }
            }
            break;
        case Shortcuts:
            prefs.shortcuts = restore ? restore->preferences.shortcuts : editedShortcuts_;
            if (!restore && !validShortcuts(shortcuts_, prefs)) {
                status_->setText(tr("Use distinct shortcuts with one key combination each."));
                return;
            }
            break;
        }

        if (!apply_(prefs, draft.recycleByDefault)) {
            status_->setText(tr("Could not save preferences. Check that the QDC configuration folder is writable."));
            return;
        }

        applied_ = std::move(draft);
        if (restore) {
            loadTab(tab, applied_);
        }
        status_->setText(tr("Settings saved."));
    }
};
}

void editPreferences(QWidget* owner, const app::Preferences& settings, bool recycleByDefault,
                     const std::vector<Shortcut>& shortcuts,
                     std::function<bool(const app::Preferences&, bool recycleByDefault)> apply) {
    SettingsDialog dialog(owner, settings, recycleByDefault, shortcuts, std::move(apply));
    dialog.exec();
}
} // namespace qdc::ui
