package dev.cloudflight.ui.admin;

import com.google.gson.GsonBuilder;
import dev.cloudflight.FlightClient;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.warehouse.WarehouseResponseParser;
import dev.cloudflight.ui.widget.HubButton;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Dedicated Admin Console (only visible in top nav when the logged-in cloud account has admin privileges). */
public final class AdminView implements HubView {
    private final FlightClient app;
    private final HubWarehouse cloud;
    private HubShellScreen shell;
    private String commandText = "";
    private int lastRevision = -1;

    public AdminView(FlightClient app) {
        this.app = app;
        this.cloud = app.warehouse();
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        this.lastRevision = cloud.revision();
        int pad = 8;
        int cx = x + pad;
        int cy = y + 8;
        int cw = w - pad * 2;

        if (!cloud.admin()) return;

        // Top action strip: Refresh bot status + Recover pending craft + Copy JSON
        HubButton refreshBots = shell.button("刷新机器人状态", cx, cy, 104, 20, HubButton.Variant.PRIMARY,
            () -> run(() -> cloud.information("机器人")));
        refreshBots.active = !cloud.busy();

        HubButton recover = shell.button("恢复未结合成", cx + 108, cy, 92, 20, HubButton.Variant.SECONDARY,
            () -> run(() -> cloud.command("!合成恢复", true)));
        recover.active = !cloud.busy();

        if ("机器人".equals(cloud.lastInfoKind()) && cloud.lastInfoJson() != null) {
            shell.button("复制JSON", cx + cw - 60, cy, 60, 20, HubButton.Variant.GHOST, () -> {
                shell.setClipboard(new GsonBuilder().setPrettyPrinting().create().toJson(cloud.lastInfoJson()));
                shell.showMessage("已复制机器人状态 JSON", false);
            });
        }

        // Command dispatch row
        int cmdY = cy + 30;
        shell.editBox("admin-cmd", "输入让机器人发送的指令或聊天，例如 /home ck", commandText, cx + 8, cmdY + 22, cw - 86, 20, 160, v -> commandText = v);
        HubButton sendBtn = shell.button("发送指令", cx + cw - 72, cmdY + 22, 64, 20, HubButton.Variant.PRIMARY, () -> run(() -> {
            if (commandText.isBlank()) throw new IllegalArgumentException("请填写机器人需要发送的内容");
            cloud.command("!指令 " + commandText.strip(), true);
            shell.showMessage("已下发机器人指令", false);
        }));
        sendBtn.active = !cloud.busy();

        // Hotbar 1-9 switcher
        int hbY = cmdY + 58;
        int slotGap = 4;
        int slotW = Math.max(20, (cw - 16 - slotGap * 8) / 9);
        for (int i = 1; i <= 9; i++) {
            int slot = i;
            HubButton b = shell.button(Integer.toString(slot), cx + 8 + (i - 1) * (slotW + slotGap), hbY + 20, slotW, 20,
                HubButton.Variant.SECONDARY, () -> run(() -> {
                    cloud.command("!切换 " + slot, true);
                    shell.showMessage("已请求机器人切换到快捷栏 " + slot, false);
                }));
            b.active = !cloud.busy();
        }
    }

    private void run(ThrowingAction action) {
        try {
            action.run();
            shell.rebuildPreservingFocus();
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    @FunctionalInterface
    private interface ThrowingAction {
        void run() throws Exception;
    }

    @Override
    public void tick() {
        if (lastRevision != cloud.revision()) {
            lastRevision = cloud.revision();
            shell.rebuildPreservingFocus();
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int pad = 8;
        int cx = x + pad;
        int cy = y + 8;
        int cw = w - pad * 2;

        if (!cloud.admin()) {
            HubTheme.text(g, font, "当前登录账户没有云仓管理员权限。", cx + 8, cy + 12, cw - 16, HubTheme.MUTED);
            return;
        }

        // Command card
        int cmdY = cy + 30;
        HubTheme.card(g, font, cx, cmdY, cw, 50, "代发游戏指令 (!指令)", "目标机器人：" + (cloud.effectiveBot().isEmpty() ? "默认" : cloud.effectiveBot()));

        // Hotbar card
        int hbY = cmdY + 58;
        HubTheme.card(g, font, cx, hbY, cw, 48, "切换机器人快捷栏 (!切换 1–9)", null);

        // Bot status structured card
        int listY = hbY + 56;
        int listH = Math.max(40, (y + h - 8) - listY);
        HubTheme.card(g, font, cx, listY, cw, listH, "机器人在线状态", null);

        if ("机器人".equals(cloud.lastInfoKind()) && cloud.lastInfoJson() != null) {
            List<WarehouseResponseParser.InfoRow> rows = WarehouseResponseParser.parseInfo("机器人", cloud.lastInfoJson());
            int ry = listY + 24;
            for (WarehouseResponseParser.InfoRow row : rows) {
                if (ry + 24 > listY + listH - 4) break;
                HubTheme.panel(g, cx + 8, ry, cw - 16, 22, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
                HubTheme.text(g, font, row.primary() + (row.secondary().isEmpty() ? "" : "  ·  " + row.secondary()),
                    cx + 14, ry + 7, cw - 80, HubTheme.TEXT);
                if (!row.badge().isEmpty()) {
                    HubTheme.badgeRight(g, font, row.badge(), cx + cw - 14, ry + 4,
                        row.highlight() ? HubTheme.DANGER_BG : HubTheme.SUCCESS_BG,
                        row.highlight() ? HubTheme.DANGER_BORDER : HubTheme.ACCENT_BORDER,
                        row.highlight() ? HubTheme.DANGER : HubTheme.SUCCESS);
                }
                ry += 25;
            }
        } else {
            HubTheme.text(g, font, "点击上方「刷新机器人状态」查看当前在线机器人与任务负载。", cx + 10, listY + 28, cw - 20, HubTheme.MUTED);
        }
    }
}
