package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.GeneralData;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import dev.cloudflight.ui.widget.ToggleSwitch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Compact modal for configuring automatic inventory switching during self-repair. */
public final class RepairSettingsModal implements ModalDialog {
    private final FlightClient app;
    private final String server;
    private boolean autoSwitch;
    private String error = "";

    public RepairSettingsModal(FlightClient app) {
        this.app = app;
        this.server = app.serverScope();
        this.autoSwitch = app.general().settings(server).repair().autoSwitch();
    }

    @Override public String title() { return "修装备 · 选项"; }
    @Override public int preferredWidth() { return 360; }
    @Override public int preferredHeight() { return 184; }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        ToggleSwitch toggle = shell.widget(new ToggleSwitch("自动切换背包待修物品", x + w - 42, y + 16, autoSwitch, () -> {
            autoSwitch = !autoSwitch;
            shell.rebuildPreservingFocus();
        }));
        toggle.active = !app.repairing();
        toggle.tooltip("开启后轮流把背包中受损的经验修补物品拿到主手修复，结束后恢复原栏位");

        int half = (w - 24) / 2;
        HubButton save = shell.button("保存", x + 10, y + h - 28, half, 20, HubButton.Variant.PRIMARY, () -> save(shell));
        save.active = !app.repairing();
        shell.button("取消", x + 14 + half, y + h - 28, w - 24 - half, 20, HubButton.Variant.GHOST, shell::closeModal);
    }

    private void save(HubShellScreen shell) {
        try {
            if (app.repairing()) throw new IllegalStateException("请先停止修装备");
            if (!app.serverScope().equals(server)) throw new IllegalStateException("服务器已变化，请重新打开");
            GeneralData.Settings cur = app.general().settings(server);
            app.general().save(server, cur.repair(new GeneralData.RepairOptions(autoSwitch)));
            shell.showMessage("修装备设置已保存", false);
            shell.closeModal();
        } catch (Exception e) {
            error = FlightClient.message(e);
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        HubTheme.text(g, font, "自动切换背包待修物品", x + 12, y + 19, w - 64, HubTheme.TEXT);
        HubTheme.text(g, font, "• 仅切换背包物品，不脱下穿戴装备、不打开潜影盒", x + 12, y + 46, w - 24, HubTheme.MUTED);
        HubTheme.text(g, font, "• 修复等待期间临时放行首个传入请求（黑名单优先）", x + 12, y + 62, w - 24, HubTheme.MUTED);
        HubTheme.text(g, font, "• 站在原地等待即可，按 F8 随时停止并恢复栏位", x + 12, y + 78, w - 24, HubTheme.MUTED);
        String msg = !error.isEmpty() ? error : (app.repairing() ? "修复进行中，停止后方可更改选项" : "");
        if (!msg.isEmpty()) HubTheme.text(g, font, msg, x + 12, y + 104, w - 24, HubTheme.WARN);
    }
}
