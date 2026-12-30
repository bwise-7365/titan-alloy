#include "TempDir.hpp"
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/Dialogs.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <qxe/gui/FindBar.hpp>
#include <qxe/gui/InsertPanel.hpp>
#include <qxe/gui/MainWindow.hpp>
#include <qxe/gui/OutlinePanel.hpp>
#include <qxe/gui/ProblemsModel.hpp>
#include <qxe/gui/ReviewPanel.hpp>
#include <qxe/gui/SettingsDialog.hpp>
#include <qxe/gui/XPathPanel.hpp>
#include <qxe/gui/XsltPanel.hpp>
#include <QAbstractScrollArea>
#include <QAction>
#include <QAbstractScrollArea>
#include <QApplication>
#include <QClipboard>
#include <QComboBox>
#include <QDropEvent>
#include <QElapsedTimer>
#include <QKeyEvent>
#include <QLineEdit>
#include <QMimeData>
#include <QPdfWriter>
#include <QPlainTextEdit>
#include <QTreeView>
#include <QTreeWidget>
#include <QUrl>

using namespace qxe;
using Unsaved = gui::Dialogs::Unsaved;

namespace {
// Gives prepared answers and remembers what it was asked.
class Answers final : public gui::Dialogs {
public:
    std::vector<base::Path> filesToOpen(QWidget*, const base::Path&) override { return {}; }
    base::Path fileToSave(QWidget*, const base::Path&) override { return saveAs; }
    base::Path grammar(QWidget*, const base::Path&) override { return schema; }
    base::Path dtd(QWidget*, const base::Path&) override { return dtdFile; }
    base::Path stylesheet(QWidget*, const base::Path&) override { return sheet; }
    base::Path rules(QWidget*, const base::Path&) override { return {}; }
    Unsaved unsaved(QWidget*, const QString&) override {
        ++unsavedCount;
        return onUnsaved;
    }
    Unfinished unfinished(QWidget*, const QStringList& names) override {
        unfinishedNames = names;
        return onUnfinished;
    }
    bool confirm(QWidget*, const QString& question, const QString&) override {
        asked = question;
        return agree;
    }
    // No test may wait for whatever printer there is, or use its paper.
    std::unique_ptr<QPrinter> printer(QWidget*) override { return {}; }
    base::Path pdf(QWidget*, const base::Path&) override { return printTo; }
    std::optional<gui::Preferences> preferences(QWidget*, const gui::Preferences&) override { return chosen; }
    void error(QWidget*, const QString& message) override { lastError = message; }

    base::Path saveAs;
    base::Path schema;
    base::Path sheet;
    base::Path dtdFile;
    base::Path printTo;
    Unsaved onUnsaved = Unsaved::Cancel;
    std::optional<gui::Preferences> chosen;
    Unfinished onUnfinished = Unfinished::Later;
    QStringList unfinishedNames;
    bool agree = false;
    int unsavedCount = 0;
    QString asked;
    QString lastError;
};

class Window : public testing::Test {
protected:
    Window() { window.show(); }

    std::string text() { return window.page().editor().text(); }

    // Waits for the background check, including the pause after typing.
    void settle() {
        QElapsedTimer timer;
        timer.start();

        while (window.page().isChecking() && (timer.elapsed() < 10000)) {
            QApplication::processEvents(QEventLoop::AllEvents, 20);
        }

        ASSERT_FALSE(window.page().isChecking());
        // The result arrives as an event of its own.
        QApplication::processEvents();
    }

    void finish(const auto& panel) {
        QElapsedTimer timer;
        timer.start();

        while (panel.isRunning() && (timer.elapsed() < 10000)) {
            QApplication::processEvents(QEventLoop::AllEvents, 20);
        }

        QApplication::processEvents();
    }

    TempDir dir;
    Answers answers;
    // Never the real ones of whoever runs this.
    gui::Settings settings{gui::toQt(dir.path() / "settings.ini")};
    gui::MainWindow window{answers, settings};
};
}

TEST_F(Window, OpensEditsAndSavesInTheOriginalEncoding) {
    const auto path = dir.write("a.xml", "<?xml version='1.0' encoding='ISO-8859-1'?>\r\n<a>\xe9</a>");
    ASSERT_TRUE(window.openFile(path));
    EXPECT_EQ(window.pageCount(), 1);
    EXPECT_FALSE(window.page().isModified());
    EXPECT_EQ(window.page().encoding().name, "ISO-8859-1");
    EXPECT_NE(text().find("\xc3\xa9"), std::string::npos);

    window.page().editor().replaceAll("<?xml version='1.0' encoding='ISO-8859-1'?>\r\n<b>\xc3\xa9</b>");
    EXPECT_TRUE(window.page().isModified());
    EXPECT_TRUE(window.isWindowModified());
    ASSERT_TRUE(window.save());
    EXPECT_FALSE(window.page().isModified());
    EXPECT_EQ(*base::readFile(path), "<?xml version='1.0' encoding='ISO-8859-1'?>\r\n<b>\xe9</b>");

    window.page().editor().undo();
    EXPECT_TRUE(window.page().isModified());
}

