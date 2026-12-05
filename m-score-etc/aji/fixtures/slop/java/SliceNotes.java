package demo.slop;

// The method of Figure 6 in Tsantalis and Chatzigeorgiou, "Identification of Extract Method
// Refactoring Opportunities" (CSMR 2009), which they take from the LAN simulation of Demeyer
// et al. Their Figure 7 cuts the whole computation of author out of it: the statements on
// lines 10, 14 to 20 and 30 to 31 leave, and those on lines 12 and 13 stay in both.
class SliceNotes {

    public void printDocument(Packet document) {
        String author = "Unknown";
        String title = "Untitled";
        int startPos = 0, endPos = 0;
        if (document.message_.startsWith("!PS")) {
            startPos = document.message_.indexOf("author:");
            if (startPos >= 0) {
                endPos = document.message_.indexOf(".", startPos + 7);
                if (endPos < 0)
                    endPos = document.message_.length();
                author = document.message_.substring(startPos + 7, endPos);
            }
            startPos = document.message_.indexOf("title:");
            if (startPos >= 0) {
                endPos = document.message_.indexOf(".", startPos + 6);
                if (endPos < 0)
                    endPos = document.message_.length();
                title = document.message_.substring(startPos + 6, endPos);
            }
        } else {
            title = "ASCII DOCUMENT";
            if (document.message_.length() >= 16)
                author = document.message_.substring(8, 16);
        }
        System.out.println(author);
        System.out.println(title);
    }

    // The same lines with the result read before it is complete: nothing can be cut out.
    public String early(int[] values) {
        int sum = 0;
        int most = 0;
        for (int v : values) {
            sum += v;
        }
        System.out.println(sum);
        for (int v : values) {
            if (v > most) {
                most = v;
                sum += 1;
            }
        }
        return "" + sum + most;
    }

    static class Packet {
        String message_ = "";
    }
}
