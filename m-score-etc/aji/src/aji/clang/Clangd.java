package aji.clang;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Talks to clangd, the language server of Clang, and asks it for the syntax tree of a file.
 *
 * <p>One thread writes and one reads. With a single thread both programs can wait for ever,
 * each for the other to take what it has written.
 */
final class Clangd implements AutoCloseable {

    /** The longest silence, in seconds, before clangd counts as stuck. */
    private static final int SILENCE = 300;

    /** A place that clangd adds to its message: file, line and column, and a note on them. */
    private static final Pattern PLACE = Pattern.compile(
            "(?m)^(([^<>\\n]+):\\d+:\\d+):\\R?\\s*note: ");

    private static final byte[] STOP = new byte[0];
    private static final String ENDED = "ended";

    /** A file to read, with the text that is to stand in it. */
    record Document(Path file, String text) {
    }

    /** What clangd says of one file. */
    interface Listener {

        /**
         * @param tree   the syntax tree
         * @param errors the errors that Clang found, each with its line; empty for sound code
         */
        void read(Document document, Map<String, Object> tree, List<String> errors);
    }

    private final Path program;
    private final Path root;
    private final Path log;
    private final Process process;
    private final BlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
    private final BlockingQueue<Map<String, Object>> in = new LinkedBlockingQueue<>();
    private final String version;
    private final int width;
    private int lastId;

    /**
     * @param options the options of clangd
     * @param root    the folder of the project
     * @param log     the file that takes its messages
     * @param width   how many files it reads at a time
     */
    Clangd(Path program, List<String> options, Path root, Path log, int width)
            throws IOException {
        this.program = program;
        this.root = root;
        this.log = log;
        this.width = width;
        List<String> command = new ArrayList<>(List.of(program.toString(), "-j=" + width));
        command.addAll(options);
        this.process = new ProcessBuilder(command).redirectError(log.toFile()).start();
        thread("clangd writer", this::writeAll);
        thread("clangd reader", this::readAll);

        try {
            this.version = initialize();
        } catch (IOException | RuntimeException ex) {
            close();
            throw ex;
        }
    }

    String version() {
        return version;
    }

    /** Reads the documents, {@code width} at a time, and hands each result to the listener. */
    void read(List<Document> documents, Listener listener) throws IOException {
        Deque<Document> waiting = new ArrayDeque<>(documents);
        Map<Integer, Open> byId = new HashMap<>();
        Map<Path, Open> byFile = new HashMap<>();

        while (!waiting.isEmpty() || !byId.isEmpty()) {
            while (byId.size() < width && !waiting.isEmpty()) {
                Open open = open(waiting.pop());
                byId.put(open.id, open);
                byFile.put(open.document.file(), open);
            }
            Open changed = take(receive(), byId, byFile);
            if (changed != null && changed.tree != null && changed.errors != null) {
                byId.remove(changed.id);
                byFile.remove(changed.document.file());
                send("textDocument/didClose", Map.of("textDocument",
                        Map.of("uri", changed.document.file().toUri().toString())), 0);
                listener.read(changed.document, changed.tree, changed.errors);
            }
        }
    }

    /** A file whose tree or errors are still to come. */
    private static final class Open {
        private final int id;
        private final Document document;
        private Map<String, Object> tree;
        private List<String> errors;

        private Open(int id, Document document) {
            this.id = id;
            this.document = document;
        }
    }

    private Open open(Document document) {
        String uri = document.file().toUri().toString();
        send("textDocument/didOpen", Map.of("textDocument", Map.of("uri", uri, "languageId",
                "cpp", "version", 1, "text", document.text())), 0);
        send("textDocument/ast", Map.of("textDocument", Map.of("uri", uri)), ++lastId);
        return new Open(lastId, document);
    }

    /** Puts a message where it belongs; the file it completes or changes, or null. */
    private Open take(Map<String, Object> message, Map<Integer, Open> byId,
                      Map<Path, Open> byFile) throws IOException {
        if ("textDocument/publishDiagnostics".equals(message.get("method"))) {
            Map<String, Object> about = Json.object(message.get("params"));
            Open open = byFile.get(Path.of(URI.create(Json.string(about.get("uri")))));
            if (open != null) {
                open.errors = errors(Json.array(about.get("diagnostics")));
            }
            return open;
        }

        if (message.get("method") != null || message.get("id") == null) {
            return null;
        }

        Open open = byId.get(Json.whole(message.get("id")));

        if (open != null) {
            open.tree = Json.object(message.get("result"));
            if (open.tree.isEmpty()) {
                throw new IOException("clangd gave no syntax tree for " + open.document.file()
                        + ": " + Json.write(message.get("error")));
            }
        }

        return open;
    }

