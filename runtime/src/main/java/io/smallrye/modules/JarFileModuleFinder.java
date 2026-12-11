package io.smallrye.modules;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import io.smallrye.common.resource.ResourceLoader;
import io.smallrye.modules.desc.ModuleDescriptor;
import io.smallrye.modules.desc.PackageAccess;
import io.smallrye.modules.impl.TextIter;
import io.smallrye.modules.impl.Util;

/**
 * A module finder which finds a single module in the given JAR file.
 */
final class JarFileModuleFinder implements ModuleFinder {
    private final ResourceLoader jarLoader;
    private final ModuleDescriptor descriptor;
    private final ResourceLoaderOpener opener;

    JarFileModuleFinder(final ResourceLoader jarLoader, final String name,
            final Map<String, Map<String, PackageAccess.Set>> extraAccesses) throws IOException {
        this.jarLoader = jarLoader;
        String baseName = name.endsWith(".jar") ? name.substring(0, name.length() - 4) : name;
        descriptor = ModuleDescriptorLoader.basic(extraAccesses).loadDescriptor(Util.autoModuleName(TextIter.of(baseName)),
                List.of(jarLoader));
        opener = ResourceLoaderOpener.forLoader(jarLoader);
    }

    public FoundModule findModule(final String name) {
        return name.equals(descriptor.name()) ? new FoundModule(List.of(opener), (moduleName, loaders) -> descriptor) : null;
    }

    public void close() {
        jarLoader.close();
    }

    ModuleDescriptor descriptor() {
        return descriptor;
    }
}
