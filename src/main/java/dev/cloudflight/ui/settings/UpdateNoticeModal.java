package dev.cloudflight.ui.settings;

import dev.cloudflight.HubUpdater;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ModalDialog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Show the installed release once on first opening the hub after installation or upgrade. */
public final class UpdateNoticeModal implements ModalDialog {
    private final HubUpdater updater;
    private final HubUpdater.UpdateRecord release;
    private final boolean firstOpen;
    private HubShellScreen shell;
    private List<String> lines = List.of();
    private int page, rows;

    public UpdateNoticeModal(HubUpdater updater) {
        this.updater = updater; release = updater.currentRelease(); firstOpen = updater.firstOpen();
    }
    @Override public String title() { return (firstOpen ? "欢迎使用 TSL Hub · v" : "TSL Hub 已更新至 v") + release.version(); }
    @Override public int preferredWidth() { return 420; }
    @Override public int preferredHeight() { return 250; }
    @Override public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        List<String> wrapped = new ArrayList<>();
        for (String note : release.notes().lines().filter(line -> !line.isBlank()).limit(6).toList()) {
            String rest = "• " + note;
            while (!rest.isEmpty()) {
                String part = shell.fontRenderer().plainSubstrByWidth(rest, Math.max(32, w - 32));
                if (part.isEmpty()) break;
                wrapped.add(part); rest = rest.substring(part.length());
            }
            wrapped.add("");
        }
        lines = List.copyOf(wrapped); rows = Math.max(1, (h - 60) / 13);
        int pages = Math.max(1, (lines.size() + rows - 1) / rows);
        page = Math.max(0, Math.min(page, pages - 1));
        int by = y + h - 28;
        shell.button("更新记录", x + 12, by, 76, 20, HubButton.Variant.SECONDARY, () -> {
            shell.closeModal(); shell.openSettingsTab(HubSessionState.SettingsSubTab.UPDATES);
        });
        shell.button("我知道了", x + w - 96, by, 84, 20, HubButton.Variant.PRIMARY, shell::closeModal);
        if (pages > 1) {
            HubButton previous = shell.button("‹", x + w / 2 - 32, by, 26, 20, HubButton.Variant.GHOST, () -> { page--; shell.rebuildPreservingFocus(); });
            previous.active = page > 0;
            HubButton next = shell.button("›", x + w / 2 + 6, by, 26, 20, HubButton.Variant.GHOST, () -> { page++; shell.rebuildPreservingFocus(); });
            next.active = page + 1 < pages;
        }
    }
    @Override public void render(GuiGraphicsExtractor g, int mx, int my, float tick, int x, int y, int w, int h) {
        HubTheme.text(g, shell.fontRenderer(), "本次更新" + (release.date().isEmpty() ? "" : " · " + release.date()), x + 16, y + 10, w - 32, HubTheme.ACCENT);
        int start = page * rows;
        for (int i = start; i < Math.min(lines.size(), start + rows); i++)
            HubTheme.text(g, shell.fontRenderer(), lines.get(i), x + 16, y + 30 + (i - start) * 13, w - 32, HubTheme.TEXT);
    }
    @Override public void onDismiss() {
        try { updater.acknowledgeReleaseNotice(); }
        catch (IOException error) { if (shell != null) shell.showMessage("版本说明已显示，但提示记录保存失败", true); }
    }
}
