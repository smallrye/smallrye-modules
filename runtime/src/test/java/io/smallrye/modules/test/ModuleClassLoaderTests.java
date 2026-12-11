package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.smallrye.classfile.Attributes;
import io.smallrye.classfile.ClassFile;
import io.smallrye.classfile.ClassModel;
import io.smallrye.classfile.CodeBuilder;
import io.smallrye.classfile.attribute.ModuleAttribute;
import io.smallrye.classfile.extras.reflect.AccessFlag;
import io.smallrye.common.resource.PathResourceLoader;
import io.smallrye.modules.DelegatingModuleLoader;
import io.smallrye.modules.FoundModule;
import io.smallrye.modules.LoadedModule;
import io.smallrye.modules.ModuleClassLoader;
import io.smallrye.modules.ModuleDescriptorLoader;
import io.smallrye.modules.ModuleLoader;
import io.smallrye.modules.ModuleNotFoundException;
import io.smallrye.modules.ResourceLoaderOpener;
import io.smallrye.modules.desc.Dependency;
import io.smallrye.modules.desc.ModuleDescriptor;
import io.smallrye.modules.desc.PackageAccess;
import io.smallrye.modules.desc.PackageInfo;

/**
 * Runtime tests for {@link ModuleClassLoader} behavior.
 */
public final class ModuleClassLoaderTests {

    private static final ClassDesc CD_CLASS = ClassDesc.of("java.lang.Class");
    private static final ClassDesc CD_CLASS_LOADER = ClassDesc.of("java.lang.ClassLoader");
    private static final ClassDesc CD_URL = ClassDesc.of("java.net.URL");
    private static final ClassDesc CD_STREAM = ClassDesc.of("java.util.stream.Stream");
    private static final ClassDesc CD_SERVICE_LOADER = ClassDesc.of("java.util.ServiceLoader");
    private static final ClassDesc CD_OPTIONAL = ClassDesc.of("java.util.Optional");
    private static final ClassDesc CD_RUNNABLE = ClassDesc.of("java.lang.Runnable");

    private static final MethodTypeDesc MTD_VOID = MethodTypeDesc.of(ConstantDescs.CD_void, new ClassDesc[0]);

