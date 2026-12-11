package io.smallrye.modules;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import io.smallrye.common.constraint.Assert;
import io.smallrye.modules.desc.ModuleDescriptor;

/**
 * A module definition finder.
 */
public interface ModuleFinder extends Closeable {
    /**
     * Find a module with the given name.
     *
     * @param name the module name (must not be {@code null})
     * @return the found module, or {@code null} if the module is not found by this finder
     */
    FoundModule findModule(String name);

    /**
     * {@return a module finder that first searches this finder, and then the given finder if no module is found
     * (not {@code null})}
     *
     * @param other the fallback finder (must not be {@code null})
     */
    default ModuleFinder andThen(ModuleFinder other) {
        Assert.checkNotNullParam("other", other);
        if (this == EMPTY) {
            return other;
        }
        if (other == EMPTY) {
            return this;
        }
        return new ModuleFinder() {
            public FoundModule findModule(final String name) {
                var res = ModuleFinder.this.findModule(name);
                return res != null ? res : other.findModule(name);
            }

            public void close() {
                try {
                    ModuleFinder.this.close();
                } catch (Throwable t) {
                    try {
                        other.close();
                    } catch (Throwable t2) {
                        t.addSuppressed(t2);
                    }
                    throw t;
                }
                other.close();
            }
        };
    }

    /**
     * Close any resources held by this finder.
     */
    default void close() {
    }

    /**
     * An empty module finder that never finds any modules.
     */
    ModuleFinder EMPTY = __ -> null;

    /**
     * Create a module finder that searches for modules in the given filesystem directories.
     * Each directory is expected to contain subdirectories named after modules.
     *
     * @param roots the filesystem roots to search (must not be {@code null})
     * @return the module finder (not {@code null})
     */
    static ModuleFinder fromFileSystem(List<Path> roots) {
        List<Path> paths = List.copyOf(roots);
        return new ModuleFinder() {

            public FoundModule findModule(final String name) {
                Assert.checkNotNullParam("name", name);
                if (name.isEmpty() || name.equals(".") || name.equals("..")
                        || name.indexOf('/') != -1
                        || (File.separatorChar != '/' && name.indexOf(File.separatorChar) != -1)) {
                    return null;
                }
                for (Path root : paths) {
                    Path realPath;
                    try {
                        Path child = root.getFileSystem().getPath(name);
                        if (child.getRoot() != null || child.getNameCount() != 1) {
                            return null;
                        }
                        realPath = root.resolve(child);
                    } catch (InvalidPathException ignored) {
                        return null;
                    }
                    if (!Files.isDirectory(realPath)) {
                        continue;
                    }
                    List<Path> items = null;
                    Path moduleXml = null;
                    try (DirectoryStream<Path> ds = Files.newDirectoryStream(realPath)) {
                        for (Path subPath : ds) {
                            if (subPath.endsWith("module.xml") && Files.isRegularFile(subPath)) {
                                moduleXml = subPath;
                            } else if (subPath.getFileName().toString().endsWith(".jar") && Files.isRegularFile(subPath)) {
                                if (items == null) {
                                    // common case
                                    items = List.of(subPath);
                                } else if (items.size() == 1) {
                                    // uncommon
                                    ArrayList<Path> newList = new ArrayList<>(8);
                                    newList.addAll(items);
                                    newList.add(subPath);
                                    items = newList;
                                } else {
                                    // uncommon
                                    items.add(subPath);
                                }
                            }
                        }
                    } catch (NoSuchFileException | FileNotFoundException notFound) {
                        continue;
                    } catch (Throwable t) {
                        throw new ModuleLoadException("Failed to read directory for module " + name, t);
                    }
                    if (items != null) {
                        if (items.size() > 1) {
                            // ensure consistent behavior across file systems
                            items.sort(Comparator.comparing(p -> p.getFileName().toString()));
                        }
                        List<ResourceLoaderOpener> openers = new ArrayList<>(items.size());
                        for (Path item : items) {
                            openers.add(ResourceLoaderOpener.forJarFile(item));
                        }
                        final Path finalModuleXml = moduleXml;
                        return new FoundModule(openers, (moduleName, loaders) -> {
                            // now, find the module descriptor
                            if (finalModuleXml != null) {
                                try (BufferedReader br = Files.newBufferedReader(finalModuleXml, StandardCharsets.UTF_8)) {
                                    return ModuleDescriptor.fromXml(br);
                                } catch (IOException e) {
                                    throw new ModuleLoadException("Failed to read " + finalModuleXml, e);
                                }
                            }
                            return ModuleDescriptorLoader.basic().loadDescriptor(moduleName, loaders);
                        });
                    }
                }
                // no valid module found
                return null;
            }
        };
    }
}
