package io.smallrye.modules.desc;

import java.util.Objects;
import java.util.Set;

import io.smallrye.common.constraint.Assert;
import io.smallrye.modules.impl.Util;

/**
 * Information about a package in the module.
 * Note that export and open targets are only recognized when the target module directly requires the module containing
 * the package described by this information.
 *
 */
public final class PackageInfo {

    private PackageInfo(PackageAccess.Set packageAccess, Set<String> exportTargets, Set<String> openTargets) {
        Assert.checkNotNullParam("packageAccess", packageAccess);
        exportTargets = packageAccess.contains(PackageAccess.EXPORTED) ? Set.of() : Set.copyOf(exportTargets);
        openTargets = packageAccess.contains(PackageAccess.OPEN) ? Set.of() : Set.copyOf(openTargets);
        this.packageAccess = packageAccess;
        this.exportTargets = exportTargets;
        this.openTargets = openTargets;
    }

    /**
     * A private package with no export or open targets.
     */
    public static final PackageInfo PRIVATE = new PackageInfo(PackageAccess.Set.of(), Set.of(), Set.of());
    /**
     * A globally exported package with no additional open targets.
     */
    public static final PackageInfo EXPORTED = new PackageInfo(PackageAccess.Set.of(PackageAccess.EXPORTED), Set.of(),
            Set.of());
    /**
     * A globally open (but not exported) package with no additional export targets.
     */
    public static final PackageInfo OPEN = new PackageInfo(PackageAccess.Set.of(PackageAccess.OPEN), Set.of(), Set.of());
    /**
     * A package that is both globally exported and globally open.
     */
    public static final PackageInfo EXPORTED_AND_OPEN = new PackageInfo(
            PackageAccess.Set.of(PackageAccess.EXPORTED, PackageAccess.OPEN), Set.of(), Set.of());

    private final PackageAccess.Set packageAccess;
    private final Set<String> exportTargets;
    private final Set<String> openTargets;

    /**
     * {@return the canonical package info instance for the given access flag (not {@code null})}
     *
     * @param access the access flag (must not be {@code null})
     */
    public static PackageInfo forAccess(final PackageAccess access) {
        Assert.checkNotNullParam("access", access);
        return switch (access) {
            case EXPORTED -> EXPORTED;
            case OPEN -> OPEN;
        };
    }

    /**
     * {@return the canonical package info instance for the given access flag set (not {@code null})}
     *
     * @param access the access flag set (must not be {@code null})
     */
    public static PackageInfo forAccess(final PackageAccess.Set access) {
        Assert.checkNotNullParam("access", access);
        boolean exported = access.contains(PackageAccess.EXPORTED);
        boolean open = access.contains(PackageAccess.OPEN);
        if (exported && open) {
            return EXPORTED_AND_OPEN;
        } else if (exported) {
            return EXPORTED;
        } else if (open) {
            return OPEN;
        } else {
            return PRIVATE;
        }
    }

    /**
     * {@return a package info with the given access flags and targets, returning a canonical instance when possible
     * (not {@code null})}
     *
     * @param packageAccess the access flags (must not be {@code null})
     * @param exportTargets the specific export targets (must not be {@code null})
     * @param openTargets the specific open targets (must not be {@code null})
     */
    public static PackageInfo of(PackageAccess.Set packageAccess, Set<String> exportTargets, Set<String> openTargets) {
        Assert.checkNotNullParam("packageAccess", packageAccess);
        Assert.checkNotNullParam("exportTargets", exportTargets);
        Assert.checkNotNullParam("openTargets", openTargets);
        exportTargets = packageAccess.contains(PackageAccess.EXPORTED) ? Set.of() : Set.copyOf(exportTargets);
        openTargets = packageAccess.contains(PackageAccess.OPEN) ? Set.of() : Set.copyOf(openTargets);
        if (exportTargets.isEmpty() && openTargets.isEmpty()) {
            return forAccess(packageAccess);
        }
        return new PackageInfo(packageAccess, exportTargets, openTargets);
    }