TEST_F(Window, OpensEachFileOnce) {
    const auto a = dir.write("a.xml", "<a/>");
    const auto b = dir.write("b.xml", "<b/>");
    window.openFile(a);
    window.openFile(b);
    EXPECT_EQ(window.pageCount(), 2);
    EXPECT_TRUE(window.openFile(dir.path() / "." / "a.xml"));
    EXPECT_EQ(window.pageCount(), 2);
    EXPECT_EQ(text(), "<a/>");
    EXPECT_FALSE(window.openFile(dir.path() / "none.xml"));
    EXPECT_TRUE(answers.lastError.contains("none.xml"));
    EXPECT_EQ(window.pageCount(), 2);
}

TEST_F(Window, NeverLosesUnsavedTextWithoutAsking) {
    window.page().editor().replaceAll("<mine/>");
    answers.onUnsaved = Unsaved::Cancel;
    EXPECT_FALSE(window.closePage(0));
    EXPECT_FALSE(window.close());
    EXPECT_EQ(answers.unsavedCount, 2);
    EXPECT_EQ(text(), "<mine/>");

    // Choosing Save and then cancelling the file dialog also keeps it.
    answers.onUnsaved = Unsaved::Save;
    EXPECT_FALSE(window.close());
    EXPECT_EQ(text(), "<mine/>");

    answers.saveAs = dir.path() / "mine.xml";
    EXPECT_TRUE(window.closePage(0));
    EXPECT_EQ(*base::readFile(answers.saveAs), "<mine/>");
    EXPECT_EQ(window.pageCount(), 1);
    EXPECT_TRUE(window.page().isBlank());
}

TEST_F(Window, AsksBeforeOverwritingSomeoneElsesChange) {
    const auto path = dir.write("a.xml", "<a/>");
    window.openFile(path);
    window.page().editor().replaceAll("<mine/>");
    dir.write("a.xml", "<theirs/>");
    std::filesystem::last_write_time(path, std::filesystem::last_write_time(path) + std::chrono::seconds(5));

    EXPECT_FALSE(window.save());
    EXPECT_EQ(*base::readFile(path), "<theirs/>");
    window.reload();
    EXPECT_EQ(text(), "<mine/>");

    answers.agree = true;
    EXPECT_TRUE(window.save());
    EXPECT_EQ(*base::readFile(path), "<mine/>");
}

TEST_F(Window, KeepsTextThatCannotBeSaved) {
    const auto path = dir.write("a.xml", "<?xml version='1.0' encoding='ISO-8859-1'?><a/>");
    window.openFile(path);
    window.page().editor().replaceAll("<?xml version='1.0' encoding='ISO-8859-1'?><a>\xe6\x97\xa5</a>");
    EXPECT_FALSE(window.save());
    EXPECT_TRUE(answers.lastError.contains("ISO-8859-1"));
    EXPECT_TRUE(window.page().isModified());
}

TEST_F(Window, OffersToOpenBadBytes) {
    const auto path = dir.write("a.xml", "<a>\xe9</a>");
    EXPECT_FALSE(window.openFile(path));
    EXPECT_TRUE(answers.asked.contains("windows-1252"));
    answers.agree = true;
    EXPECT_TRUE(window.openFile(path));
    EXPECT_EQ(text(), "<a>\xc3\xa9</a>");
    EXPECT_TRUE(window.save());
    EXPECT_EQ(*base::readFile(path), "<a>\xc3\xa9</a>");
}

TEST_F(Window, ChecksInTheBackgroundAndGoesToTheProblem) {
    settle();
    EXPECT_EQ(window.problems().rowCount(), 0);
    window.page().editor().replaceAll("<a>\n  <b>\n</a>\n");
    settle();
    ASSERT_GT(window.problems().rowCount(), 0);
    EXPECT_EQ(window.problems().at(0).position.line, 3);
    window.goToProblem(0);
    EXPECT_EQ(window.page().editor().cursor().line, 3);

    window.page().editor().replaceAll("<a>\n  <b/>\n</a>\n");
    settle();
    EXPECT_EQ(window.problems().rowCount(), 0);
}

TEST_F(Window, ShowsOnlyTheNewestCheck) {
    // Slow to check, and wrong. Its result must not replace the later one.
    window.page().editor().replaceAll("<a>" + std::string(3000000, ' ') + "<b></a>");
    window.page().check();
    window.page().editor().replaceAll("<a/>");
    window.page().check();
    settle();
    EXPECT_TRUE(window.page().diagnostics().empty());
}

TEST_F(Window, ValidatesAgainstAChosenSchemaAndOpensIt) {
    const auto start = std::string("<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>\n");
    answers.schema = dir.write("a.xsd", start + "<xs:element name='a' type='xs:int'/></xs:schema>");
    window.openFile(dir.write("a.xml", "<a>\nx</a>"));
    settle();
    EXPECT_TRUE(window.page().diagnostics().empty());
    window.addGrammar();
    settle();
    ASSERT_GT(window.problems().rowCount(), 0);
    EXPECT_TRUE(window.page().isAbout(window.problems().at(0)));

    dir.write("a.xsd", start + "<xs:element name='a' type='none'/></xs:schema>");
    window.page().check();
    settle();
    ASSERT_GT(window.problems().rowCount(), 0);
    window.goToProblem(0);
    EXPECT_EQ(window.page().name(), "a.xsd");
    EXPECT_EQ(window.page().editor().cursor().line, 2);
}

