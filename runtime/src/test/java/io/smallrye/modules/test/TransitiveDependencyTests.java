package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.constant.ClassDesc;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.smallrye.classfile.ClassFile;
import io.smallrye.classfile.extras.reflect.AccessFlag;
import io.smallrye.common.resource.MemoryResource;
import io.smallrye.common.resource.ResourceLoader;
import io.smallrye.modules.DelegatingModuleLoader;
import io.smallrye.modules.FoundModule;
import io.smallrye.modules.LoadedModule;
import io.smallrye.modules.ModuleLoader;
import io.smallrye.modules.ResourceLoaderOpener;
import io.smallrye.modules.desc.Dependency;
import io.smallrye.modules.desc.ModuleDescriptor;
import io.smallrye.modules.desc.PackageInfo;

/**
 * Tests for the implied readability of transitive dependencies.
 */
public final class TransitiveDependencyTests {

    private static final ClassDesc C_API = ClassDesc.of("test.c.CApi");
    private static final ClassDesc A_IMPL = ClassDesc.of("test.a.AImpl");

    /**
     * {@code test.a} requires {@code test.b}, which requires transitive {@code test.c}.
     * {@code test.c} has no dependencies.
     * A class of {@code test.a} which implements an interface of {@code test.c} must link.
     */
    @Test
    public void transitiveDependencyIsRead() throws ClassNotFoundException {
        ModuleLoader ml = loader(Map.of(
                "test.a", moduleA(dependency("test.b", Dependency.Modifier.LINKED, Dependency.Modifier.READ)),
                "test.b", emptyModule("test.b", dependency("test.c", Dependency.Modifier.LINKED,
                        Dependency.Modifier.READ, Dependency.Modifier.TRANSITIVE)),
                "test.c", moduleC()));
        assertImplLinks(ml);
    }

    /**
     * {@code test.a} has a dependency on {@code test.b} which is not read and not linked,
     * and then a dependency on {@code test.d} which is read and linked.
     * Both {@code test.b} and {@code test.d} require transitive {@code test.c}.
     * The first path must not hide {@code test.c} from the second path.
     */
    @Test
    public void transitiveDependencyIsReadAfterNonReadPath() throws ClassNotFoundException {
        ModuleLoader ml = loader(Map.of(
                "test.a", moduleA(dependency("test.b", Dependency.Modifier.SERVICES),
                        dependency("test.d", Dependency.Modifier.LINKED, Dependency.Modifier.READ)),
                "test.b", emptyModule("test.b", dependency("test.c", Dependency.Modifier.LINKED,
                        Dependency.Modifier.READ, Dependency.Modifier.TRANSITIVE)),
                "test.d", emptyModule("test.d", dependency("test.c", Dependency.Modifier.LINKED,
                        Dependency.Modifier.READ, Dependency.Modifier.TRANSITIVE)),
                "test.c", moduleC()));
        assertImplLinks(ml);
    }

    private static void assertImplLinks(final ModuleLoader ml) throws ClassNotFoundException {
        LoadedModule a = ml.loadModule("test.a");
        LoadedModule c = ml.loadModule("test.c");
        assertNotNull(a);
        assertNotNull(c);
        Class<?> implClass = a.classLoader().loadClass("test.a.AImpl");
        assertSame(c.module(), implClass.getInterfaces()[0].getModule());
        assertTrue(a.module().canRead(c.module()));
    }

    private static ModuleLoader loader(final Map<String, FoundModule> modules) {
        return new DelegatingModuleLoader("transitive-test", modules::get, ModuleLoader.BOOT);
    }

    private static Dependency dependency(final String name, final Dependency.Modifier... modifiers) {
        Dependency.Builder builder = Dependency.builder(name);
        for (Dependency.Modifier modifier : modifiers) {
            builder.addModifier(modifier);
        }
        return builder.build();
    }

    private static FoundModule moduleA(final Dependency... dependencies) {
        byte[] bytes = ClassFile.of().build(A_IMPL, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC, AccessFlag.FINAL, AccessFlag.SUPER);
            cb.withInterfaceSymbols(C_API);
        });
        return module("test.a", "test.a", "test/a/AImpl.class", bytes, dependencies);
    }

    private static FoundModule moduleC() {
        byte[] bytes = ClassFile.of().build(C_API, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC, AccessFlag.INTERFACE, AccessFlag.ABSTRACT);
        });
        return module("test.c", "test.c", "test/c/CApi.class", bytes);
    }

    private static FoundModule emptyModule(final String name, final Dependency... dependencies) {
        ModuleDescriptor descriptor = ModuleDescriptor.builder()
                .setName(name)
                .addDependencies(List.of(dependencies))
                .build();
        return new FoundModule(List.of(), (moduleName, loaders) -> descriptor);
    }

    private static FoundModule module(final String name, final String pkg, final String path, final byte[] bytes,
            final Dependency... dependencies) {
        ModuleDescriptor descriptor = ModuleDescriptor.builder()
                .setName(name)
                .addDependencies(List.of(dependencies))
                .addPackage(pkg, PackageInfo.EXPORTED)
                .build();
        ResourceLoader resourceLoader = n -> n.equals(path) ? new MemoryResource(path, bytes) : null;
        return new FoundModule(List.of(ResourceLoaderOpener.forLoader(resourceLoader)),
                (moduleName, loaders) -> descriptor);
    }
}
