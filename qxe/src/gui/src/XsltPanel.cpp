#include <qxe/gui/XsltPanel.hpp>
#include <qxe/gui/Background.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/Dialogs.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/ProblemsModel.hpp>
#include <qxe/xml/Encoding.hpp>
#include <QGridLayout>
#include <QHeaderView>
#include <QLabel>
#include <QLineEdit>
#include <QPlainTextEdit>
#include <QPushButton>
#include <QTreeView>

namespace qxe::gui {
namespace {
// HTML and plain text have no XML declaration to keep the encoding in.
bool willChange(const std::string& asked, app::TextFile& file) {
    file.encoding = xml::encodingFor(file.text, file.encoding);
    return !asked.empty() && (toQt(std::string_view(asked)).compare(toQt(std::string_view(file.encoding.name)),
                                                                   Qt::CaseInsensitive) != 0);
}
}

XsltPanel::XsltPanel(Dialogs& dialogs, QWidget* parent)
    : QWidget(parent), dialogs_(dialogs), stylesheet_(new QLineEdit(this)), parameters_(new QPlainTextEdit(this)),
      run_(new QPushButton(tr("Transform"), this)), status_(new QLabel(this)), messages_(new ProblemsModel(this)) {
    auto* browse = new QPushButton(tr("Browse..."), this);
    auto* view = new QTreeView(this);
    view->setModel(messages_);
    view->setRootIsDecorated(false);
    view->setUniformRowHeights(true);
    view->header()->setStretchLastSection(false);
    view->header()->setSectionResizeMode(ProblemsModel::Message, QHeaderView::Stretch);
    view->header()->resizeSection(ProblemsModel::Line, 70);
    stylesheet_->setPlaceholderText(tr("XSLT 1.0 stylesheet"));
    parameters_->setPlaceholderText(tr("Parameters, one name=value on each line"));
    parameters_->setTabChangesFocus(true);
    status_->setTextFormat(Qt::PlainText);
    status_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);

    auto* layout = new QGridLayout(this);
    layout->setContentsMargins(4, 4, 4, 4);
    layout->addWidget(stylesheet_, 0, 0, 1, 2);
    layout->addWidget(browse, 0, 2);
    layout->addWidget(run_, 0, 3);
    layout->addWidget(parameters_, 1, 0, 2, 1);
    layout->addWidget(status_, 1, 1, 1, 3);
    layout->addWidget(view, 2, 1, 1, 3);
    layout->setColumnStretch(0, 1);
    layout->setColumnStretch(1, 2);
    layout->setRowStretch(2, 1);

    connect(browse, &QPushButton::clicked, this, &XsltPanel::chooseStylesheet);
    connect(run_, &QPushButton::clicked, this, &XsltPanel::run);
    connect(stylesheet_, &QLineEdit::returnPressed, this, &XsltPanel::run);
    connect(&watcher_, &QFutureWatcherBase::finished, this, &XsltPanel::showResult);
    connect(view, &QTreeView::activated, this,
            [this](const QModelIndex& index) { emit messageChosen(messages_->at(index.row())); });
}

QString XsltPanel::status() const {
    return status_->text();
}

bool XsltPanel::chooseStylesheet() {
    const auto current = toPath(stylesheet_->text());
    const auto path = dialogs_.stylesheet(this, current.empty() && page_ ? page_->path().parent_path() : current);

    if (!path.empty()) {
        stylesheet_->setText(toQt(path));
    }

    return !path.empty();
}

void XsltPanel::run() {
    if (!page_ || isRunning() || (stylesheet_->text().trimmed().isEmpty() && !chooseStylesheet())) {
        return;
    }

    xml::Parameters parameters;

    for (const auto& line : parameters_->toPlainText().split(QLatin1Char('\n'), Qt::SkipEmptyParts)) {
        const auto equals = line.indexOf(QLatin1Char('='));

        if (equals < 1) {
            status_->setText(tr("\"%1\" is not of the form name=value").arg(line));
            return;
        }

        parameters[line.left(equals).trimmed().toStdString()] = line.mid(equals + 1).toStdString();
    }

    messages_->show({});
    status_->setText(tr("Transforming..."));
    run_->setEnabled(false);
    watcher_.setFuture(inBackground([source = page_->source(), stylesheet = toPath(stylesheet_->text().trimmed()),
                                     parameters, access = page_->checkOptions().access] {
        Outcome outcome{{}, {}, stylesheet};

        try {
            auto transformed = xml::transform(source, stylesheet, parameters, access);
            outcome.messages = std::move(transformed.diagnostics);

            if (transformed.output) {
                auto file = app::textOf(*transformed.output, transformed.encoding);

                if (file) {
                    if (willChange(transformed.encoding, *file)) {
                        outcome.messages.push_back({base::Severity::Warning,
                                                    "The stylesheet asks for " + transformed.encoding +
                                                        ", but saving this result will store it as " +
                                                        file->encoding.name,
                                                    {},
                                                    {}});
                    }

                    outcome.result = std::move(*file);
                }
                else {
                    outcome.messages.push_back({base::Severity::Error, file.error(), {}, {}});
                }
            }
        }
        catch (const std::exception& error) {
            outcome.messages.push_back({base::Severity::Error, error.what(), {}, {}});
        }

        return outcome;
    }));
}

void XsltPanel::showResult() {
    run_->setEnabled(true);
    const auto outcome = watcher_.result();
    messages_->show(outcome.messages);
    status_->setText(outcome.result ? tr("Done") : tr("The transform failed"));

    if (outcome.result) {
        emit transformed(*outcome.result, outcome.stylesheet);
    }
}
} // namespace qxe::gui
