package demo.slop;

class PlaceholderNotesClean {

    // TODO(#412): read the rates from a file
    // FIXME see https://example.org/issue/7
    private double rate;

    // The field shows placeholder text until the user types.
    String hint() {
        // The words "for now" are matched in any case.
        // See the TODO list in the README.
        return "";
    }

    // The format is fixed for nowhere else reads it.
    int width() {
        return 8;
    }
}
