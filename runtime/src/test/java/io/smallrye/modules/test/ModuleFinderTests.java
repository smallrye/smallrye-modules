package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.smallrye.classfile.ClassFile;
import io.smallrye.classfile.attribute.ModuleAttribute;
import io.smallrye.classfile.extras.constant.ConstantUtils;
import io.smallrye.classfile.extras.constant.ModuleDesc;
import io.smallrye.classfile.extras.constant.PackageDesc;
import io.smallrye.classfile.extras.reflect.AccessFlag;
import io.smallrye.modules.DelegatingModuleLoader;
import io.smallrye.modules.FoundModule;
import io.smallrye.modules.LoadedModule;
import io.smallrye.modules.ModuleFinder;
import io.smallrye.modules.ModuleLoader;
import io.smallrye.modules.desc.ModuleDescriptor;

/**
 * Tests for {@link ModuleFinder}.
 */
public final class ModuleFinderTests {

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

    private static byte[] buildModuleInfo(String moduleName, String exportedPkg) {
        return ClassFile.of().build(ConstantUtils.CD_module_info, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.MODULE);
            cb.with(ModuleAttribute.of(ModuleDesc.of(moduleName), mab -> {
                mab.requires(ModuleDesc.of("java.base"), Set.of(AccessFlag.MANDATED), null);
                mab.exports(PackageDesc.of(exportedPkg), List.of());
            }));
        });
    }

    private static void writeJar(Path jarPath, Manifest manifest, String... entryNamesAndContents) throws IOException {
        Files.createDirectories(jarPath.getParent());
        try (JarOutputStream jos = manifest != null
                ? new JarOutputStream(Files.newOutputStream(jarPath), manifest)
                : new JarOutputStream(Files.newOutputStream(jarPath))) {
            for (int i = 0; i < entryNamesAndContents.length; i += 2) {
                jos.putNextEntry(new JarEntry(entryNamesAndContents[i]));
                jos.write(entryNamesAndContents[i + 1].getBytes(java.nio.charset.StandardCharsets.UTF_8));
                jos.closeEntry();
            }
        }
    }

    private static void writeBinaryJar(Path jarPath, Manifest manifest, Object... entries) throws IOException {
        Files.createDirectories(jarPath.getParent());
        Set<String> dirs = new HashSet<>();
        try (JarOutputStream jos = manifest != null
                ? new JarOutputStream(Files.newOutputStream(jarPath), manifest)
                : new JarOutputStream(Files.newOutputStream(jarPath))) {
            for (int i = 0; i < entries.length; i += 2) {
                String name = (String) entries[i];
                // Emit explicit directory entries for ArchiveJarFileResource#openDirectoryStream (smallrye-common-resource 2.22.1)
                int slash = 0;
                while ((slash = name.indexOf('/', slash)) != -1) {
                    String dir = name.substring(0, slash + 1);
                    if (dirs.add(dir)) {
                        jos.putNextEntry(new JarEntry(dir));
                        jos.closeEntry();
                    }
                    slash++;
                }
                jos.putNextEntry(new JarEntry(name));
                jos.write((byte[]) entries[i + 1]);
                jos.closeEntry();
            }
        }
    }

    @Test
    public void fromFileSystemWithModuleXml(@TempDir Path root) throws Exception {
        Path modDir = root.resolve("com.example.xmlmod");
        Files.createDirectories(modDir);
        Files.writeString(modDir.resolve("module.xml"), """
                <module xmlns="urn:jboss:module:3.0" name="com.example.xmlmod" version="1.0">
                    <packages>
                        <export package="com.example.xmlmod"/>
                    </packages>
                </module>""");
        writeBinaryJar(modDir.resolve("xmlmod.jar"), null,
                "com/example/xmlmod/Hello.class", buildClass("com.example.xmlmod.Hello"));

        try (ModuleFinder finder = ModuleFinder.fromFileSystem(List.of(root));
                ModuleLoader loader = new DelegatingModuleLoader("test", finder, ModuleLoader.BOOT)) {
            LoadedModule lm = loader.loadModule("com.example.xmlmod");
            assertNotNull(lm);
            assertEquals("com.example.xmlmod", lm.module().getName());
            assertNotNull(lm.classLoader().loadClass("com.example.xmlmod.Hello"));
        }
    }

    @Test
    public void fromFileSystemWithModuleInfoJar(@TempDir Path root) throws Exception {
        Path modDir = root.resolve("com.example.mi");
        writeBinaryJar(modDir.resolve("mi.jar"), null,
                "module-info.class", buildModuleInfo("com.example.mi", "com.example.mi"),
                "com/example/mi/Api.class", buildClass("com.example.mi.Api"));

        try (ModuleFinder finder = ModuleFinder.fromFileSystem(List.of(root));
                ModuleLoader loader = new DelegatingModuleLoader("test", finder, ModuleLoader.BOOT)) {
            LoadedModule lm = loader.loadModule("com.example.mi");
            assertNotNull(lm);
            assertTrue(lm.module().isExported("com.example.mi"));
            assertNotNull(lm.classLoader().loadClass("com.example.mi.Api"));
        }
    }

    @Test
    public void fromFileSystemWithAutomaticJarAndMultipleRoots(@TempDir Path dir) throws Exception {
        Path root1 = dir.resolve("root1");
        Path root2 = dir.resolve("root2");
        // Empty module directory in root1 (no jars) should fall through to root2
        Files.createDirectories(root1.resolve("com.example.auto"));

        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().putValue("Automatic-Module-Name", "com.example.auto");
        mf.getMainAttributes().putValue("Module-Version", "3.2.1");
        writeBinaryJar(root2.resolve("com.example.auto/auto.jar"), mf,
                "com/example/auto/Tool.class", buildClass("com.example.auto.Tool"));

        try (ModuleFinder finder = ModuleFinder.fromFileSystem(List.of(root1, root2));
                ModuleLoader loader = new DelegatingModuleLoader("test", finder, ModuleLoader.BOOT)) {
            LoadedModule lm = loader.loadModule("com.example.auto");
            assertNotNull(lm);
            assertEquals("3.2.1", lm.module().getDescriptor().rawVersion().orElse(null));
            assertNotNull(lm.classLoader().loadClass("com.example.auto.Tool"));
        }
    }

    @Test
    public void fromFileSystemRejectsPathTraversal(@TempDir Path dir) throws IOException {
        Path root = dir.resolve("repo");
        Path outside = dir.resolve("outside");
        Files.createDirectories(root);
        writeJar(outside.resolve("bad.jar"), null, "a.txt", "x");
        // Create valid module directory named "sub" inside outside, so "../outside" would resolve if unchecked
        Path sub = dir.resolve("outside_mod");
        writeJar(sub.resolve("bad.jar"), null, "a.txt", "x");

        try (ModuleFinder finder = ModuleFinder.fromFileSystem(List.of(root))) {
            assertNull(finder.findModule(""));
            assertNull(finder.findModule("."));
            assertNull(finder.findModule(".."));
            assertNull(finder.findModule("../outside_mod"));
            assertNull(finder.findModule("a/b"));
            assertNull(finder.findModule("a\\b"));
        }
    }

    @Test
    public void andThenChainingAndClosePropagation() {
        FoundModule fm1 = new FoundModule(List.of(), (n, l) -> ModuleDescriptor.builder().setName("m1").build());
        FoundModule fm2 = new FoundModule(List.of(), (n, l) -> ModuleDescriptor.builder().setName("m2").build());
        AtomicBoolean closed1 = new AtomicBoolean();
        AtomicBoolean closed2 = new AtomicBoolean();

        ModuleFinder f1 = new ModuleFinder() {
            public FoundModule findModule(String name) {
                return "m1".equals(name) ? fm1 : null;
            }

            public void close() {
                closed1.set(true);
            }
        };
        ModuleFinder f2 = new ModuleFinder() {
            public FoundModule findModule(String name) {
                return "m2".equals(name) ? fm2 : null;
            }

            public void close() {
                closed2.set(true);
            }
        };

        assertSame(f1, f1.andThen(ModuleFinder.EMPTY));
        assertSame(f1, ModuleFinder.EMPTY.andThen(f1));

        ModuleFinder combined = f1.andThen(f2);
        assertSame(fm1, combined.findModule("m1"));
        assertSame(fm2, combined.findModule("m2"));
        assertNull(combined.findModule("m3"));

        combined.close();
        assertTrue(closed1.get());
        assertTrue(closed2.get());
    }

    @Test
    @SuppressWarnings("resource")
    public void andThenClosePropagatesSuppressedExceptions() {
        RuntimeException err1 = new RuntimeException("close1");
        RuntimeException err2 = new RuntimeException("close2");
        ModuleFinder f1 = new ModuleFinder() {
            public FoundModule findModule(String name) {
                return null;
            }

            public void close() {
                throw err1;
            }
        };
        ModuleFinder f2 = new ModuleFinder() {
            public FoundModule findModule(String name) {
                return null;
            }

            public void close() {
                throw err2;
            }
        };

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> f1.andThen(f2).close());
        assertSame(err1, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(err2, thrown.getSuppressed()[0]);
    }
}
