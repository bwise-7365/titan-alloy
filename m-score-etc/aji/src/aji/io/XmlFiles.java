package aji.io;

import aji.model.Dep;
import aji.model.FileNode;
import aji.model.SystemModel;
import aji.spec.ClangSetting;
import aji.spec.Glob;
import aji.spec.Language;
import aji.spec.LayerRule;
import aji.spec.ProjectSpec;
import aji.spec.Settings;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Reads the two input formats and writes the dependency model.
 *
 * <p>A dependency model ({@code <system>}) lists files with layers and the dependencies among
 * them. A project file ({@code <aji-project>}) says where the source is and how it is layered;
 * aji extracts the dependencies itself. The README describes both formats.
 */
public final class XmlFiles {

    private XmlFiles() {
    }

    public static String rootName(Path p) throws IOException {
        return parse(p).getDocumentElement().getTagName();
    }

    public static SystemModel readSystem(Path p) throws IOException {
        Element root = parse(p).getDocumentElement();
        expect(root, "system", p);
        List<FileNode> files = new ArrayList<>();

        for (Element e : children(root, "file")) {
            String layer = e.getAttribute("layer");
            files.add(new FileNode(required(e, "id", p),
                    layer.isBlank() ? FileNode.UNASSIGNED : integer(layer, "layer", p)));
        }

        List<String> tests = new ArrayList<>();

        for (Element e : children(root, "test")) {
            tests.add(required(e, "id", p));
        }

        Set<Dep> deps = new LinkedHashSet<>();
        Set<Dep> testDeps = new LinkedHashSet<>();

        for (Element e : children(root, "dep")) {
            String from = required(e, "from", p);
            String to = required(e, "to", p);
            if (!from.equals(to)) {
                ("true".equals(e.getAttribute("test")) ? testDeps : deps).add(new Dep(from, to));
            }
        }

        Map<Integer, String> names = new TreeMap<>();

        for (Element e : children(root, "layer")) {
            names.put(integer(required(e, "number", p), "number", p), e.getAttribute("name"));
        }

        try {
            return new SystemModel(root.getAttribute("name"), files, deps, names, tests, testDeps);
        } catch (IllegalArgumentException ex) {
            throw new IOException(p + ": " + ex.getMessage(), ex);
        }
    }

    public static ProjectSpec readProject(Path p) throws IOException {
        Element root = parse(p).getDocumentElement();
        expect(root, "aji-project", p);
        Path base = p.toAbsolutePath().getParent();
        Path projectRoot = base.resolve(required(root, "root", p)).normalize();
        Language language;

        try {
            language = Language.parse(required(root, "language", p));
        } catch (IllegalArgumentException ex) {
            throw new IOException(p + ": " + ex.getMessage(), ex);
        }

        List<String> sources = new ArrayList<>();
        children(root, "source").forEach(e -> sources.add(e.getAttribute("dir")));
        List<String> includes = new ArrayList<>();
        children(root, "include").forEach(e -> includes.add(e.getAttribute("dir")));
        List<Glob> excludes = globs(root, "exclude", p);
        List<Glob> tests = globs(root, "tests", p);
        List<LayerRule> layers = new ArrayList<>();

        for (Element e : children(root, "layer")) {
            List<Glob> globs = new ArrayList<>();
            for (Element g : children(e, "path")) {
                globs.add(Glob.of(required(g, "glob", p)));
            }
            if (globs.isEmpty()) {
                throw new IOException(p + ": <layer> needs at least one <path glob=\"...\"/>");
            }
            layers.add(new LayerRule(integer(required(e, "number", p), "number", p),
                    e.getAttribute("name"), globs));
        }

        String name = root.getAttribute("name");

        if (name.isBlank()) {
            if (projectRoot.getFileName() == null) {
                name = "project";
            } else {
                name = projectRoot.getFileName().toString();
            }
        }

        boolean defaults = !"false".equalsIgnoreCase(root.getAttribute("default-excludes").trim());
        return new ProjectSpec(name, projectRoot, language, sources, includes, excludes, defaults,
                tests, layers, settings(root, p));
    }

