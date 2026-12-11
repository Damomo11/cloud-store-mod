package dev.cloudflight;

import dev.cloudflight.building.BuildProjects;
import dev.cloudflight.ui.building.BuildView;
import dev.cloudflight.ui.mods.ModsView;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.NavTab;
import dev.cloudflight.ui.widget.HubButton;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import net.fabricmc.loader.api.Version;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class ModManagerTest {
    private static final String MA = "malilib", LI = "litematica", EMT = "litematica-printer", MENU = "modmenu";
    private static final String VERSION = "1.4-EMT+260826.mc26.3fix2";
    private static Path work;
    private static URI base;
    private static HttpClient http;
    private static int launches;

    public static void main(String[] args) throws Exception {
        work = Path.of(args[0]);
        base = URI.create(args[1]);
        http = args[2].equals("fixture") ? new WireFixture(Path.of(args[3])) : HttpClient.newHttpClient();
        check(HubModManager.catalogSource().toString().equals("https://101.42.109.219/tsl-hub/mods/catalog.json"), "wrong production catalog origin");
        String game = BuildTarget.MINECRAFT;
        var manager = manager("good", game, "good", Map.of());
        manager.refresh(); waitFor(manager);
        check(manager.rows().size() == 5 && !manager.statusError(), "catalog did not load: " + manager.status());
        check(manager.supportsCatalog() == game.equals("26.3"), "wrong support for " + game);
        missingBuildGuide(game);
        if (!game.equals("26.3")) {
            check(manager.rows().stream().allMatch(item -> item.state() == HubModManager.State.UNSUPPORTED_GAME), "wrong unsupported state");
            var shell = new HubShellScreen();
            var view = new ModsView(manager);
            view.init(shell, 0, 0, 417, 182);
            check(!button(shell, "一键补齐建造模组").active && button(shell, "刷新目录").active, "unsupported actions are not gated");
            var graphics = new GuiGraphicsExtractor(); view.render(graphics, 0, 0, 0, 0, 0, 417, 182);
            check(graphics.texts.stream().anyMatch(line -> line.text().contains("首批适配 Minecraft 26.3")), "missing unsupported guide");
            manager.install(EMT); waitFor(manager);
            check(manager.statusError() && manager.pendingCount() == 0, "unsupported installation accepted");
            manager.installBuildingBundle(); waitFor(manager);
            check(manager.statusError() && launches == 0 && Files.notExists(directory("good")), "unsupported bundle staged files");
            System.out.println(game + " unsupported client and UI passed");
            return;
        }

        check(row(manager, EMT).entry().version().equals(VERSION)
            && row(manager, EMT).entry().packageId().equals("litematica-printer-wrapper"), "wrapped EMT metadata not read");
        manager.install(LI); waitFor(manager);
        check(ids("good").equals(List.of(MA, LI)), "Litematica missing prerequisite");
        manager.undoAll(); waitFor(manager);
        manager.install(EMT); waitFor(manager);
        check(!manager.statusError() && ids("good").equals(List.of(MA, LI, EMT)), "printer dependency order: " + manager.status());
        check(manager.rows().stream().filter(row -> row.state() == HubModManager.State.PENDING_INSTALL).count() == 3,
            "missing pending states");
        try (var files = Files.list(work.resolve("good/mods"))) {
            check(files.findAny().isEmpty(), "live mods touched before exit");
        }
        var reread = manager("good", game, "bad-sha", Map.of());
        check(reread.pendingCount() == 3 && row(reread, EMT).state() == HubModManager.State.PENDING_INSTALL, "pending plan not recovered offline");
        reread.undo(MA); waitFor(reread);
        check(reread.pendingCount() == 0 && Files.notExists(directory("good").resolve(HubModInstaller.PLAN)), "undo left pending dependents");
        manager = manager("good", game, "good", Map.of());
        manager.refresh(); waitFor(manager);
        manager.installBuildingBundle(); waitFor(manager);
        check(ids("good").equals(List.of(MA, LI, EMT)), "wrong building bundle");
        manager.undo(EMT); waitFor(manager);
        check(ids("good").equals(List.of(MA, LI)), "single undo removed unrelated files");
        manager.undoAll(); waitFor(manager);
        check(manager.pendingCount() == 0 && Files.notExists(directory("good").resolve(HubModInstaller.PLAN)), "undo all left a plan");

        for (String kind : List.of("bad-sha", "bad-metadata", "wrong-game", "oversize", "foreign-redirect", "cleartext-redirect")) {
            var broken = manager(kind, game, kind, Map.of());
            broken.refresh(); waitFor(broken);
            check(!broken.statusError(), "fixture catalog failed: " + kind + ": " + broken.status());
            broken.install(MENU); waitFor(broken);
            check(broken.statusError() && broken.pendingCount() == 0, "unsafe package accepted: " + kind);
            if (kind.equals("bad-sha")) check(broken.status().contains("SHA-256"), "wrong hash diagnostic");
            if (kind.equals("bad-metadata")) check(broken.status().contains("ID"), "wrong metadata diagnostic");
            if (kind.endsWith("redirect")) check(broken.status().contains("重定向不安全"), "redirect not rejected at the origin check");
        }
        var wrongOrigin = manager("bad-origin", game, "bad-origin", Map.of());
        wrongOrigin.refresh(); waitFor(wrongOrigin);
        check(wrongOrigin.statusError() && !wrongOrigin.catalogLoaded(), "cross-origin catalog package URL accepted");
        var sameOrigin = manager("safe-redirect", game, "safe-redirect", Map.of());
        sameOrigin.refresh(); waitFor(sameOrigin); sameOrigin.install(MENU); waitFor(sameOrigin);
        check(!sameOrigin.statusError() && sameOrigin.pendingCount() == 1, "same-origin redirect rejected: " + sameOrigin.status());
        sameOrigin.stopping();

        removalAndUpdate(game);
        ui(game);
        System.out.println(game + " catalog, dependencies, integrity, queue and UI passed; network mode: " + args[2]);
    }

    private static void removalAndUpdate(String game) throws Exception {
        var loaded = new LinkedHashMap<String, HubModManager.Installed>();
        loaded.put(MA, local("installed", MA, "0.30.2", MA, Set.of()));
        loaded.put(LI, local("installed", LI, "0.29.0", LI, Set.of(MA)));
        loaded.put(EMT, local("installed", EMT, VERSION.replace("fix2", "fix1"), "litematica-printer-wrapper", Set.of(MA, LI)));
        loaded.put("litematica-printer-wrapper", new HubModManager.Installed(Version.parse(VERSION), loaded.get(EMT).jar(),
            "litematica-printer-wrapper", Set.of(EMT)));
        loaded.put("external-companion", local("installed", "external-companion", "1.0", "external-companion", Set.of(MA)));
        var manager = manager("installed", game, "good", loaded);
        manager.refresh(); waitFor(manager);
        check(row(manager, MA).state() == HubModManager.State.INSTALLED && row(manager, LI).state() == HubModManager.State.UPDATE_AVAILABLE,
            "incorrect installed version ordering");
        check(row(manager, EMT).state() == HubModManager.State.UPDATE_AVAILABLE, "EMT fix1 must upgrade to fix2");
        manager.remove(MA); waitFor(manager);
        check(manager.statusError() && manager.status().contains("仍依赖") && manager.status().contains("external-companion"),
            "dependent mod did not block remove");
        manager.remove(EMT); waitFor(manager);
        check(manager.pendingCount() == 1 && row(manager, EMT).state() == HubModManager.State.PENDING_REMOVE,
            "removal of the real wrapper blocked by itself: " + manager.status());
        manager.install(LI); waitFor(manager);
        check(!manager.statusError() && row(manager, LI).state() == HubModManager.State.PENDING_UPDATE, "couldn't prepare update: " + manager.status());
        var change = HubModInstaller.readPlan(directory("installed").resolve(HubModInstaller.PLAN)).getLast();
        check(change.previousFile().equals("old-litematica.jar") && change.fileName().equals("litematica-fabric-26.3-0.29.1.jar"), "update paths wrong");
        manager.undoAll(); waitFor(manager);
        var onlyManaged = new LinkedHashMap<>(loaded); onlyManaged.remove("external-companion");
        manager = manager("installed", game, "good", onlyManaged); manager.refresh(); waitFor(manager);
        for (String id : List.of(EMT, LI, MA)) { manager.remove(id); waitFor(manager); }
        check(ids("installed").equals(List.of(EMT, LI, MA)), "queued removals did not release blockers");
        manager.undo(LI); waitFor(manager);
        check(ids("installed").equals(List.of(EMT)), "undo left prerequisite removal armed");
    }

    private static void ui(String game) throws Exception {
        var manager = manager("ui", game, "good", Map.of());
        manager.refresh(); waitFor(manager);
        var view = new ModsView(manager);
        var shell = new HubShellScreen();
        var wide = render(view, shell, 834, 414);
        check(button(shell, "一键补齐建造模组").active && button(shell, "安装").tip.contains("MiB"), "main actions or details missing");
        check(wide.texts.stream().anyMatch(line -> line.text().equals("自动建造必需")), "missing category pill");
        var compact = render(view, shell, 417, 182);
        check(compact.texts.stream().anyMatch(line -> line.text().startsWith("Litematica")), "category ordering missing");
        check(button(shell, "下一页").active && !button(shell, "上一页").active, "page controls wrong");
        button(shell, "下一页").action.run();
        render(view, shell, 417, 182);
        check(button(shell, "上一页").active, "page did not advance");
        check(view.mouseScrolled(37, 80, 0, 1), "catalog did not handle scrolling");
        render(view, shell, 417, 182);
        check(!button(shell, "上一页").active, "scrolling did not go back");
        button(shell, "一键补齐建造模组").action.run(); waitFor(manager);
        var pending = render(view, shell, 417, 182);
        check(pending.texts.stream().anyMatch(line -> line.text().contains("已就绪 3 项变更")) && button(shell, "撤销全部").active
                && button(shell, "撤销").active, "pending banner or undo missing");
        Files.writeString(directory("ui").resolve(HubModInstaller.ERROR), "fixture failure");
        manager = manager("ui", game, "good", Map.of());
        manager.refresh(); waitFor(manager);
        var failure = render(new ModsView(manager), shell, 417, 182);
        check(failure.texts.stream().anyMatch(line -> line.text().contains("fixture failure")) && button(shell, "撤销").active,
            "failed and pending banners obscured the compact cards");
        button(shell, "清除失败").action.run(); waitFor(manager);
        check(manager.installError().isEmpty() && manager.pendingCount() == 0, "clear did not disarm failed plan");
    }

    private static GuiGraphicsExtractor render(ModsView view, HubShellScreen shell, int width, int height) {
        shell.buttons.clear(); view.init(shell, 0, 0, width, height);
        BuildUiFlowTest.layout(shell, width, height);
        var graphics = new GuiGraphicsExtractor(); view.render(graphics, 0, 0, 0, 0, 0, width, height);
        return graphics;
    }

    private static void missingBuildGuide(String game) throws Exception {
        for (String name : List.of("fi.dy.masa.litematica.data.DataManager", "me.aleksilassila.litematica.printer.printer.ActionManager")) {
            try { Class.forName(name); throw new AssertionError("optional class present on fixture classpath: " + name); }
            catch (ClassNotFoundException expected) { }
        }
        BuildProjects.compatible = false;
        var shell = new HubShellScreen(); var view = new BuildView();
        view.init(shell, 0, 0, 417, 182);
        var graphics = new GuiGraphicsExtractor(); view.render(graphics, 0, 0, 0, 0, 0, 417, 182);
        check(graphics.texts.stream().anyMatch(line -> line.text().contains("缺少自动建造依赖模组")), "missing dependency card");
        check(graphics.texts.stream().anyMatch(line -> line.text().contains("Litematica") && (game.equals("26.2") || line.text().contains("EMT"))), "missing list incomplete");
        button(shell, "前往插件管理一键安装 →").action.run();
        check(shell.openedTab == NavTab.MODS, "dependency button opened the wrong tab");
    }

    private static HubModManager manager(String name, String game, String variant, Map<String, HubModManager.Installed> installed) throws Exception {
        Path mods = work.resolve(name).resolve("mods"); Files.createDirectories(mods);
        return new HubModManager(directory(name), mods, game, base.resolve(variant + "/catalog.json"), http, installed,
            (directory, live) -> { launches++; return null; });
    }
    private static Path directory(String name) { return work.resolve(name).resolve("config/mod-manager"); }
    private static List<String> ids(String name) throws Exception {
        return HubModInstaller.readPlan(directory(name).resolve(HubModInstaller.PLAN)).stream().map(HubModInstaller::id).toList();
    }
    private static HubModManager.Installed local(String name, String id, String version, String pkg, Set<String> deps) throws Exception {
        Path jar = work.resolve(name + "/mods/old-" + id + ".jar");
        Files.createDirectories(jar.getParent()); Files.writeString(jar, "fixture:" + id);
        return new HubModManager.Installed(Version.parse(version), jar, pkg, deps);
    }
    private static HubModManager.Row row(HubModManager manager, String id) {
        return manager.rows().stream().filter(row -> row.entry().id().equals(id)).findFirst().orElseThrow();
    }
    private static HubButton button(HubShellScreen shell, String label) { return BuildUiFlowTest.button(shell, label); }
    private static void waitFor(HubModManager manager) throws InterruptedException {
        for (int attempt = 0; attempt < 500 && manager.busy(); attempt++) Thread.sleep(20);
        check(!manager.busy(), "mod manager did not finish: " + manager.status());
    }
    private static void check(boolean value, String failure) { if (!value) throw new AssertionError(failure); }

    private static final class WireFixture extends HttpClient {
        private final Path root;
        WireFixture(Path root) { this.root = root; }
        public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        public Optional<Duration> connectTimeout() { return Optional.empty(); }
        public Redirect followRedirects() { return Redirect.NEVER; }
        public Optional<ProxySelector> proxy() { return Optional.empty(); }
        public SSLContext sslContext() { throw new UnsupportedOperationException(); }
        public SSLParameters sslParameters() { return new SSLParameters(); }
        public Optional<Authenticator> authenticator() { return Optional.empty(); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        public Optional<Executor> executor() { return Optional.empty(); }
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) { throw new UnsupportedOperationException(); }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler,
                HttpResponse.PushPromiseHandler<T> pushes) { return sendAsync(request, handler); }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            try {
                Path path = root.resolve(request.uri().getPath().substring(1));
                Path redirect = path.resolveSibling(path.getFileName() + ".location");
                int status = Files.isRegularFile(redirect) ? 302 : Files.isRegularFile(path) ? 200 : 404;
                var headers = HttpHeaders.of(status == 302 ? Map.of("Location", List.of(Files.readString(redirect))) : Map.of(), (name, value) -> true);
                var subscriber = handler.apply(new HttpResponse.ResponseInfo() {
                    public int statusCode() { return status; }
                    public HttpHeaders headers() { return headers; }
                    public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
                });
                subscriber.onSubscribe(new Flow.Subscription() { public void request(long count) {} public void cancel() {} });
                if (status == 200) subscriber.onNext(List.of(ByteBuffer.wrap(Files.readAllBytes(path))));
                subscriber.onComplete();
                return subscriber.getBody().toCompletableFuture().thenApply(body -> new WireResponse<>(request, headers, status, body));
            } catch (IOException error) { return CompletableFuture.failedFuture(error); }
        }
    }
    private record WireResponse<T>(HttpRequest request, HttpHeaders headers, int statusCode, T body) implements HttpResponse<T> {
        public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
        public Optional<SSLSession> sslSession() { return Optional.empty(); }
        public URI uri() { return request.uri(); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }
}