    private static byte[] buildClass(String binaryName) {
        return ClassFile.of().build(ClassDesc.of(binaryName), cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC);
            cb.withMethodBody("<init>", MTD_VOID, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(ConstantDescs.CD_Object, "<init>", MTD_VOID);
                cob.return_();
            });
        });
    }

    private static byte[] buildCallerHelperClass(String binaryName) {
        return ClassFile.of().build(ClassDesc.of(binaryName), cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC);
            cb.withMethodBody("getResource",
                    MethodTypeDesc.of(CD_URL, CD_CLASS_LOADER, ConstantDescs.CD_String),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cob -> {
                        cob.aload(0);
                        cob.aload(1);
                        cob.invokevirtual(CD_CLASS_LOADER, "getResource",
                                MethodTypeDesc.of(CD_URL, ConstantDescs.CD_String));
                        cob.areturn();
                    });
            cb.withMethodBody("getResourcesStream",
                    MethodTypeDesc.of(CD_STREAM, CD_CLASS_LOADER, ConstantDescs.CD_String),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cob -> {
                        cob.aload(0);
                        cob.aload(1);
                        cob.invokevirtual(CD_CLASS_LOADER, "resources",
                                MethodTypeDesc.of(CD_STREAM, ConstantDescs.CD_String));
                        cob.areturn();
                    });
            cb.withMethodBody("findFirstService",
                    MethodTypeDesc.of(CD_OPTIONAL, CD_CLASS),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cob -> {
                        cob.aload(0);
                        cob.invokestatic(CD_SERVICE_LOADER, "load",
                                MethodTypeDesc.of(CD_SERVICE_LOADER, CD_CLASS));
                        cob.invokevirtual(CD_SERVICE_LOADER, "findFirst",
                                MethodTypeDesc.of(CD_OPTIONAL, new ClassDesc[0]));
                        cob.areturn();
                    });
        });
    }

    private static byte[] buildRunnableImpl(String binaryName) {
        return ClassFile.of().build(ClassDesc.of(binaryName), cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC);
            cb.withInterfaceSymbols(CD_RUNNABLE);
            cb.withMethodBody("<init>", MTD_VOID, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(ConstantDescs.CD_Object, "<init>", MTD_VOID);
                cob.return_();
            });
            cb.withMethodBody("run", MTD_VOID, ClassFile.ACC_PUBLIC, CodeBuilder::return_);
        });
    }

    private static void writeClass(Path root, String binaryName, byte[] bytes) throws IOException {
        Path file = root.resolve(binaryName.replace('.', '/') + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private static void writeResource(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    @Test
    public void exportedVsOpenClassAndResourceAccess(@TempDir Path dir) throws Exception {
        Path providerDir = dir.resolve("provider");
        Path consumerDir = dir.resolve("consumer");
        writeClass(providerDir, "pkg.exp.ExpClass", buildClass("pkg.exp.ExpClass"));
        writeClass(providerDir, "pkg.open.OpenClass", buildClass("pkg.open.OpenClass"));
        writeClass(providerDir, "pkg.both.BothClass", buildClass("pkg.both.BothClass"));
        writeClass(providerDir, "pkg.priv.PrivClass", buildClass("pkg.priv.PrivClass"));
        writeClass(providerDir, "pkg.exp.CallerHelper", buildCallerHelperClass("pkg.exp.CallerHelper"));
        writeResource(providerDir, "pkg/exp/exp.txt", "exp");
        writeResource(providerDir, "pkg/open/open.txt", "open");
        writeResource(providerDir, "pkg/both/both.txt", "both");
        writeResource(providerDir, "pkg/priv/priv.txt", "priv");
        writeResource(providerDir, "META-INF/info.txt", "meta");

        writeClass(consumerDir, "cons.Caller", buildCallerHelperClass("cons.Caller"));

        ModuleDescriptor providerDesc = ModuleDescriptor.builder()
                .setName("provider")
                .addPackage("pkg.exp", PackageInfo.EXPORTED)
                .addPackage("pkg.open", PackageInfo.OPEN)
                .addPackage("pkg.both", PackageInfo.EXPORTED_AND_OPEN)
                .addPackage("pkg.priv", PackageInfo.PRIVATE)
                .build();
        ModuleDescriptor consumerDesc = ModuleDescriptor.builder()
                .setName("consumer")
                .addDependency(Dependency.builder("provider")
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .build())
                .addPackage("cons", PackageInfo.EXPORTED)
                .build();

        try (ModuleLoader loader = new DelegatingModuleLoader("test", name -> switch (name) {
            case "provider" -> new FoundModule(
                    List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(providerDir))),
                    (mn, loaders) -> providerDesc);
            case "consumer" -> new FoundModule(
                    List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(consumerDir))),
                    (mn, loaders) -> consumerDesc);
            default -> null;
        }, ModuleLoader.BOOT)) {
            LoadedModule provider = loader.loadModule("provider");
            LoadedModule consumer = loader.loadModule("consumer");
            Module provMod = provider.module();
            Module consMod = consumer.module();

            // JPMS descriptor exports vs runtime isExported / isOpen flags
            // Note: in JDK, Module.isExported(pn, other) returns true for open packages too,
            // while getDescriptor().exports() and cross-module class loading distinguish them.
            Set<String> exportedNames = provMod.getDescriptor().exports().stream()
                    .map(java.lang.module.ModuleDescriptor.Exports::source)
                    .collect(java.util.stream.Collectors.toSet());
            assertEquals(Set.of("pkg.exp", "pkg.both"), exportedNames);
            assertTrue(provMod.isExported("pkg.exp", consMod));
            assertFalse(provMod.isOpen("pkg.exp", consMod));
            assertTrue(provMod.isOpen("pkg.open", consMod));
            assertTrue(provMod.isExported("pkg.both", consMod));
            assertTrue(provMod.isOpen("pkg.both", consMod));
            assertFalse(provMod.isExported("pkg.priv", consMod));
            assertFalse(provMod.isOpen("pkg.priv", consMod));

            // Cross-module class loading respects EXPORTED (not OPEN)
            assertNotNull(consumer.classLoader().loadClass("pkg.exp.ExpClass"));
            assertNotNull(consumer.classLoader().loadClass("pkg.both.BothClass"));
            assertThrows(ClassNotFoundException.class, () -> consumer.classLoader().loadClass("pkg.open.OpenClass"));
            assertThrows(ClassNotFoundException.class, () -> consumer.classLoader().loadClass("pkg.priv.PrivClass"));

            // Cross-module non-.class resources respect OPEN (not EXPORTED)
            Class<?> consCaller = consumer.classLoader().loadClass("cons.Caller");
            var getRes = consCaller.getMethod("getResource", ClassLoader.class, String.class);
            var getResStream = consCaller.getMethod("getResourcesStream", ClassLoader.class, String.class);

            assertNull(getRes.invoke(null, provider.classLoader(), "pkg/exp/exp.txt"));
            assertEquals(0L, ((Stream<?>) getResStream.invoke(null, provider.classLoader(), "pkg/exp/exp.txt")).count());
            assertNotNull(getRes.invoke(null, provider.classLoader(), "pkg/open/open.txt"));
            assertEquals(1L, ((Stream<?>) getResStream.invoke(null, provider.classLoader(), "pkg/open/open.txt")).count());
            assertNotNull(getRes.invoke(null, provider.classLoader(), "pkg/both/both.txt"));
            assertNull(getRes.invoke(null, provider.classLoader(), "pkg/priv/priv.txt"));
            // Non-package directory (META-INF) is accessible
            assertNotNull(getRes.invoke(null, provider.classLoader(), "META-INF/info.txt"));

            // Same-module caller can always access its own private & exported resources
            Class<?> provCaller = provider.classLoader().loadClass("pkg.exp.CallerHelper");
            var provGetRes = provCaller.getMethod("getResource", ClassLoader.class, String.class);
            assertNotNull(provGetRes.invoke(null, provider.classLoader(), "pkg/priv/priv.txt"));
            assertNotNull(provGetRes.invoke(null, provider.classLoader(), "pkg/exp/exp.txt"));
        }
    }

    @Test
    public void openModuleAllowsOpenAndDistinguishesExports(@TempDir Path dir) throws Exception {
        writeClass(dir, "pkg.exp.Exp", buildClass("pkg.exp.Exp"));
        writeClass(dir, "pkg.priv.Priv", buildClass("pkg.priv.Priv"));

        ModuleDescriptor desc = ModuleDescriptor.builder()
                .setName("open.mod")
                .addModifier(ModuleDescriptor.Modifier.OPEN)
                .addPackage("pkg.exp", PackageInfo.EXPORTED)
                .addPackage("pkg.priv", PackageInfo.OPEN) // ensure OPEN flag on open module does not fail linkDefined
                .build();

        try (ModuleLoader loader = new DelegatingModuleLoader("test",
                name -> name.equals("open.mod")
                        ? new FoundModule(List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(dir))),
                                (mn, loaders) -> desc)
                        : null,
                ModuleLoader.BOOT)) {
            LoadedModule lm = loader.loadModule("open.mod");
            Module m = lm.module();
            assertTrue(m.isOpen("pkg.exp"));
            assertTrue(m.isOpen("pkg.priv"));
            Set<String> openModExports = m.getDescriptor().exports().stream()
                    .map(java.lang.module.ModuleDescriptor.Exports::source)
                    .collect(java.util.stream.Collectors.toSet());
            assertEquals(Set.of("pkg.exp"), openModExports);

            try (InputStream is = lm.classLoader().getResourceAsStream("module-info.class")) {
                assertNotNull(is);
                ClassModel cm = ClassFile.of().parse(is.readAllBytes());
                ModuleAttribute ma = cm.findAttribute(Attributes.module()).orElseThrow();
                assertTrue(ma.moduleFlags().contains(AccessFlag.OPEN));
                assertTrue(ma.opens().isEmpty());
                assertEquals(1, ma.exports().size());
            }
        }
    }

    @Test
    public void deferredDirectedExportsAndOpensAcrossLoaders(@TempDir Path dir) throws Exception {
        Path srcDir = dir.resolve("src");
        Path friendDir = dir.resolve("friend");
        Path strangerDir = dir.resolve("stranger");
        writeClass(srcDir, "pkg.qexp.QExp", buildClass("pkg.qexp.QExp"));
        writeClass(srcDir, "pkg.qopen.QOpen", buildClass("pkg.qopen.QOpen"));
        writeResource(srcDir, "pkg/qopen/secret.txt", "secret");
        writeClass(friendDir, "friend.Caller", buildCallerHelperClass("friend.Caller"));
        writeClass(strangerDir, "stranger.Caller", buildCallerHelperClass("stranger.Caller"));

        AtomicInteger unloadedFriendLookups = new AtomicInteger();

        ModuleDescriptor srcDesc = ModuleDescriptor.builder()
                .setName("src")
                .addPackage("pkg.qexp", PackageInfo.of(PackageAccess.Set.of(), Set.of("friend", "unloaded.friend"), Set.of()))
                .addPackage("pkg.qopen", PackageInfo.of(PackageAccess.Set.of(), Set.of(), Set.of("friend")))
                .build();
        ModuleDescriptor friendDesc = ModuleDescriptor.builder()
                .setName("friend")
                .addDependency(Dependency.builder("src")
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .build())
                .addPackage("friend", PackageInfo.EXPORTED)
                .build();
        ModuleDescriptor strangerDesc = ModuleDescriptor.builder()
                .setName("stranger")
                .addDependency(Dependency.builder("src")
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .build())
                .addPackage("stranger", PackageInfo.EXPORTED)
                .build();

        try (ModuleLoader parent = new DelegatingModuleLoader("parent", name -> switch (name) {
            case "src" -> new FoundModule(List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(srcDir))),
                    (mn, loaders) -> srcDesc);
            case "unloaded.friend" -> {
                unloadedFriendLookups.incrementAndGet();
                yield null;
            }
            default -> null;
        }, ModuleLoader.BOOT);
                ModuleLoader child = new DelegatingModuleLoader("child", name -> switch (name) {
                    case "friend" -> new FoundModule(
                            List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(friendDir))),
                            (mn, loaders) -> friendDesc);
                    case "stranger" -> new FoundModule(
                            List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(strangerDir))),
                            (mn, loaders) -> strangerDesc);
                    default -> null;
                }, parent)) {

            // Load and link src BEFORE friend/stranger exist
            LoadedModule src = parent.loadModule("src");
            assertNotNull(src.module());
            assertEquals(0, unloadedFriendLookups.get(), "unloaded friend must not be eagerly loaded");

            LoadedModule friend = child.loadModule("friend");
            LoadedModule stranger = child.loadModule("stranger");

            Class<?> friendCaller = friend.classLoader().loadClass("friend.Caller");
            Class<?> strangerCaller = stranger.classLoader().loadClass("stranger.Caller");

            // Friend in child loader received qualified export and open
            assertTrue(src.module().isExported("pkg.qexp", friend.module()));
            assertTrue(src.module().isOpen("pkg.qopen", friend.module()));
            assertNotNull(friend.classLoader().loadClass("pkg.qexp.QExp"));
            var friendGetRes = friendCaller.getMethod("getResource", ClassLoader.class, String.class);
            assertNotNull(friendGetRes.invoke(null, src.classLoader(), "pkg/qopen/secret.txt"));

            // Stranger did not receive qualified export or open
            assertFalse(src.module().isExported("pkg.qexp", stranger.module()));
            assertFalse(src.module().isOpen("pkg.qopen", stranger.module()));
            assertThrows(ClassNotFoundException.class, () -> stranger.classLoader().loadClass("pkg.qexp.QExp"));
            var strangerGetRes = strangerCaller.getMethod("getResource", ClassLoader.class, String.class);
            assertNull(strangerGetRes.invoke(null, src.classLoader(), "pkg/qopen/secret.txt"));
        }
    }

    @Test
    public void dependencyAddOpensDoesNotExportAndAddExportsDoesNotOpen(@TempDir Path dir) throws Exception {
        Path provDir = dir.resolve("prov");
        Path consDir = dir.resolve("cons");
        writeClass(provDir, "pkg.onlyopen.A", buildClass("pkg.onlyopen.A"));
        writeClass(provDir, "pkg.onlyexp.B", buildClass("pkg.onlyexp.B"));
        writeResource(provDir, "pkg/onlyopen/a.txt", "a");
        writeResource(provDir, "pkg/onlyexp/b.txt", "b");
        writeClass(consDir, "cons.Caller", buildCallerHelperClass("cons.Caller"));

        ModuleDescriptor provDesc = ModuleDescriptor.builder()
                .setName("prov")
                .addPackage("pkg.onlyopen", PackageInfo.PRIVATE)
                .addPackage("pkg.onlyexp", PackageInfo.PRIVATE)
                .build();
        ModuleDescriptor consDesc = ModuleDescriptor.builder()
                .setName("cons")
                .addDependency(Dependency.builder("prov")
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .addPackageAccess("pkg.onlyopen", PackageAccess.OPEN)
                        .addPackageAccess("pkg.onlyexp", PackageAccess.EXPORTED)
                        .build())
                .addPackage("cons", PackageInfo.EXPORTED)
                .build();

        try (ModuleLoader loader = new DelegatingModuleLoader("test", name -> switch (name) {
            case "prov" -> new FoundModule(List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(provDir))),
                    (mn, loaders) -> provDesc);
            case "cons" -> new FoundModule(List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(consDir))),
                    (mn, loaders) -> consDesc);
            default -> null;
        }, ModuleLoader.BOOT)) {
            LoadedModule prov = loader.loadModule("prov");
            LoadedModule cons = loader.loadModule("cons");
            Class<?> caller = cons.classLoader().loadClass("cons.Caller");
            var getRes = caller.getMethod("getResource", ClassLoader.class, String.class);

            assertTrue(prov.module().isOpen("pkg.onlyopen", cons.module()));
            assertThrows(ClassNotFoundException.class, () -> cons.classLoader().loadClass("pkg.onlyopen.A"));
            assertNotNull(getRes.invoke(null, prov.classLoader(), "pkg/onlyopen/a.txt"));

            assertTrue(prov.module().isExported("pkg.onlyexp", cons.module()));
            assertFalse(prov.module().isOpen("pkg.onlyexp", cons.module()));
            assertNotNull(cons.classLoader().loadClass("pkg.onlyexp.B"));
            assertNull(getRes.invoke(null, prov.classLoader(), "pkg/onlyexp/b.txt"));
        }
    }

    @Test
    public void optionalAndMissingDependencies() throws IOException {
        ModuleDescriptor optionalOk = ModuleDescriptor.builder()
                .setName("opt.ok")
                .addDependency(Dependency.builder("missing.opt")
                        .addModifier(Dependency.Modifier.OPTIONAL)
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .build())
                .build();
        ModuleDescriptor requiredMissing = ModuleDescriptor.builder()
                .setName("req.missing")
                .addDependency(Dependency.builder("missing.req")
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .build())
                .build();

        try (ModuleLoader loader = new DelegatingModuleLoader("test", name -> switch (name) {
            case "opt.ok" -> new FoundModule(List.of(), (mn, loaders) -> optionalOk);
            case "req.missing" -> new FoundModule(List.of(), (mn, loaders) -> requiredMissing);
            default -> null;
        }, ModuleLoader.BOOT)) {
            assertNotNull(loader.loadModule("opt.ok").module());
            LoadedModule req = loader.loadModule("req.missing");
            assertThrows(ModuleNotFoundException.class, req::module);
        }
    }

    @Test
    public void automaticModuleServicesAndUnnamedVirtualServices(@TempDir Path dir) throws Exception {
        Path autoDir = dir.resolve("auto");
        Path consDir = dir.resolve("cons");
        writeClass(autoDir, "auto.impl.MyRunnable", buildRunnableImpl("auto.impl.MyRunnable"));
        writeResource(autoDir, "META-INF/services/java.lang.Runnable", "auto.impl.MyRunnable\n");
        writeClass(consDir, "cons.Caller", buildCallerHelperClass("cons.Caller"));

        ModuleDescriptor consDesc = ModuleDescriptor.builder()
                .setName("cons")
                .addDependency(Dependency.builder("auto.svc")
                        .addModifier(Dependency.Modifier.LINKED)
                        .addModifier(Dependency.Modifier.READ)
                        .addModifier(Dependency.Modifier.SERVICES)
                        .build())
                .addUses("java.lang.Runnable")
                .addPackage("cons", PackageInfo.EXPORTED)
                .build();

        ModuleDescriptor unnamedDesc = ModuleDescriptor.builder()
                .setName("unnamed.svc")
                .addModifier(ModuleDescriptor.Modifier.UNNAMED)
                .addProvides("java.lang.Runnable", "auto.impl.MyRunnable")
                .addPackage("auto.impl", PackageInfo.EXPORTED)
                .build();

        try (ModuleLoader loader = new DelegatingModuleLoader("test", name -> switch (name) {
            case "auto.svc" -> new FoundModule(
                    List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(autoDir))),
                    ModuleDescriptorLoader.basic());
            case "cons" -> new FoundModule(
                    List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(consDir))),
                    (mn, loaders) -> consDesc);
            case "unnamed.svc" -> new FoundModule(
                    List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(autoDir))),
                    (mn, loaders) -> unnamedDesc);
            default -> null;
        }, ModuleLoader.BOOT)) {
            LoadedModule autoMod = loader.loadModule("auto.svc");
            LoadedModule consMod = loader.loadModule("cons");
            LoadedModule unnamedMod = loader.loadModule("unnamed.svc");

            // Automatic module exports & opens all packages, hides physical META-INF/services/
            assertTrue(autoMod.module().isExported("auto.impl"));
            assertTrue(autoMod.module().isOpen("auto.impl"));
            assertNull(autoMod.classLoader().getResource("META-INF/services/java.lang.Runnable"));

            // Consumer discovers automatic module's service provider via ServiceLoader
            Class<?> caller = consMod.classLoader().loadClass("cons.Caller");
            var findFirst = caller.getMethod("findFirstService", Class.class);
            ClassLoader oldCl = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(consMod.classLoader());
            Optional<?> found;
            try {
                found = (Optional<?>) findFirst.invoke(null, Runnable.class);
            } finally {
                Thread.currentThread().setContextClassLoader(oldCl);
            }
            assertTrue(found.isPresent());
            assertEquals("auto.impl.MyRunnable", found.get().getClass().getName());

            // Unnamed module returns null for module-info.class and serves virtual META-INF/services/
            assertFalse(unnamedMod.module().isNamed());
            assertNull(unnamedMod.classLoader().getResource("module-info.class"));
            List<URL> urls = Collections.list(unnamedMod.classLoader().getResources("META-INF/services/java.lang.Runnable"));
            assertEquals(1, urls.size());
            try (InputStream is = urls.get(0).openStream()) {
                assertEquals("auto.impl.MyRunnable\n", new String(is.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    public void arrayDescriptorsAndDefinedPackages(@TempDir Path dir) throws Exception {
        writeClass(dir, "a.pkg.A", buildClass("a.pkg.A"));
        ModuleDescriptor desc = ModuleDescriptor.builder()
                .setName("misc.mod")
                .addPackage("z.pkg", PackageInfo.EXPORTED)
                .addPackage("a.pkg", PackageInfo.EXPORTED)
                .addPackage("m.pkg", PackageInfo.PRIVATE)
                .build();
        try (ModuleLoader loader = new DelegatingModuleLoader("test",
                name -> name.equals("misc.mod")
                        ? new FoundModule(List.of(ResourceLoaderOpener.forLoader(new PathResourceLoader(dir))),
                                (mn, loaders) -> desc)
                        : null,
                ModuleLoader.BOOT)) {
            ClassLoader cl = loader.loadModule("misc.mod").classLoader();
            assertEquals(String[].class, cl.loadClass("[Ljava.lang.String;"));
            assertEquals(int[][].class, cl.loadClass("[[I"));
            assertThrows(ClassNotFoundException.class, () -> cl.loadClass("[L"));
            assertThrows(ClassNotFoundException.class, () -> cl.loadClass("[X"));

            assertNotNull(cl.loadClass("a.pkg.A"));
            assertNotNull(cl.getDefinedPackage("a.pkg"));
            assertEquals("misc.mod", loader.loadModule("misc.mod").module().getName());
        }
    }
}
