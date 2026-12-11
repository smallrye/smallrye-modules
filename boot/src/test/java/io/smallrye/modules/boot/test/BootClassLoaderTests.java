package io.smallrye.modules.boot.test;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.module.Configuration;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReader;
import java.lang.module.ModuleReference;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import io.smallrye.modules.boot.BootClassLoader;
import io.smallrye.modules.boot.JarIndex;

/**
 * Tests for {@link BootClassLoader} and {@link JarIndex}.
 */
public final class BootClassLoaderTests {

    /**
     * Build a minimal valid Java 17 {@code module-info.class} with {@code Module} and {@code ModulePackages}.
     */
    private static byte[] buildModuleInfo(String moduleName, String pkgInternalName) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        // Constant pool:
        // 1: Utf8 "module-info"
        // 2: Class #1
        // 3: Utf8 "Module"
        // 4: Utf8 moduleName
        // 5: Module #4
        // 6: Utf8 "java.base"
        // 7: Module #6
        // 8: Utf8 "ModulePackages"
        // 9: Utf8 pkgInternalName
        // 10: Package #9
        out.writeInt(0xCAFEBABE);
        out.writeShort(0);
        out.writeShort(61); // Java 17
        out.writeShort(11); // cp_count = 10 + 1
        writeUtf8(out, "module-info"); // 1
        out.writeByte(7);
        out.writeShort(1); // 2 Class
        writeUtf8(out, "Module"); // 3
        writeUtf8(out, moduleName); // 4
        out.writeByte(19);
        out.writeShort(4); // 5 Module
        writeUtf8(out, "java.base"); // 6
        out.writeByte(19);
        out.writeShort(6); // 7 Module
        writeUtf8(out, "ModulePackages"); // 8
        writeUtf8(out, pkgInternalName); // 9
        out.writeByte(20);
        out.writeShort(9); // 10 Package

        out.writeShort(0x8000); // ACC_MODULE
        out.writeShort(2); // this_class = #2
        out.writeShort(0); // super_class = 0
        out.writeShort(0); // interfaces_count = 0
        out.writeShort(0); // fields_count = 0
        out.writeShort(0); // methods_count = 0
        out.writeShort(2); // attributes_count = 2

        // Attribute 1: Module (22 bytes)
        out.writeShort(3); // "Module"
        out.writeInt(22);
        out.writeShort(5); // module_name_index
        out.writeShort(0); // module_flags
        out.writeShort(0); // module_version_index
        out.writeShort(1); // requires_count = 1
        out.writeShort(7); // "java.base"
        out.writeShort(0x8000); // ACC_MANDATED
        out.writeShort(0); // requires_version_index
        out.writeShort(0); // exports_count
        out.writeShort(0); // opens_count
        out.writeShort(0); // uses_count
        out.writeShort(0); // provides_count

        // Attribute 2: ModulePackages (4 bytes)
        out.writeShort(8); // "ModulePackages"
        out.writeInt(4);
        out.writeShort(1); // package_count = 1
        out.writeShort(10); // #10 Package

