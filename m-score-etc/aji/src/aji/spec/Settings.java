package aji.spec;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a project file says for the findings and for the share of AI-written code. None of it
 * touches the dependency model or the M-score.
 *
 * @param generated  files written by a tool: left out of the findings and counted apart
 * @param vendored   files copied from elsewhere: treated likewise
 * @param entries    files meant to have no users: programs, plug-ins, tools
 * @param adopted    the date (ISO, e.g. 2026-08-01) before which every line counts as written
 *                   by a person, or "" when the project names none
 * @param aiPatterns extra patterns (regular expressions, matched without regard to case) that
 *                   mark a commit as written with an AI tool, beside the built-in ones
 * @param rules      the rules switched on or off, or given other thresholds
 * @param baselines  the style profiles to compare the project with: the paths of files that
 *                   earlier runs wrote as profile.csv
 * @param aiProfiles the profiles of lines recorded as AI-written, for the estimate: the paths
 *                   of files that earlier runs wrote as profile-ai.csv
 * @param clang      how the C++ is read and compiled, or null when the project file does not say
 */
public record Settings(List<Glob> generated, List<Glob> vendored, List<Glob> entries,
                       String adopted, List<String> aiPatterns, List<RuleSetting> rules,
                       List<String> baselines, List<String> aiProfiles, ClangSetting clang) {

    public static final Settings NONE =
            new Settings(List.of(), List.of(), List.of(), "", List.of(), List.of());

    public Settings(List<Glob> generated, List<Glob> vendored, List<Glob> entries,
                    String adopted, List<String> aiPatterns, List<RuleSetting> rules) {
        this(generated, vendored, entries, adopted, aiPatterns, rules, List.of(), List.of(),
                null);
    }

    public Settings {
        baselines = List.copyOf(baselines);
        aiProfiles = List.copyOf(aiProfiles);
        generated = List.copyOf(generated);
        vendored = List.copyOf(vendored);
        entries = List.copyOf(entries);
        adopted = adopted == null ? "" : adopted.trim();
        aiPatterns = List.copyOf(aiPatterns);
        rules = List.copyOf(rules);
    }

    /**
     * One {@code <rule id="..." .../>} line of a project file.
     *
     * @param enabled true or false when the line says so, null when it leaves the default
     * @param options every other attribute of the line, e.g. a threshold
     */
    public record RuleSetting(String id, Boolean enabled, Map<String, String> options) {

        public RuleSetting {
            options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
        }
    }

    public boolean isGenerated(String path) {
        return generated.stream().anyMatch(g -> g.matches(path));
    }

    public boolean isVendored(String path) {
        return vendored.stream().anyMatch(g -> g.matches(path));
    }

    public boolean isEntry(String path) {
        return entries.stream().anyMatch(g -> g.matches(path));
    }

    /** The setting of a rule, or null when the project file does not name it. */
    public RuleSetting rule(String id) {
        return rules.stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * The options of every rule that the project file names, by the rule's identifier. Of two
     * lines for one rule the first counts, as in {@link #rule}.
     */
    public Map<String, Map<String, String>> options() {
        Map<String, Map<String, String>> options = new LinkedHashMap<>();
        rules.forEach(r -> options.putIfAbsent(r.id(), r.options()));
        return options;
    }
}
