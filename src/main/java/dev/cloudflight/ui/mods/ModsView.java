package dev.cloudflight.ui.mods;

import dev.cloudflight.HubModManager;
import dev.cloudflight.HubModManager.Row;
import dev.cloudflight.HubModManager.State;
import dev.cloudflight.compat.PrinterCapabilities;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Catalog dashboard with a compact, paginated card layout. */
public final class ModsView implements HubView {
    private record Pill(String label, int background, int border, int foreground) {}
    private static final int GAP = 5;
    private final HubModManager manager;
    private final Map<String, Row> byId = new LinkedHashMap<>();
    private HubShellScreen shell;
    private List<Row> visible = List.of();
    private int left, top, width, overviewH, noticeY, errorY, listY, pagerY, cardH, page, pages;
    private long revision;
    private boolean narrow, unsupported;
    private String summary = "";

    public ModsView(HubModManager manager) { this.manager = manager; }

    @Override public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        manager.refreshIfNeeded();
        revision = manager.revision();
        left = x + 8; top = y + 8; width = w - 16;
        narrow = width < 570;
        unsupported = !manager.supportsCatalog() && (manager.catalogLoaded() || !manager.game().equals("26.3"));
        overviewH = narrow ? 42 : 39;
        cardH = h < 260 ? 44 : 54;
        var rows = manager.rows();
        byId.clear();
        rows.forEach(row -> byId.put(row.entry().id(), row));
        long installed = rows.stream().filter(row -> !row.installedVersion().isEmpty() && row.state() != State.UNSUPPORTED_GAME).count();
        long total = rows.stream().filter(row -> row.state() != State.UNSUPPORTED_GAME).count();
        long missing = manager.missingBuilding();
        summary = !manager.supportsCatalog() ? (unsupported ? "暂未开放当前版本的模组安装" : "正在等待插件目录")
            : "已安装 " + installed + "/" + total + " · " + (!manager.supportsBuildingBundle() ? "建造套件未开放"
                : missing > 0 ? "缺少 " + missing + " 项建造必需模组"
                : PrinterCapabilities.buildingSupported() ? "自动建造就绪"
                : manager.pendingCount() > 0 ? "建造模组已排队" : "建造模组已齐，请检查兼容性");

        int controlsY = narrow ? top + 22 : top + 10;
        int refreshWidth = 70, bundleWidth = 128;
        int refreshX = left + width - refreshWidth - 8;
        var bundle = shell.button("一键补齐建造模组", refreshX - bundleWidth - 6, controlsY, bundleWidth, 18,
            HubButton.Variant.PRIMARY, manager::installBuildingBundle);
        bundle.active = manager.supportsBuildingBundle() && !manager.busy() && missing > 0 && manager.installError().isEmpty();
        bundle.tooltip("自动补齐 MaLiLib、Litematica 和 EMT 打印器；已安装的模组不会被覆盖。");
        var refresh = shell.button("刷新目录", refreshX, controlsY, refreshWidth, 18, HubButton.Variant.SECONDARY, manager::refresh);
        refresh.active = !manager.busy();
        refresh.tooltip("通过 Hub 的 HTTPS 更新源重新读取插件目录。");

