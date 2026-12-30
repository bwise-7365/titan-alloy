#include <qxe/gui/InsertPanel.hpp>
#include <QCoreApplication>
#include <QKeyEvent>
#include <QLabel>
#include <QLineEdit>
#include <QListWidget>
#include <QVBoxLayout>

namespace qxe::gui {
InsertPanel::InsertPanel(QWidget* parent)
    : QWidget(parent), place_(new QLabel(this)), input_(new QLineEdit(this)), list_(new QListWidget(this)) {
    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(4, 4, 4, 4);
    layout->addWidget(place_);
    layout->addWidget(input_);
    layout->addWidget(list_, 1);
    // An element's name in angle brackets is not HTML. A long one must not
    // widen the panel.
    place_->setTextFormat(Qt::PlainText);
    place_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    input_->setClearButtonEnabled(true);
    input_->setPlaceholderText(tr("Name"));
    list_->setMinimumHeight(40);

    input_->installEventFilter(this);
    list_->installEventFilter(this);
    connect(input_, &QLineEdit::textChanged, this, &InsertPanel::narrow);
    connect(input_, &QLineEdit::returnPressed, this, &InsertPanel::choose);
    connect(list_, &QListWidget::itemActivated, this, [this](const QListWidgetItem* item) { emit chosen(item->text()); });
}

void InsertPanel::show(const QString& place, const QStringList& names) {
    place_->setText(place);
    place_->setToolTip(place);

    // Keep the selection and what was typed if nothing is different.
    if (names != names_) {
        names_ = names;
        input_->clear();
        narrow();
    }
}

void InsertPanel::startTyping() {
    input_->setFocus();
    input_->selectAll();
}

void InsertPanel::narrow() {
    const auto typed = input_->text();
    QStringList first;
    QStringList second;

    for (const auto& name : names_) {
        if (name.startsWith(typed, Qt::CaseInsensitive)) {
            first << name;
        }
        else if (name.contains(typed, Qt::CaseInsensitive)) {
            second << name;
        }
    }

    list_->clear();
    list_->addItems(first + second);
    list_->setCurrentRow(typed.isEmpty() ? -1 : 0);
}

void InsertPanel::choose() {
    const auto typed = input_->text().trimmed();
    const auto* item = list_->currentItem();

    if (item && !names_.contains(typed)) {
        emit chosen(item->text());
    }
    else if (!typed.isEmpty()) {
        emit chosen(typed);
    }
}

bool InsertPanel::eventFilter(QObject* watched, QEvent* event) {
    if (event->type() == QEvent::KeyPress) {
        const int key = static_cast<QKeyEvent*>(event)->key();

        if (key == Qt::Key_Escape) {
            emit dismissed();
            return true;
        }

        if ((watched == input_) && ((key == Qt::Key_Up) || (key == Qt::Key_Down))) {
            // Move through the list while the box keeps the keyboard.
            QCoreApplication::sendEvent(list_, event);
            return true;
        }
    }

    return QWidget::eventFilter(watched, event);
}
} // namespace qxe::gui
