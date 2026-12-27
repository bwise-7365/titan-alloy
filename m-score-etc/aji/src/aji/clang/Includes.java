package aji.clang;

import aji.model.Dep;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Which files of a project include which, directly or through others. */
final class Includes {

    private final Map<String, Set<String>> users = new HashMap<>();

    /** @param deps one dependency for each file that includes another */
    Includes(Collection<Dep> deps) {
        deps.forEach(d -> users.computeIfAbsent(d.to(), k -> new TreeSet<>()).add(d.from()));
    }

    /** The files that include one of the files, the nearest first. */
    Set<String> usersOf(Collection<String> files) {
        Set<String> found = new LinkedHashSet<>();
        Deque<String> open = new ArrayDeque<>(files);

        while (!open.isEmpty()) {
            for (String user : users.getOrDefault(open.remove(), Set.of())) {
                if (found.add(user)) {
                    open.add(user);
                }
            }
        }

        return found;
    }

    /** The nearest file of a set that includes a header, or null. */
    String nearest(String header, Set<String> among) {
        return usersOf(List.of(header)).stream().filter(among::contains).findFirst().orElse(null);
    }
}
