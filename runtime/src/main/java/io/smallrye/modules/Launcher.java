package io.smallrye.modules;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.module.ModuleDescriptor;
import java.lang.reflect.UndeclaredThrowableException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.logging.LogManager;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.smallrye.common.constraint.Assert;
import io.smallrye.common.resource.JarFileResourceLoader;
import io.smallrye.modules.desc.PackageAccess;
import io.smallrye.modules.impl.Util;

/**
 * The main entry point to bootstrap a basic modular environment.
 */
public final class Launcher implements Runnable {
    private final Configuration configuration;

    /**
     * Construct a new instance.
     *
     * @param configuration the launcher configuration (must not be {@code null})
     */
    public Launcher(Configuration configuration) {
        this.configuration = Assert.checkNotNullParam("configuration", configuration);
    }

    /**
     * Run the launcher, loading the configured module and invoking its main class.
     */
    public void run() {
        ModuleLoader parent = ModuleLoader.ofClass(Launcher.class);
        if (parent == null) {
            ModuleLayer launcherLayer = Util.myLayer;
            if (launcherLayer == null) {
                launcherLayer = ModuleLayer.boot();
            }
            parent = ModuleLoader.forLayer("launcher", launcherLayer);
        }
        ModuleFinder filesystemModuleFinder = ModuleFinder.fromFileSystem(configuration.modulePath());
        ModuleLoader loader = new DelegatingModuleLoader("init", filesystemModuleFinder, parent);
        ModuleLoader jarLoader = null;
        boolean closeOnExit = true;
        try {
            String launchName = configuration.launchName();
            Module bootModule;
            String mainClassName;
            Class<?> mainClass;
            switch (configuration.launchMode()) {
                case JAR -> {
                    JarFileModuleFinder jarFinder;
                    try {
                        Path launchPath = Path.of(launchName);
                        JarFileResourceLoader rl = new JarFileResourceLoader(launchPath);
                        try {
                            Path fileName = launchPath.getFileName();
                            jarFinder = new JarFileModuleFinder(rl, fileName == null ? "" : fileName.toString(),
                                    configuration.accesses());
                        } catch (Throwable t) {
                            try {
                                rl.close();
                            } catch (Throwable t2) {
                                t.addSuppressed(t2);
                            }
                            throw t;
                        }
                    } catch (IOException e) {
                        throw new ModuleLoadException("Failed to open boot module JAR \"" + launchName + "\"", e);
                    }
                    try {
                        jarLoader = new DelegatingModuleLoader("launcher", jarFinder, loader);
                    } catch (Throwable t) {
                        try {
                            jarFinder.close();
                        } catch (Throwable t2) {
                            t.addSuppressed(t2);
                        }
                        throw t;
                    }
                    LoadedModule loaded = jarLoader.loadModule(jarFinder.descriptor().name());
                    // we gave the name that we got from the finder
                    assert loaded != null;
                    bootModule = loaded.module();
                    mainClassName = jarFinder.descriptor().mainClass().orElse(null);
                }
                case MODULE -> {
                    String moduleName;
                    int idx = launchName.indexOf('/');
                    if (idx == -1) {
                        moduleName = launchName;
                    } else {
                        moduleName = launchName.substring(0, idx);
                    }
                    LoadedModule loaded = loader.loadModule(moduleName);
                    if (loaded == null) {
                        throw new ModuleLoadException("Failed to locate boot module \"" + moduleName + "\"");
                    }
                    bootModule = loaded.module();
                    if (idx == -1) {
                        if (loaded.classLoader() instanceof ModuleClassLoader mcl) {
                            mainClassName = mcl.mainClassName();
                        } else {
                            ModuleDescriptor descriptor = bootModule.getDescriptor();
                            if (descriptor != null) {
                                mainClassName = descriptor.mainClass().orElse(null);
                            } else {
                                mainClassName = null;
                            }
                        }
                    } else {
                        mainClassName = launchName.substring(idx + 1);
                    }
                }
                default -> throw new IllegalStateException();
            }
            if (configuration.infoOnly()) {
                printModuleInfo(bootModule, new HashSet<>(), new HashSet<>(), "");
                return;
            }
            if (mainClassName == null) {
                throw new IllegalArgumentException("No main class found on boot module \"" + bootModule + "\"");
            }
            // programs which depend on TCCL are wrong; however, no reason to cause trouble over it
            ClassLoader oldCl = Thread.currentThread().getContextClassLoader();
            try {
                Thread.currentThread().setContextClassLoader(bootModule.getClassLoader());
                try {
                    mainClass = Class.forName(mainClassName, false, bootModule.getClassLoader());
                } catch (ClassNotFoundException e) {
                    throw new IllegalArgumentException("Failed to load main class", e);
                }
                MethodHandle mainMethod;
                try {
                    mainMethod = MethodHandles.publicLookup().findStatic(mainClass, "main",
                            MethodType.methodType(void.class, String[].class));
                } catch (NoSuchMethodException e) {
                    throw new IllegalArgumentException("No main method found on " + mainClass, e);
                } catch (IllegalAccessException e) {
                    throw new IllegalArgumentException("Main method not accessible on " + mainClass, e);
                }
                String[] argsArray = configuration.arguments.toArray(String[]::new);
                closeOnExit = false;
                try {
                    //noinspection ConfusingArgumentToVarargsMethod
                    mainMethod.invokeExact(argsArray);
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new UndeclaredThrowableException(t);
                }
            } finally {
                Thread.currentThread().setContextClassLoader(oldCl);
            }
        } finally {
            if (closeOnExit) {
                if (jarLoader != null) {
                    try {
                        jarLoader.close();
                    } catch (IOException ignored) {
                    }
                }
                try {
                    loader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void printModuleInfo(final Module module, final Set<Module> visited, final Set<Module> path, final String prefix) {
        if (module.isNamed()) {
            System.out.print(module.getName());
            module.getDescriptor().rawVersion().ifPresent(v -> System.out.print("@" + v));
        } else if (module.getClassLoader() instanceof ModuleClassLoader mcl) {
            System.out.print(mcl.moduleName());
        } else {
            System.out.print("<unnamed>");
        }
        boolean wasVisited = !visited.add(module);
        if (path.add(module)) {
            try {
                // not a loop
                ClassLoader cl = module.getClassLoader();
                if (cl instanceof ModuleClassLoader mcl) {
                    System.out.println();
                    List<LoadedDependency> loadedDependencies = mcl.linkDependencies().loadedDependencies();
                    Iterator<LoadedModule> iter = Util.mapped(
                            Util.filtered(loadedDependencies.iterator(), LoadedDependency::isNonSynthetic),
                            LoadedDependency::loadedModule);
                    if (iter.hasNext()) {
                        if (wasVisited) {
                            return;
                        }
                        LoadedModule current = iter.next();
                        while (iter.hasNext()) {
                            LoadedModule next = iter.next();
                            System.out.print(prefix);
                            System.out.print(" ├─ ");
                            printModuleInfo(current.module(), visited, path, prefix.concat(" │  "));
                            current = next;
                        }
                        System.out.print(prefix);
                        System.out.print(" └─ ");
                        printModuleInfo(current.module(), visited, path, prefix.concat("    "));
                    }
                } else {
                    System.out.print(" (");
                    if (cl == null) {
                        System.out.print("boot");
                    } else if (cl.getName() == null) {
                        System.out.print(cl);
                    } else {
                        System.out.print(cl.getName());
                    }
                    System.out.println(")");
                }
            } finally {
                path.remove(module);
            }
        } else {
            // a loop; end here
            System.out.println(" ↺");
        }
    }

    /**
     * The main entry point for a simple launcher.
     * Note that for most applications, there is a purpose-specific launcher rather than this one.
     *
     * @param args the command-line arguments (must not be {@code null})
     */
    public static void main(String[] args) {
        main(List.of(args));
    }

    /**
     * The main entry point for a simple launcher.
     * Note that for most applications, there is a purpose-specific launcher rather than this one.
     *
     * @param args the command-line arguments (must not be {@code null})
     */
    public static void main(List<String> args) {
        // force logging initialization
        ServiceLoader<LogManager> logManagerLoader = ServiceLoader.load(LogManager.class);
        Iterator<LogManager> lmIter = logManagerLoader.iterator();
        for (;;) {
            try {
                if (!lmIter.hasNext()) {
                    break;
                }
                lmIter.next();
            } catch (ServiceConfigurationError ignored) {
            }
        }
        args = List.copyOf(args);
        Iterator<String> iterator = args.iterator();
        List<Path> modulePath = null;
        Map<String, Map<String, PackageAccess>> accesses = Map.of();
        Mode mode = Mode.MODULE;
        boolean infoOnly = false;
        while (iterator.hasNext()) {
            String argument = iterator.next();
            switch (argument) {
                case "-h", "--help" -> {
                    System.out.printf("""
                            Usage: java [<jvm options>...] -m %s [<options...>] <module-name>[/<class-name>]
                                   java [<jvm options>...] -m %1$s [<options...>] --jar <jar-file>
                            where <module-name> is a valid module name, <jar-file> is a JAR file, and <options> is any of:
                                --help                    Display this message
                                -mp,--module-path <paths> Specifies the location of the module root(s)
                                                          as a list of paths separated by `%2$s` characters
                                --jar                     Run a modular JAR in the modular environment
                                --info                    Display information about the module instead of running it

                            Additionally, it is recommended to pass --enable-native-access=%1$s on
                            Java 22 or later to ensure that permitted submodules can also have native access enabled.
                            Granting this capability will transitively grant the capability to any module which is configured
                            for native access.
                            """, Util.myModule.getName(), File.pathSeparator);
                    System.out.flush();
                    System.exit(0);
                }
                case "--version" -> {
                    Module myModule = Launcher.class.getModule();
                    String version;
                    if (myModule.isNamed()) {
                        version = myModule.getDescriptor().rawVersion().orElse("<unknown>");
                    } else {
                        version = "<unknown>";
                    }
                    System.out.printf("Version: %s%n", version);
                    System.out.flush();
                    System.exit(0);
                }
                case "-mp", "--module-path" -> {
                    if (modulePath != null) {
                        System.err.println("Option -mp/--module-path may only be given once");
                        System.err.flush();
                        System.exit(1);
                    }
                    if (!iterator.hasNext()) {
                        System.err.printf("Option `%s` requires an argument%n", argument);
                        System.err.flush();
                        System.exit(1);
                    }
                    modulePath = Stream.of(iterator.next().split(File.pathSeparator))
                            .filter(s -> !s.isEmpty())
                            .map(Path::of)
                            .collect(Util.toList());
                }
                case "--jar" -> {
                    if (mode != Mode.MODULE) {
                        System.err.println("Option --jar may only be given once");
                        System.err.flush();
                        System.exit(1);
                    }
                    mode = Mode.JAR;
                }
                case "--info" -> {
                    if (infoOnly) {
                        System.err.println("Option --info may only be given once");
                        System.err.flush();
                        System.exit(1);
                    }
                    infoOnly = true;
                }
                case "--list-boot-modules" -> {
                    printAllModules(Util.myLayer);
                    System.out.flush();
                    System.exit(0);
                }
                case "--add-exports", "--add-opens" -> {
                    // export to the main module
                    // format: module/packageName
                    if (!iterator.hasNext()) {
                        System.err.printf("Option `%s` requires an argument%n", argument);
                        System.err.flush();
                        System.exit(1);
                    }
                    String str = iterator.next();
                    int idx = str.indexOf('/');
                    if (idx <= 0 || idx == str.length() - 1 || str.indexOf('/', idx + 1) != -1) {
                        System.err.printf("Expected argument in <moduleName>/<packageName> format%n");
                        System.err.flush();
                        System.exit(1);
                    }
                    String moduleName = str.substring(0, idx);
                    String packageName = str.substring(idx + 1);
                    if (accesses.isEmpty()) {
                        accesses = new HashMap<>();
                    }
                    switch (argument) {
                        // use putIfAbsent for exports so it doesn't override opens
                        case "--add-exports" -> accesses.computeIfAbsent(moduleName, Util::newHashMap).putIfAbsent(packageName,
                                PackageAccess.EXPORTED);
                        // use put for opens so it always overrides exports
                        case "--add-opens" ->
                            accesses.computeIfAbsent(moduleName, Util::newHashMap).put(packageName, PackageAccess.OPEN);
                    }
                }
                default -> {
                    if (argument.startsWith("-")) {
                        System.err.printf("Unrecognized option `%s`. Try `--help` for a list of supported options.%n",
                                argument);
                        System.err.flush();
                        System.exit(1);
                    }
                    Configuration conf = new Configuration(argument, mode, infoOnly,
                            modulePath == null ? List.of(Path.of(".")) : modulePath, Util.listOf(iterator),
                            accesses);
                    Launcher launcher = new Launcher(conf);
                    launcher.run();
                    return;
                }
            }
        }
        System.err.println("No module name given");
        System.err.flush();
        System.exit(1);
    }

    private static void printAllModules(ModuleLayer layer) {
        for (Module module : layer.modules()) {
            System.out.println(module.getName() + " (" + module.getClassLoader() + ")");
        }
        for (ModuleLayer parent : layer.parents()) {
            printAllModules(parent);
        }
    }

    /**
     * The launch mode for the launcher.
     */
    public enum Mode {
        /**
         * Launch a named module.
         */
        MODULE,
        /**
         * Launch a modular JAR file.
         */
        JAR,
    }

    /**
     * The configuration for a {@link Launcher} instance.
     *
     * @param launchName the name of the module or JAR to launch (must not be {@code null})
     * @param launchMode the launch mode (must not be {@code null})
     * @param infoOnly {@code true} to print module info instead of running
     * @param modulePath the list of module path roots (must not be {@code null})
     * @param arguments the command-line arguments to pass to the main class (must not be {@code null})
     * @param accesses extra package accesses to apply (must not be {@code null})
     */
    public record Configuration(String launchName, Mode launchMode, boolean infoOnly, List<Path> modulePath,
            List<String> arguments,
            Map<String, Map<String, PackageAccess>> accesses) {
        /**
         * Construct a new instance.
         */
        public Configuration {
            Assert.checkNotNullParam("launchName", launchName);
            Assert.checkNotNullParam("launchMode", launchMode);
            modulePath = List.copyOf(modulePath);
            arguments = List.copyOf(arguments);
            accesses = accesses.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> Map.copyOf(e.getValue())));
        }
    }
}
