package aji.clang;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * An object file of the Microsoft compiler (COFF), read so that two can be compared function by
 * function. The compiler sorts the functions by their names, and the names hold the numbers of
 * blocks; a pair of braces around one statement can therefore change the order of the file and
 * leave every function as it was.
 */
final class ObjectFile {

    private static final int COMDAT = 0x1000;
    private static final int NO_DATA = 0x80;
    private static final int MANY_RELOCATIONS = 0x01000000;
    private static final int ASSOCIATIVE = 5;
    private static final int EXTERNAL = 2;
    private static final int STATIC = 3;
    private static final int WEAK = 105;

    /** What the header says: where the sections and the symbols are. */
    private record Header(int sections, int firstSection, int symbolTable, int symbols,
                          boolean large) {

        int symbolSize() {
            return large ? 20 : 18;
        }
    }

    /** A reference from the bytes of a section to a symbol. */
    private record Relocation(int at, int symbol, int type) {
    }

    private record Section(String name, int flags, byte[] data, List<Relocation> relocations) {
    }

    /**
     * @param selection for the symbol of a section how the linker chooses it, or -1
     * @param linked    for the symbol of a section the one it goes with; for a weak one its default
     */
    private record Symbol(String name, int value, int section, int type, int kind, int selection,
                          int linked) {

        boolean isSection() {
            return selection >= 0;
        }

        /** Whether its name is only a counter of the compiler. */
        boolean isLabel() {
            return isSection() || name.startsWith("$LN") || name.startsWith("$SG");
        }
    }

    private final ByteBuffer in;
    private final Header header;
    private final List<Section> sections = new ArrayList<>();
    private final Map<Integer, Symbol> symbols = new TreeMap<>();
    private final Map<String, String> names;
    private final List<String> keys;

    private ObjectFile(byte[] file) {
        this.in = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        this.header = header();

        for (int k = 0; k < header.sections(); k++) {
            sections.add(section(header.firstSection() + 40 * k));
        }
        for (int k = 0; k < header.symbols(); k += 1 + furtherRecords(k)) {
            symbols.put(k, symbol(k));
        }

        this.names = BlockNumbers.without(allNames());
        this.keys = keys();
    }

    /**
     * What the file holds, in an order and with names that do not depend on the numbers of
     * blocks: each section with its bytes and its references, and each symbol that the linker
     * sees. Two files with equal contents differ in nothing but those numbers, information for
     * debuggers, checksums, and the names of static symbols that nothing refers to.
     */
    static String contents(byte[] file) throws IOException {
        try {
            return new ObjectFile(file).contents();
        } catch (IndexOutOfBoundsException | IllegalArgumentException
                 | ArithmeticException ex) {
            throw new IOException("the compiler wrote an object file that aji cannot read: "
                    + ex.getMessage(), ex);
        }
    }

    private String contents() {
        List<String> lines = new ArrayList<>();

        for (int k = 0; k < sections.size(); k++) {
            Section s = sections.get(k);
            if (!s.name().startsWith(".debug") && !s.name().equals(".chks64")) {
                lines.add(line(keys.get(k), s));
            }
        }

        for (Symbol s : symbols.values()) {
            if (s.kind() == EXTERNAL || s.kind() == WEAK) {
                lines.add("symbol " + target(s) + " type " + s.type() + " kind " + s.kind()
                        + (s.kind() == WEAK ? " else " + target(at(s.linked())) : ""));
            }
        }

        lines.sort(null);
        return String.join("\n", lines);
    }

    private Symbol at(int index) {
        Symbol symbol = symbols.get(index);

        if (symbol == null) {
            throw new IllegalArgumentException("a reference to a symbol that it does not hold");
        }

        return symbol;
    }

    private String line(String key, Section s) {
        StringBuilder b = new StringBuilder("section ").append(key).append(" flags ")
                .append(s.flags()).append(" bytes ").append(bytes(s));
        s.relocations().forEach(r -> b.append(" @").append(r.at()).append(':').append(r.type())
                .append(' ').append(target(at(r.symbol()))));
        return b.toString();
    }

    /** The bytes of a section; in the description of a type, its name without block numbers. */
    private String bytes(Section s) {
        String type = typeName(s);
        return type == null ? Digest.of(s.data()) : names.get(type);
    }

    /** What a symbol stands for: its place in a section, or the name of what is elsewhere. */
    private String target(Symbol s) {
        String name = s.isLabel() ? "" : names.get(s.name());
        return (s.section() > 0 ? keys.get(s.section() - 1) : "section " + s.section()) + "+"
                + s.value() + " " + name;
    }

    // ---- names ------------------------------------------------------------------------------

    private List<String> allNames() {
        List<String> all = new ArrayList<>();
        symbols.values().forEach(s -> all.add(s.name()));
        sections.stream().map(ObjectFile::typeName).filter(n -> n != null).forEach(all::add);
        return all;
    }

    /** The name of the type that a section describes for typeid and catch, or null. */
    private static String typeName(Section s) {
        if (!s.name().startsWith(".data$r")) {
            return null;
        }

        String text = new String(s.data(), StandardCharsets.ISO_8859_1);
        int start = text.indexOf(".?A");
        boolean plain = start >= 0 && text.substring(0, start).chars().allMatch(c -> c == 0);
        return plain ? text.substring(start).replaceAll("\0+$", "") : null;
    }