        int next = top + overviewH + GAP;
        noticeY = manager.pendingCount() > 0 ? next : -1;
        if (noticeY >= 0) {
            var undo = shell.button("撤销全部", left + width - 76, noticeY + 3, 68, 18, HubButton.Variant.WARN, manager::undoAll);
            undo.active = !manager.busy();
            undo.tooltip("取消所有未生效操作，不改动已安装的文件。");
            next += 24 + GAP;
        }
        errorY = manager.installError().isEmpty() ? -1 : next;
        if (errorY >= 0) {
            var clear = shell.button("清除失败", left + width - 76, errorY + 3, 68, 18, HubButton.Variant.DANGER, manager::clearError);
            clear.active = !manager.busy();
            String detail = manager.installError().lines().findFirst().orElse("");
            clear.tooltip("清除提示并取消失败的待生效计划。原始备份仍保留。\n" + detail.substring(0, Math.min(detail.length(), 300)));
            next += 24 + GAP;
        }
        listY = next;
        pagerY = y + h - 24;
        var ordered = rows.stream().filter(row -> manager.supportsCatalog() || pending(row.state()))
            .sorted(Comparator.comparingInt(row -> priority(row.entry().category()))).toList();
        int perPage = Math.max(1, (pagerY - listY + GAP) / (cardH + GAP));
        pages = Math.max(1, (ordered.size() + perPage - 1) / perPage);
        page = Math.clamp(page, 0, pages - 1);
        visible = ordered.subList(page * perPage, Math.min(ordered.size(), (page + 1) * perPage));
        for (int index = 0; index < visible.size(); index++) {
            int rowY = listY + index * (cardH + GAP);
            if (rowY + cardH <= pagerY) initRow(visible.get(index), rowY);
        }
        if (pages > 1) {
            int center = left + width / 2;
            shell.button("上一页", center - 96, pagerY, 50, 18, HubButton.Variant.GHOST, () -> turn(-1)).active = page > 0;
            shell.button("下一页", center + 46, pagerY, 50, 18, HubButton.Variant.GHOST, () -> turn(1)).active = page + 1 < pages;
        }
    }

    private void initRow(Row row, int y) {
        int right = left + width - 8;
        int buttonY = y + cardH - 22;
        boolean canChange = !manager.busy() && manager.installError().isEmpty();
        String id = row.entry().id();
        if (pending(row.state())) {
            var undo = shell.button("撤销", right - 54, buttonY, 54, 18, HubButton.Variant.WARN, () -> manager.undo(id));
            undo.tooltip(tooltip(row) + "\n若其他待生效操作依赖此项，将一并撤销。");
            undo.active = !manager.busy();
        } else if (row.state() != State.UNSUPPORTED_GAME) {
            if (row.state() != State.INSTALLED) {
                boolean update = row.state() == State.UPDATE_AVAILABLE;
                int offset = update ? 56 : 0;
                var install = shell.button(update ? "更新" : "安装", right - 54 - offset, buttonY, 54, 18,
                    HubButton.Variant.PRIMARY, () -> manager.install(id));
                install.tooltip(tooltip(row));
                install.active = canChange;
            }
            if (row.state() != State.NOT_INSTALLED) {
                var remove = shell.button("卸载", right - 52, buttonY, 52, 18, HubButton.Variant.SECONDARY, () -> manager.remove(id));
                remove.tooltip(tooltip(row) + "\n重启后卸载；如有模组依赖此项，将阻止卸载。");
                remove.active = canChange;
            }
        }
    }

    private String tooltip(Row row) {
        String versions = "当前：" + (row.installedVersion().isEmpty() ? "未安装" : row.installedVersion());
        if (!row.entry().version().isEmpty()) versions += "\n目录：" + row.entry().version() + " · " +
            String.format(Locale.ROOT, "%.2f MiB", row.entry().bytes() / 1048576.0);
        var missing = new LinkedHashSet<String>();
        addMissing(row, missing);
        return versions + "\n" + dependencies(row) + (missing.isEmpty() ? "" : "\n将自动带齐：" + String.join("、", missing));
    }

    private void addMissing(Row row, Set<String> missing) {
        for (String id : row.entry().requires()) {
            Row required = byId.get(id);
            if (required != null && (required.state() == State.NOT_INSTALLED || required.state() == State.PENDING_REMOVE)
                    && missing.add(required.entry().name())) addMissing(required, missing);
        }
    }

    private String dependencies(Row row) {
        var names = row.entry().requires().stream().map(id -> byId.containsKey(id) ? byId.get(id).entry().name() : id).toList();
        return "依赖 · " + (names.isEmpty() ? "无额外目录依赖" : String.join("、", names));
    }

    private void turn(int direction) {
        int next = Math.clamp(page + direction, 0, pages - 1);
        if (next != page) {
            page = next;
            shell.rebuildPreservingFocus();
        }
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (pages <= 1 || vertical == 0 || mouseX < left || mouseX >= left + width || mouseY < listY || mouseY >= pagerY) return false;
        turn(vertical > 0 ? -1 : 1);
        return true;
    }

    @Override public void tick() { if (revision != manager.revision()) shell.rebuildPreservingFocus(); }

    @Override public String statusText() { return unsupported && manager.statusError() ? "当前游戏版本暂未开放模组安装" : manager.status(); }
    @Override public boolean statusError() { return !unsupported && manager.statusError(); }

    @Override public void render(GuiGraphicsExtractor graphics, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = shell.fontRenderer();
        HubTheme.panel(graphics, left, top, width, overviewH, HubTheme.CARD, HubTheme.BORDER);
        int titleY = top + (narrow ? 5 : 13);
        int capsule = HubTheme.badge(graphics, font, "MC " + manager.game(), left + 8, titleY,
            HubTheme.ACCENT_BG, HubTheme.ACCENT_BORDER, HubTheme.ACCENT_TEXT);
        HubTheme.text(graphics, font, summary, left + capsule + 16, titleY + 2,
            width - capsule - (narrow ? 25 : 228), HubTheme.TEXT);
        if (noticeY >= 0) {
            HubTheme.panel(graphics, left, noticeY, width, 24, HubTheme.WARN_BG, HubTheme.WARN_BORDER);
            String headline = "已就绪 " + manager.pendingCount() + " 项变更";
            if (narrow) {
                HubTheme.text(graphics, font, headline + " · 重启生效", left + 8, noticeY + 3, width - 94, HubTheme.WARN);
                HubTheme.text(graphics, font, "请完全退出 Minecraft 后再启动", left + 8, noticeY + 13, width - 94, HubTheme.TEXT);
            } else {
                HubTheme.text(graphics, font, headline + "，完全退出并重启 Minecraft 后生效", left + 8, noticeY + 8, width - 94, HubTheme.WARN);
            }
        }
        if (errorY >= 0) {
            HubTheme.panel(graphics, left, errorY, width, 24, HubTheme.DANGER_BG, HubTheme.DANGER_BORDER);
            HubTheme.text(graphics, font, "上次失败 · " + manager.installError(), left + 8, errorY + 8, width - 88, HubTheme.DANGER_TEXT);
        }
        if (visible.isEmpty()) {
            if (pagerY - listY >= 43) {
                HubTheme.card(graphics, font, left, listY, width, Math.min(74, pagerY - listY),
                    unsupported ? "此版本暂未开放模组安装" : "插件目录", "");
                HubTheme.text(graphics, font, unsupported ? "首批适配 Minecraft 26.3，当前为 Minecraft " + manager.game() + "。"
                    : manager.busy() ? "正在连接安全更新源…" : "暂未取得目录，请点击「刷新目录」重试。", left + 10, listY + 24, width - 20, HubTheme.MUTED);
            }
        }
        for (int index = 0; index < visible.size(); index++) {
            int rowY = listY + index * (cardH + GAP);
            if (rowY + cardH <= pagerY) renderRow(graphics, font, visible.get(index), rowY);
        }
        if (pages > 1) HubTheme.textCenter(graphics, font, page + 1 + " / " + pages, left + width / 2, pagerY + 5, HubTheme.MUTED);
    }

    private void renderRow(GuiGraphicsExtractor graphics, Font font, Row row, int y) {
        Pill category = category(row.entry().category()), state = state(row.state());
        HubTheme.panel(graphics, left, y, width, cardH, HubTheme.CARD_ALT, HubTheme.BORDER);
        graphics.fill(left + 1, y + 5, left + 3, y + cardH - 5, category.foreground);
        int right = left + width - 8;
        int infoEdge = right - Math.max(font.width(state.label) + 18, 117);
        int pillW = HubTheme.badgeRight(graphics, font, category.label, infoEdge, y + 4, category.background, category.border, category.foreground);
        HubTheme.text(graphics, font, row.entry().name(), left + 9, y + 6, infoEdge - left - pillW - 15, HubTheme.TEXT);
        HubTheme.text(graphics, font, row.entry().summary(), left + 9, y + 19, infoEdge - left - 9, HubTheme.MUTED);
        HubTheme.text(graphics, font, dependencies(row), left + 9, y + 31, infoEdge - left - 9, HubTheme.MUTED);
        HubTheme.badgeRight(graphics, font, state.label, right, y + 4, state.background, state.border, state.foreground);
    }

    private static boolean pending(State state) {
        return state == State.PENDING_INSTALL || state == State.PENDING_UPDATE || state == State.PENDING_REMOVE;
    }
    private static int priority(String category) {
        return switch (category) { case "building" -> 0; case "core" -> 1; default -> 2; };
    }
    private static Pill category(String category) {
        return switch (category) {
            case "building" -> new Pill("自动建造必需", HubTheme.OP_BG, HubTheme.BORDER, HubTheme.OP_TEXT);
            case "core" -> new Pill("核心前置", HubTheme.ACCENT_BG, HubTheme.BORDER, HubTheme.ACCENT);
            default -> new Pill("推荐配套", HubTheme.CARD, HubTheme.BORDER, HubTheme.MUTED);
        };
    }
    private static Pill state(State state) {
        return switch (state) {
            case INSTALLED -> new Pill("已安装", HubTheme.SUCCESS_BG, HubTheme.BORDER, HubTheme.SUCCESS);
            case UPDATE_AVAILABLE -> new Pill("可更新", HubTheme.ACCENT_BG, HubTheme.BORDER, HubTheme.ACCENT);
            case NOT_INSTALLED -> new Pill("未安装", HubTheme.CARD, HubTheme.BORDER, HubTheme.MUTED);
            case UNSUPPORTED_GAME -> new Pill("不支持当前版本", HubTheme.CARD, HubTheme.BORDER, HubTheme.MUTED);
            case PENDING_INSTALL -> pendingPill("待安装 · 重启生效");
            case PENDING_UPDATE -> pendingPill("待更新 · 重启生效");
            case PENDING_REMOVE -> pendingPill("待卸载 · 重启生效");
        };
    }
    private static Pill pendingPill(String label) { return new Pill(label, HubTheme.WARN_BG, HubTheme.WARN_BORDER, HubTheme.WARN); }
}
