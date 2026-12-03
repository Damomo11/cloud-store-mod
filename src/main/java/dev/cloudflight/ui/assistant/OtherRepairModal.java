package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Compact modal to trigger !修装备 <player> using the default cloud warehouse's experience bottles. */
public final class OtherRepairModal implements ModalDialog {
    private final FlightClient app;
    private String playerId = "";
    private String error = "";

    public OtherRepairModal(FlightClient app) {
        this.app = app;
    }

    @Override public String title() { return "帮指定玩家修装备"; }
    @Override public int preferredWidth() { return 340; }
    @Override public int preferredHeight() { return 154; }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        shell.editBox("repair-other-id", "输入目标玩家 ID (3-16位)", playerId, x + 12, y + 36, w - 24, 20, 16, v -> {
            playerId = v;
            error = "";
        });
        int half = (w - 28) / 2;
        shell.button("发送修装备指令", x + 12, y + h - 28, half, 20, HubButton.Variant.PRIMARY, () -> send(shell));
        shell.button("取消", x + 16 + half, y + h - 28, w - 28 - half, 20, HubButton.Variant.GHOST, shell::closeModal);
    }

    private void send(HubShellScreen shell) {
        try {
            HubWarehouse cloud = app.warehouse();
            HubWarehouse.player(playerId.strip());
            if (!cloud.loggedIn()) throw new IllegalStateException("请先在「云端仓库」登录账号");
            if (!cloud.owner().equals(cloud.defaultOwner())) {
                throw new IllegalStateException("当前所选仓库不是默认仓库，请先设为默认仓库");
            }
            cloud.command("!修装备 " + playerId.strip(), false);
            shell.showMessage("已向机器人发送：!修装备 " + playerId.strip(), false);
            shell.closeModal();
        } catch (Exception e) {
            error = FlightClient.message(e);
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        String wh = app.warehouse().loggedIn() ? app.warehouse().ownerLabel() : "未登录云仓";
        HubTheme.text(g, font, "消耗当前默认仓库的经验瓶（" + wh + "）", x + 12, y + 14, w - 24, HubTheme.MUTED);
        if (!error.isEmpty()) {
            HubTheme.text(g, font, error, x + 12, y + 68, w - 24, HubTheme.WARN);
        }
    }
}