    /** A name for each section that no other section of the file has. */
    private List<String> keys() {
        Map<Integer, Symbol> own = new HashMap<>();
        Map<Integer, Symbol> first = new HashMap<>();

        for (Symbol s : symbols.values()) {
            if (s.section() > 0) {
                (s.isSection() ? own : first).putIfAbsent(s.section(), s);
            }
        }

        Map<String, Integer> seen = new HashMap<>();
        List<String> out = new ArrayList<>();

        for (int k = 1; k <= sections.size(); k++) {
            String key = key(k, own, first);
            out.add(key + "." + seen.merge(key, 1, Integer::sum));
        }

        return out;
    }

    /** A section of its own is named after its function, and one that goes with it as well. */
    private String key(int k, Map<Integer, Symbol> own, Map<Integer, Symbol> first) {
        Section s = sections.get(k - 1);
        Symbol section = own.get(k);

        if ((s.flags() & COMDAT) == 0 || section == null) {
            return s.name();
        }

        Symbol named = first.get(k);
        String name = named == null || named.isLabel() ? "" : names.get(named.name());
        String with = section.selection() == ASSOCIATIVE && section.linked() != k
                ? " with " + key(section.linked(), own, first) : "";
        return s.name() + " " + section.selection() + " " + name + with;
    }

    // ---- the format -------------------------------------------------------------------------

    private Header header() {
        boolean large = in.getShort(0) == 0 && in.getShort(2) == -1;

        if (large && in.getShort(4) < 2) {
            throw new IllegalArgumentException("it holds no machine code");
        }

        return large ? new Header(in.getInt(44), 56, in.getInt(48), in.getInt(52), true)
                : new Header(in.getShort(2) & 0xFFFF, 20 + in.getShort(16), in.getInt(8),
                        in.getInt(12), false);
    }

    private Section section(int at) {
        String name = text(at, 8);
        int flags = in.getInt(at + 36);
        int size = in.getInt(at + 16);
        int data = in.getInt(at + 20);

        byte[] bytes = (flags & NO_DATA) != 0 || data == 0
                ? ("empty " + size).getBytes(StandardCharsets.ISO_8859_1)
                : Arrays.copyOfRange(in.array(), data, Math.addExact(data, size));
        in.get(Math.max(0, data + size - 1));           // Throws when the file ends before that

        return new Section(name.startsWith("/") ? longText(Integer.parseInt(name.substring(1)))
                : name, flags, bytes, relocations(at, flags));
    }

    private List<Relocation> relocations(int section, int flags) {
        int at = in.getInt(section + 24);
        int count = in.getShort(section + 32) & 0xFFFF;
        int first = 0;

        if ((flags & MANY_RELOCATIONS) != 0 && count == 0xFFFF) {
            count = in.getInt(at);                      // The first entry holds the number
            first = 1;
        }

        List<Relocation> out = new ArrayList<>();

        for (int k = first; k < count; k++) {
            out.add(new Relocation(in.getInt(at + 10 * k), in.getInt(at + 10 * k + 4),
                    in.getShort(at + 10 * k + 8)));
        }

        return out;
    }

    private Symbol symbol(int index) {
        int at = place(index);
        int rest = at + (header.large() ? 16 : 14);
        int section = header.large() ? in.getInt(at + 12) : in.getShort(at + 12);
        String name = in.getInt(at) == 0 ? longText(in.getInt(at + 4)) : text(at, 8);
        int value = in.getInt(at + 8);
        int kind = in.get(rest + 2) & 0xFF;
        int further = at + header.symbolSize();
        boolean ofSection = kind == STATIC && section > 0 && furtherRecords(index) > 0
                && name.equals(sections.get(section - 1).name());

        return new Symbol(name, value, section, in.getShort(rest), kind,
                ofSection ? in.get(further + 14) : -1, linked(kind, ofSection, further));
    }

    /** What the further record of a symbol says of another section or symbol, or 0. */
    private int linked(int kind, boolean ofSection, int further) {
        if (kind == WEAK) {
            return in.getInt(further);
        }

        if (!ofSection) {
            return 0;
        }

        int high = header.large() ? in.getShort(further + 16) << 16 : 0;
        return in.getShort(further + 12) & 0xFFFF | high;
    }

    /** How many records after that of a symbol belong to it. */
    private int furtherRecords(int symbol) {
        return in.get(place(symbol) + header.symbolSize() - 1) & 0xFF;
    }

    private int place(int symbol) {
        return header.symbolTable() + header.symbolSize() * symbol;
    }

    private String longText(int offset) {
        return text(place(header.symbols()) + offset, Integer.MAX_VALUE);
    }

    /** The text at a place, up to a zero byte or a greatest length. */
    private String text(int at, int longest) {
        int end = at;

        while (end - at < longest && in.get(end) != 0) {
            end++;
        }

        return new String(in.array(), at, end - at, StandardCharsets.ISO_8859_1);
    }
}
