package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.smallrye.modules.desc.PackageAccess;
import io.smallrye.modules.desc.PackageInfo;

/**
 * Tests for {@link PackageInfo}.
 */
public final class PackageInfoTests {

    // --- canonical instances ---

    @Test
    public void privateInstanceProperties() {
        assertEquals(PackageAccess.Set.of(), PackageInfo.PRIVATE.packageAccess());
        assertFalse(PackageInfo.PRIVATE.isExported());
        assertFalse(PackageInfo.PRIVATE.isOpen());
        assertTrue(PackageInfo.PRIVATE.exportTargets().isEmpty());
        assertTrue(PackageInfo.PRIVATE.openTargets().isEmpty());
    }

    @Test
    public void exportedInstanceProperties() {
        assertEquals(PackageAccess.Set.of(PackageAccess.EXPORTED), PackageInfo.EXPORTED.packageAccess());
        assertTrue(PackageInfo.EXPORTED.isExported());
        assertFalse(PackageInfo.EXPORTED.isOpen());
        assertTrue(PackageInfo.EXPORTED.exportTargets().isEmpty());
        assertTrue(PackageInfo.EXPORTED.openTargets().isEmpty());
    }

    @Test
    public void openInstanceProperties() {
        assertEquals(PackageAccess.Set.of(PackageAccess.OPEN), PackageInfo.OPEN.packageAccess());
        assertFalse(PackageInfo.OPEN.isExported());
        assertTrue(PackageInfo.OPEN.isOpen());
        assertTrue(PackageInfo.OPEN.exportTargets().isEmpty());
        assertTrue(PackageInfo.OPEN.openTargets().isEmpty());
    }

    @Test
    public void exportedAndOpenInstanceProperties() {
        assertEquals(PackageAccess.Set.ofAll(), PackageInfo.EXPORTED_AND_OPEN.packageAccess());
        assertTrue(PackageInfo.EXPORTED_AND_OPEN.isExported());
        assertTrue(PackageInfo.EXPORTED_AND_OPEN.isOpen());
        assertTrue(PackageInfo.EXPORTED_AND_OPEN.exportTargets().isEmpty());
        assertTrue(PackageInfo.EXPORTED_AND_OPEN.openTargets().isEmpty());
    }

    // --- forAccess ---

    @Test
    public void forAccessReturnsCanonicalInstances() {
        assertSame(PackageInfo.PRIVATE, PackageInfo.forAccess(PackageAccess.Set.of()));
        assertSame(PackageInfo.EXPORTED, PackageInfo.forAccess(PackageAccess.EXPORTED));
        assertSame(PackageInfo.EXPORTED, PackageInfo.forAccess(PackageAccess.Set.of(PackageAccess.EXPORTED)));
        assertSame(PackageInfo.OPEN, PackageInfo.forAccess(PackageAccess.OPEN));
        assertSame(PackageInfo.OPEN, PackageInfo.forAccess(PackageAccess.Set.of(PackageAccess.OPEN)));
        assertSame(PackageInfo.EXPORTED_AND_OPEN, PackageInfo.forAccess(PackageAccess.Set.ofAll()));
    }

    // --- of factory ---

    @Test
    public void ofPrivateNoTargetsReturnsCanonical() {
        assertSame(PackageInfo.PRIVATE, PackageInfo.of(PackageAccess.Set.of(), Set.of(), Set.of()));
    }

    @Test
    public void ofExportedNoTargetsReturnsCanonical() {
        assertSame(PackageInfo.EXPORTED, PackageInfo.of(PackageAccess.Set.of(PackageAccess.EXPORTED), Set.of(), Set.of()));
    }

    @Test
    public void ofExportedAndOpenReturnsCanonicalRegardlessOfTargets() {
        assertSame(PackageInfo.EXPORTED_AND_OPEN,
                PackageInfo.of(PackageAccess.Set.ofAll(), Set.of("mod.a"), Set.of("mod.b")));
    }

    @Test
    public void ofPrivateWithExportTargets() {
        PackageInfo pi = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a", "mod.b"), Set.of());
        assertEquals(PackageAccess.Set.of(), pi.packageAccess());
        assertEquals(Set.of("mod.a", "mod.b"), pi.exportTargets());
        assertTrue(pi.openTargets().isEmpty());
    }

    @Test
    public void ofPrivateWithOpenTargets() {
        PackageInfo pi = PackageInfo.of(PackageAccess.Set.of(), Set.of(), Set.of("mod.c"));
        assertEquals(PackageAccess.Set.of(), pi.packageAccess());
        assertTrue(pi.exportTargets().isEmpty());
        assertEquals(Set.of("mod.c"), pi.openTargets());
    }

    @Test
    public void ofExportedClearsExportTargets() {
        PackageInfo pi = PackageInfo.of(PackageAccess.Set.of(PackageAccess.EXPORTED), Set.of("mod.a"), Set.of());
        assertSame(PackageInfo.EXPORTED, pi);
    }

    @Test
    public void ofOpenPreservesExportTargetsAndClearsOpenTargets() {
        PackageInfo pi = PackageInfo.of(PackageAccess.Set.of(PackageAccess.OPEN), Set.of("mod.a"), Set.of("mod.c"));
        assertEquals(PackageAccess.Set.of(PackageAccess.OPEN), pi.packageAccess());
        assertEquals(Set.of("mod.a"), pi.exportTargets());
        assertTrue(pi.openTargets().isEmpty());
    }

