#pragma once

#include <qxe/gui/Settings.hpp>
#include <QDialog>

class QCheckBox;
class QComboBox;
class QFontComboBox;
class QSpinBox;

namespace qxe::gui {
class SettingsDialog final : public QDialog {
    Q_OBJECT

public:
    explicit SettingsDialog(const Preferences& current, QWidget* parent = nullptr);

    // As chosen so far.
    [[nodiscard]] Preferences preferences() const;

private:
    void fill(const Preferences& preferences);

    QComboBox* theme_;
    QCheckBox* ownFont_;
    QFontComboBox* font_;
    QSpinBox* fontSize_;
    QSpinBox* indent_;
    QCheckBox* wrapLines_;
    QCheckBox* complete_;
    QCheckBox* closeTags_;
};
} // namespace qxe::gui