TEST_F(Window, ClosesDuringACheck) {
    window.newDocument();
    window.page().editor().load("<a>" + std::string(3000000, ' ') + "</a>");
    window.page().check();
    EXPECT_TRUE(window.closePage(1));
    QApplication::processEvents();
    EXPECT_EQ(window.pageCount(), 1);
}

TEST_F(Window, FormatsAsOneUndoableEdit) {
    window.page().editor().load("<a><b/></a>");
    window.format();
    EXPECT_EQ(text(), "<a>\n  <b/>\n</a>\n");
    window.page().editor().undo();
    EXPECT_EQ(text(), "<a><b/></a>");

    window.page().editor().load("<a><b></a>");
    window.format();
    EXPECT_FALSE(answers.lastError.isEmpty());
    EXPECT_EQ(text(), "<a><b></a>");
}

TEST_F(Window, FoldsElements) {
    auto& editor = window.page().editor();
    editor.load("<a>\n  <b>\n    <c/>\n  </b>\n</a>\n");
    EXPECT_EQ(editor.foldDepth(1), 0);
    EXPECT_EQ(editor.foldDepth(2), 1);
    EXPECT_EQ(editor.foldDepth(3), 2);
    editor.foldAll();
    editor.goTo({3, 5});
    EXPECT_EQ(editor.cursor(), (base::Position{3, 5}));
    editor.goTo({99, 99});
    EXPECT_EQ(editor.cursor().line, 6);
}

TEST_F(Window, SuggestsAndInsertsWhatTheGrammarAllows) {
    using gui::Insertion;
    answers.schema = dir.write("a.dtd", "<!ELEMENT book (title, para+)><!ELEMENT title (#PCDATA)><!ENTITY co 'x'>"
                                        "<!ELEMENT para (#PCDATA|em)*><!ATTLIST para id ID #REQUIRED>"
                                        "<!ELEMENT em (#PCDATA)>");
    auto& editor = window.page().editor();
    editor.load("<book>\n  <title>\xc3\xa9</title>\n</book>");
    window.addGrammar();
    settle();
    window.startInserting(Insertion::Element);
    EXPECT_EQ(window.panel(Insertion::Element).names(), QStringList());

    const auto inTitle = text().find("</title>");
    editor.select({inTitle, inTitle});
    window.startInserting(Insertion::Sibling);
    auto& siblings = window.panel(Insertion::Sibling);
    EXPECT_EQ(siblings.names(), QStringList({"para", "title"}));
    EXPECT_TRUE(window.panel(Insertion::Entity).names().contains("co"));

    siblings.input().setText("pa");
    emit siblings.input().returnPressed();
    EXPECT_EQ(text(), "<book>\n  <title>\xc3\xa9</title>\n  <para id=\"\"></para>\n</book>");
    const auto inPara = text().find("</para>");
    EXPECT_EQ(editor.selection(), (xml::Range{inPara, inPara}));

    EXPECT_TRUE(window.insert(Insertion::Entity, "co"));
    editor.select({inPara, inPara + 4});
    EXPECT_TRUE(window.insert(Insertion::Element, "em"));
    EXPECT_NE(text().find("<para id=\"\"><em>&co;</em></para>"), std::string::npos);
    // Each was one step.
    editor.undo();
    editor.undo();
    editor.undo();
    EXPECT_EQ(text(), "<book>\n  <title>\xc3\xa9</title>\n</book>");

    EXPECT_FALSE(window.insert(Insertion::Element, "not a name"));
    editor.select({3, 3});
    EXPECT_FALSE(window.insert(Insertion::Element, "title"));
}

TEST_F(Window, CompletesWhileTyping) {
    answers.schema = dir.write("a.dtd", "<!ELEMENT book (para*)><!ELEMENT para (#PCDATA)>"
                                        "<!ATTLIST para kind (big|small) #IMPLIED>");
    auto& editor = window.page().editor();
    editor.load("<book></book>");
    window.addGrammar();
    settle();
    editor.select({6, 6});
    auto* area = editor.findChild<QAbstractScrollArea*>();
    auto type = [&](const QString& characters) {
        for (const auto each : characters) {
            QKeyEvent press(QEvent::KeyPress, (each == QLatin1Char('\n')) ? int(Qt::Key_Return) : 0, Qt::NoModifier,
                            (each == QLatin1Char('\n')) ? QString() : QString(each));
            QApplication::sendEvent(area, &press);
        }
    };

    type("<");
    EXPECT_TRUE(editor.isOffering());
    type("p\n");
    EXPECT_EQ(text(), "<book><para</book>");
    type(" ");
    ASSERT_TRUE(editor.isOffering());
    type("k\n");
    // The values come at once. Without a real display the list then loses the
    // focus and goes away, so ask again.
    QApplication::processEvents();
    EXPECT_EQ(text(), "<book><para kind=\"\"</book>");
    window.page().complete();
    EXPECT_TRUE(editor.isOffering());
    type("s\n");
    EXPECT_EQ(text(), "<book><para kind=\"small\"</book>");
    editor.select({24, 24});
    type(">");
    EXPECT_EQ(text(), "<book><para kind=\"small\"></para></book>");
    type("a &");
    EXPECT_TRUE(editor.isOffering());
    type("am\n </");
    EXPECT_EQ(text(), "<book><para kind=\"small\">a &amp; </para></book>");
    EXPECT_EQ(editor.selection().from, text().find("</book>"));

    // Also in a tag that is complete already.
    editor.load("<book><para></para></book>");
    editor.select({11, 11});
    type(" ");
    EXPECT_TRUE(editor.isOffering());
}