        out.flush();
        return baos.toByteArray();
    }

    /**
     * Build a minimal valid Java 17 public class with no methods or fields.
     */
    private static byte[] buildEmptyClass(String internalName) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        // 1: Utf8 internalName
        // 2: Class #1
        // 3: Utf8 "java/lang/Object"
        // 4: Class #3
        out.writeInt(0xCAFEBABE);
        out.writeShort(0);
        out.writeShort(61);
        out.writeShort(5);
        writeUtf8(out, internalName); // 1
        out.writeByte(7);
        out.writeShort(1); // 2
        writeUtf8(out, "java/lang/Object"); // 3
        out.writeByte(7);
        out.writeShort(3); // 4

        out.writeShort(0x0021); // ACC_PUBLIC | ACC_SUPER
        out.writeShort(2); // this_class
        out.writeShort(4); // super_class
        out.writeShort(0); // interfaces
        out.writeShort(0); // fields
        out.writeShort(0); // methods
        out.writeShort(0); // attributes
        out.flush();
        return baos.toByteArray();
    }

    private static void writeUtf8(DataOutputStream out, String s) throws IOException {
        out.writeByte(1);
        out.writeUTF(s);
    }

    private static final class CompositeFixture {
        final ByteBuffer buffer;
        final JarIndex index;

        CompositeFixture(String moduleName, String pkgInternalName, String classBinaryName, byte[] classBytes)
                throws IOException {
            byte[] miBytes = buildModuleInfo(moduleName, pkgInternalName);
            byte[] combined = new byte[miBytes.length + classBytes.length];
            System.arraycopy(miBytes, 0, combined, 0, miBytes.length);
            System.arraycopy(classBytes, 0, combined, miBytes.length, classBytes.length);
            this.buffer = ByteBuffer.wrap(combined).asReadOnlyBuffer();
            Map<String, long[]> entries = Map.of(
                    "module-info", new long[] { 0L, miBytes.length },
                    classBinaryName, new long[] { miBytes.length, classBytes.length });
            this.index = new JarIndex() {
                @Override
                public List<String> moduleNames() {
                    return List.of(moduleName);
                }

                @Override
                public long classOffset(String mod, String cls) {
                    long[] val = moduleName.equals(mod) ? entries.get(cls) : null;
                    return val == null ? -1L : val[0];
                }

                @Override
                public long classSize(String mod, String cls) {
                    long[] val = moduleName.equals(mod) ? entries.get(cls) : null;
                    return val == null ? -1L : val[1];
                }
            };
        }
    }

    @Test
    public void loadsCompositeClassAndDefinesPackage() throws Exception {
        byte[] clsBytes = buildEmptyClass("com/example/boot/Hello");
        CompositeFixture fx = new CompositeFixture("test.boot.mod", "com/example/boot", "com.example.boot.Hello", clsBytes);
        BootClassLoader bcl = new BootClassLoader(fx.buffer, fx.index, null);

        Class<?> loaded = bcl.loadClass("com.example.boot.Hello");
        assertNotNull(loaded);
        assertEquals("com.example.boot.Hello", loaded.getName());
        assertSame(bcl, loaded.getClassLoader());
        assertNotNull(bcl.getDefinedPackage("com.example.boot"));
        assertSame(loaded, bcl.loadClass("com.example.boot.Hello"));

        // Slash-separated name and resolve=true work identically
        Class<?> slashLoaded = Class.forName("com.example.boot.Hello", true, bcl);
        assertSame(loaded, slashLoaded);
    }

    @Test
    public void bootLayerDelegationAndUnknownClasses() throws Exception {
        byte[] clsBytes = buildEmptyClass("com/example/boot/Hello");
        CompositeFixture fx = new CompositeFixture("test.boot.mod", "com/example/boot", "com.example.boot.Hello", clsBytes);
        BootClassLoader bcl = new BootClassLoader(fx.buffer, fx.index, null);

        assertSame(String.class, bcl.loadClass("java.lang.String"));
        assertSame(List.class, bcl.loadClass("java.util.List"));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("java.lang.NoSuchBootClass"));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("com.example.boot.Missing"));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("unknown.pkg.Missing"));
    }

    @Test
    public void arrayDescriptorsAndValidation() throws Exception {
        byte[] clsBytes = buildEmptyClass("com/example/boot/Hello");
        CompositeFixture fx = new CompositeFixture("test.boot.mod", "com/example/boot", "com.example.boot.Hello", clsBytes);
        BootClassLoader bcl = new BootClassLoader(fx.buffer, fx.index, null);

        assertSame(int[].class, bcl.loadClass("[I"));
        assertSame(boolean[][].class, bcl.loadClass("[[Z"));
        assertSame(String[].class, bcl.loadClass("[Ljava.lang.String;"));
        Class<?> helloArr = bcl.loadClass("[Lcom.example.boot.Hello;");
        assertTrue(helloArr.isArray());
        assertEquals("com.example.boot.Hello", helloArr.getComponentType().getName());

        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("["));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("[L"));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("[L;"));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("[II"));
        assertThrows(ClassNotFoundException.class, () -> bcl.loadClass("[X"));
    }

    @Test
    public void moduleLayerDefinesAndLoadsThroughLockElimination() throws Exception {
        byte[] clsBytes = buildEmptyClass("com/example/boot/Hello");
        CompositeFixture fx = new CompositeFixture("test.boot.mod", "com/example/boot", "com.example.boot.Hello", clsBytes);
        BootClassLoader bcl = new BootClassLoader(fx.buffer, fx.index, null);

        long offset = fx.index.classOffset("test.boot.mod", "module-info");
        long size = fx.index.classSize("test.boot.mod", "module-info");
        ModuleDescriptor md = ModuleDescriptor.read(fx.buffer.slice(Math.toIntExact(offset), Math.toIntExact(size)));
        ModuleReference ref = new ModuleReference(md, null) {
            @Override
            public ModuleReader open() {
                return new ModuleReader() {
                    @Override
                    public Optional<URI> find(String name) {
                        return Optional.empty();
                    }

                    @Override
                    public Stream<String> list() {
                        return Stream.empty();
                    }

                    @Override
                    public void close() {
                    }
                };
            }
        };
        ModuleFinder finder = new ModuleFinder() {
            @Override
            public Optional<ModuleReference> find(String name) {
                return "test.boot.mod".equals(name) ? Optional.of(ref) : Optional.empty();
            }

            @Override
            public Set<ModuleReference> findAll() {
                return Set.of(ref);
            }
        };
        Configuration cf = ModuleLayer.boot().configuration().resolve(finder, ModuleFinder.of(), Set.of("test.boot.mod"));
        ModuleLayer layer = ModuleLayer.defineModules(cf, List.of(ModuleLayer.boot()), name -> bcl).layer();
        Module mod = layer.findModule("test.boot.mod").orElseThrow();

        Class<?> cls = Class.forName(mod, "com.example.boot.Hello");
        assertNotNull(cls);
        assertSame(mod, cls.getModule());
    }

    @Test
    public void resourcesReturnNullAndEmpty() throws Exception {
        byte[] clsBytes = buildEmptyClass("com/example/boot/Hello");
        CompositeFixture fx = new CompositeFixture("test.boot.mod", "com/example/boot", "com.example.boot.Hello", clsBytes);
        BootClassLoader bcl = new BootClassLoader(fx.buffer, fx.index, null);

        assertNull(bcl.getResource("com/example/boot/Hello.class"));
        assertEquals(Collections.emptyList(), Collections.list(bcl.getResources("com/example/boot/Hello.class")));
    }

    @Test
    public void missingModuleInfoInConstructorThrows() {
        JarIndex badIndex = new JarIndex() {
            @Override
            public List<String> moduleNames() {
                return List.of("missing.mi");
            }

            @Override
            public long classOffset(String moduleName, String className) {
                return -1L;
            }

            @Override
            public long classSize(String moduleName, String className) {
                return -1L;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> new BootClassLoader(ByteBuffer.allocate(0), badIndex, null));
    }
}
