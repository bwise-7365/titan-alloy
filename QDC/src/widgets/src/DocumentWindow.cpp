// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "DocumentWindow.hpp"
#include "PathText.hpp"
#include <QCloseEvent>
#include <QComboBox>
#include <QDialog>
#include <QDialogButtonBox>
#include <QFontDatabase>
#include <QLabel>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QPointer>
#include <QPushButton>
#include <QStringDecoder>
#include <QVBoxLayout>
#include <algorithm>

using std::function;
using std::get_if;
using std::vector;

using qdc::domain::Path;

namespace qdc::ui {
using app::Document;
using app::IFileTasks;

namespace {
// Shows a byte that is not printable ASCII as a dot.
QChar printable(unsigned char byte) {
    if ((byte >= 32) && (byte < 127)) {
        return QChar(byte);
    }

    return QChar('.');
}

// One line for each 16 bytes: the offset, the bytes in hex and then as text.
QString hexDump(QByteArrayView data) {
    constexpr qsizetype limit = 16 * 1024;
    QString result;

    for (qsizetype row = 0; row < std::min(limit, data.size()); row += 16) {
        auto hex = QString::number(row, 16).rightJustified(8, '0') + "  ";
        QString ascii;
        for (qsizetype col = 0; (col < 16) && (row + col < data.size()); ++col) {
            const auto byte = static_cast<unsigned char>(data[row + col]);
            hex += QString::number(byte, 16).rightJustified(2, '0') + ' ';
            ascii += printable(byte);
        }
        result += hex.leftJustified(60, ' ') + ascii + '\n';
    }

    if (data.size() > limit) {
        result += QObject::tr("Hex preview limited to 16 KiB.");
    }

    return result;
}

class DocumentWindow final : public QDialog {
public:
    DocumentWindow(QWidget* parent, IFileTasks& tasks, vector<Path> paths,
                   bool preview, bool create, function<void(const Path&)> saved = {})
        : QDialog(parent), tasks_(tasks), paths_(std::move(paths)), saved_(std::move(saved)),
          preview_(preview), create_(create) {
        setObjectName(preview_ ? "filePreview" : "fileEditor");
        setAttribute(Qt::WA_DeleteOnClose);
        resize(fontMetrics().height() * 55, fontMetrics().height() * 31);

        auto* layout = new QVBoxLayout(this);

        if (paths_.size() > 1) {
            auto* files = new QComboBox;
            for (const auto& path : paths_) {
                files->addItem(displayPath(path.filename()));
            }
            layout->addWidget(files);
            connect(files, &QComboBox::currentIndexChanged, this, [this](int index) { load(index); });
        }

        status_ = new QLabel;
        status_->setTextFormat(Qt::PlainText);
        status_->setWordWrap(true);
        status_->setObjectName("documentStatus");
        layout->addWidget(status_);

        content_ = new QPlainTextEdit;
        content_->setObjectName("documentContent");
        content_->setFont(QFontDatabase::systemFont(QFontDatabase::FixedFont));
        content_->setReadOnly(true);
        layout->addWidget(content_, 1);

        auto* buttons = new QDialogButtonBox(QDialogButtonBox::Close);
        layout->addWidget(buttons);

        connect(buttons, &QDialogButtonBox::rejected, this, &QDialog::reject);

        if (preview_) {
            hex_ = buttons->addButton(tr("Hex"), QDialogButtonBox::ActionRole);
            hex_->setCheckable(true);
            connect(hex_, &QPushButton::toggled, this, [this] { render(); });
        }
        else {
            save_ = buttons->addButton(QDialogButtonBox::Save);
            save_->setObjectName("saveEditor");
            save_->setShortcut(QKeySequence::Save);
            save_->setEnabled(false);
            connect(save_, &QPushButton::clicked, this, [this] { save(); });
        }

        load(0);
    }

    ~DocumentWindow() override { stop_.request_stop(); }

    void reject() override { close(); }

protected:
    void closeEvent(QCloseEvent* event) override {
        if (saving_) {
            event->ignore();
            return;
        }

        if (!preview_ && content_->document()->isModified()) {
            const auto choice = QMessageBox::warning(this, tr("Unsaved changes"),
                tr("Save your changes before closing?"),
                QMessageBox::Save | QMessageBox::Discard | QMessageBox::Cancel, QMessageBox::Save);
            if (choice == QMessageBox::Save) {
                closeOnSave_ = true;
                save();
                event->ignore();
                return;
            }
            if (choice != QMessageBox::Discard) {
                event->ignore();
                return;
            }
        }

        event->accept();
        hide();
        deleteLater();
    }

private:
    IFileTasks& tasks_;
    vector<Path> paths_;
    function<void(const Path&)> saved_;
    bool preview_, create_;
    bool saving_ = false, closeOnSave_ = false, textValid_ = false, bom_ = false, crlf_ = false;
    QLabel* status_{};
    QPlainTextEdit* content_{};
    QPushButton* hex_{};
    QPushButton* save_{};
    std::optional<Document> document_;
    QString text_;
    std::stop_source stop_;
    unsigned revision_ = 0; // Counts the requests, so that a late reply is recognized.

