package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.smallrye.classfile.ClassFile;
import io.smallrye.classfile.attribute.ModuleAttribute;
import io.smallrye.classfile.attribute.ModuleMainClassAttribute;
import io.smallrye.classfile.extras.constant.ConstantUtils;
import io.smallrye.classfile.extras.constant.ModuleDesc;
import io.smallrye.classfile.extras.constant.PackageDesc;
import io.smallrye.classfile.extras.reflect.AccessFlag;
import io.smallrye.modules.Launcher;
import io.smallrye.modules.ModuleLoadException;

/**
 * Tests for {@link Launcher} and {@link Launcher.Configuration}.
 */
public final class LauncherTests {

    private static final ClassDesc CD_STRING_ARRAY = ClassDesc.of("java.lang.String").arrayType();
    private static final ClassDesc CD_CHAR_SEQ = ClassDesc.of("java.lang.CharSequence");
    private static final ClassDesc CD_SYSTEM = ClassDesc.of("java.lang.System");
    private static final MethodTypeDesc MTD_VOID = MethodTypeDesc.of(ConstantDescs.CD_void, new ClassDesc[0]);

    private static byte[] buildMainClass(String binaryName, String propKey) {
        return ClassFile.of().build(ClassDesc.of(binaryName), cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC);
            cb.withMethodBody("<init>", MTD_VOID, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(0);
                cob.invokespecial(ConstantDescs.CD_Object, "<init>", MTD_VOID);
                cob.return_();
            });
            cb.withMethodBody("main", MethodTypeDesc.of(ConstantDescs.CD_void, CD_STRING_ARRAY),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cob -> {
                        cob.ldc(propKey);
                        cob.ldc(",");
                        cob.aload(0);
                        cob.invokestatic(ConstantDescs.CD_String, "join",
                                MethodTypeDesc.of(ConstantDescs.CD_String, CD_CHAR_SEQ,
                                        CD_CHAR_SEQ.arrayType()));
                        cob.invokestatic(CD_SYSTEM, "setProperty",
                                MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        cob.pop();
                        cob.return_();
                    });
        });
    }

    private static byte[] buildNoMainClass(String binaryName) {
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

    private static byte[] buildModuleInfo(String moduleName, String mainClass, String exportedPkg) {
        return ClassFile.of().build(ConstantUtils.CD_module_info, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.MODULE);
            cb.with(ModuleAttribute.of(ModuleDesc.of(moduleName), mab -> {
                mab.requires(ModuleDesc.of("java.base"), Set.of(AccessFlag.MANDATED), null);
                mab.exports(PackageDesc.of(exportedPkg), List.of());
            }));
            if (mainClass != null) {
                cb.with(ModuleMainClassAttribute.of(ClassDesc.of(mainClass)));
            }
        });
    }

    private static void writeJar(Path jarPath, Manifest manifest, Object... entries) throws IOException {
        Files.createDirectories(jarPath.getParent());
        try (JarOutputStream jos = manifest != null
                ? new JarOutputStream(Files.newOutputStream(jarPath), manifest)
                : new JarOutputStream(Files.newOutputStream(jarPath))) {
            for (int i = 0; i < entries.length; i += 2) {
                jos.putNextEntry(new JarEntry((String) entries[i]));
                jos.write((byte[]) entries[i + 1]);
                jos.closeEntry();
            }
        }
    }

    @Test
    public void launchJarModeInvokesMainWithArgs(@TempDir Path dir) throws IOException {
        String propKey = "smallrye.modules.test.launcher.jar";
        System.clearProperty(propKey);
        Path jar = dir.resolve("app-1.0.jar");
        writeJar(jar, null,
                "module-info.class", buildModuleInfo("app.jar.mod", "app.Main", "app"),
                "app/Main.class", buildMainClass("app.Main", propKey));

        try {
            Launcher launcher = new Launcher(new Launcher.Configuration(
                    jar.toString(), Launcher.Mode.JAR, false, List.of(dir), List.of("one", "two"), Map.of()));
            launcher.run();
            assertEquals("one,two", System.getProperty(propKey));
        } finally {
            System.clearProperty(propKey);
        }
    }

    @Test
    public void launchModuleModeWithExplicitMainClass(@TempDir Path dir) throws IOException {
        String propKey = "smallrye.modules.test.launcher.module";
        System.clearProperty(propKey);
        Path jar = dir.resolve("app.mod/app.jar");
        writeJar(jar, null,
                "module-info.class", buildModuleInfo("app.mod", null, "app"),
                "app/CustomMain.class", buildMainClass("app.CustomMain", propKey));

        try {
            Launcher launcher = new Launcher(new Launcher.Configuration(
                    "app.mod/app.CustomMain", Launcher.Mode.MODULE, false, List.of(dir), List.of("x", "y"), Map.of()));
            launcher.run();
            assertEquals("x,y", System.getProperty(propKey));
        } finally {
            System.clearProperty(propKey);
        }
    }

    @Test
    public void infoOnlyAllowsMissingMainClassAndPrintsTree(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("info.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().putValue("Automatic-Module-Name", "info.mod");
        mf.getMainAttributes().putValue("Module-Version", "9.9");
        writeJar(jar, mf, "info/Dummy.class", buildNoMainClass("info.Dummy"));

        PrintStream oldOut = System.out;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(baos, true, StandardCharsets.UTF_8));
            new Launcher(new Launcher.Configuration(
                    jar.toString(), Launcher.Mode.JAR, true, List.of(dir), List.of(), Map.of()))
                    .run();
        } finally {
            System.setOut(oldOut);
        }
        String output = baos.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("info.mod@9.9"), "Expected module name and version in output: " + output);
    }

    @Test
    public void missingMainClassThrows(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("nomain.jar");
        writeJar(jar, null,
                "module-info.class", buildModuleInfo("nomain.mod", null, "nomain"),
                "nomain/Dummy.class", buildNoMainClass("nomain.Dummy"));

        Launcher launcher = new Launcher(new Launcher.Configuration(
                jar.toString(), Launcher.Mode.JAR, false, List.of(dir), List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, launcher::run);
    }

    @Test
    public void missingMainMethodThrows(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("badmain.jar");
        writeJar(jar, null,
                "module-info.class", buildModuleInfo("badmain.mod", "badmain.NoMain", "badmain"),
                "badmain/NoMain.class", buildNoMainClass("badmain.NoMain"));

        Launcher launcher = new Launcher(new Launcher.Configuration(
                jar.toString(), Launcher.Mode.JAR, false, List.of(dir), List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, launcher::run);
    }

    @Test
    public void missingModuleOrJarThrows(@TempDir Path dir) {
        Launcher missingMod = new Launcher(new Launcher.Configuration(
                "does.not.exist", Launcher.Mode.MODULE, false, List.of(dir), List.of(), Map.of()));
        assertThrows(ModuleLoadException.class, missingMod::run);

        Launcher missingJar = new Launcher(new Launcher.Configuration(
                dir.resolve("missing.jar").toString(), Launcher.Mode.JAR, false, List.of(dir), List.of(), Map.of()));
        assertThrows(ModuleLoadException.class, missingJar::run);
    }
}