    /**
     * {@return a package info that is the result of merging this info with the given info (not {@code null})}
     *
     * @param other the other package info (must not be {@code null})
     */
    public PackageInfo mergedWith(PackageInfo other) {
        Assert.checkNotNullParam("other", other);
        return of(
                packageAccess.mergedWith(other.packageAccess),
                Util.merge(exportTargets, other.exportTargets),
                Util.merge(openTargets, other.openTargets));
    }

    /**
     * {@return the result of merging two possibly-{@code null} package info instances (not {@code null})}
     *
     * @param a the first package info (may be {@code null})
     * @param b the second package info (may be {@code null})
     */
    public static PackageInfo merge(PackageInfo a, PackageInfo b) {
        return a == null ? b == null ? PRIVATE : b : b == null ? a : a.mergedWith(b);
    }

    /**
     * {@return a package info with the given access flag added (not {@code null})}
     *
     * @param access the access flag to add (must not be {@code null})
     */
    public PackageInfo withAddedAccess(PackageAccess access) {
        Assert.checkNotNullParam("access", access);
        return packageAccess.contains(access) ? this
                : of(packageAccess.with(access), exportTargets, openTargets);
    }

    /**
     * {@return a package info with the given access flags added (not {@code null})}
     *
     * @param access the access flags to add (must not be {@code null})
     */
    public PackageInfo withAddedAccess(PackageAccess.Set access) {
        Assert.checkNotNullParam("access", access);
        PackageAccess.Set merged = packageAccess.mergedWith(access);
        return merged.equals(packageAccess) ? this
                : of(merged, exportTargets, openTargets);
    }

    /**
     * {@return a package info with the given export targets merged with existing targets (not {@code null})}
     *
     * @param exportTargets additional export targets (must not be {@code null})
     */
    public PackageInfo withExportTargets(final Set<String> exportTargets) {
        Assert.checkNotNullParam("exportTargets", exportTargets);
        return packageAccess.contains(PackageAccess.EXPORTED) || this.exportTargets.containsAll(exportTargets) ? this
                : of(packageAccess, Util.merge(this.exportTargets, exportTargets), openTargets);
    }

    /**
     * {@return a package info with the given open targets merged with existing targets (not {@code null})}
     *
     * @param openTargets additional open targets (must not be {@code null})
     */
    public PackageInfo withOpenTargets(final Set<String> openTargets) {
        Assert.checkNotNullParam("openTargets", openTargets);
        return packageAccess.contains(PackageAccess.OPEN) || this.openTargets.containsAll(openTargets) ? this
                : of(packageAccess, exportTargets, Util.merge(this.openTargets, openTargets));
    }

    /**
     * {@return {@code true} if this package is globally exported}
     */
    public boolean isExported() {
        return packageAccess.contains(PackageAccess.EXPORTED);
    }

    /**
     * {@return {@code true} if this package is globally open}
     */
    public boolean isOpen() {
        return packageAccess.contains(PackageAccess.OPEN);
    }

    /**
     * {@return the access flags of this package (not {@code null})}
     */
    public PackageAccess.Set packageAccess() {
        return packageAccess;
    }

    /**
     * {@return the set of module names to which this package is specifically exported (not {@code null})}
     */
    public Set<String> exportTargets() {
        return exportTargets;
    }

    /**
     * {@return the set of module names to which this package is specifically opened (not {@code null})}
     */
    public Set<String> openTargets() {
        return openTargets;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean equals(Object obj) {
        return obj instanceof PackageInfo pi && equals(pi);
    }

    /**
     * {@return {@code true} if the given package info is equal to this one}
     *
     * @param other the other package info to compare (may be {@code null})
     */
    public boolean equals(PackageInfo other) {
        return this == other || other != null
                && packageAccess.equals(other.packageAccess)
                && exportTargets.equals(other.exportTargets)
                && openTargets.equals(other.openTargets);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int hashCode() {
        return Objects.hash(packageAccess, exportTargets, openTargets);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String toString() {
        return "PackageInfo[" +
                "packageAccess=" + packageAccess + ", " +
                "exportTargets=" + exportTargets + ", " +
                "openTargets=" + openTargets + ']';
    }
}
