#include <qxe/gui/XPathPanel.hpp>
#include <qxe/gui/Background.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <QHeaderView>
#include <QLabel>
#include <QLineEdit>
#include <QPushButton>
#include <QTreeWidget>
#include <QVBoxLayout>

namespace qxe::gui {
namespace {
// Enough to look through, and quick to show.
constexpr xml::XPathLimits limits{1000, 300};
// For names in the default namespace, which XPath 1.0 cannot reach otherwise.
const std::string stand = "d";
}

XPathPanel::XPathPanel(QWidget* parent)
    : QWidget(parent), input_(new QLineEdit(this)), status_(new QLabel(this)), results_(new QTreeWidget(this)) {
    auto* run = new QPushButton(tr("Evaluate"), this);
    auto* row = new QHBoxLayout;
    row->addWidget(input_, 1);
    row->addWidget(run);
    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(4, 4, 4, 4);
    layout->addLayout(row);
    layout->addWidget(status_);
    layout->addWidget(results_, 1);

    input_->setPlaceholderText(tr("XPath, such as //title or count(//para)"));
    input_->setClearButtonEnabled(true);
    status_->setTextFormat(Qt::PlainText);
    status_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    results_->setHeaderLabels({tr("Line"), tr("Result"), tr("Path")});
    results_->setRootIsDecorated(false);
    results_->setUniformRowHeights(true);
    results_->setAlternatingRowColors(true);
    results_->header()->setStretchLastSection(false);
    results_->header()->setSectionResizeMode(1, QHeaderView::Stretch);
    results_->header()->resizeSection(0, 70);
    results_->header()->resizeSection(2, 260);

    connect(run, &QPushButton::clicked, this, &XPathPanel::evaluate);
    connect(input_, &QLineEdit::returnPressed, this, &XPathPanel::evaluate);
    connect(&watcher_, &QFutureWatcherBase::finished, this, &XPathPanel::showResult);
    connect(results_, &QTreeWidget::itemActivated, this,
            [this](QTreeWidgetItem* item) { goTo(results_->indexOfTopLevelItem(item)); });
}

void XPathPanel::setPage(DocumentPage& page) {
    if (page_ != &page) {
        page_ = &page;
        // Whatever is still running is about the other one.
        watcher_.setFuture({});
        results_->clear();
        status_->clear();
    }
}

void XPathPanel::startTyping() {
    input_->setFocus();
    input_->selectAll();
}

QString XPathPanel::status() const {
    return status_->text();
}

void XPathPanel::evaluate() {
    const auto expression = input_->text().trimmed().toStdString();

    if (expression.empty() || !page_) {
        return;
    }

    results_->clear();
    status_->setText(tr("Evaluating..."));
    watcher_.setFuture(inBackground([expression, source = page_->source(), access = page_->checkOptions().access] {
        try {
            auto namespaces = xml::rootNamespaces(source.bytes);
            const auto standard = namespaces.find("");
            xml::Namespaces extra;

            if ((standard != namespaces.end()) && !namespaces.contains(stand)) {
                extra.emplace(stand, standard->second);
            }

            return xml::evaluateXPath(source, expression, extra, access, limits);
        }
        catch (const std::exception& error) {
            return base::Result<xml::XPathResult>(base::Error{error.what()});
        }
    }));
}

void XPathPanel::showResult() {
    if (watcher_.future().resultCount() == 0) {
        return;
    }

    const auto result = watcher_.result();

    if (!result) {
        status_->setText(toQt(std::string_view(result.error())));
        return;
    }

    QList<QTreeWidgetItem*> items;

    for (const auto& match : result->matches) {
        const auto text = toQt(std::string_view(match.text));
        const auto path = toQt(std::string_view(match.path));
        auto* item = new QTreeWidgetItem(
            {(match.position.line > 0) ? QString::number(match.position.line) : QString(), text.simplified(), path});
        item->setToolTip(1, text);
        item->setToolTip(2, path);
        items << item;
    }

    results_->addTopLevelItems(items);
    const bool cut = result->total > result->matches.size();
    const auto namespaces = page_ ? xml::rootNamespaces(page_->editor().text()) : xml::Namespaces();

    if (!result->nodes) {
        status_->setText(tr("One value"));
    }
    else if (cut) {
        status_->setText(tr("%1 matches, of which the first %2").arg(result->total).arg(result->matches.size()));
    }
    else if ((result->total == 0) && namespaces.contains("") && !namespaces.contains(stand)) {
        // By far the most common reason to find nothing.
        status_->setText(tr("No matches. This document has a default namespace, so write %1:name for its elements.")
                             .arg(toQt(std::string_view(stand))));
    }
    else {
        status_->setText((result->total == 1) ? tr("1 match") : tr("%1 matches").arg(result->total));
    }
}

void XPathPanel::goTo(int row) {
    const auto line = results_->topLevelItem(row)->text(0).toLong();

    if ((line > 0) && page_) {
        page_->editor().goTo({line, 1});
        page_->setFocus();
    }
}
} // namespace qxe::gui
