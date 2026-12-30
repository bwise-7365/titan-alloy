#pragma once

#include <qxe/app/Check.hpp>
#include <qxe/app/Guide.hpp>
#include <qxe/app/TextFile.hpp>
#include <qxe/gui/Settings.hpp>
#include <qxe/xml/Complete.hpp>
#include <QFutureWatcher>
#include <QTimer>
#include <QWidget>
#include <memory>
#include <optional>
#include <stop_token>

namespace qxe::gui {
class EditorWidget;

// One tab: a file, its editor, and a check that runs in the background shortly
// after each change.
class DocumentPage final : public QWidget {
    Q_OBJECT

public:
    explicit DocumentPage(QWidget* parent = nullptr);
    ~DocumentPage() override;

    [[nodiscard]] EditorWidget& editor() const { return *editor_; }
    [[nodiscard]] const base::Path& path() const { return file_.path; }
    [[nodiscard]] const xml::Encoding& encoding() const { return file_.encoding; }
    [[nodiscard]] QString name() const;
    // The text as it is now.
    [[nodiscard]] xml::Source source() const;
    // The same, with all that is known about its file.
    [[nodiscard]] app::TextFile snapshot() const;
    [[nodiscard]] bool isModified() const;
    // Never saved, and nothing in it to lose.
    [[nodiscard]] bool isBlank() const;
    [[nodiscard]] bool changedOnDisk() const;

    void setPreferences(const Preferences& preferences, bool dark);
    void load(app::TextFile file);
    // The file has unsaved changes. The other text is what is on disk.
    void restore(app::TextFile file, const std::string& saved);
    // Keeps the document as it was if saving fails.
    std::optional<base::Error> save(const base::Path& path);
    std::optional<base::Error> format();

    // Lists what could go at the cursor.
    void complete();

    [[nodiscard]] const app::CheckOptions& checkOptions() const { return options_; }
    void setCheckOptions(app::CheckOptions options);
    void check();
    // Also reads the grammars again, for changes in files that they include.
    void checkAfresh();
    [[nodiscard]] bool isChecking() const;
    [[nodiscard]] const base::Diagnostics& diagnostics() const { return diagnostics_; }
    // Whether a diagnostic is about this document, not a schema it uses.
    [[nodiscard]] bool isAbout(const base::Diagnostic& diagnostic) const;
    [[nodiscard]] QString summary() const;
    // From the last check. Null before the first one is done.
    [[nodiscard]] const app::Guide* guide() const { return guide_.get(); }

signals:
    // The name, path, encoding or modified state.
    void stateChanged();
    void checkChanged();

private:
    struct Outcome {
        base::Diagnostics diagnostics;
        std::shared_ptr<const app::Guide> guide;
    };

    void showResult();
    void whenTyped(char32_t character);
    void whenTaken(const std::string& label);
    [[nodiscard]] xml::Completion completion() const;

    app::TextFile file_;
    EditorWidget* editor_;
    Preferences preferences_;
    app::CheckOptions options_;
    base::Diagnostics diagnostics_;
    std::shared_ptr<const app::Guide> guide_;
    QTimer delay_;
    QFutureWatcher<Outcome> watcher_;
    std::stop_source stop_;
};
} // namespace qxe::gui