TEST_F(Window, FindsWhatIsTyped) {
    auto& editor = window.page().editor();
    auto& find = window.findBar();
    editor.load("<a>\xc3\xa9 one</a>\n<b>One</b>\n<c>one</c>");
    find.start(false);
    find.input().setText("on");
    find.input().setText("one");
    EXPECT_EQ(find.status(), "1 of 3");
    EXPECT_EQ(editor.shownMatches(), 3);
    find.next();
    find.next();
    EXPECT_EQ(editor.cursor().line, 3);
    find.next();
    EXPECT_EQ(find.status(), "1 of 3");
    find.previous();
    EXPECT_EQ(find.status(), "3 of 3");

    // The options take effect at once, and so do edits.
    find.matchCase().setChecked(true);
    EXPECT_EQ(find.status(), "2 of 2");
    editor.replaceAll("<a>none</a>");
    find.next();
    EXPECT_EQ(find.status(), "1 of 1");
    find.input().setText("zzz");
    EXPECT_EQ(find.status(), "No matches");
    EXPECT_EQ(editor.shownMatches(), 0);

    find.regex().setChecked(true);
    find.input().setText("(");
    EXPECT_TRUE(find.status().contains("after 1 characters")) << find.status().toStdString();
    find.next();
    find.replaceAll();
    EXPECT_EQ(text(), "<a>none</a>");
}

TEST_F(Window, FindsWhatIsSelectedInTheCurrentTab) {
    auto& find = window.findBar();
    window.page().editor().load("<a>x</a><a>x</a>");
    window.page().editor().select({0, 3});
    find.start(false);
    EXPECT_EQ(find.input().text(), "<a>");
    EXPECT_EQ(find.status(), "1 of 2");

    window.newDocument();
    window.page().editor().replaceAll("<a/><a>");
    find.next();
    EXPECT_EQ(find.status(), "1 of 1");
    window.closePage(0);
    find.next();
    EXPECT_EQ(find.status(), "1 of 1");
    find.stop();
    EXPECT_EQ(window.page().editor().shownMatches(), 0);
    EXPECT_FALSE(find.isVisible());
}

TEST_F(Window, Replaces) {
    auto& editor = window.page().editor();
    auto& find = window.findBar();
    editor.load("<a>1</a>\r\n<a>22</a>\r\n<a>3</a>");
    find.start(true);
    find.regex().setChecked(true);
    find.input().setText("<a>(\\d+)</a>");
    find.replacement().setText("<b>\\n<a>$1</a></b>");
    find.replace();
    // It goes to the next one, not to what it has just written.
    EXPECT_EQ(text(), "<b>\r\n<a>1</a></b>\r\n<a>22</a>\r\n<a>3</a>");
    EXPECT_EQ(find.status(), "2 of 3");
    editor.undo();

    find.replacement().setText("$1");
    find.replaceAll();
    EXPECT_EQ(text(), "1\r\n22\r\n3");
    EXPECT_EQ(find.status(), "3 replaced");
    editor.undo();
    EXPECT_EQ(text(), "<a>1</a>\r\n<a>22</a>\r\n<a>3</a>");

    find.replacement().setText("$9");
    find.replaceAll();
    EXPECT_TRUE(find.status().contains("new text"));
    EXPECT_EQ(text(), "<a>1</a>\r\n<a>22</a>\r\n<a>3</a>");
}

TEST_F(Window, EvaluatesXPath) {
    auto& xpath = window.xpath();
    auto run = [&](const char* expression) {
        xpath.input().setText(expression);
        xpath.evaluate();
        finish(xpath);
        return xpath.status().toStdString();
    };
    window.page().editor().load("<a>\n<b>one</b>\n<b>two</b>\n</a>");
    EXPECT_EQ(run("//b"), "2 matches");
    EXPECT_EQ(xpath.results().topLevelItem(1)->text(1), "<b>two</b>");
    xpath.goTo(1);
    EXPECT_EQ(window.page().editor().cursor().line, 3);
    EXPECT_EQ(run("count(//b)"), "One value");
    EXPECT_EQ(xpath.results().topLevelItem(0)->text(1), "2");
    EXPECT_TRUE(QString::fromStdString(run("//b[")).startsWith("XPath"));
    EXPECT_EQ(xpath.results().topLevelItemCount(), 0);

    std::string many = "<a xmlns='urn:a'>";

    for (int i = 0; i < 1500; ++i) {
        many += "<b/>";
    }

    window.page().editor().load(many + "</a>");
    EXPECT_TRUE(QString::fromStdString(run("//b")).contains("d:name"));
    EXPECT_EQ(run("//d:b"), "1500 matches, of which the first 1000");
    window.newDocument();
    EXPECT_EQ(xpath.results().topLevelItemCount(), 0);
}

