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

    private PackageInfo(PackageAccess packageAccess, Set<String> exportTargets, Set<String> openTargets) {
        Assert.checkNotNullParam("packageAccess", packageAccess);
        exportTargets = packageAccess.isAtLeast(PackageAccess.EXPORTED) ? Set.of() : Set.copyOf(exportTargets);
        openTargets = packageAccess.isAtLeast(PackageAccess.OPEN) ? Set.of() : Set.copyOf(openTargets);
        this.packageAccess = packageAccess;
        this.exportTargets = exportTargets;
        this.openTargets = openTargets;
    }

    /**
     * A private package with no export or open targets.
     */
    public static final PackageInfo PRIVATE = new PackageInfo(PackageAccess.PRIVATE, Set.of(), Set.of());
    /**
     * An exported package with no additional open targets.
     */
    public static final PackageInfo EXPORTED = new PackageInfo(PackageAccess.EXPORTED, Set.of(), Set.of());
    /**
     * A fully open package.
     */
    public static final PackageInfo OPEN = new PackageInfo(PackageAccess.OPEN, Set.of(), Set.of());
    private final PackageAccess packageAccess;
    private final Set<String> exportTargets;
    private final Set<String> openTargets;

    /**
     * {@return the canonical package info instance for the given access level (not {@code null})}
     *
     * @param access the access level (must not be {@code null})
     */
    public static PackageInfo forAccess(final PackageAccess access) {
        Assert.checkNotNullParam("access", access);
        return switch (access) {
            case PRIVATE -> PRIVATE;
            case EXPORTED -> EXPORTED;
            case OPEN -> OPEN;
        };
    }

    /**
     * {@return a package info with the given access level and targets, returning a canonical instance when possible
     * (not {@code null})}
     *
     * @param packageAccess the access level (must not be {@code null})
     * @param exportTargets the specific export targets (must not be {@code null})
     * @param openTargets the specific open targets (must not be {@code null})
     */
    public static PackageInfo of(PackageAccess packageAccess, Set<String> exportTargets, Set<String> openTargets) {
        Assert.checkNotNullParam("packageAccess", packageAccess);
        Assert.checkNotNullParam("exportTargets", exportTargets);
        Assert.checkNotNullParam("openTargets", openTargets);
        exportTargets = Set.copyOf(exportTargets);
        openTargets = Set.copyOf(openTargets);
        if (packageAccess.isAtLeast(PackageAccess.OPEN)) {
            return OPEN;
        } else if (openTargets.isEmpty()) {
            if (packageAccess.isAtLeast(PackageAccess.EXPORTED)) {
                return EXPORTED;
            } else if (exportTargets.isEmpty()) {
                return PRIVATE;
            }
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
                PackageAccess.max(packageAccess(), other.packageAccess()),
                Util.merge(exportTargets(), other.exportTargets()),
                Util.merge(openTargets(), other.openTargets()));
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
     * {@return a package info with an access level that is at least as permissive as the given level (not {@code null})}
     *
     * @param newAccess the minimum access level (must not be {@code null})
     */
    public PackageInfo withAccessAtLeast(PackageAccess newAccess) {
        Assert.checkNotNullParam("newAccess", newAccess);
        return packageAccess().isAtLeast(newAccess) ? this
                : of(
                        newAccess,
                        exportTargets,
                        openTargets);
    }

    /**
     * {@return a package info with the given export targets merged with existing targets (not {@code null})}
     *
     * @param exportTargets additional export targets (must not be {@code null})
     */
    public PackageInfo withExportTargets(final Set<String> exportTargets) {
        Assert.checkNotNullParam("exportTargets", exportTargets);
        return exportTargets().containsAll(exportTargets) ? this
                : of(
                        packageAccess(),
                        Util.merge(exportTargets(), exportTargets),
                        openTargets());
    }

    /**
     * {@return a package info with the given open targets merged with existing targets (not {@code null})}
     *
     * @param openTargets additional open targets (must not be {@code null})
     */
    public PackageInfo withOpenTargets(final Set<String> openTargets) {
        Assert.checkNotNullParam("openTargets", openTargets);
        return openTargets().containsAll(openTargets) ? this
                : of(
                        packageAccess(),
                        exportTargets(),
                        Util.merge(openTargets(), openTargets));
    }

    /**
     * {@return the access level of this package (not {@code null})}
     */
    public PackageAccess packageAccess() {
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
