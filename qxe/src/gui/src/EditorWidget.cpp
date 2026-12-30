#include <qxe/gui/EditorWidget.hpp>
#include <Qsci/qscilexerxml.h>
#include <Qsci/qsciscintilla.h>
#include <QDropEvent>
#include <QFontDatabase>
#include <QMimeData>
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
// More would only slow the editor down.
constexpr std::size_t mostMarks = 1000;
constexpr std::size_t mostBoxes = 10000;

const QColor errorColor(0xd0, 0x20, 0x20);
const QColor warningColor(0xc0, 0x80, 0x00);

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

    editor_->indicatorDefine(Sci::StraightBoxIndicator, matchBox);
    editor_->setIndicatorDrawUnder(true, matchBox);

    // By default a dropped file would be inserted as its name.
    editor_->installEventFilter(this);
    editor_->viewport()->installEventFilter(this);

    connect(editor_, &Sci::textChanged, this, &EditorWidget::textChanged);
    connect(editor_, &Sci::modificationChanged, this, &EditorWidget::modifiedChanged);
    connect(editor_, &Sci::cursorPositionChanged, this, &EditorWidget::cursorMoved);
    connect(editor_, &Sci::linesChanged, this, &EditorWidget::fitLineNumbers);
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
    fitLineNumbers();
}

QColor EditorWidget::paper() const {
    return editor_->lexer()->paper(QsciLexerXML::Default);
}

std::string EditorWidget::text() const {
    const auto length = editor_->SendScintilla(Sci::SCI_GETLENGTH);
    const auto* start = static_cast<const char*>(editor_->SendScintillaPtrResult(Sci::SCI_GETCHARACTERPOINTER));
    return {start, std::size_t(length)};
}

void EditorWidget::load(const std::string& text) {
    // New lines should end the way the first one does.
    const auto end = text.find_first_of("\r\n");

    if (end != text.npos) {
        const bool windows = (text[end] == '\r') && (end + 1 < text.size()) && (text[end + 1] == '\n');
        editor_->setEolMode(windows ? Sci::EolWindows : (text[end] == '\r') ? Sci::EolMac : Sci::EolUnix);
    }

    editor_->SendScintilla(Sci::SCI_SETTEXT, text.c_str());
    editor_->SendScintilla(Sci::SCI_EMPTYUNDOBUFFER);
    editor_->SendScintilla(Sci::SCI_SETSAVEPOINT);
    editor_->setCursorPosition(0, 0);
}

void EditorWidget::replaceAll(const std::string& text) {
    const auto before = cursor();
    editor_->SendScintilla(Sci::SCI_TARGETWHOLEDOCUMENT);
    editor_->SendScintilla(Sci::SCI_REPLACETARGET, static_cast<std::uintptr_t>(text.size()), text.data());
    goTo({before.line, 0});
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

void EditorWidget::apply(const xml::Edit& edit) {
    editor_->beginUndoAction();
    editor_->SendScintilla(Sci::SCI_SETTARGETSTART, static_cast<unsigned long>(edit.replaced.from));
    editor_->SendScintilla(Sci::SCI_SETTARGETEND, static_cast<unsigned long>(edit.replaced.to));
    editor_->SendScintilla(Sci::SCI_REPLACETARGET, static_cast<std::uintptr_t>(edit.text.size()), edit.text.data());
    editor_->endUndoAction();
    select(edit.selection);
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

void EditorWidget::offer(const std::vector<std::string>& words, std::size_t entered) {
    if (words.empty()) {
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
    editor_->undo();
}

void EditorWidget::redo() {
    editor_->redo();
}

void EditorWidget::cut() {
    editor_->cut();
}

void EditorWidget::copy() {
    editor_->copy();
}

void EditorWidget::paste() {
    editor_->paste();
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

bool EditorWidget::eventFilter(QObject* watched, QEvent* event) {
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
