package cn.campusmarket.demo.desktop;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.demo.application.DemoShop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/** Entry point that boots the embedded demo backend and opens the local desktop window. */
public final class DesktopDemoLauncher {
    private DesktopDemoLauncher() {}

    public static boolean shouldLaunchDesktop(String[] args) {
        if (Boolean.getBoolean("campus.market.desktop.enabled")) {
            return true;
        }
        return Arrays.asList(args).contains("--desktop");
    }

    public static void launch(String[] args) {
        boolean headless =
                Boolean.getBoolean("campus.market.desktop.headless")
                        || Arrays.asList(args).contains("--headless")
                        || GraphicsEnvironment.isHeadless();
        if (headless) {
            var context = startEmbeddedContext(args);
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            String url = "http://127.0.0.1:" + port + "/demo/index.html";
            writeReadyFileIfRequested(url);
            System.out.println("CAMPUS_MARKET_DEMO_URL=" + url);
            return;
        }
        launchWithWindow(args);
    }

    public static ConfigurableApplicationContext startEmbeddedContext(String[] args) {
        List<String> appArgs = new ArrayList<>();
        boolean hasDbPath = false;
        for (String arg : args) {
            if ("--desktop".equals(arg) || "--headless".equals(arg)) {
                continue;
            }
            if (arg.startsWith("--campus.market.desktop.db-path=")) {
                hasDbPath = true;
                Path explicit = Path.of(arg.substring("--campus.market.desktop.db-path=".length()));
                createParent(explicit);
                appArgs.add("--campus.market.desktop.db-path=" + h2Path(explicit));
            } else {
                appArgs.add(arg);
            }
        }
        if (!hasDbPath) {
            appArgs.add("--campus.market.desktop.db-path=" + h2Path(resolveDatabasePath()));
        }
        return new SpringApplicationBuilder(CampusMarketApplication.class)
                .headless(false)
                .profiles("demo", "desktop")
                .run(appArgs.toArray(String[]::new));
    }

    private static String h2Path(Path path) {
        return path.toAbsolutePath().toString().replace('\\', '/');
    }

    private static void launchWithWindow(String[] args) {
        var contextRef = new AtomicReference<ConfigurableApplicationContext>();
        var windowRef = new AtomicReference<DesktopDemoWindow>();
        Runnable onReset =
                () -> {
                    var context = contextRef.get();
                    if (context != null && context.isActive()) {
                        context.getBean(DemoShop.class).resetDesktopDemoData();
                    }
                };
        Runnable onExit =
                () -> {
                    var window = windowRef.get();
                    if (window != null) {
                        window.closeWindow();
                    }
                    var context = contextRef.getAndSet(null);
                    if (context != null && context.isActive()) {
                        context.close();
                    }
                    System.exit(0);
                };
        var window = new DesktopDemoWindow(onReset, onExit);
        windowRef.set(window);
        window.showWindow();
        new Thread(
                        () -> {
                            try {
                                var context = startEmbeddedContext(args);
                                contextRef.set(context);
                                int port =
                                        ((ServletWebServerApplicationContext) context)
                                                .getWebServer()
                                                .getPort();
                                String url = "http://127.0.0.1:" + port + "/demo/index.html";
                                writeReadyFileIfRequested(url);
                                window.markReady(url);
                            } catch (Throwable error) {
                                window.markFailed(error);
                            }
                        },
                        "campus-market-desktop-boot")
                .start();
    }

    static Path resolveDatabasePath() {
        String custom = System.getProperty("campus.market.desktop.db-path");
        if (custom != null && !custom.isBlank()) {
            Path target = Path.of(custom);
            createParent(target);
            return target;
        }
        String localAppData = System.getenv("LOCALAPPDATA");
        Path base =
                localAppData != null && !localAppData.isBlank()
                        ? Path.of(localAppData, "CampusMarketDemo")
                        : Path.of(System.getProperty("user.home"), ".campus-market-demo");
        Path target = base.resolve("campus_market_demo");
        createParent(target);
        return target;
    }

    private static void createParent(Path file) {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot create desktop data directory", failure);
            }
        }
    }

    private static void writeReadyFileIfRequested(String url) {
        String readyFile = System.getProperty("campus.market.desktop.ready-file");
        if (readyFile != null && !readyFile.isBlank()) {
            try {
                Files.writeString(Path.of(readyFile), url);
            } catch (IOException ignored) {
                // Best-effort hook for smoke verification.
            }
        }
    }
}
