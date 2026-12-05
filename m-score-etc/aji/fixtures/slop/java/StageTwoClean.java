package demo.slop;

import java.io.IOException;
import java.util.List;

class StageTwoClean {

    private Journal log;

    void explained() {
        try {
            work();
        } catch (IOException ignored) {
        }
        try {
            work();
        } catch (IOException e) {
            // the file is optional
        }
    }

    void reported() {
        try {
            work();
        } catch (IOException e) {
            log.warn("could not work", e);
        }
    }

    String wrapped() {
        try {
            return read();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    int handled() {
        try {
            return read().length();
        } catch (IOException e) {
            tell(e);
            return 0;
        }
    }

    int size(List<Object> things) {
        Object first = things.get(0);
        String text = (String) first;
        String next = (String) things.get(1);
        if (things != null) {
            return text.length() + next.length();
        }
        long wide = things.size();
        return (int) wide;
    }

    long widened(int a) {
        int n = a * 2;
        return n;
    }

    int twice(int a) {
        int n = a * 2;
        tell(null);
        return n + n;
    }

    public static void main(String[] args) throws Exception {
    }

    void work() throws IOException { // no body: only the signature matters here
    }

    String read() throws IOException {
        return "";
    }

    void tell(Exception e) { // no body: only the signature matters here
    }
}

interface Journal {
    void warn(String message, Throwable cause);
}
