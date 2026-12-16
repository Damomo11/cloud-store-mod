package dev.cloudflight.ui.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.cloudflight.FlightClient;
import dev.cloudflight.HubCloudApi;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class AdminView implements HubView {
    private final HubWarehouse cloud;
    private HubShellScreen shell;
    private final BuildStoreView store;
    private boolean fleetSelected, showingStore;
    private boolean privateTab() {
        return (cloud.buildStore().paired() || cloud.privateMode()) && !(fleetSelected && cloud.admin());
    }
    private String selected = "", command = "";
    private int page, lastRevision;
    private long nextRefresh;

    public AdminView(FlightClient app) {
        cloud = app.warehouse();
        store = new BuildStoreView(cloud, () -> { fleetSelected = true; shell.rebuildPreservingFocus(); });
    }

    private JsonObject fleet() {
        return "机器人".equals(cloud.lastInfoKind()) ? cloud.lastInfoJson() : null;
    }
    private JsonArray rows() { return HubCloudApi.array(fleet(), "rows"); }
    private String value(JsonObject row, String key) { return HubCloudApi.text(row, key, ""); }
    private boolean flag(JsonObject row, String key) { return "true".equals(value(row, key)); }
    private JsonObject current() {
        for (var entry : rows()) {
            var row = entry.getAsJsonObject();
            if (selected.equals(value(row, "id"))) return row;
        }
        return null;
    }
    private String state(JsonObject row) {
        if (flag(row, "online") && flag(row, "enabled"))
            return flag(row, "busy") ? "执行中" : "待命";
        return switch (value(row, "status")) {
            case "disabled", "removed" -> "已停用";
            case "draining", "removing" -> "排空中";
            case "starting", "connecting", "logging_in" -> "连接中";
            case "auth_required" -> "待授权";
            default -> "离线";
        };
    }
    private void run(Runnable action) {
        try { action.run(); } catch (RuntimeException error) { shell.showMessage(FlightClient.message(error), true); }
    }
    private void refresh() {
        nextRefresh = System.currentTimeMillis() + 8000;
        run(() -> cloud.information("机器人"));
    }
    private int pageSize(int h) { return Math.max(1, (h - 58) / 21); }
    private int leftWidth(int w) { return Math.min(154, Math.max(76, w / 3)); }
    private void showPage(int delta, int size) {
        page += delta;
        selected = value(rows().get(page * size).getAsJsonObject(), "id");
        shell.rebuildPreservingFocus();
    }

    @Override public void init(HubShellScreen host, int x, int y, int w, int h) {
        shell = host;
        lastRevision = cloud.revision();
        showingStore = privateTab();
        if (showingStore) { store.init(host, x, y, w, h); return; }
        if (!cloud.admin()) return;
        if (cloud.buildStore().paired()) host.button("建造私仓", x + 50, y + 4, 58, 18, HubButton.Variant.SECONDARY,
            () -> { fleetSelected = false; shell.rebuildPreservingFocus(); });
        int size = pageSize(h), left = leftWidth(w);
        var rows = rows();
        if (current() == null && rows.size() > 0) selected = value(rows.get(0).getAsJsonObject(), "id");
        page = Math.min(page, Math.max(0, (rows.size() - 1) / size));
        host.button("刷新", x + 5, y + 4, 42, 18, HubButton.Variant.SECONDARY, this::refresh).active = !cloud.busy();
        for (int i = page * size; i < Math.min(rows.size(), (page + 1) * size); i++) {
            var row = rows.get(i).getAsJsonObject();
            String id = value(row, "id");
            host.button(value(row, "name") + " · " + state(row), x + 5, y + 27 + i % size * 21, left - 8, 19,
                id.equals(selected) ? HubButton.Variant.PRIMARY : HubButton.Variant.SECONDARY,
                () -> { selected = id; host.rebuildPreservingFocus(); });
        }
        if (rows.size() > size) {
            int py = y + h - 24;
            host.button("上一页", x + 5, py, (left - 10) / 2, 18, HubButton.Variant.GHOST, () -> showPage(-1, size)).active = page > 0;
            host.button("下一页", x + 5 + left / 2, py, (left - 10) / 2, 18, HubButton.Variant.GHOST, () -> showPage(1, size)).active = (page + 1) * size < rows.size();
        }
        var row = current();
        if (row == null) return;
        int dx = x + left + 6, dw = w - left - 12;
        boolean enabled = flag(row, "enabled");
        boolean idle = enabled && flag(row, "online") && !flag(row, "busy") && !cloud.busy();
        String name = value(row, "minecraftName"), id = value(row, "id");
        host.button(enabled ? "排空后停用" : "启用", dx + dw - 72, y + 4, 72, 18, HubButton.Variant.SECONDARY,
            () -> run(() -> cloud.setFleetEnabled(id, !enabled))).active = !cloud.busy();
        int controls = y + 88;
        host.editBox("admin-cmd", "指令或聊天", command, dx, controls, dw - 48, 18, 150, v -> command = v);
        host.button("发送", dx + dw - 45, controls, 45, 18, HubButton.Variant.PRIMARY, () -> run(() -> {
            if (command.isBlank()) throw new IllegalArgumentException("请填写机器人要发送的内容");
            cloud.fleetCommand(name, "!指令 " + command.strip());
        })).active = idle;
        int slotWidth = dw / 9;
        for (int slot = 1; slot <= 9; slot++) {
            int target = slot;
            host.button(String.valueOf(slot), dx + (slot - 1) * slotWidth, controls + 22, slotWidth - 1, 18,
                HubButton.Variant.SECONDARY, () -> run(() -> cloud.fleetCommand(name, "!切换 " + target))).active = idle;
        }
        if (h >= 156 && dw >= 168) host.button("复制状态", dx + dw - 62, controls + 44, 62, 18, HubButton.Variant.GHOST,
            () -> host.setClipboard(new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(fleet())));
        if (h >= 156) host.button("恢复全队合成", dx, controls + 44, Math.min(100, dw), 18,
            HubButton.Variant.GHOST, () -> run(() -> cloud.fleetCommand(name, "!合成恢复"))).active = flag(row, "online") && !cloud.busy();
    }

    @Override public String statusText() { return showingStore ? store.statusText() : ""; }
    @Override public boolean statusError() { return showingStore && store.statusError(); }
    @Override public void tick() {
        if (showingStore != privateTab()) { shell.rebuildPreservingFocus(); return; }
        if (showingStore) { store.tick(); return; }
        if (cloud.admin() && !cloud.busy() && System.currentTimeMillis() >= nextRefresh) refresh();
        if (lastRevision != cloud.revision()) shell.rebuildPreservingFocus();
    }
    @Override public void render(GuiGraphicsExtractor g, int mx, int my, float tick, int x, int y, int w, int h) {
        if (showingStore) { store.render(g,mx,my,tick,x,y,w,h); return; }
        Font font = Minecraft.getInstance().font;
        int left = leftWidth(w), dx = x + left + 6, dw = w - left - 12;
        if (!cloud.admin()) { HubTheme.text(g, font, "需要云仓管理员权限", x + 8, y + 8, w - 16, HubTheme.MUTED); return; }
        var row = current();
        if (!cloud.buildStore().paired()) HubTheme.text(g, font, rows().size() + " 台", x + 52, y + 9, left - 55, HubTheme.MUTED);
        if (row == null) { HubTheme.text(g, font, "等待机器人列表", dx, y + 10, dw, HubTheme.MUTED); return; }
        String actor = value(row, "actor"), task = value(row, "task"), target = value(row, "target");
        HubTheme.text(g, font, value(row, "name") + " · " + state(row), dx, y + 9, dw - 76, HubTheme.TEXT);
        String location = flag(row, "online") ? value(row, "dimension") + "  " + value(row, "position") : "离线";
        HubTheme.text(g, font, location, dx, y + 27, dw, HubTheme.MUTED);
        String details = flag(row, "online") ? "生命 " + value(row, "health") + "  饱食 " + value(row, "food") +
            "  背包 " + value(row, "usedSlots") + "/36  延迟 " + value(row, "ping") + "ms" : "";
        HubTheme.text(g, font, details, dx, y + 39, dw, HubTheme.TEXT);
        HubTheme.text(g, font, task.isEmpty() ? "当前无任务" : task + "  " + actor + "  " + value(row, "phase"), dx, y + 51, dw, HubTheme.TEXT);
        HubTheme.text(g, font, target.isEmpty() ? "" : target + " ×" + value(row, "quantity") + "  步骤 " +
            value(row, "step") + "/" + value(row, "steps"), dx, y + 63, dw, HubTheme.TEXT);
        HubTheme.text(g, font, "全队排队 " + value(fleet(), "queued") + "  可用于合成 " + value(fleet(), "craftCapacity"), dx, y + 75, dw, HubTheme.MUTED);
    }
}
