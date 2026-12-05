package demo.slop;

import java.io.IOException;

class CatchNotes {

    private Logger log;

    void empty() {
        try {
            work();
        } catch (IOException e) {
        }
    }

    void console() {
        try {
            work();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    void logged() {
        try {
            work();
        } catch (IOException e) {
            log.warn("could not work");
        }
    }

    String fallback() {
        try {
            return read();
        } catch (IOException e) {
            return null;
        }
    }

    void rethrow() throws IOException {
        try {
            work();
            work();
        } catch (IOException e) {
            throw e;
        }
    }

    void broad() throws Exception {
        if (log == null) {
            throw new IllegalStateException("no log");
        }
        try {
            work();
        } catch (Exception e) {
            log = null;
        }
    }

    void work() throws IOException { // no body: only the signature matters here
    }

    String read() throws IOException {
        return "";
    }
}

interface Logger {
    void warn(String message);

    void warn(String message, Throwable cause);
}
