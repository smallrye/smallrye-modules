package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.smallrye.modules.desc.PackageAccess;

/**
 * Tests for {@link PackageAccess} and {@link PackageAccess.Set}.
 */
public final class PackageAccessTests {

    @Test
    public void valuesListContents() {
        assertEquals(List.of(PackageAccess.EXPORTED, PackageAccess.OPEN), PackageAccess.values);
    }

    @Test
    public void setFactories() {
        assertTrue(PackageAccess.Set.of().isEmpty());
        assertFalse(PackageAccess.Set.of().contains(PackageAccess.EXPORTED));
        assertFalse(PackageAccess.Set.of().contains(PackageAccess.OPEN));

        PackageAccess.Set exported = PackageAccess.Set.of(PackageAccess.EXPORTED);
        assertEquals(1, exported.size());
        assertTrue(exported.contains(PackageAccess.EXPORTED));
        assertFalse(exported.contains(PackageAccess.OPEN));

        PackageAccess.Set open = PackageAccess.Set.of(PackageAccess.OPEN);
        assertEquals(1, open.size());
        assertFalse(open.contains(PackageAccess.EXPORTED));
        assertTrue(open.contains(PackageAccess.OPEN));

        PackageAccess.Set both = PackageAccess.Set.of(PackageAccess.EXPORTED, PackageAccess.OPEN);
        assertSame(PackageAccess.Set.ofAll(), both);
        assertEquals(2, both.size());
        assertTrue(both.containsAll(PackageAccess.EXPORTED, PackageAccess.OPEN));
    }

    @Test
    public void mergedWithCombinesFlags() {
        PackageAccess.Set exported = PackageAccess.Set.of(PackageAccess.EXPORTED);
        PackageAccess.Set open = PackageAccess.Set.of(PackageAccess.OPEN);
        assertSame(PackageAccess.Set.ofAll(), exported.mergedWith(open));
        assertSame(PackageAccess.Set.ofAll(), open.mergedWith(exported));
        assertSame(exported, PackageAccess.Set.of().mergedWith(exported));
        assertSame(open, open.mergedWith(PackageAccess.Set.of()));
    }

    @Test
    public void withWithoutXor() {
        PackageAccess.Set base = PackageAccess.Set.of(PackageAccess.EXPORTED);
        assertSame(PackageAccess.Set.ofAll(), base.with(PackageAccess.OPEN));
        assertSame(PackageAccess.Set.of(), base.without(PackageAccess.EXPORTED));
        assertSame(PackageAccess.Set.of(PackageAccess.OPEN), base.xor(PackageAccess.EXPORTED).xor(PackageAccess.OPEN));
    }
}
