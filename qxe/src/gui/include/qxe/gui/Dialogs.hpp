#pragma once

#include <qxe/base/File.hpp>
#include <qxe/gui/Settings.hpp>
#include <QString>
#include <optional>
#include <vector>

class QWidget;

namespace qxe::gui {
// Every question the main window asks. Tests answer them without a person.
class Dialogs {
public:
    enum class Unsaved { Save, Discard, Cancel };

    virtual ~Dialogs() = default;
    virtual std::vector<base::Path> filesToOpen(QWidget* parent, const base::Path& near);
    // An empty path means that the user cancelled.
    virtual base::Path fileToSave(QWidget* parent, const base::Path& suggested);
    virtual base::Path grammar(QWidget* parent, const base::Path& near);
    virtual base::Path dtd(QWidget* parent, const base::Path& near);
    virtual base::Path stylesheet(QWidget* parent, const base::Path& near);
    virtual base::Path rules(QWidget* parent, const base::Path& near);
    virtual Unsaved unsaved(QWidget* parent, const QString& name);
    virtual bool confirm(QWidget* parent, const QString& question, const QString& action);
    // Empty if the user cancelled.
    virtual std::optional<Preferences> preferences(QWidget* parent, const Preferences& current);
    virtual void error(QWidget* parent, const QString& message);
};
} // namespace qxe::gui