    void load(int index) {
        document_.reset();
        content_->clear();
        setWindowTitle(displayPath(paths_[index].filename()));
        status_->setText(tr("Reading %1").arg(displayPath(paths_[index])));
        stop_.request_stop();
        stop_ = tasks_.submit(app::ReadDocument{paths_[index], preview_, create_},
            [guard = QPointer(this), revision = ++revision_](app::FileReply reply) {
                // The user may have closed the window or chosen another file meanwhile.
                if (!guard || (revision != guard->revision_)) {
                    return;
                }
                if (auto* doc = get_if<Document>(&reply)) {
                    guard->loaded(std::move(*doc));
                }
                else if (auto* message = get_if<std::string>(&reply)) {
                    guard->status_->setText(QString::fromLocal8Bit(message->c_str()));
                }
            });
    }

    void loaded(Document doc) {
        document_ = std::move(doc);
        auto bytes = QByteArrayView(document_->bytes.data(), document_->bytes.size());
        bom_ = bytes.startsWith(QByteArrayView("\xef\xbb\xbf", 3));

        if (bom_) {
            bytes = bytes.sliced(3);
        }

        // A truncated preview may end inside a character, which is not an error.
        auto ending = QStringConverter::Flag::Stateless;

        if (document_->truncated) {
            ending = QStringConverter::Flag::Default;
        }

        QStringDecoder decoder(QStringDecoder::Utf8, ending);
        text_ = decoder.decode(bytes);
        textValid_ = !decoder.hasError() && !bytes.contains('\0');
        crlf_ = text_.contains("\r\n");

        if (preview_) {
            hex_->setEnabled(textValid_);
            hex_->setChecked(!textValid_);
            render();
            return;
        }

        if (!textValid_) {
            status_->setText(tr("The built-in editor supports UTF-8 text. Use View for hex."));
            return;
        }

        status_->setText(displayPath(document_->path));
        content_->setPlainText(text_);
        content_->document()->setModified(false);
        content_->setReadOnly(false);
        save_->setEnabled(true);
        content_->setFocus();
    }

    void render() {
        if (!document_) {
            return;
        }

        auto format = tr("UTF-8");
        auto shown = text_;

        if (hex_->isChecked()) {
            format = tr("Hex");
            shown = hexDump(QByteArrayView(document_->bytes.data(), document_->bytes.size()));
        }

        auto label = format + " · " + displayPath(document_->path);

        if (document_->truncated) {
            label += tr(" · First 256 KiB");
        }

        status_->setText(label);
        content_->setPlainText(shown);
    }

    void save() {
        if (!document_ || !textValid_ || saving_) {
            return;
        }

        auto text = content_->toPlainText();

        // The text box keeps only \n, so put the original line ends back.
        if (crlf_) {
            text.replace("\n", "\r\n");
        }

        auto bytes = text.toUtf8();

        if (bom_) {
            bytes.prepend("\xef\xbb\xbf");
        }

        if (bytes.size() > static_cast<qsizetype>(app::editorLimit)) {
            status_->setText(tr("The document exceeds 4 MiB."));
            closeOnSave_ = false;
            return;
        }

        saving_ = true;
        save_->setEnabled(false);
        content_->setReadOnly(true);
        status_->setText(tr("Saving…"));

        // The snapshot sent to the worker only needs identity and completeness.
        Document snapshot{document_->path, document_->parent, document_->stamp, {}, document_->truncated};
        stop_ = tasks_.submit(app::SaveDocument{std::move(snapshot), bytes.toStdString()},
            [guard = QPointer(this)](app::FileReply reply) {
                if (!guard) {
                    return;
                }
                auto& editor = *guard;
                editor.saving_ = false;
                editor.save_->setEnabled(true);
                editor.content_->setReadOnly(false);
                if (auto* doc = get_if<Document>(&reply)) {
                    editor.document_ = std::move(*doc);
                    editor.status_->setText(QObject::tr("Saved %1").arg(displayPath(editor.document_->path)));
                    editor.content_->document()->setModified(false);
                    if (editor.saved_) {
                        editor.saved_(editor.document_->path);
                    }
                    if (editor.closeOnSave_) {
                        editor.close();
                    }
                }
                else if (auto* message = get_if<std::string>(&reply)) {
                    editor.status_->setText(QString::fromLocal8Bit(message->c_str()));
                }
                editor.closeOnSave_ = false;
            });
    }
};
}

void previewFiles(QWidget* parent, IFileTasks& tasks, const vector<Path>& paths) {
    if (!paths.empty()) {
        (new DocumentWindow(parent, tasks, paths, true, false))->show();
    }
}

void editFile(QWidget* parent, IFileTasks& tasks, const Path& path, bool create,
              function<void(const Path&)> saved) {
    (new DocumentWindow(parent, tasks, {path}, false, create, std::move(saved)))->show();
}

bool closeDocumentWindows(QWidget* owner) {
    for (auto* dialog : owner->findChildren<QDialog*>("fileEditor")) {
        if (dialog->isVisible() && !dialog->close()) {
            return false;
        }
    }

    return true;
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
