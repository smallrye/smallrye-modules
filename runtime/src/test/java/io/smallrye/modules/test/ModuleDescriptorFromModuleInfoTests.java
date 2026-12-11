package io.smallrye.modules.test;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.constant.ClassDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.smallrye.classfile.Annotation;
import io.smallrye.classfile.AnnotationElement;
import io.smallrye.classfile.AnnotationValue;
import io.smallrye.classfile.ClassFile;
import io.smallrye.classfile.attribute.ModuleAttribute;
import io.smallrye.classfile.attribute.ModuleMainClassAttribute;
import io.smallrye.classfile.attribute.ModulePackagesAttribute;
import io.smallrye.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import io.smallrye.classfile.extras.constant.ConstantUtils;
import io.smallrye.classfile.extras.constant.ModuleDesc;
import io.smallrye.classfile.extras.constant.PackageDesc;
import io.smallrye.classfile.extras.reflect.AccessFlag;
import io.smallrye.common.resource.MemoryResource;
import io.smallrye.common.resource.PathResourceLoader;
import io.smallrye.modules.desc.Dependency;
import io.smallrye.modules.desc.ModuleDescriptor;
import io.smallrye.modules.desc.PackageAccess;
import io.smallrye.modules.desc.PackageInfo;

/**
 * Tests for {@link ModuleDescriptor#fromModuleInfo}.
 */
public final class ModuleDescriptorFromModuleInfoTests {

    private static final ClassDesc CD_ADD_EXPORTS = ClassDesc.of("io.smallrye.common.annotation.AddExports");
    private static final ClassDesc CD_ADD_EXPORTS_LIST = ClassDesc.of("io.smallrye.common.annotation.AddExports$List");
    private static final ClassDesc CD_ADD_OPENS = ClassDesc.of("io.smallrye.common.annotation.AddOpens");
    private static final ClassDesc CD_ADD_OPENS_LIST = ClassDesc.of("io.smallrye.common.annotation.AddOpens$List");
    private static final ClassDesc CD_NATIVE_ACCESS = ClassDesc.of("io.smallrye.common.annotation.NativeAccess");