    /** The lines of a project file that serve the findings and the share of AI-written code. */
    private static Settings settings(Element root, Path p) throws IOException {
        List<Glob> generated = globs(root, "generated", p);
        List<Glob> vendored = globs(root, "vendored", p);
        List<Glob> entries = globs(root, "entry", p);
        String adopted = "";
        List<String> ai = new ArrayList<>();

        for (Element e : children(root, "provenance")) {
            if (!e.getAttribute("adopted").isBlank()) {
                adopted = date(e.getAttribute("adopted").trim(), p);
            }
            if (!e.getAttribute("ai").isBlank()) {
                ai.add(pattern(e.getAttribute("ai").trim(), p));
            }
        }

        List<Settings.RuleSetting> rules = new ArrayList<>();

        for (Element e : children(root, "rule")) {
            rules.add(rule(e, p));
        }

        return new Settings(generated, vendored, entries, adopted, ai, rules,
                files(root, "baseline", p), files(root, "ai-profile", p), clang(root, p));
    }

    /** The line that says how the C++ is read and compiled, or null when there is none. */
    private static ClangSetting clang(Element root, Path p) throws IOException {
        List<Element> lines = children(root, "clang");

        if (lines.isEmpty()) {
            return null;
        }

        if (lines.size() > 1) {
            throw new IOException(p + ": more than one <clang>");
        }

        Element e = lines.get(0);
        List<ClangSetting.Skip> skips = new ArrayList<>();

        for (Element s : children(e, "skip")) {
            skips.add(new ClangSetting.Skip(Glob.of(required(s, "glob", p)),
                    required(s, "reason", p)));
        }

        Path environment = null;

        if (!e.getAttribute("environment").isBlank()) {
            environment = file(e.getAttribute("environment"), p);
        }

        return new ClangSetting(file(required(e, "clangd", p), p),
                file(required(e, "compile-commands", p), p), environment, skips);
    }

    /** The patterns that the elements of one name give, each in its attribute glob. */
    private static List<Glob> globs(Element root, String tag, Path p) throws IOException {
        List<Glob> globs = new ArrayList<>();
        for (Element e : children(root, tag)) {
            globs.add(Glob.of(required(e, "glob", p)));
        }
        return globs;
    }

    /**
     * The files that the elements of one name give, each in its attribute file; a relative
     * path starts at the folder of the project file.
     */
    private static List<String> files(Element root, String tag, Path p) throws IOException {
        List<String> files = new ArrayList<>();

        for (Element e : children(root, tag)) {
            files.add(file(required(e, "file", p), p).toString());
        }

        return files;
    }

    /** A path as given, a relative one from the folder of the project file. */
    private static Path file(String given, Path p) {
        Path file = Path.of(given.trim());
        Path folder = p.toAbsolutePath().getParent();
        return (file.isAbsolute() || folder == null ? file : folder.resolve(file)).normalize();
    }

    /** The date as given, once it is found to be one. */
    private static String date(String adopted, Path p) throws IOException {
        try {
            LocalDate.parse(adopted);
        } catch (DateTimeParseException ex) {
            throw new IOException(p + ": adopted=\"" + adopted
                    + "\" is not a date of the form 2026-08-01", ex);
        }

        return adopted;
    }

    /** The regular expression as given, once it is found to be one. */
    private static String pattern(String pattern, Path p) throws IOException {
        try {
            Pattern.compile(pattern);
        } catch (PatternSyntaxException ex) {
            throw new IOException(p + ": ai=\"" + pattern + "\" is not a regular expression", ex);
        }

        return pattern;
    }