    private List<String> errors(List<Object> diagnostics) {
        List<String> out = new ArrayList<>();

        for (Object item : diagnostics) {
            Map<String, Object> d = Json.object(item);
            if (Json.whole(d.get("severity")) == 1) {
                Object start = Json.object(d.get("range")).get("start");
                out.add("line " + (Json.whole(Json.object(start).get("line")) + 1) + ": "
                        + error(Json.string(d.get("message"))));
            }
        }

        return out;
    }

    /**
     * The first line of a message and, for an error in an included file, a place: the first one
     * inside the project, since an error in the use of a library comes to light in the library.
     */
    private String error(String message) {
        List<MatchResult> places = PLACE.matcher(message).results().toList();
        String place = places.stream()
                .filter(p -> Path.of(p.group(2)).normalize().startsWith(root)).findFirst()
                .or(() -> places.stream().findFirst())
                .map(p -> " (" + p.group(1) + ")").orElse("");
        return message.lines().findFirst().orElse("") + place;
    }

    // ---- the protocol -----------------------------------------------------------------------

    /** Opens the conversation; the version of clangd, once it is seen to serve syntax trees. */
    private String initialize() throws IOException {
        send("initialize", Map.of("capabilities", Map.of()), ++lastId);
        Map<String, Object> answer = receive();

        while (Json.whole(answer.get("id")) != lastId) {
            answer = receive();
        }

        Map<String, Object> result = Json.object(answer.get("result"));

        if (!Boolean.TRUE.equals(Json.object(result.get("capabilities")).get("astProvider"))) {
            throw new IOException(program + " serves no syntax trees; use a newer clangd");
        }

        send("initialized", Map.of(), 0);
        return Json.string(Json.object(result.get("serverInfo")).get("version")).lines()
                .findFirst().orElse("").replaceAll("\\s*\\(.*", "");
    }

    /** @param id the number of a request, or 0 for a message that wants no answer */
    private void send(String method, Map<String, Object> params, int id) {
        Map<String, Object> message = new HashMap<>(Map.of("jsonrpc", "2.0", "method", method,
                "params", params));

        if (id != 0) {
            message.put("id", id);
        }

        byte[] body = Json.write(message).getBytes(StandardCharsets.UTF_8);
        byte[] head = ("Content-Length: " + body.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        out.add(all);
    }

    private Map<String, Object> receive() throws IOException {
        Map<String, Object> message;

        try {
            message = in.poll(SILENCE, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while clangd was reading", ex);
        }

        if (message == null) {
            throw new IOException(program + " has said nothing for " + SILENCE + " seconds");
        }

        if (message.containsKey(ENDED)) {
            throw new IOException(program + " stopped before it was done (" + message.get(ENDED)
                    + "). Its last messages: " + lastMessages());
        }

        return message;
    }

    private String lastMessages() throws IOException {
        List<String> lines = Files.readString(log, StandardCharsets.ISO_8859_1).lines().toList();
        return String.join(" | ", lines.subList(Math.max(0, lines.size() - 5), lines.size()));
    }

    // ---- the threads ------------------------------------------------------------------------

    private static void thread(String name, Runnable work) {
        Thread t = new Thread(null, work, name, 1 << 26);   // A syntax tree can be deep
        t.setDaemon(true);
        t.start();
    }

    private void writeAll() {
        try (OutputStream to = new BufferedOutputStream(process.getOutputStream())) {
            for (byte[] message = out.take(); message != STOP; message = out.take()) {
                to.write(message);
                to.flush();
            }
        } catch (IOException | InterruptedException ex) {
            in.add(Map.of(ENDED, "writing failed: " + ex.getMessage()));
        }
    }

    private void readAll() {
        String reason = "end of its output";

        try (InputStream from = new BufferedInputStream(process.getInputStream(), 1 << 16)) {
            for (byte[] body = message(from); body != null; body = message(from)) {
                in.add(Json.object(Json.parse(new String(body, StandardCharsets.UTF_8))));
            }
        } catch (IOException | IllegalArgumentException ex) {
            reason = "reading failed: " + ex.getMessage();
        }

        in.add(Map.of(ENDED, reason));
    }

    /** The body of the next message, or null at the end. */
    private static byte[] message(InputStream from) throws IOException {
        int length = -1;

        for (String line = line(from); line != null; line = line(from)) {
            if (line.isEmpty()) {
                return from.readNBytes(length);
            }
            if (line.toLowerCase().startsWith("content-length:")) {
                length = Integer.parseInt(line.substring(15).strip());
            }
        }

        return null;
    }

    private static String line(InputStream from) throws IOException {
        StringBuilder b = new StringBuilder();

        for (int c = from.read(); c >= 0; c = from.read()) {
            if (c == '\n') {
                return b.toString().strip();
            }
            b.append((char) c);
        }

        return null;
    }

    @Override
    public void close() {
        out.add(STOP);
        process.destroy();

        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException ex) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
