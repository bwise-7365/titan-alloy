/*
 * Copyright (c) Example. Licensed under the Example Licence.
 */
package demo;

import java.util.List;

/** A counter of things. */
public class Counter<T extends Comparable<T>> {

    private int count;          // how many so far
    private final List<T> seen = new java.util.ArrayList<>();

    static {
        System.setProperty("demo", "1");
    }

    public Counter(int start) {
        this.count = start;
    }

    @Override
    public String toString() {
        return "Counter " + count;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public <U> U add(T item, java.util.function.Function<T, U> f) throws IllegalStateException {
        if (item == null || seen.contains(item)) {
            throw new IllegalStateException("seen");
        }
        seen.add(item);
        count++;
        return f.apply(item);
    }

    interface Visitor {
        void visit(int n);

        default void done() {
        }
    }
}