    /** One rule element: its identifier, whether it is on, and its options. */
    private static Settings.RuleSetting rule(Element e, Path p) throws IOException {
        String id = required(e, "id", p);
        Boolean enabled = null;
        Map<String, String> options = new LinkedHashMap<>();
        NamedNodeMap attributes = e.getAttributes();

        for (int k = 0; k < attributes.getLength(); k++) {
            String key = attributes.item(k).getNodeName();
            String value = attributes.item(k).getNodeValue().trim();
            if (key.equals("enabled")) {
                if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                    throw new IOException(p + ": <rule id=\"" + id
                            + "\"> has enabled=\"" + value + "\"; use true or false");
                }
                enabled = value.equalsIgnoreCase("true");
            } else if (!key.equals("id")) {
                options.put(key, value);
            }
        }

        return new Settings.RuleSetting(id, enabled, options);
    }

    /** Writes a model in the {@code <system>} format, sorted so that runs can be compared. */
    public static void writeSystem(SystemModel model, Path out, String comment) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");

        if (comment != null && !comment.isBlank()) {
            b.append("<!-- ").append(comment.replace("--", "- -")).append(" -->\n");
        }

        b.append("<system name=\"").append(esc(model.name())).append("\">\n");
        model.layerNames().forEach((k, v) -> b.append("  <layer number=\"").append(k)
                .append("\" name=\"").append(esc(v)).append("\"/>\n"));
        List<FileNode> files = new ArrayList<>(model.files());
        files.sort(Comparator.comparingInt(FileNode::layer).thenComparing(FileNode::id));

        for (FileNode f : files) {
            b.append("  <file id=\"").append(esc(f.id())).append("\" layer=\"").append(f.layer())
                    .append("\"/>\n");
        }

        List<Dep> deps = new ArrayList<>(model.deps());
        deps.sort(Dep.ORDER);

        for (Dep d : deps) {
            b.append("  <dep from=\"").append(esc(d.from())).append("\" to=\"").append(esc(d.to()))
                    .append("\"/>\n");
        }

        List<String> tests = new ArrayList<>(model.tests());
        tests.sort(null);

        for (String t : tests) {
            b.append("  <test id=\"").append(esc(t)).append("\"/>\n");
        }

        List<Dep> testDeps = new ArrayList<>(model.testDeps());
        testDeps.sort(Dep.ORDER);

        for (Dep d : testDeps) {
            b.append("  <dep from=\"").append(esc(d.from())).append("\" to=\"").append(esc(d.to()))
                    .append("\" test=\"true\"/>\n");
        }

        b.append("</system>\n");
        Files.writeString(out, b.toString(), StandardCharsets.UTF_8);
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static Document parse(Path p) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setExpandEntityReferences(false);
            f.setNamespaceAware(false);
            return f.newDocumentBuilder().parse(p.toFile());
        } catch (ParserConfigurationException | SAXException ex) {
            throw new IOException(p + ": not readable XML: " + ex.getMessage(), ex);
        }
    }

    private static void expect(Element root, String tag, Path p) throws IOException {
        if (!root.getTagName().equals(tag)) {
            throw new IOException(p + ": expected <" + tag + ">, found <" + root.getTagName()
                    + ">");
        }
    }

    private static List<Element> children(Element parent, String tag) {
        List<Element> out = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();

        for (int k = 0; k < nodes.getLength(); k++) {
            Node n = nodes.item(k);
            if (n instanceof Element e && e.getTagName().equals(tag)) {
                out.add(e);
            }
        }

        return out;
    }

    private static String required(Element e, String attr, Path p) throws IOException {
        String v = e.getAttribute(attr);
        if (v.isBlank()) {
            throw new IOException(p + ": <" + e.getTagName() + "> needs the attribute " + attr);
        }
        return v.trim();
    }

    private static int integer(String s, String attr, Path p) throws IOException {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ex) {
            throw new IOException(p + ": " + attr + "=\"" + s + "\" is not a whole number", ex);
        }
    }
}
