package io.smallrye.modules;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

import io.smallrye.common.constraint.Assert;
import io.smallrye.common.resource.ResourceLoader;
import io.smallrye.modules.desc.ModuleDescriptor;

/**
 * A defined module.
 */
abstract class DefinedModule {
    static final class New extends DefinedModule {
        private final String moduleName;
        private final List<ResourceLoaderOpener> resourceLoaderOpeners;
        private final ModuleDescriptorLoader descriptorLoader;
        private final ReentrantLock loadLock = new ReentrantLock();
        private volatile DefinedModule result;

        New(final String moduleName, final List<ResourceLoaderOpener> resourceLoaderOpeners,
                final ModuleDescriptorLoader descriptorLoader) {
            this.moduleName = moduleName;
            this.resourceLoaderOpeners = List.copyOf(resourceLoaderOpeners);
            this.descriptorLoader = descriptorLoader;
        }

        String moduleName() {
            return moduleName;
        }

        ModuleClassLoader moduleClassLoader(final ModuleLoader moduleLoader) {
            DefinedModule result = this.result;
            if (result == null) {
                ReentrantLock lock = loadLock;
                lock.lock();
                try {
                    result = this.result;
                    if (result == null) {
                        List<ResourceLoaderOpener> openers = resourceLoaderOpeners;
                        int cnt = openers.size();
                        final ResourceLoader[] loaderArray = new ResourceLoader[cnt];
                        for (int i = 0; i < cnt; i++) {
                            ResourceLoaderOpener opener = openers.get(i);
                            try {
                                loaderArray[i] = Assert.checkNotNullArrayParam("returned loader from openers", i,
                                        opener.open());
                            } catch (Throwable t) {
                                ModuleLoadException mle = new ModuleLoadException(
                                        "Failed to open a resource loader for `" + moduleName + "`", t);
                                for (int j = i - 1; j >= 0; j--) {
                                    try {
                                        loaderArray[j].close();
                                    } catch (Throwable t2) {
                                        mle.addSuppressed(t2);
                                    }
                                }
                                throw mle;
                            }
                        }
                        List<ResourceLoader> loaders = List.of(loaderArray);
                        try {
                            ModuleDescriptor desc = descriptorLoader.loadDescriptor(moduleName, loaders);
                            if (!desc.name().equals(moduleName)) {
                                throw new ModuleLoadException(
                                        "Module descriptor for `" + moduleName + "` has unexpected name `" + desc.name() + "`");
                            }
                            ModuleClassLoader.ClassLoaderConfiguration config = new ModuleClassLoader.ClassLoaderConfiguration(
                                    moduleLoader,
                                    loaders,
                                    desc);
                            ModuleClassLoader mcl;
                            try {
                                mcl = moduleLoader.createClassLoader(config);
                            } finally {
                                config.clear();
                            }
                            result = new Loaded(mcl);
                            this.result = result;
                            moduleLoader.replace(this, result);
                        } catch (Throwable t) {
                            ModuleLoadException mle = new ModuleLoadException(
                                    "Failed to load module descriptor for " + moduleName, t);
                            for (int j = cnt - 1; j >= 0; j--) {
                                try {
                                    loaders.get(j).close();
                                } catch (Throwable t2) {
                                    mle.addSuppressed(t2);
                                }
                            }
                            throw mle;
                        }
                    }
                } catch (Throwable t) {
                    moduleLoader.replace(this, this.result = new Failed(t));
                    throw t;
                } finally {
                    lock.unlock();
                }
            }
            return result.moduleClassLoader(moduleLoader);
        }

        void close(final ModuleLoader moduleLoader) throws IOException {
            DefinedModule result = this.result;
            if (result == null) {
                ReentrantLock lock = loadLock;
                lock.lock();
                try {
                    result = this.result;
                    if (result == null) {
                        this.result = result = Closed.INSTANCE;
                    }
                } finally {
                    lock.unlock();
                }
            }
            result.close(moduleLoader);
        }
    }

    static final class Loaded extends DefinedModule {
        private final ModuleClassLoader moduleClassLoader;

        Loaded(final ModuleClassLoader moduleClassLoader) {
            this.moduleClassLoader = moduleClassLoader;
        }

        ModuleClassLoader moduleClassLoader(ModuleLoader ignored) {
            return moduleClassLoader;
        }

        void close(final ModuleLoader ignored) throws IOException {
            moduleClassLoader.close();
        }
    }

    static final class Failed extends DefinedModule {
        private final Throwable cause;

        Failed(final Throwable cause) {
            this.cause = cause;
        }

        ModuleClassLoader moduleClassLoader(final ModuleLoader moduleLoader) {
            throw new ModuleLoadException("Previous module load failed", cause);
        }
    }

    static final class Closed extends DefinedModule {
        static final Closed INSTANCE = new Closed();

        private Closed() {
        }

        ModuleClassLoader moduleClassLoader(final ModuleLoader moduleLoader) {
            throw new IllegalStateException(moduleLoader + " is closed");
        }
    }

    abstract ModuleClassLoader moduleClassLoader(ModuleLoader moduleLoader);

    void close(ModuleLoader ignored) throws IOException {
    }
}
