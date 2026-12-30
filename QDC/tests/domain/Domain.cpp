// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "../Check.hpp"
#include <qdc/domain/Selection.hpp>

using std::vector;

using namespace qdc::domain;

int main() {
#ifdef _WIN32
    const auto root = localPath("C:/");
    const auto share = localPath("//server/share/");
    CHECK(!share.parent());
    CHECK(localPath("//server/share/child").parent() == share);
#else
    const auto root = localPath("/");
#endif
    CHECK(!root.parent());
    const auto folder = localPath(root.path / "parent" / "child");
    CHECK(root.childToward(folder) == "parent");
    CHECK(folder.parent()->childToward(folder) == "child");
    CHECK(!folder.childToward(root));

    Selection selection;
    CHECK(selection.operands().empty());
    selection.moveTo("..");
    selection.toggle("..");
    CHECK(selection.operands().empty());
    selection.moveTo("actual.name.txt");
    CHECK(selection.operands() == vector<EntryKey>{"actual.name.txt"});
    selection.toggle("other");
    CHECK(selection.operands() == vector<EntryKey>{"other"});

    const vector<EntryKey> order{"..", "first", "second", "third"};
    selection.click("first", Click::Plain, order);
    CHECK(selection.marks.empty());
    selection.click("third", Click::Control, order);
    CHECK((selection.marks == std::set<EntryKey>{"first", "third"}));
    selection.click("..", Click::Shift, order);
    CHECK(selection.marks.size() == 3);
    CHECK(!selection.marks.contains(".."));
    selection.click("second", Click::Shift, order);
    CHECK((selection.marks == std::set<EntryKey>{"second", "third"}));
    selection.retain({});
    CHECK(selection.marks.empty() && !selection.cursor);
}

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
