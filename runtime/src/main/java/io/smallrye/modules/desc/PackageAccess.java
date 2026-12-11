package io.smallrye.modules.desc;

import java.util.Iterator;
import java.util.List;

import io.smallrye.common.constraint.Assert;

/**
 * Access flags for a package.
 */
public enum PackageAccess implements ModifierFlag {
    /**
     * The package is exported for compile-time and run-time access.
     */
    EXPORTED,
    /**
     * The package is open for deep reflective access.
     */
    OPEN,
    ;

    /**
     * An immutable list of all values of this enum type.
     */
    public static final List<PackageAccess> values = List.of(values());

    /**
     * An immutable set of {@link PackageAccess} flags.
     */
    public static final class Set extends Modifiers<PackageAccess> {
        private static final List<Set> sets = List.of(new Set(0), new Set(1), new Set(2), new Set(3));

        Set(final int flags) {
            super(flags);
        }

        /**
         * {@return the empty set of access flags, representing private access (not {@code null})}
         */
        public static Set of() {
            return sets.get(0);
        }

        /**
         * {@return the set of one access flag (not {@code null})}
         *
         * @param access the access flag
         */
        public static Set of(PackageAccess access) {
            return sets.get(bit(access));
        }

        /**
         * {@return the set of two access flags (not {@code null})}
         *
         * @param access0 the first access flag
         * @param access1 the second access flag
         */
        public static Set of(PackageAccess access0, PackageAccess access1) {
            return sets.get(bit(access0) | bit(access1));
        }

        /**
         * {@return the set of all access flags (not {@code null})}
         */
        public static Set ofAll() {
            return sets.get(sets.size() - 1);
        }

        /**
         * {@inheritDoc}
         */
        public Set with(final PackageAccess item) {
            return setOf(flags | bit(item));
        }

        /**
         * {@inheritDoc}
         */
        public Set withAll(final PackageAccess item0, final PackageAccess item1) {
            return setOf(flags | bit(item0) | bit(item1));
        }

        /**
         * {@return an access flag set that includes the given set in addition to the flags in this set
         * (not {@code null})}
         *
         * @param other the access flag set to add (must not be {@code null})
         */
        public Set withAll(final Set other) {
            Assert.checkNotNullParam("other", other);
            return setOf(flags | other.flags);
        }

        /**
         * {@inheritDoc}
         */
        public Set without(final PackageAccess item) {
            return setOf(flags & ~bit(item));
        }

        /**
         * {@inheritDoc}
         */
        public Set xor(final PackageAccess item) {
            return setOf(flags ^ bit(item));
        }

        /**
         * {@return an access flag set that is the logical combination of this set and the given set (not {@code null})}
         *
         * @param other the access flag set to merge with (must not be {@code null})
         */
        public Set mergedWith(final Set other) {
            Assert.checkNotNullParam("other", other);
            return withAll(other);
        }

        /**
         * {@inheritDoc}
         */
        public boolean contains(final Object o) {
            return o instanceof PackageAccess pa && contains(pa);
        }

        /**
         * {@inheritDoc}
         */
        public Iterator<PackageAccess> iterator() {
            return new Biterator<>(flags, values);
        }

        /**
         * {@inheritDoc}
         */
        public boolean equals(final Object o) {
            return o instanceof Set other && equals(other);
        }

        /**
         * {@return {@code true} if the given set contains the same access flags as this one}
         *
         * @param other the other set to compare (may be {@code null})
         */
        public boolean equals(final Set other) {
            return other != null && flags == other.flags;
        }

        /**
         * {@inheritDoc}
         */
        public int hashCode() {
            return flags;
        }

        PackageAccess value(final int index) {
            return values.get(index);
        }

        Set setOf(final int flags) {
            return this.flags == flags ? this : sets.get(flags);
        }

        static int bit(final PackageAccess item) {
            return item == null ? 0 : 1 << item.ordinal();
        }
    }
}
