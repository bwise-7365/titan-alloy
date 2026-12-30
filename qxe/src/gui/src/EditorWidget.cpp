#include <qxe/gui/EditorWidget.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/xml/Lock.hpp>
#include <qxe/xml/Prose.hpp>
#include <Qsci/qscicommandset.h>
#include <Qsci/qscilexerxml.h>
#include <Qsci/qsciscintilla.h>
#include <QClipboard>
#include <QContextMenuEvent>
#include <QDropEvent>
#include <QFontDatabase>
#include <QGuiApplication>
#include <QInputMethodEvent>
#include <QKeyEvent>
#include <QMenu>
#include <QMimeData>
#include <QPagedPaintDevice>
#include <QPainter>
#include <QUrl>
#include <QVBoxLayout>
#include <algorithm>
#include <cstdint>

namespace qxe::gui {
namespace {
using Sci = QsciScintilla;

constexpr int markMargin = 0;
constexpr int numberMargin = 1;
constexpr int errorMark = 0;
constexpr int warningMark = 1;
// The lexer may use the first eight.
constexpr int errorLine = 8;
constexpr int warningLine = 9;
constexpr int matchBox = 10;
constexpr int remarkLine = 11;
// More would only slow the editor down.
constexpr std::size_t mostMarks = 1000;
constexpr std::size_t mostBoxes = 10000;

const QColor errorColor(0xd0, 0x20, 0x20);
const QColor warningColor(0xc0, 0x80, 0x00);
const QColor remarkColor(0x30, 0x80, 0xe0);

QColor darkColor(int style) {
    switch (style) {
    case QsciLexerXML::Tag:
    case QsciLexerXML::UnknownTag:
    case QsciLexerXML::XMLTagEnd:
    case QsciLexerXML::XMLStart:
    case QsciLexerXML::XMLEnd:
    case QsciLexerXML::SGMLCommand:
        return {0x6c, 0xb6, 0xe8};
    case QsciLexerXML::Attribute:
    case QsciLexerXML::UnknownAttribute:
    case QsciLexerXML::SGMLSpecial:
        return {0x9c, 0xdc, 0xd0};
    case QsciLexerXML::HTMLNumber:
    case QsciLexerXML::HTMLDoubleQuotedString:
    case QsciLexerXML::HTMLSingleQuotedString:
    case QsciLexerXML::SGMLDoubleQuotedString:
    case QsciLexerXML::SGMLSingleQuotedString:
        return {0xe0, 0xa0, 0x80};
    case QsciLexerXML::HTMLComment:
    case QsciLexerXML::SGMLComment:
    case QsciLexerXML::SGMLParameterComment:
        return {0x7f, 0xb0, 0x70};
    case QsciLexerXML::Entity:
    case QsciLexerXML::SGMLEntity:
    case QsciLexerXML::CDATA:
        return {0xd8, 0xc0, 0x70};
    case QsciLexerXML::SGMLError:
        return {0xff, 0x70, 0x70};
    default:
        return {0xd4, 0xd4, 0xd4};
    }
}

// Locking makes the editor component read-only, so that none of its commands can
// change a tag. This lifts that for an edit that is known to be good.
class Unlock {
public:
    explicit Unlock(Sci& editor) : editor_(editor), locked_(editor.SendScintilla(Sci::SCI_GETREADONLY) != 0) {
        editor_.SendScintilla(Sci::SCI_SETREADONLY, 0L);
    }