TEST_F(Window, Transforms) {
    answers.sheet = dir.write("a.xsl", R"(<xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
        <xsl:output method="html" encoding="ISO-8859-1"/><xsl:param name="p"/>
        <xsl:template match="/"><xsl:message>hello</xsl:message><p><xsl:value-of select="$p"/>é</p></xsl:template>
        </xsl:stylesheet>)");
    auto& xslt = window.xslt();
    window.page().editor().load("<a/>");
    xslt.parameters().setPlainText("p=1=2");
    xslt.run();
    finish(xslt);
    EXPECT_EQ(xslt.status(), "Done");
    ASSERT_EQ(window.pageCount(), 2);
    EXPECT_NE(text().find("<p>1=2\xc3\xa9</p>"), std::string::npos) << text();
    ASSERT_EQ(xslt.messages().rowCount(), 2);
    EXPECT_EQ(xslt.messages().at(0).message, "hello");
    EXPECT_NE(xslt.messages().at(1).message.find("store it as UTF-8"), std::string::npos);

    // The same tab serves again, but not once it has been edited.
    auto again = [&] {
        xslt.setPage(window.page());
        xslt.run();
        finish(xslt);
        return window.pageCount();
    };
    window.page().editor().load("<a/>");
    EXPECT_EQ(again(), 2);
    window.page().editor().replaceAll("<mine/>");
    EXPECT_EQ(again(), 3);

    xslt.parameters().setPlainText("nonsense");
    xslt.run();
    EXPECT_TRUE(xslt.status().contains("name=value"));
    xslt.parameters().clear();
    xslt.stylesheet().setText("none.xsl");
    EXPECT_EQ(again(), 3);
    EXPECT_EQ(xslt.status(), "The transform failed");
    EXPECT_GT(xslt.messages().rowCount(), 0);
}

TEST_F(Window, AppliesAndRemembersSettings) {
    window.page().editor().load("<a><b/></a>");
    window.newDocument();
    // Cancelling changes nothing.
    window.changeSettings();
    EXPECT_EQ(window.page().editor().paper(), QColor(Qt::white));

    answers.chosen = gui::Preferences{.theme = gui::Theme::Dark, .font = "Courier New", .fontSize = 14, .indent = 4,
                                      .wrapLines = true, .complete = false, .closeTags = false};
    window.changeSettings();
    EXPECT_LT(window.page().editor().paper().lightness(), 60);
    window.closePage(1);
    EXPECT_LT(window.page().editor().paper().lightness(), 60);
    window.format();
    EXPECT_NE(text().find("\n    <b/>"), std::string::npos) << text();

    const auto file = dir.write("r.xml", "<r/>");
    window.openFile(file);
    window.openFile(dir.write("s.xml", "<s/>"));
    answers.onUnsaved = Unsaved::Discard;
    ASSERT_TRUE(window.close());

    gui::Settings again(gui::toQt(dir.path() / "settings.ini"));
    EXPECT_EQ(again.preferences(), *answers.chosen);
    ASSERT_EQ(again.recentFiles().size(), 2);
    EXPECT_EQ(again.recentFiles().at(1), gui::toQt(file));
    EXPECT_FALSE(again.layout().isEmpty());
    gui::MainWindow second(answers, again);
    EXPECT_LT(second.page().editor().paper().lightness(), 60);
    EXPECT_EQ(gui::SettingsDialog(*answers.chosen).preferences(), *answers.chosen);

    answers.chosen = gui::Preferences{};
    second.changeSettings();
}

TEST(Settings, SurvivesNonsense) {
    const TempDir dir;
    const auto path = dir.write("s.ini", "[editor]\ntheme=pink\nfontSize=9999\nindent=x\n");
    const auto read = gui::Settings(gui::toQt(path)).preferences();
    EXPECT_EQ(read.theme, gui::Theme::System);
    EXPECT_EQ(read.fontSize, 48);
    EXPECT_EQ(read.indent, 2);
}

