package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.GeneralData;
import dev.cloudflight.TeleportRequests;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Centered modal for editing a single teleport direction's whitelist/blacklist and mode. */
public final class TeleportListModal implements ModalDialog {
    private final FlightClient app;
    private final String server;
    private final TeleportRequests.Direction direction;
    private GeneralData.Mode mode;
    private final List<String> white;
    private final List<String> black;
    private boolean editingWhite = true;
    private String inputValue = "";
    private String error = "";
    private int page = 0;
    private int rowsPerPage = 5;

    public TeleportListModal(FlightClient app, TeleportRequests.Direction direction) {
        this.app = app;
        this.server = app.serverScope();
        this.direction = direction;
        GeneralData.Rule rule = app.general().settings(server).rule(direction);
        this.mode = rule.mode();
        this.white = new ArrayList<>(rule.whitelist());
        this.black = new ArrayList<>(rule.blacklist());
    }

    @Override
    public String title() {
        return (direction == TeleportRequests.Direction.COME ? "同意传送到我 (TPA)" : "同意请求我过去 (TPAHere)") + " · 名单设置";
    }

    @Override
    public int preferredWidth() {
        return 420;
    }

    @Override
    public int preferredHeight() {
        return 292;
    }

    private List<String> activeList() {
        return editingWhite ? white : black;
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        int px = x + 10;
        int pw = w - 20;

        shell.button(
            mode == GeneralData.Mode.WHITELIST ? "当前：白名单模式（仅同意白名单内玩家）" : "当前：黑名单模式（同意黑名单以外玩家）",
            px, y + 8, pw, 20, HubButton.Variant.SECONDARY,
            () -> {
                mode = mode == GeneralData.Mode.WHITELIST ? GeneralData.Mode.BLACKLIST : GeneralData.Mode.WHITELIST;
                shell.rebuildPreservingFocus();
            }
        );

        int half = (pw - 4) / 2;
        shell.button("白名单 (" + white.size() + ")", px, y + 32, half, 20,
            editingWhite ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
            () -> { editingWhite = true; page = 0; shell.rebuildPreservingFocus(); });
        shell.button("黑名单 (" + black.size() + ")", px + half + 4, y + 32, pw - half - 4, 20,
            !editingWhite ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
            () -> { editingWhite = false; page = 0; shell.rebuildPreservingFocus(); });

        shell.editBox("tp-id", "输入玩家 ID（支持空格/逗号批量添加）", inputValue, px, y + 56, pw - 58, 20, 256, v -> inputValue = v);
        shell.button("添加", px + pw - 54, y + 56, 54, 20, HubButton.Variant.PRIMARY, () -> addIds(shell));

        int listTop = y + 82;
        int listH = Math.max(40, h - 134);
        rowsPerPage = Math.max(1, listH / 22);
        List<String> list = activeList();
        int pageCount = Math.max(1, (list.size() + rowsPerPage - 1) / rowsPerPage);
        page = Math.max(0, Math.min(page, pageCount - 1));

        int start = page * rowsPerPage;
        for (int i = start; i < Math.min(list.size(), start + rowsPerPage); i++) {
            String name = list.get(i);
            int ry = listTop + (i - start) * 22;
            shell.button("移除", px + pw - 44, ry, 44, 19, HubButton.Variant.DANGER, () -> {
                list.remove(name);
                shell.rebuildPreservingFocus();
            });
        }

        int py = y + h - 50;
        if (pageCount > 1) {
            HubButton prev = shell.button("‹ 上一页", px, py, 56, 18, HubButton.Variant.GHOST, () -> { page--; shell.rebuildPreservingFocus(); });
            prev.active = page > 0;
            HubButton next = shell.button("下一页 ›", px + pw - 56, py, 56, 18, HubButton.Variant.GHOST, () -> { page++; shell.rebuildPreservingFocus(); });
            next.active = page + 1 < pageCount;
        }

        int fy = y + h - 26;
        shell.button("保存设置", px, fy, half, 20, HubButton.Variant.PRIMARY, () -> save(shell));
        shell.button("取消", px + half + 4, fy, pw - half - 4, 20, HubButton.Variant.GHOST, shell::closeModal);
    }

    private void addIds(HubShellScreen shell) {
        try {
            List<String> parsed = GeneralData.parseList(inputValue);
            if (parsed.isEmpty()) throw new IllegalArgumentException("请输入至少一个玩家 ID");
            List<String> list = activeList();
            for (String id : parsed) {
                if (list.size() >= 256) throw new IllegalArgumentException("每份名单最多 256 个玩家 ID");
                if (!list.contains(id)) list.addFirst(id);
            }
            inputValue = "";
            error = "";
            page = 0;
            shell.rebuildPreservingFocus();
        } catch (IllegalArgumentException e) {
            error = e.getMessage();
        }
    }

    private void save(HubShellScreen shell) {
        try {
            if (!app.serverScope().equals(server)) throw new IllegalStateException("服务器已变化，请重新打开设置");
            GeneralData.Settings current = app.general().settings(server);
            GeneralData.Rule updated = new GeneralData.Rule(current.rule(direction).enabled(), mode, white, black);
            app.general().save(server, current.rule(direction, updated));
            shell.showMessage("传送名单设置已保存", false);
            shell.closeModal();
        } catch (Exception e) {
            error = FlightClient.message(e);
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int px = x + 10;
        int pw = w - 20;
        int listTop = y + 82;
        List<String> list = activeList();
        if (list.isEmpty()) {
            HubTheme.text(g, font, "当前名单为空 · 黑名单始终优先拦截 · ID 不区分大小写", px + 4, listTop + 6, pw - 8, HubTheme.MUTED);
        } else {
            int start = page * rowsPerPage;
            for (int i = start; i < Math.min(list.size(), start + rowsPerPage); i++) {
                int ry = listTop + (i - start) * 22;
                HubTheme.panel(g, px, ry, pw - 48, 19, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
                HubTheme.text(g, font, list.get(i), px + 8, ry + 5, pw - 62, HubTheme.TEXT);
            }
        }
        int pageCount = Math.max(1, (list.size() + rowsPerPage - 1) / rowsPerPage);
        if (pageCount > 1) {
            HubTheme.textCenter(g, font, (page + 1) + " / " + pageCount, x + w / 2, y + h - 45, HubTheme.MUTED);
        }
        String warn = !error.isEmpty() ? error : app.general().warning();
        if (!warn.isEmpty()) {
            HubTheme.text(g, font, warn, px, y + h - 38, pw, HubTheme.WARN);
        }
    }
}