    ~Unlock() { editor_.SendScintilla(Sci::SCI_SETREADONLY, long(locked_)); }
    Unlock(const Unlock&) = delete;
    Unlock& operator=(const Unlock&) = delete;

private:
    Sci& editor_;
    bool locked_;
};

QString lineEnd(const Sci& editor) {
    switch (editor.eolMode()) {
    case Sci::EolWindows:
        return QStringLiteral("\r\n");
    case Sci::EolMac:
        return QStringLiteral("\r");
    default:
        return QStringLiteral("\n");
    }
}

QStringList localFiles(const QMimeData* data) {
    QStringList names;

    for (const auto& url : data->urls()) {
        if (url.isLocalFile()) {
            names << url.toLocalFile();
        }
    }

    return names;
}
}

EditorWidget::EditorWidget(QWidget* parent) : QWidget(parent), editor_(new Sci(this)) {
    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->addWidget(editor_);
    setFocusProxy(editor_);

    auto* lexer = new QsciLexerXML(editor_);
    lexer->setScriptsStyled(false);
    editor_->setUtf8(true);
    editor_->setLexer(lexer);

    editor_->setAutoIndent(true);
    editor_->setIndentationsUseTabs(false);
    editor_->setTabWidth(4);
    // Follow the longest line that has been shown, instead of a fixed width.
    editor_->SendScintilla(Sci::SCI_SETSCROLLWIDTHTRACKING, 1L);
    editor_->SendScintilla(Sci::SCI_SETSCROLLWIDTH, 1L);

    editor_->setFolding(Sci::BoxedTreeFoldStyle, 2);
    editor_->setMarginLineNumbers(numberMargin, true);
    editor_->setMarginType(markMargin, Sci::SymbolMargin);
    editor_->setMarginWidth(markMargin, 14);
    editor_->setMarginMarkerMask(markMargin, (1 << errorMark) | (1 << warningMark));
    editor_->setMarginMarkerMask(numberMargin, 0);
    editor_->markerDefine(Sci::Circle, errorMark);
    editor_->markerDefine(Sci::Circle, warningMark);
    editor_->setMarkerBackgroundColor(errorColor, errorMark);
    editor_->setMarkerBackgroundColor(warningColor, warningMark);
    editor_->indicatorDefine(Sci::SquiggleIndicator, errorLine);
    editor_->indicatorDefine(Sci::SquiggleIndicator, warningLine);
    editor_->setIndicatorForegroundColor(errorColor, errorLine);
    editor_->setIndicatorForegroundColor(warningColor, warningLine);

    editor_->indicatorDefine(Sci::SquiggleIndicator, remarkLine);
    editor_->setIndicatorForegroundColor(remarkColor, remarkLine);

    editor_->indicatorDefine(Sci::StraightBoxIndicator, matchBox);
    editor_->setIndicatorDrawUnder(true, matchBox);

    // These keys are in the menus, for something else.
    for (const auto command : {QsciCommand::LineTranspose, QsciCommand::LineCut, QsciCommand::LineCopy}) {
        if (auto* bound = editor_->standardCommands()->find(command)) {
            bound->setKey(0);
        }
    }

    // By default a dropped file would be inserted as its name.
    editor_->installEventFilter(this);
    editor_->viewport()->installEventFilter(this);

    connect(editor_, &Sci::textChanged, this, &EditorWidget::textChanged);
    connect(editor_, &Sci::modificationChanged, this, &EditorWidget::modifiedChanged);
    connect(editor_, &Sci::cursorPositionChanged, this, &EditorWidget::cursorMoved);
    connect(editor_, &Sci::linesChanged, this, &EditorWidget::fitLineNumbers);
    connect(editor_, &Sci::SCN_MODIFYATTEMPTRO, this, &EditorWidget::refused);
    connect(editor_, &Sci::SCN_CHARADDED, this, [this](int character) { emit typed(char32_t(character)); });
    connect(editor_, qOverload<const char*, int>(&Sci::SCN_AUTOCSELECTION), this, [this](const char* word, int) {
        // Whoever listens knows better what to insert.
        const std::string taken = word;
        editor_->SendScintilla(Sci::SCI_AUTOCCANCEL);
        emit offerTaken(taken);
    });
    setPreferences({}, false);
}

void EditorWidget::setPreferences(const Preferences& preferences, bool dark) {
    preferences_ = preferences;
    dark_ = dark;
    auto font = preferences.font.isEmpty() ? QFontDatabase::systemFont(QFontDatabase::FixedFont)
                                           : QFont(preferences.font);
    font.setPointSize(preferences.fontSize);
    const QColor ink = dark ? QColor(0xd4, 0xd4, 0xd4) : QColor(Qt::black);
    const QColor paper = dark ? QColor(0x1e, 0x1e, 0x1e) : QColor(Qt::white);
    const QColor margin = dark ? QColor(0x2a, 0x2a, 0x2a) : QColor(0xf0, 0xf0, 0xf0);
    auto* lexer = static_cast<QsciLexerXML*>(editor_->lexer());
    lexer->setDefaultFont(font);
    lexer->setDefaultPaper(paper);
    lexer->setDefaultColor(ink);
    lexer->setFont(font);

    // The lexer's own colours are for white paper.
    for (int style = 0; style <= QsciLexerXML::SGMLBlockDefault; ++style) {
        if (!lexer->description(style).isEmpty()) {
            lexer->setColor(dark ? darkColor(style) : lexer->defaultColor(style), style);
            lexer->setPaper(dark ? paper : lexer->defaultPaper(style), style);
        }
    }

    if (!dark) {
        // Otherwise the gaps between declarations in a DTD look like a selection.
        lexer->setPaper(lexer->paper(QsciLexerXML::SGMLDefault), QsciLexerXML::SGMLBlockDefault);
    }

    editor_->setCaretForegroundColor(ink);
    editor_->setMarginsFont(font);
    editor_->setMarginsForegroundColor(dark ? QColor(0x90, 0x90, 0x90) : QColor(0x60, 0x60, 0x60));
    editor_->setMarginsBackgroundColor(margin);
    editor_->setFoldMarginColors(margin, margin);

    // The symbols that fold and unfold.
    for (int marker = Sci::SC_MARKNUM_FOLDEREND; marker <= int(Sci::SC_MARKNUM_FOLDEROPEN); ++marker) {
        editor_->setMarkerForegroundColor(margin, marker);
        editor_->setMarkerBackgroundColor(dark ? QColor(0x90, 0x90, 0x90) : QColor(Qt::black), marker);
    }

    editor_->setIndicatorForegroundColor(QColor(0xff, 0xb0, 0x40, dark ? 80 : 110), matchBox);
    editor_->setIndentationWidth(preferences.indent);
    editor_->setWrapMode(preferences.wrapLines ? Sci::WrapWord : Sci::WrapNone);
    showTags();
    fitLineNumbers();
}

bool EditorWidget::print(QPagedPaintDevice& device, const QString& title, int first, int last) {
    QPainter painter;

    if (!painter.begin(&device)) {
        return false;
    }

    setUpdatesEnabled(false);
    const bool dark = dark_;

    if (dark) {
        // The dark theme's colours are too pale for paper.
        setPreferences(preferences_, false);
    }

    const bool printed = printPages(painter, device, title, first, last);

    if (dark) {
        setPreferences(preferences_, true);
    }

    setUpdatesEnabled(true);
    return painter.end() && printed;
}

bool EditorWidget::printPages(QPainter& painter, QPagedPaintDevice& device, const QString& title, int first,
                              int last) {
    // QsciPrinter does the same, but it opens the default printer even to
    // write a PDF, and that can take minutes if the printer is on a network.
    editor_->SendScintilla(Sci::SCI_SETPRINTCOLOURMODE, long(Sci::SC_PRINT_COLOURONWHITE));
    editor_->SendScintilla(Sci::SCI_SETPRINTWRAPMODE, long(Sci::SC_WRAP_WORD));
    const QFont font(QGuiApplication::font().family(), 8);
    const QFontMetrics metrics(font, &device);
    const int height = metrics.height();
    const QRect paper(0, 0, device.width(), device.height());
    const auto text = paper.adjusted(0, 2 * height, 0, 0);
    const auto end = editor_->SendScintilla(Sci::SCI_GETLENGTH);
    bool begun = false;

    for (long at = 0, page = 1; (at < end) && ((last == 0) || (page <= last)); ++page) {
        const bool wanted = page >= first;

        if (wanted) {
            if (begun && !device.newPage()) {
                return false;
            }

            begun = true;
            const auto number = QString::number(page);
            const int room = paper.width() - metrics.horizontalAdvance(number) - 2 * height;
            painter.setFont(font);
            painter.setPen(Qt::black);
            painter.drawText(paper, Qt::AlignTop | Qt::AlignRight, number);
            painter.drawText(paper, Qt::AlignTop | Qt::AlignLeft, metrics.elidedText(title, Qt::ElideMiddle, room));
        }

        const auto next =
            editor_->SendScintilla(Sci::SCI_FORMATRANGE, static_cast<unsigned long>(wanted), &painter, text, at, end);

        if (next <= at) {
            // Not even one line fits.
            return false;
        }

        at = next;
    }

    return begun;
}

void EditorWidget::setTagView(TagView view) {
    tagView_ = view;
    showTags();
    editor_->ensureCursorVisible();
}

void EditorWidget::showTags() {
    for (int style = 0; style <= QsciLexerXML::SGMLBlockDefault; ++style) {
        bool visible = true;

        switch (style) {
        case QsciLexerXML::Default:
        case QsciLexerXML::Entity:
            break;
        case QsciLexerXML::Attribute:
        case QsciLexerXML::UnknownAttribute:
        case QsciLexerXML::HTMLNumber:
        case QsciLexerXML::HTMLDoubleQuotedString:
        case QsciLexerXML::HTMLSingleQuotedString:
        case QsciLexerXML::OtherInTag:
        case QsciLexerXML::HTMLValue:
            visible = tagView_ == TagView::Everything;
            break;
        default:
            visible = tagView_ != TagView::NoTags;
        }

        editor_->SendScintilla(Sci::SCI_STYLESETVISIBLE, static_cast<unsigned long>(style), long(visible));
    }
}

void EditorWidget::setLocked(bool locked) {
    locked_ = locked;
    editor_->SendScintilla(Sci::SCI_AUTOCCANCEL);
    editor_->SendScintilla(Sci::SCI_SETREADONLY, long(locked));
}

QColor EditorWidget::paper() const {
    return editor_->lexer()->paper(QsciLexerXML::Default);
}

std::string EditorWidget::text() const {
    const auto length = editor_->SendScintilla(Sci::SCI_GETLENGTH);
    const auto* start = static_cast<const char*>(editor_->SendScintillaPtrResult(Sci::SCI_GETCHARACTERPOINTER));
    return {start, std::size_t(length)};
}

void EditorWidget::followLineEnds(const std::string& text) {
    // New lines should end the way the first one does.
    const auto end = text.find_first_of("\r\n");

    if (end != text.npos) {
        const bool windows = (text[end] == '\r') && (end + 1 < text.size()) && (text[end + 1] == '\n');
        editor_->setEolMode(windows ? Sci::EolWindows : (text[end] == '\r') ? Sci::EolMac : Sci::EolUnix);
    }
}

void EditorWidget::load(const std::string& text) {
    const Unlock unlock(*editor_);
    followLineEnds(text);
    editor_->SendScintilla(Sci::SCI_SETTEXT, text.c_str());
    editor_->SendScintilla(Sci::SCI_EMPTYUNDOBUFFER);
    editor_->SendScintilla(Sci::SCI_SETSAVEPOINT);
    editor_->setCursorPosition(0, 0);
}

void EditorWidget::load(const std::string& saved, const std::string& changed) {
    load(saved);
    followLineEnds(changed);
    put(changed);
}

void EditorWidget::put(const std::string& text) {
    const Unlock unlock(*editor_);
    editor_->SendScintilla(Sci::SCI_TARGETWHOLEDOCUMENT);
    editor_->SendScintilla(Sci::SCI_REPLACETARGET, static_cast<std::uintptr_t>(text.size()), text.data());
}

bool EditorWidget::replaceAll(const std::string& text) {
    if (locked_ && !xml::sameMarkup(this->text(), text)) {
        emit refused();
        return false;
    }

    const auto before = cursor();
    put(text);
    goTo({before.line, 0});
    return true;
}

bool EditorWidget::isModified() const {
    return editor_->isModified();
}

void EditorWidget::setSaved() {
    editor_->setModified(false);
}

base::Position EditorWidget::cursor() const {
    int line = 0;
    int column = 0;
    editor_->getCursorPosition(&line, &column);
    return {line + 1L, column + 1L};
}

void EditorWidget::goTo(base::Position position) {
    const int line = int(std::clamp(position.line, 1L, long(editor_->lines()))) - 1;
    const auto start = editor_->SendScintilla(Sci::SCI_POSITIONFROMLINE, line);
    const auto end = editor_->SendScintilla(Sci::SCI_GETLINEENDPOSITION, line);
    int last = 0;
    int column = 0;
    editor_->lineIndexFromPosition(int(end), &last, &last);
    editor_->lineIndexFromPosition(int(start), &column, &column);
    column = int(std::clamp(position.column - 1, 0L, long(last)));
    editor_->ensureLineVisible(line);
    editor_->setCursorPosition(line, column);
    editor_->ensureCursorVisible();
}

xml::Range EditorWidget::selection() const {
    return {std::size_t(editor_->SendScintilla(Sci::SCI_GETSELECTIONSTART)),
            std::size_t(editor_->SendScintilla(Sci::SCI_GETSELECTIONEND))};
}

void EditorWidget::select(xml::Range range) {
    // It may be in a folded part.
    for (const auto end : {range.from, range.to}) {
        editor_->ensureLineVisible(int(editor_->SendScintilla(Sci::SCI_LINEFROMPOSITION, long(end))));
    }

    editor_->SendScintilla(Sci::SCI_SETSEL, static_cast<unsigned long>(range.from), long(range.to));
    editor_->ensureCursorVisible();
}

bool EditorWidget::apply(const xml::Edit& edit) {
    if (locked_) {
        const auto before = text();
        auto after = before;
        after.replace(edit.replaced.from, edit.replaced.to - edit.replaced.from, edit.text);

        if (!xml::sameMarkup(before, after)) {
            emit refused();
            return false;
        }
    }

    const Unlock unlock(*editor_);
    // Without a group, undo takes back a run of typed characters together.
    const bool group = (edit.replaced.from != edit.replaced.to) && !edit.text.empty();

    if (group) {
        editor_->beginUndoAction();
    }

    editor_->SendScintilla(Sci::SCI_SETTARGETSTART, static_cast<unsigned long>(edit.replaced.from));
    editor_->SendScintilla(Sci::SCI_SETTARGETEND, static_cast<unsigned long>(edit.replaced.to));
    editor_->SendScintilla(Sci::SCI_REPLACETARGET, static_cast<std::uintptr_t>(edit.text.size()), edit.text.data());

    if (group) {
        editor_->endUndoAction();
    }

    select(edit.selection);
    return true;
}

void EditorWidget::showProblems(const base::Diagnostics& diagnostics) {
    editor_->markerDeleteAll(errorMark);
    editor_->markerDeleteAll(warningMark);
    const auto length = editor_->SendScintilla(Sci::SCI_GETLENGTH);

    for (const int indicator : {errorLine, warningLine}) {
        editor_->SendScintilla(Sci::SCI_SETINDICATORCURRENT, indicator);
        editor_->SendScintilla(Sci::SCI_INDICATORCLEARRANGE, 0UL, length);
    }

    std::size_t marks = 0;

    for (const auto& each : diagnostics) {
        if ((each.position.line < 1) || (each.position.line > editor_->lines())) {
            continue;
        }

        if (++marks > mostMarks) {
            break;
        }

        const int line = int(each.position.line) - 1;
        const bool error = each.severity == base::Severity::Error;
        editor_->markerAdd(line, error ? errorMark : warningMark);

        auto from = editor_->SendScintilla(Sci::SCI_GETLINEINDENTPOSITION, line);
        auto to = editor_->SendScintilla(Sci::SCI_GETLINEENDPOSITION, line);
        constexpr long longLine = 300;

        // In a file without line breaks, the whole line says nothing.
        if ((to - from > longLine) && (each.position.column > 0)) {
            const long at = std::min(editor_->SendScintilla(Sci::SCI_POSITIONFROMLINE, line) + each.position.column, to);
            from = std::max(from, at - longLine / 10);
            to = std::min(to, at + 1);
        }

        editor_->SendScintilla(Sci::SCI_SETINDICATORCURRENT, error ? errorLine : warningLine);
        editor_->SendScintilla(Sci::SCI_INDICATORFILLRANGE, static_cast<unsigned long>(from), to - from);
    }
}

void EditorWidget::showRemarks(const std::vector<xml::Range>& places) {
    editor_->SendScintilla(Sci::SCI_SETINDICATORCURRENT, remarkLine);
    editor_->SendScintilla(Sci::SCI_INDICATORCLEARRANGE, 0UL, editor_->SendScintilla(Sci::SCI_GETLENGTH));

    for (const auto& each : places) {
        editor_->SendScintilla(Sci::SCI_INDICATORFILLRANGE, static_cast<unsigned long>(each.from),
                               long(each.to - each.from));
    }
}

long EditorWidget::lineAt(std::size_t position) const {
    return editor_->SendScintilla(Sci::SCI_LINEFROMPOSITION, long(position)) + 1;
}

void EditorWidget::offer(const std::vector<std::string>& words, std::size_t entered) {
    // Taking a word would not go through the lock.
    if (words.empty() || locked_) {
        editor_->SendScintilla(Sci::SCI_AUTOCCANCEL);
        return;
    }

    std::string list;

    for (const auto& each : words) {
        list += (list.empty() ? "" : "\n") + each;
    }

    // By default a space ends a word and "?" an image number.
    editor_->SendScintilla(Sci::SCI_AUTOCSETSEPARATOR, long('\n'));
    editor_->SendScintilla(Sci::SCI_AUTOCSETTYPESEPARATOR, 1L);
    editor_->SendScintilla(Sci::SCI_AUTOCSETIGNORECASE, 1L);
    editor_->SendScintilla(Sci::SCI_AUTOCSETORDER, long(Sci::SC_ORDER_PERFORMSORT));
    editor_->SendScintilla(Sci::SCI_AUTOCSETCHOOSESINGLE, 0L);
    editor_->SendScintilla(Sci::SCI_AUTOCSETMAXHEIGHT, 10L);
    editor_->SendScintilla(Sci::SCI_AUTOCSHOW, static_cast<std::uintptr_t>(entered), list.c_str());
}

bool EditorWidget::isOffering() const {
    return editor_->SendScintilla(Sci::SCI_AUTOCACTIVE) != 0;
}

void EditorWidget::showMatches(const std::vector<text::Match>& matches) {
    editor_->SendScintilla(Sci::SCI_SETINDICATORCURRENT, matchBox);
    editor_->SendScintilla(Sci::SCI_INDICATORCLEARRANGE, 0UL, editor_->SendScintilla(Sci::SCI_GETLENGTH));
    auto first = matches.begin();

    if (matches.size() > mostBoxes) {
        first = std::ranges::lower_bound(matches, selection().from, {}, &text::Match::from);
        first -= std::min<std::ptrdiff_t>(first - matches.begin(), mostBoxes / 2);
    }

    const auto count = std::min<std::ptrdiff_t>(matches.end() - first, mostBoxes);

    for (const auto& each : std::ranges::subrange(first, first + count)) {
        if (each.to > each.from) {
            editor_->SendScintilla(Sci::SCI_INDICATORFILLRANGE, static_cast<unsigned long>(each.from),
                                   long(each.to - each.from));
        }
    }
}

int EditorWidget::shownMatches() const {
    const auto length = editor_->SendScintilla(Sci::SCI_GETLENGTH);
    int count = 0;

    for (long at = 0; at < length;) {
        count += int(editor_->SendScintilla(Sci::SCI_INDICATORVALUEAT, matchBox, at));
        const auto end = editor_->SendScintilla(Sci::SCI_INDICATOREND, matchBox, at);
        at = (end > at) ? end : length;
    }

    return count;
}

int EditorWidget::foldDepth(long line) const {
    // Folding is worked out as text is drawn, so finish it first.
    editor_->SendScintilla(Sci::SCI_COLOURISE, 0UL, -1L);
    const auto level = editor_->SendScintilla(Sci::SCI_GETFOLDLEVEL, line - 1);
    return int(level & Sci::SC_FOLDLEVELNUMBERMASK) - Sci::SC_FOLDLEVELBASE;
}

void EditorWidget::undo() {
    const Unlock unlock(*editor_);
    editor_->undo();
}

void EditorWidget::redo() {
    const Unlock unlock(*editor_);
    editor_->redo();
}

void EditorWidget::cut() {
    if (!locked_) {
        editor_->cut();
        return;
    }

    if (const auto range = selection(); range.from != range.to) {
        copy();
        enterXml({});
    }
}

void EditorWidget::copy() {
    const auto range = selection();

    // What is out of sight should not turn up elsewhere.
    if ((tagView_ == TagView::NoTags) && (range.from != range.to)) {
        QGuiApplication::clipboard()->setText(toQt(std::string_view(xml::withoutMarkup(text(), range))));
        return;
    }

    editor_->copy();
}

void EditorWidget::paste() {
    if (!locked_) {
        editor_->paste();
        return;
    }

    if (auto text = QGuiApplication::clipboard()->text(); !text.isEmpty()) {
        text.replace(QStringLiteral("\r\n"), QStringLiteral("\n"));
        text.replace(QLatin1Char('\n'), lineEnd(*editor_));
        // It may have been copied from here.
        enterXml(xml::escapeAroundReferences(text.toStdString()));
    }
}

void EditorWidget::selectAll() {
    editor_->selectAll();
}

void EditorWidget::foldAll() {
    editor_->SendScintilla(Sci::SCI_FOLDALL, long(Sci::SC_FOLDACTION_CONTRACT));
}

void EditorWidget::unfoldAll() {
    editor_->SendScintilla(Sci::SCI_FOLDALL, long(Sci::SC_FOLDACTION_EXPAND));
}

void EditorWidget::zoomIn() {
    editor_->zoomIn();
    fitLineNumbers();
}

void EditorWidget::zoomOut() {
    editor_->zoomOut();
    fitLineNumbers();
}

void EditorWidget::resetZoom() {
    editor_->zoomTo(0);
    fitLineNumbers();
}

void EditorWidget::enter(const QString& text) {
    enterXml(xml::escapeText(text.toStdString()));
}

void EditorWidget::enterXml(const std::string& entered) {
    const auto text = this->text();
    auto range = selection();

    if ((range.from == range.to) && (tagView_ == TagView::NoTags)) {
        range.from = range.to = xml::textPlace(text, range.from);
    }

    if (const auto edit = xml::replaceText(text, range, entered)) {
        apply(*edit);
    }
    else {
        emit refused();
    }
}

void EditorWidget::enterLine() {
    const auto text = this->text();
    const auto cursor = selection().from;
    const auto before = std::string_view(text).substr(0, cursor);
    const auto line = before.substr(before.find_last_of("\r\n") + 1);
    const auto indent = line.substr(0, std::min(line.find_first_not_of(" \t"), line.size()));
    enterXml(lineEnd(*editor_).toStdString() + std::string(indent));
}

bool EditorWidget::deleteLocked(const QKeyEvent& press) {
    const bool back = press.key() == Qt::Key_Backspace;
    const bool word = press.modifiers() & Qt::ControlModifier;
    const bool line = word && (press.modifiers() & Qt::ShiftModifier);
    auto range = selection();

    if (range.from != range.to) {
        enterXml({});
        return true;
    }

    if (!word) {
        const auto text = this->text();

        if (const auto edit = back ? xml::deleteBefore(text, range.from) : xml::deleteAfter(text, range.from)) {
            apply(*edit);
        }
        else {
            emit refused();
        }

        return true;
    }

    if (line) {
        const int number = int(editor_->SendScintilla(Sci::SCI_LINEFROMPOSITION, long(range.from)));
        (back ? range.from : range.to) = std::size_t(
            editor_->SendScintilla(back ? Sci::SCI_POSITIONFROMLINE : Sci::SCI_GETLINEENDPOSITION, number));
        select(range);
    }
    else {
        editor_->SendScintilla(back ? Sci::SCI_WORDLEFTEXTEND : Sci::SCI_WORDRIGHTEXTEND);
    }

    if (const auto found = selection(); found.from != found.to) {
        enterXml({});
    }

    return true;
}

bool EditorWidget::pressLocked(const QKeyEvent& press) {
    // The menus have these too, but the component would take them first.
    const std::pair<QKeySequence::StandardKey, void (EditorWidget::*)()> commands[]{
        {QKeySequence::Undo, &EditorWidget::undo},   {QKeySequence::Redo, &EditorWidget::redo},
        {QKeySequence::Cut, &EditorWidget::cut},     {QKeySequence::Copy, &EditorWidget::copy},
        {QKeySequence::Paste, &EditorWidget::paste},
    };

    for (const auto& [key, command] : commands) {
        if (press.matches(key)) {
            (this->*command)();
            return true;
        }
    }

    const auto modifiers = press.modifiers() & ~(Qt::ShiftModifier | Qt::KeypadModifier);

    switch (press.key()) {
    case Qt::Key_Backspace:
    case Qt::Key_Delete:
        return deleteLocked(press);
    case Qt::Key_Return:
    case Qt::Key_Enter:
        enterLine();
        return true;
    case Qt::Key_Tab: {
        if (modifiers != Qt::NoModifier) {
            return false;
        }

        const int width = std::max(editor_->indentationWidth(), 1);
        enter(QString(width - int(cursor().column - 1) % width, QLatin1Char(' ')));
        return true;
    }
    case Qt::Key_Backtab:
        // Otherwise the focus would go somewhere else.
        return true;
    default:
        break;
    }

    // Ctrl and Alt together are AltGr on some keyboards.
    const bool plain = (modifiers == Qt::NoModifier) || (modifiers == (Qt::ControlModifier | Qt::AltModifier)) ||
                       (modifiers == Qt::GroupSwitchModifier);

    if (!plain || press.text().isEmpty() || !(press.text().front().isPrint() || press.text().front().isSurrogate())) {
        return false;
    }

    enter(press.text());
    return true;
}

void EditorWidget::showMenu(const QContextMenuEvent& event) {
    auto* menu = new QMenu(this);
    menu->setAttribute(Qt::WA_DeleteOnClose);
    menu->addAction(tr("Undo"), this, &EditorWidget::undo)->setEnabled(editor_->isUndoAvailable());
    menu->addAction(tr("Redo"), this, &EditorWidget::redo)->setEnabled(editor_->isRedoAvailable());
    menu->addSeparator();
    menu->addAction(tr("Cut"), this, &EditorWidget::cut)->setEnabled(editor_->hasSelectedText());
    menu->addAction(tr("Copy"), this, &EditorWidget::copy)->setEnabled(editor_->hasSelectedText());
    menu->addAction(tr("Paste"), this, &EditorWidget::paste);
    menu->addSeparator();
    menu->addAction(tr("Select All"), this, &EditorWidget::selectAll);
    menu->popup(event.globalPos());
}

bool EditorWidget::eventFilter(QObject* watched, QEvent* event) {
    if (locked_) {
        if ((event->type() == QEvent::KeyPress) && pressLocked(*static_cast<QKeyEvent*>(event))) {
            return true;
        }

        if (event->type() == QEvent::InputMethod) {
            // The part that is still being composed is shown by the system only.
            if (const auto text = static_cast<QInputMethodEvent*>(event)->commitString(); !text.isEmpty()) {
                enter(text);
            }

            return true;
        }

        if (event->type() == QEvent::ContextMenu) {
            showMenu(*static_cast<QContextMenuEvent*>(event));
            return true;
        }
    }

    if ((event->type() == QEvent::DragEnter) || (event->type() == QEvent::DragMove) ||
        (event->type() == QEvent::Drop)) {
        auto* drop = static_cast<QDropEvent*>(event);

        if (const auto names = localFiles(drop->mimeData()); !names.isEmpty()) {
            drop->setDropAction(Qt::CopyAction);
            drop->accept();

            if (event->type() == QEvent::Drop) {
                emit filesDropped(names);
            }

            return true;
        }
    }

    return QWidget::eventFilter(watched, event);
}

void EditorWidget::fitLineNumbers() {
    const auto digits = std::max<qsizetype>(QString::number(editor_->lines()).size(), 3);
    editor_->setMarginWidth(numberMargin, QString(digits + 1, QLatin1Char('0')));
}
} // namespace qxe::gui
