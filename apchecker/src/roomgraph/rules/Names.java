package roomgraph.rules;

import java.util.List;
import java.util.Set;

/**
 * What a predicate says about names, known without evaluating it. RuleValidator
 * decides from these whether a rule can be run at all.
 *
 * @param free     variables used outside any forAll that binds them
 * @param bound    variables bound by some forAll inside the predicate
 * @param shadowed variables bound again where they were already in scope
 * @param supplied the placeholders its failures can fill in
 */
record Names(Set<String> free, Set<String> bound, Set<String> shadowed, Set<String> supplied) {

    /** The names of a predicate that contains no other predicate. */
    static Names ofLeaf(Set<String> free, Set<String> supplied) {
        return new Names(free, Set.of(), Set.of(), supplied);
    }

    static Names ofParts(List<Names> parts) {
        return new Names(
                RoomSets.union(parts.stream().map(Names::free).toList()),
                RoomSets.union(parts.stream().map(Names::bound).toList()),
                RoomSets.union(parts.stream().map(Names::shadowed).toList()),
                RoomSets.union(parts.stream().map(Names::supplied).toList()));
    }

    /** The same names, with different placeholders supplied. */
    Names supplying(Set<String> placeholders) {
        return new Names(this.free, this.bound, this.shadowed, placeholders);
    }

    /** The names of a forAll with this body. The domain lies outside the variable's scope. */
    Names boundBy(String variable, Set<String> freeInDomain) {
        Set<String> itself = Set.of(variable);
        Set<String> again = this.bound.contains(variable) ? itself : Set.of();
        return new Names(
                RoomSets.union(List.of(freeInDomain, RoomSets.difference(this.free, itself))),
                RoomSets.union(List.of(this.bound, itself)),
                RoomSets.union(List.of(this.shadowed, again)),
                RoomSets.union(List.of(this.supplied, itself)));
    }
}