TEST_F(Window, OpensDroppedFiles) {
    QMimeData data;
    data.setUrls({QUrl::fromLocalFile(QString::fromStdString(base::toUtf8(dir.write("a.xml", "<dropped/>"))))});
    auto* target = window.page().editor().findChild<QAbstractScrollArea*>()->viewport();
    // The replacement for this constructor is newer than Qt 6.8.
    QT_WARNING_PUSH
    QT_WARNING_DISABLE_DEPRECATED
    QDragEnterEvent enter(QPoint(5, 5), Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
    QT_WARNING_POP
    QApplication::sendEvent(target, &enter);
    EXPECT_TRUE(enter.isAccepted());
    QDropEvent drop(QPointF(5, 5), Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
    QApplication::sendEvent(target, &drop);
    EXPECT_EQ(text(), "<dropped/>");
}

TEST_F(Window, GoesThroughMisspelledWords) {
    auto& review = window.review();
    auto& editor = window.page().editor();
    editor.load("<t>A wrod.\nAnother wrod, a Knuthian speling</t>");
    review.checkSpelling();
    finish(review);
    ASSERT_EQ(review.remarks().size(), 4u) << review.status().toStdString();
    // The first one is selected, and has suggestions.
    EXPECT_EQ(editor.selection(), (xml::Range{5, 9}));
    ASSERT_GE(review.replacement().findText("word"), 0);

    // The text goes into the document as text.
    review.replacement().setEditText("R&D");
    review.replace();
    EXPECT_EQ(text(), "<t>A R&amp;D.\nAnother wrod, a Knuthian speling</t>");
    ASSERT_EQ(review.remarks().size(), 3u);
    EXPECT_EQ(text().substr(editor.selection().from, 4), "wrod");
    review.ignore();
    EXPECT_EQ(review.remarks().size(), 2u);
    review.addWord();
    EXPECT_EQ(settings.words(), QStringList{"Knuthian"});
    ASSERT_EQ(review.remarks().size(), 1u);

    // An edit before the place moves it.
    editor.apply({{0, 0}, "<!-- new -->\n", {0, 0}});
    ASSERT_EQ(review.remarks().size(), 1u);
    const auto place = review.remarks()[0].place;
    EXPECT_EQ(text().substr(place.from, place.to - place.from), "speling");
    // An edit of the word itself makes the remark obsolete.
    editor.apply({{place.to, place.to}, "s", {0, 0}});
    EXPECT_TRUE(review.remarks().empty());

    // Both decisions still hold.
    review.checkSpelling();
    finish(review);
    ASSERT_EQ(review.remarks().size(), 1u);
    EXPECT_EQ(review.remarks()[0].found, "spelings");

    window.newDocument();
    EXPECT_TRUE(review.remarks().empty());
}

TEST_F(Window, GoesThroughStyleRemarks) {
    auto& review = window.review();
    window.page().editor().load("<t>This is is it , &amp; more more</t>");
    // The rule file that comes with QXE.
    review.checkStyle();
    finish(review);
    ASSERT_EQ(review.remarks().size(), 3u) << review.status().toStdString();
    review.replace();
    review.replace();
    review.replace();
    EXPECT_EQ(text(), "<t>This is it, &amp; more</t>");
    EXPECT_EQ(review.status(), "Nothing to remark");
    window.page().editor().undo();
    EXPECT_EQ(text(), "<t>This is it, &amp; more more</t>");

    review.rules().setText("none.xml");
    review.checkStyle();
    finish(review);
    EXPECT_TRUE(review.status().contains("none.xml"));
}

// This used to crash in QScintilla.
TEST_F(Window, OffersNamesOffTheScreen) {
    window.move(-20000, -20000);
    auto& editor = window.page().editor();
    editor.load("<book><para/></book>");
    settle();
    editor.select({6, 6});
    window.page().complete();
    editor.apply({{6, 6}, "<", {7, 7}});
    window.page().complete();
    EXPECT_TRUE(editor.isOffering());
}

TEST_F(Window, LocksTags) {
    auto& editor = window.page().editor();
    auto* area = editor.findChild<QAbstractScrollArea*>();
    auto press = [&](int key, Qt::KeyboardModifiers modifiers = Qt::NoModifier, const QString& characters = {}) {
        QKeyEvent event(QEvent::KeyPress, key, modifiers, characters);
        QApplication::sendEvent(area, &event);
    };
    auto type = [&](const QString& characters) {
        for (const auto each : characters) {
            press(0, Qt::NoModifier, QString(each));
        }
    };
    const auto choose = [&](const QString& name) {
        for (auto* each : window.findChildren<QAction*>()) {
            if (each->text() == name) {
                each->trigger();
                return;
            }
        }

        FAIL() << name.toStdString();
    };

    editor.load("<a>\n  <p x=\"1\">One <b>two</b> three</p>\n  <p></p>\n</a>");
    const auto original = text();
    choose("&Lock Tags");
    EXPECT_TRUE(editor.isLocked());

    // In a tag, nothing works. In the text, everything typed is text.
    editor.select({7, 7});
    type("y");
    press(Qt::Key_Backspace);
    EXPECT_EQ(text(), original);
    editor.select({19, 19});
    type("<R&D>");
    EXPECT_EQ(text(), "<a>\n  <p x=\"1\">One &lt;R&amp;D><b>two</b> three</p>\n  <p></p>\n</a>");
    press(Qt::Key_Backspace);
    press(Qt::Key_Backspace);
    press(Qt::Key_Backspace);
    EXPECT_EQ(text(), "<a>\n  <p x=\"1\">One &lt;R<b>two</b> three</p>\n  <p></p>\n</a>");

    while (text() != original) {
        const auto before = text();
        editor.undo();
        ASSERT_NE(text(), before);
    }

    // Commands of the editor component, and whole edits.
    editor.select({6, 6});
    press(Qt::Key_D, Qt::ControlModifier);
    press(Qt::Key_L, Qt::ControlModifier | Qt::ShiftModifier);
    EXPECT_EQ(text(), original);
    EXPECT_FALSE(editor.apply({{0, 3}, "<z>", {0, 0}}));
    EXPECT_FALSE(window.insert(qxe::gui::Insertion::Element, "new"));
    editor.selectAll();
    press(Qt::Key_Delete);
    EXPECT_EQ(text(), "<a>\n  <p x=\"1\"><b></b></p>\n  <p></p>\n</a>");
    editor.undo();
    EXPECT_EQ(text(), original);

    // Hidden tags are always locked.
    choose("&Lock Tags");
    EXPECT_FALSE(editor.isLocked());
    choose("&Hide Tags and Attributes");
    EXPECT_TRUE(editor.isLocked());

    // At the start of a line that looks like "  One two three".
    editor.select({6, 6});
    type("X");
    EXPECT_EQ(text(), "<a>\n  <p x=\"1\">XOne <b>two</b> three</p>\n  <p></p>\n</a>");
    editor.undo();
    editor.select({16, 26});
    editor.copy();
    EXPECT_EQ(QGuiApplication::clipboard()->text(), "ne two");
    // An empty paragraph.
    editor.select({45, 45});
    editor.paste();
    EXPECT_EQ(text(), "<a>\n  <p x=\"1\">One <b>two</b> three</p>\n  <p>ne two</p>\n</a>");

    // Later tabs are the same.
    window.newDocument();
    EXPECT_TRUE(window.page().editor().isLocked());
    choose("Show &Tags and Attributes");
    EXPECT_FALSE(window.page().editor().isLocked());
}

TEST_F(Window, ConvertsDtds) {
    auto convert = [&] {
        for (auto* each : window.findChildren<QAction*>()) {
            if (each->text() == "Convert &DTD to Schema...") {
                each->trigger();
            }
        }
    };
    answers.dtdFile = dir.write("d.dtd", "<!ELEMENT r EMPTY><!ATTLIST r xml:lang CDATA #IMPLIED>");
    answers.saveAs = dir.path() / "out.xsd";
    dir.write("out-xml.xsd", "mine");
    convert();
    // The second file exists, and the answer is no.
    EXPECT_FALSE(std::filesystem::exists(answers.saveAs));
    EXPECT_TRUE(answers.asked.contains("out-xml.xsd"));

    answers.agree = true;
    convert();
    EXPECT_EQ(window.page().path().filename(), "out.xsd");
    EXPECT_NE(text().find("schemaLocation=\"out-xml.xsd\""), std::string::npos);

    // Never behind the back of an open tab.
    convert();
    EXPECT_TRUE(answers.lastError.contains("another tab"));
    answers.dtdFile = dir.write("bad.dtd", "<!ELEMENT");
    convert();
    EXPECT_TRUE(answers.lastError.contains("bad.dtd"));
}

TEST_F(Window, RecoversUnsavedTextAfterACrash) {
    const auto path = dir.write("a.xml", "<?xml version='1.0' encoding='ISO-8859-1'?>\r\n<a>\xe9</a>");
    const std::string changed = "<?xml version='1.0' encoding='ISO-8859-1'?>\r\n<b>\xc3\xa9</b>";
    auto drafts = [this] {
        int count = 0;
        std::error_code error;

        for (const auto& each : std::filesystem::recursive_directory_iterator(dir.path() / "recovery", error)) {
            count += each.path().extension() == ".draft";
        }

        return count;
    };
    auto crash = [&](bool save) {
        auto other = std::make_unique<gui::MainWindow>(answers, settings);
        other->openFile(path);
        other->page().editor().replaceAll(changed);
        other->newDocument();
        other->page().editor().replaceAll("<new/>");
        other->newDocument();
        other->recovery().write();
        finish(other->recovery());

        if (save) {
            EXPECT_EQ(drafts(), 2);
            // It is still running, so its drafts are not for the taking.
            window.recover();
            EXPECT_TRUE(answers.unfinishedNames.isEmpty());
        }
        // Destroyed without being closed.
    };

    crash(true);
    EXPECT_EQ(drafts(), 2);
    answers.onUnfinished = gui::Dialogs::Unfinished::Later;
    window.recover();
    EXPECT_EQ(answers.unfinishedNames, QStringList({gui::toQt(path), "Untitled"}));
    EXPECT_EQ(drafts(), 2);
    EXPECT_EQ(window.pageCount(), 1);

    answers.onUnfinished = gui::Dialogs::Unfinished::Restore;
    settings.setTagsLocked(true);
    window.recover();
    ASSERT_EQ(window.pageCount(), 2);
    EXPECT_EQ(text(), "<new/>");
    EXPECT_TRUE(window.page().path().empty());
    EXPECT_TRUE(window.page().isModified());
    // Protected at once, and not offered twice.
    EXPECT_EQ(drafts(), 2);
    answers.unfinishedNames.clear();
    window.recover();
    EXPECT_TRUE(answers.unfinishedNames.isEmpty());

    window.openFile(path);
    EXPECT_EQ(window.pageCount(), 2);
    EXPECT_EQ(text(), changed);
    EXPECT_EQ(window.page().encoding().name, "ISO-8859-1");
    window.page().editor().undo();
    EXPECT_FALSE(window.page().isModified());
    window.page().editor().redo();
    ASSERT_TRUE(window.save());
    EXPECT_EQ(*base::readFile(path), "<?xml version='1.0' encoding='ISO-8859-1'?>\r\n<b>\xe9</b>");
    EXPECT_EQ(drafts(), 1);

    settings.setTagsLocked(false);
    // This time the first file has nothing new. The answer is to throw away the rest.
    crash(false);
    answers.onUnfinished = gui::Dialogs::Unfinished::Discard;
    window.recover();
    EXPECT_EQ(answers.unfinishedNames, QStringList("Untitled"));
    EXPECT_EQ(drafts(), 1);

    answers.onUnsaved = Unsaved::Discard;
    EXPECT_TRUE(window.close());
    EXPECT_EQ(drafts(), 0);
}

TEST_F(Window, RemovesDraftsThatAreNotNeeded) {
    auto drafts = [this] {
        window.recovery().write();
        finish(window.recovery());
        int count = 0;
        std::error_code error;

        for (const auto& each : std::filesystem::recursive_directory_iterator(dir.path() / "recovery", error)) {
            count += each.path().extension() == ".draft";
        }

        return count;
    };
    EXPECT_EQ(drafts(), 0);
    EXPECT_FALSE(std::filesystem::exists(dir.path() / "recovery"));
    window.page().editor().replaceAll("<a/>");
    EXPECT_EQ(drafts(), 1);
    window.page().editor().undo();
    EXPECT_EQ(drafts(), 0);
    window.page().editor().redo();
    EXPECT_EQ(drafts(), 1);

    // Closed while a draft is being written.
    window.page().editor().replaceAll("<a>" + std::string(3'000'000, 'x') + "</a>");
    window.recovery().write();
    answers.onUnsaved = Unsaved::Discard;
    ASSERT_TRUE(window.closePage(0));
    QApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    finish(window.recovery());
    EXPECT_EQ(drafts(), 0);
}

TEST_F(Window, ShowsTheOutline) {
    auto& outline = window.outline();
    auto& view = outline.view();
    const auto& model = *view.model();
    auto& editor = window.page().editor();
    auto current = [&] {
        // The editor reports a move when it next draws itself.
        QApplication::processEvents();
        return view.currentIndex().data().toString();
    };
    editor.load("<r><s id='1'><p>one</p></s><s id='2'><p>two</p></s></r>");
    finish(outline);
    const auto root = model.index(0, 0);
    ASSERT_EQ(model.rowCount(root), 2);
    EXPECT_TRUE(view.isExpanded(root));
    EXPECT_EQ(current(), "r");

    // The innermost one in view.
    editor.select({18, 18});
    EXPECT_EQ(current(), "s  1");
    const auto second = model.index(1, 0, root);
    view.expand(second);
    outline.goTo(model.index(0, 0, second));
    EXPECT_EQ(editor.selection().from, text().find("<p>two"));
    EXPECT_EQ(current(), "p  two");

    // What is unfolded stays so when elements appear before it.
    editor.apply({{3, 3}, "<s id='0'/>", {3, 3}});
    // The places are old now, so this does nothing.
    outline.goTo(model.index(0, 0));
    EXPECT_EQ(editor.selection().from, 3U);
    finish(outline);
    EXPECT_EQ(current(), "s  0");
    EXPECT_FALSE(view.isExpanded(model.index(1, 0, model.index(0, 0))));
    EXPECT_TRUE(view.isExpanded(model.index(2, 0, model.index(0, 0))));
    editor.apply({{3, 3}, " ", {3, 3}});
    finish(outline);
    EXPECT_TRUE(view.isExpanded(model.index(2, 0, model.index(0, 0))));

    // Also while another tab is in front.
    auto& first = window.page();
    window.newDocument();
    finish(outline);
    EXPECT_EQ(model.rowCount(), 0);
    EXPECT_TRUE(window.closePage(1));
    EXPECT_EQ(&window.page(), &first);
    EXPECT_TRUE(view.isExpanded(model.index(2, 0, model.index(0, 0))));
    finish(outline);
    EXPECT_TRUE(view.isExpanded(model.index(2, 0, model.index(0, 0))));
}

TEST_F(Window, Prints) {
    std::string lines = "<a>\n";

    for (int i = 0; i < 200; ++i) {
        lines += "<b>1</b>\n";
    }

    // Nothing to print, and then a user who thinks better of it.
    answers.printTo = dir.path() / "a.pdf";
    window.exportPdf();
    EXPECT_FALSE(std::filesystem::exists(answers.printTo));
    auto dark = settings.preferences();
    dark.theme = gui::Theme::Dark;
    answers.chosen = dark;
    window.changeSettings();
    auto& editor = window.page().editor();
    editor.load(lines + "</a>");
    const auto paper = editor.paper();
    const auto file = std::exchange(answers.printTo, {});
    window.exportPdf();
    EXPECT_FALSE(std::filesystem::exists(file));
    EXPECT_TRUE(answers.lastError.isEmpty());

    answers.printTo = file;
    window.exportPdf();
    EXPECT_TRUE(answers.lastError.isEmpty());
    EXPECT_EQ(editor.paper(), paper);
    EXPECT_FALSE(editor.isModified());
    const auto pdf = *base::readFile(file);
    EXPECT_TRUE(pdf.starts_with("%PDF"));
    int pages = 0;

    for (auto at = pdf.find("/Type /Page\n"); at != pdf.npos; at = pdf.find("/Type /Page\n", at + 1)) {
        ++pages;
    }

    EXPECT_GE(pages, 2);
    EXPECT_LE(pages, 5);

    // Only some of them, and then one that does not exist.
    const auto some = dir.path() / "some.pdf";
    QPdfWriter one(gui::toQt(some));
    EXPECT_TRUE(editor.print(one, "a", 2, 2));
    EXPECT_LT(std::filesystem::file_size(some), pdf.size());
    QPdfWriter none(gui::toQt(some));
    EXPECT_FALSE(editor.print(none, "a", 99, 99));

    answers.printTo = dir.path() / "none" / "a.pdf";
    window.exportPdf();
    EXPECT_TRUE(answers.lastError.contains("could not be printed"));
}

int main(int argc, char** argv) {
    testing::InitGoogleTest(&argc, argv);
    QApplication application(argc, argv);
    return RUN_ALL_TESTS();
}