    private static byte[] buildEmptyClass(String binaryName) {
        return ClassFile.of().build(ClassDesc.of(binaryName), cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.PUBLIC);
        });
    }

    @Test
    public void fullModuleInfoAttributes() throws IOException {
        byte[] bytes = ClassFile.of().build(ConstantUtils.CD_module_info, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.MODULE);
            cb.with(ModuleAttribute.of(ModuleDesc.of("com.example.app"), mab -> {
                mab.moduleVersion("2.1.0");
                mab.requires(ModuleDesc.of("java.base"), Set.of(AccessFlag.MANDATED, AccessFlag.SYNTHETIC), null);
                mab.requires(ModuleDesc.of("dep.transitive"), Set.of(AccessFlag.TRANSITIVE), null);
                mab.requires(ModuleDesc.of("dep.optional"), Set.of(AccessFlag.STATIC_PHASE), null);
                mab.exports(PackageDesc.of("com.example.api"), List.of());
                mab.exports(PackageDesc.of("com.example.friend"), List.of(), ModuleDesc.of("friend.mod"));
                mab.opens(PackageDesc.of("com.example.openonly"), List.of());
                mab.opens(PackageDesc.of("com.example.both"), List.of());
                mab.exports(PackageDesc.of("com.example.both"), List.of());
                mab.opens(PackageDesc.of("com.example.mixed"), List.of(), ModuleDesc.of("open.friend"));
                mab.exports(PackageDesc.of("com.example.mixed"), List.of());
                mab.opens(PackageDesc.of("com.example.mixed2"), List.of());
                mab.exports(PackageDesc.of("com.example.mixed2"), List.of(), ModuleDesc.of("exp.friend"));
                mab.uses(ClassDesc.of("com.example.api.Spi"));
                mab.provides(ClassDesc.of("com.example.api.Spi"), ClassDesc.of("com.example.impl.SpiImpl"));
            }));
            cb.with(ModuleMainClassAttribute.of(ClassDesc.of("com.example.api.Main")));
            cb.with(ModulePackagesAttribute.of(
                    Stream.of("com.example.api", "com.example.friend", "com.example.openonly",
                            "com.example.both", "com.example.mixed", "com.example.mixed2", "com.example.impl")
                            .map(p -> cb.constantPool().packageEntry(PackageDesc.of(p)))
                            .toList()));
        });

        ModuleDescriptor desc = ModuleDescriptor.fromModuleInfo(new MemoryResource("module-info.class", bytes), List.of());
        assertEquals("com.example.app", desc.name());
        assertEquals(Optional.of("2.1.0"), desc.version());
        assertEquals(Optional.of("com.example.api.Main"), desc.mainClass());
        assertTrue(desc.modifiers().isEmpty());

        Dependency jb = desc.dependencies().stream().filter(d -> d.moduleName().equals("java.base")).findFirst().orElseThrow();
        assertTrue(jb.isMandated());
        assertTrue(jb.isSynthetic());
        assertTrue(jb.isRead());
        assertTrue(jb.isLinked());
        assertTrue(jb.isServices());

        Dependency dt = desc.dependencies().stream().filter(d -> d.moduleName().equals("dep.transitive")).findFirst()
                .orElseThrow();
        assertTrue(dt.isTransitive());
        assertFalse(dt.isOptional());

        Dependency opt = desc.dependencies().stream().filter(d -> d.moduleName().equals("dep.optional")).findFirst()
                .orElseThrow();
        assertTrue(opt.isOptional());

        assertEquals(PackageInfo.EXPORTED, desc.packages().get("com.example.api"));
        assertEquals(PackageInfo.of(PackageAccess.Set.of(), Set.of("friend.mod"), Set.of()),
                desc.packages().get("com.example.friend"));
        assertEquals(PackageInfo.OPEN, desc.packages().get("com.example.openonly"));
        assertEquals(PackageInfo.EXPORTED_AND_OPEN, desc.packages().get("com.example.both"));
        assertEquals(PackageInfo.of(PackageAccess.Set.of(PackageAccess.EXPORTED), Set.of(), Set.of("open.friend")),
                desc.packages().get("com.example.mixed"));
        assertEquals(PackageInfo.of(PackageAccess.Set.of(PackageAccess.OPEN), Set.of("exp.friend"), Set.of()),
                desc.packages().get("com.example.mixed2"));
        assertEquals(PackageInfo.PRIVATE, desc.packages().get("com.example.impl"));

        assertEquals(Set.of("com.example.api.Spi"), desc.uses());
        assertEquals(List.of("com.example.impl.SpiImpl"), desc.provides().get("com.example.api.Spi"));
    }

    @Test
    public void openModuleFlagAndExportsDistinguished() throws IOException {
        byte[] bytes = ClassFile.of().build(ConstantUtils.CD_module_info, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.MODULE);
            cb.with(ModuleAttribute.of(ModuleDesc.of("com.example.openmod"), mab -> {
                mab.moduleFlags(AccessFlag.OPEN);
                mab.requires(ModuleDesc.of("java.base"), Set.of(AccessFlag.MANDATED), null);
                mab.exports(PackageDesc.of("com.example.api"), List.of());
            }));
            cb.with(ModulePackagesAttribute.of(
                    cb.constantPool().packageEntry(PackageDesc.of("com.example.api")),
                    cb.constantPool().packageEntry(PackageDesc.of("com.example.internal"))));
        });

        ModuleDescriptor desc = ModuleDescriptor.fromModuleInfo(new MemoryResource("module-info.class", bytes), List.of());
        assertTrue(desc.modifiers().contains(ModuleDescriptor.Modifier.OPEN));
        assertEquals(PackageInfo.EXPORTED, desc.packages().get("com.example.api"));
        assertEquals(PackageInfo.PRIVATE, desc.packages().get("com.example.internal"));
    }

    @Test
    public void annotationsAndExtraAccessesMerged() throws IOException {
        Annotation addExpSingle = Annotation.of(CD_ADD_EXPORTS,
                AnnotationElement.ofString("module", "java.base"),
                AnnotationElement.ofArray("packages", AnnotationValue.ofString("sun.misc")));
        Annotation addOpenList = Annotation.of(CD_ADD_OPENS_LIST,
                AnnotationElement.ofArray("value",
                        AnnotationValue.ofAnnotation(Annotation.of(CD_ADD_OPENS,
                                AnnotationElement.ofString("module", "java.base"),
                                AnnotationElement.ofArray("packages",
                                        AnnotationValue.ofString("sun.misc"),
                                        AnnotationValue.ofString("java.lang")))),
                        AnnotationValue.ofAnnotation(Annotation.of(CD_ADD_OPENS,
                                AnnotationElement.ofString("module", "ALL-UNNAMED"),
                                AnnotationElement.ofArray("packages", AnnotationValue.ofString("ignored.pkg"))))));
        Annotation addExpList = Annotation.of(CD_ADD_EXPORTS_LIST,
                AnnotationElement.ofArray("value",
                        AnnotationValue.ofAnnotation(Annotation.of(CD_ADD_EXPORTS,
                                AnnotationElement.ofString("module", "dep.a"),
                                AnnotationElement.ofArray("packages", AnnotationValue.ofString("dep.a.internal"))))));
        Annotation nativeAccess = Annotation.of(CD_NATIVE_ACCESS);

        byte[] bytes = ClassFile.of().build(ConstantUtils.CD_module_info, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.MODULE);
            cb.with(ModuleAttribute.of(ModuleDesc.of("com.example.annotated"), mab -> {
                mab.requires(ModuleDesc.of("java.base"), Set.of(AccessFlag.MANDATED), null);
                mab.requires(ModuleDesc.of("dep.a"), Set.of(), null);
            }));
            cb.with(RuntimeInvisibleAnnotationsAttribute.of(addExpSingle, addOpenList, addExpList, nativeAccess));
        });

        Map<String, Map<String, PackageAccess.Set>> callerExtras = Map.of(
                "dep.a", Map.of("dep.a.extra", PackageAccess.Set.of(PackageAccess.OPEN)));

        ModuleDescriptor desc = ModuleDescriptor.fromModuleInfo(
                new MemoryResource("module-info.class", bytes), List.of(), callerExtras);
        assertTrue(desc.modifiers().contains(ModuleDescriptor.Modifier.NATIVE_ACCESS));

        Dependency jb = desc.dependencies().stream().filter(d -> d.moduleName().equals("java.base")).findFirst().orElseThrow();
        assertEquals(PackageAccess.Set.ofAll(), jb.packageAccesses().get("sun.misc"));
        assertEquals(PackageAccess.Set.of(PackageAccess.OPEN), jb.packageAccesses().get("java.lang"));

        Dependency depA = desc.dependencies().stream().filter(d -> d.moduleName().equals("dep.a")).findFirst().orElseThrow();
        assertEquals(PackageAccess.Set.of(PackageAccess.EXPORTED), depA.packageAccesses().get("dep.a.internal"));
        assertEquals(PackageAccess.Set.of(PackageAccess.OPEN), depA.packageAccesses().get("dep.a.extra"));
    }

    @Test
    public void discoversPackagesWhenModulePackagesAttributeAbsent(@TempDir Path dir) throws IOException {
        Path apiPkg = dir.resolve("com/example/api");
        Path implPkg = dir.resolve("com/example/impl");
        Files.createDirectories(apiPkg);
        Files.createDirectories(implPkg);
        Files.write(apiPkg.resolve("Api.class"), buildEmptyClass("com.example.api.Api"));
        Files.write(implPkg.resolve("Impl.class"), buildEmptyClass("com.example.impl.Impl"));

        byte[] miBytes = ClassFile.of().build(ConstantUtils.CD_module_info, cb -> {
            cb.withVersion(ClassFile.JAVA_17_VERSION, 0);
            cb.withFlags(AccessFlag.MODULE);
            cb.with(ModuleAttribute.of(ModuleDesc.of("com.example.disc"), mab -> {
                mab.requires(ModuleDesc.of("java.base"), Set.of(AccessFlag.MANDATED), null);
                mab.exports(PackageDesc.of("com.example.api"), List.of());
            }));
        });

        try (PathResourceLoader loader = new PathResourceLoader(dir)) {
            ModuleDescriptor desc = ModuleDescriptor.fromModuleInfo(
                    new MemoryResource("module-info.class", miBytes), List.of(loader));
            assertEquals(PackageInfo.EXPORTED, desc.packages().get("com.example.api"));
            assertEquals(PackageInfo.PRIVATE, desc.packages().get("com.example.impl"));
        }
    }

    @Test
    public void nonModuleInfoClassThrows() {
        byte[] bytes = buildEmptyClass("com.example.NotAModule");
        assertThrows(IllegalArgumentException.class,
                () -> ModuleDescriptor.fromModuleInfo(new MemoryResource("NotAModule.class", bytes), List.of()));
    }
}