    @Test
    public void ofExportedWithOpenTargets() {
        PackageInfo pi = PackageInfo.of(PackageAccess.Set.of(PackageAccess.EXPORTED), Set.of(), Set.of("mod.c"));
        assertEquals(PackageAccess.Set.of(PackageAccess.EXPORTED), pi.packageAccess());
        assertTrue(pi.exportTargets().isEmpty());
        assertEquals(Set.of("mod.c"), pi.openTargets());
    }

    // --- mergedWith ---

    @Test
    public void mergedWithCombinesAccessFlags() {
        PackageInfo result = PackageInfo.EXPORTED.mergedWith(PackageInfo.OPEN);
        assertSame(PackageInfo.EXPORTED_AND_OPEN, result);
    }

    @Test
    public void mergedWithCombinesTargets() {
        PackageInfo a = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a"), Set.of());
        PackageInfo b = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.b"), Set.of("mod.c"));
        PackageInfo result = a.mergedWith(b);
        assertEquals(PackageAccess.Set.of(), result.packageAccess());
        assertTrue(result.exportTargets().containsAll(Set.of("mod.a", "mod.b")));
        assertEquals(Set.of("mod.c"), result.openTargets());
    }

    @Test
    public void mergedWithOpenAndExportTargetsPreserved() {
        PackageInfo a = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a"), Set.of());
        PackageInfo result = a.mergedWith(PackageInfo.OPEN);
        assertTrue(result.isOpen());
        assertFalse(result.isExported());
        assertEquals(Set.of("mod.a"), result.exportTargets());
        assertTrue(result.openTargets().isEmpty());
    }

    // --- static merge ---

    @Test
    public void mergeNullNull() {
        assertSame(PackageInfo.PRIVATE, PackageInfo.merge(null, null));
    }

    @Test
    public void mergeNullB() {
        assertSame(PackageInfo.EXPORTED, PackageInfo.merge(null, PackageInfo.EXPORTED));
    }

    @Test
    public void mergeANull() {
        assertSame(PackageInfo.OPEN, PackageInfo.merge(PackageInfo.OPEN, null));
    }

    @Test
    public void mergeAB() {
        PackageInfo result = PackageInfo.merge(PackageInfo.PRIVATE, PackageInfo.EXPORTED);
        assertSame(PackageInfo.EXPORTED, result);
    }

    // --- withAddedAccess ---

    @Test
    public void withAddedAccessAddsFlag() {
        PackageInfo result = PackageInfo.PRIVATE.withAddedAccess(PackageAccess.EXPORTED);
        assertSame(PackageInfo.EXPORTED, result);
        assertSame(PackageInfo.EXPORTED_AND_OPEN, result.withAddedAccess(PackageAccess.OPEN));
    }

    @Test
    public void withAddedAccessNoOpWhenAlreadyPresent() {
        assertSame(PackageInfo.EXPORTED, PackageInfo.EXPORTED.withAddedAccess(PackageAccess.EXPORTED));
        assertSame(PackageInfo.EXPORTED, PackageInfo.EXPORTED.withAddedAccess(PackageAccess.Set.of()));
    }

    @Test
    public void withAddedAccessToOpen() {
        PackageInfo result = PackageInfo.PRIVATE.withAddedAccess(PackageAccess.OPEN);
        assertSame(PackageInfo.OPEN, result);
    }

    // --- withExportTargets ---

    @Test
    public void withExportTargetsAddsToPrivate() {
        PackageInfo result = PackageInfo.PRIVATE.withExportTargets(Set.of("mod.x"));
        assertEquals(PackageAccess.Set.of(), result.packageAccess());
        assertEquals(Set.of("mod.x"), result.exportTargets());
    }

    @Test
    public void withExportTargetsMerges() {
        PackageInfo initial = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a"), Set.of());
        PackageInfo result = initial.withExportTargets(Set.of("mod.b"));
        assertTrue(result.exportTargets().containsAll(Set.of("mod.a", "mod.b")));
    }

    @Test
    public void withExportTargetsOnExportedIsNoOp() {
        PackageInfo result = PackageInfo.EXPORTED.withExportTargets(Set.of("mod.x"));
        assertSame(PackageInfo.EXPORTED, result);
    }

    // --- equals / hashCode ---

    @Test
    public void equalsReflexive() {
        assertEquals(PackageInfo.PRIVATE, PackageInfo.PRIVATE);
        assertEquals(PackageInfo.EXPORTED, PackageInfo.EXPORTED);
        assertEquals(PackageInfo.OPEN, PackageInfo.OPEN);
        assertEquals(PackageInfo.EXPORTED_AND_OPEN, PackageInfo.EXPORTED_AND_OPEN);
    }

    @Test
    public void equalsWithSameProperties() {
        PackageInfo a = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a"), Set.of("mod.b"));
        PackageInfo b = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a"), Set.of("mod.b"));
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    public void notEqualsDifferentAccess() {
        assertNotEquals(PackageInfo.PRIVATE, PackageInfo.EXPORTED);
        assertNotEquals(PackageInfo.OPEN, PackageInfo.EXPORTED_AND_OPEN);
    }

    @Test
    public void notEqualsDifferentTargets() {
        PackageInfo a = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.a"), Set.of());
        PackageInfo b = PackageInfo.of(PackageAccess.Set.of(), Set.of("mod.b"), Set.of());
        assertNotEquals(a, b);
    }

    @Test
    public void equalsNullSafe() {
        assertNotEquals(null, PackageInfo.PRIVATE);
        assertFalse(PackageInfo.PRIVATE.equals((PackageInfo) null));
    }

    @Test
    public void toStringContainsAccess() {
        String s = PackageInfo.EXPORTED.toString();
        assertTrue(s.contains("EXPORTED"), "toString should contain access level: " + s);
    }
}
