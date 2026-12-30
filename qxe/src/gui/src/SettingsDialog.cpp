#include <qxe/gui/SettingsDialog.hpp>
#include <QCheckBox>
#include <QComboBox>
#include <QDialogButtonBox>
#include <QFontComboBox>
#include <QFontDatabase>
#include <QFormLayout>
#include <QPushButton>
#include <QSpinBox>

namespace qxe::gui {
SettingsDialog::SettingsDialog(const Preferences& current, QWidget* parent)
    : QDialog(parent), theme_(new QComboBox(this)), ownFont_(new QCheckBox(tr("Use this font:"), this)),
      font_(new QFontComboBox(this)), fontSize_(new QSpinBox(this)), indent_(new QSpinBox(this)),
      wrapLines_(new QCheckBox(tr("Wrap long lines"), this)),
      complete_(new QCheckBox(tr("Suggest names while typing"), this)),
      closeTags_(new QCheckBox(tr("Add end tags while typing"), this)) {
    setWindowTitle(tr("Settings"));
    // In the order of the enumeration.
    theme_->addItems({tr("Like the system"), tr("Light"), tr("Dark")});
    font_->setFontFilters(QFontComboBox::MonospacedFonts);
    fontSize_->setRange(6, 48);
    fontSize_->setSuffix(tr(" pt"));
    indent_->setRange(0, 8);
    indent_->setSuffix(tr(" spaces"));
    connect(ownFont_, &QCheckBox::toggled, font_, &QWidget::setEnabled);

    auto* buttons = new QDialogButtonBox(
        QDialogButtonBox::Ok | QDialogButtonBox::Cancel | QDialogButtonBox::RestoreDefaults, this);
    connect(buttons, &QDialogButtonBox::accepted, this, &QDialog::accept);
    connect(buttons, &QDialogButtonBox::rejected, this, &QDialog::reject);
    connect(buttons->button(QDialogButtonBox::RestoreDefaults), &QPushButton::clicked, this, [this] { fill({}); });

    auto* layout = new QFormLayout(this);
    layout->addRow(tr("Theme:"), theme_);
    layout->addRow(ownFont_, font_);
    layout->addRow(tr("Font size:"), fontSize_);
    layout->addRow(tr("Indent by:"), indent_);
    layout->addRow(wrapLines_);
    layout->addRow(complete_);
    layout->addRow(closeTags_);
    layout->addRow(buttons);
    fill(current);
}

void SettingsDialog::fill(const Preferences& preferences) {
    theme_->setCurrentIndex(int(preferences.theme));
    ownFont_->setChecked(!preferences.font.isEmpty());
    font_->setEnabled(ownFont_->isChecked());
    font_->setCurrentFont(preferences.font.isEmpty() ? QFontDatabase::systemFont(QFontDatabase::FixedFont)
                                                     : QFont(preferences.font));
    fontSize_->setValue(preferences.fontSize);
    indent_->setValue(preferences.indent);
    wrapLines_->setChecked(preferences.wrapLines);
    complete_->setChecked(preferences.complete);
    closeTags_->setChecked(preferences.closeTags);
}

Preferences SettingsDialog::preferences() const {
    return {Theme(theme_->currentIndex()),
            ownFont_->isChecked() ? font_->currentFont().family() : QString(),
            fontSize_->value(),
            indent_->value(),
            wrapLines_->isChecked(),
            complete_->isChecked(),
            closeTags_->isChecked()};
}
} // namespace qxe::gui
