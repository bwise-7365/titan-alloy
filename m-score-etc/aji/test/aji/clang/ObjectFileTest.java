package aji.clang;

import aji.testing.Checks;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Checks the reader of object files on small files that the test writes itself. */
final class ObjectFileTest {

    /** A function in a section of its own, with one reference to another. */
    private record Function(String name, String code, String calls) {
    }

    private static final Function F = new Function("?f@@YAHXZ", "main code", "?k@?8??f@@");
    private static final Function K8 = new Function("?k@?8??f@@", "return 1.", "?k@?9??f@@");
    private static final Function K9 = new Function("?k@?9??f@@", "return 2.", "?f@@YAHXZ");

    private ObjectFileTest() {
    }

    static void run(Checks c) throws IOException {
        String before = contents(F, K8, K9);
        Function next = new Function("?k@?9??f@@", "return 1.", "?k@?L@??f@@");
        Function last = new Function("?k@?L@??f@@", "return 2.", "?f@@YAHXZ");
        Function first = new Function(F.name(), F.code(), "?k@?9??f@@");
        c.check("object file: other numbers of blocks in the names, and another order of the"
                        + " functions, make no difference",
                before.equals(contents(last, first, next)), before);
        c.check("object file: a function with other code, and a reference to the other of two"
                        + " functions that differ only in the number of their block, are seen",
                !before.equals(contents(F, new Function(K8.name(), "return 3.", K8.calls()), K9))
                        && !before.equals(contents(new Function(F.name(), F.code(), K9.name()), K8,
                        K9)), before);

        byte[] whole = file(F, K8, K9);
        byte[] noCode = {0, 0, -1, -1, 1, 0, 0, 0};
        c.check("object file: one that is cut off, and one without machine code, are refused",
                refused(Arrays.copyOf(whole, whole.length - 5)) && refused(noCode), "");
    }

    private static boolean refused(byte[] file) {
        try {
            ObjectFile.contents(file);
            return false;
        } catch (IOException ex) {
            return ex.getMessage().contains("that aji cannot read");
        }
    }

    private static String contents(Function... functions) throws IOException {
        return ObjectFile.contents(file(functions));
    }

    /** Header, sections, code, references, symbols and long names, in that order. */
    private static byte[] file(Function... functions) {
        int n = functions.length;
        int code = 20 + 40 * n;
        int references = code + 9 * n;
        int symbols = references + 10 * n;
        List<String> names = Arrays.stream(functions).map(Function::name).toList();
        ByteBuffer b = ByteBuffer.allocate(symbols + 54 * n).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 0x8664).putShort((short) n).putInt(0).putInt(symbols).putInt(3 * n)
                .putInt(0);

        for (int k = 0; k < n; k++) {
            b.put(bytes(".text$mn")).putInt(0).putInt(0).putInt(9).putInt(code + 9 * k)
                    .putInt(references + 10 * k).putInt(0).putShort((short) 1).putShort((short) 0)
                    .putInt(0x60501020);
        }
        for (Function f : functions) {
            b.put(bytes(f.code()));
        }
        for (Function f : functions) {
            b.putInt(4).putInt(3 * names.indexOf(f.calls()) + 2).putShort((short) 4);
        }

        ByteArrayOutputStream longNames = new ByteArrayOutputStream();

        for (int k = 0; k < n; k++) {
            b.put(bytes(".text$mn")).putInt(0).putShort((short) (k + 1)).putShort((short) 0)
                    .put((byte) 3).put((byte) 1);
            b.putInt(9).putShort((short) 1).putShort((short) 0).putInt(0).putShort((short) 0)
                    .put((byte) 2).put(new byte[3]);
            b.putInt(0).putInt(4 + longNames.size()).putInt(0).putShort((short) (k + 1))
                    .putShort((short) 0x20).put((byte) 2).put((byte) 0);
            longNames.writeBytes(bytes(names.get(k) + "\0"));
        }

        return ByteBuffer.allocate(b.capacity() + 4 + longNames.size())
                .order(ByteOrder.LITTLE_ENDIAN).put(b.array()).putInt(4 + longNames.size())
                .put(longNames.toByteArray()).array();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }
}
