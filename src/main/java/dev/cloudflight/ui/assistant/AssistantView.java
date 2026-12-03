package dev.cloudflight.ui.assistant;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.FlightClient;
import dev.cloudflight.ui.flight.FlightView;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ToggleSwitch;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/**
 * Extensible Daily Assistant grid:
 * renders compact multi-column feature cards backed by AssistantRegistry so new features plug in seamlessly.
 * Also hosts the nested Auto-Flight sub-panel (marked 测试中).
 */
public final class AssistantView implements HubView {
    private static final int CARD_H = 66;
    private static final int CARD_GAP = 8;

    private final FlightClient app;
    private final HubSessionState state;
    private final AssistantRegistry registry;
    private FlightView flightView;

    private HubShellScreen shell;
    private List<AssistantFeature> visible = List.of();
    private KeyMapping bindingTarget;
    private String lastSearch = "";
    private int cols = 3;
    private int rows = 3;
    private int gridX, gridY, cardW;

    public AssistantView(FlightClient app, HubSessionState state) {
        this.app = app;
        this.state = state;
        this.registry = BuiltinAssistantFeatures.createDefault();
    }

    public AssistantRegistry registry() {
        return registry;
    }

    private FlightView ensureFlightView() {
        if (flightView == null) flightView = new FlightView(app, state);
        return flightView;
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        if (state.assistantFlightOpen || app.flying()) {
            state.assistantFlightOpen = true;
            ensureFlightView().init(shell, x, y, w, h);
            return;
        }

        int pad = 8;
        int cx = x + pad;
        int cy = y + 6;
        int cw = w - pad * 2;

        // Top compact filter bar
        lastSearch = state.assistantSearch;
        int searchW = Math.min(220, Math.max(120, cw - 110));
        shell.editBox("asst-search", "搜索助手功能…", state.assistantSearch, cx, cy, searchW, 19, 64, val -> {
            state.assistantSearch = val;
            state.assistantPage = 0;
        });

        visible = registry.filter(state.assistantSearch);
        cols = cw >= 560 ? 3 : (cw >= 350 ? 2 : 1);
        gridX = cx;
        gridY = cy + 26;
        cardW = (cw - CARD_GAP * (cols - 1)) / cols;
        int availH = Math.max(CARD_H, (y + h - 26) - gridY);
        rows = Math.max(1, (availH + CARD_GAP) / (CARD_H + CARD_GAP));

        int pageSize = Math.max(1, cols * rows);
        int pageCount = Math.max(1, (visible.size() + pageSize - 1) / pageSize);
        state.assistantPage = Math.max(0, Math.min(state.assistantPage, pageCount - 1));

        int start = state.assistantPage * pageSize;
        for (int i = start; i < Math.min(visible.size(), start + pageSize); i++) {
            AssistantFeature f = visible.get(i);
            int idx = i - start;
            int fx = gridX + (idx % cols) * (cardW + CARD_GAP);
            int fy = gridY + (idx / cols) * (CARD_H + CARD_GAP);
            mountFeatureCardWidgets(f, fx, fy, cardW, CARD_H);
        }

        if (pageCount > 1) {
            int pgy = y + h - 22;
            HubButton prev = shell.button("‹ 上一页", cx, pgy, 56, 18, HubButton.Variant.GHOST, () -> {
                state.assistantPage--;
                shell.rebuildPreservingFocus();
            });
            prev.active = state.assistantPage > 0;
            HubButton next = shell.button("下一页 ›", cx + cw - 56, pgy, 56, 18, HubButton.Variant.GHOST, () -> {
                state.assistantPage++;
                shell.rebuildPreservingFocus();
            });
            next.active = state.assistantPage + 1 < pageCount;
        }
    }

    private void mountFeatureCardWidgets(AssistantFeature f, int x, int y, int w, int h) {
        // Top-right: ToggleSwitch if toggleable (when no cornerBadge is occupying the top-right)
        if (f.hasToggle() && f.cornerBadge(app).isEmpty()) {
            ToggleSwitch sw = shell.widget(new ToggleSwitch(f.title(), x + w - 38, y + 7, f.isToggledOn(app), () -> f.onPrimaryAction(shell)));
            sw.tooltip(f.description());
        }

        // Bottom compact toolbar inside the card
        int by = y + h - 22;
        int rightEdge = x + w - 8;

        // Rightmost: settings button if present
        if (!f.settingsLabel().isEmpty()) {
            int sw = Math.max(36, shell.fontRenderer().width(f.settingsLabel()) + 12);
            shell.button(f.settingsLabel(), rightEdge - sw, by, sw, 17, HubButton.Variant.GHOST, () -> f.onOpenSettings(shell));
            rightEdge -= sw + 4;
        }

        // Action button if not a pure toggle
        String actLabel = f.actionLabel(app);
        if (!actLabel.isEmpty()) {
            int aw = Math.max(42, shell.fontRenderer().width(actLabel) + 14);
            HubButton.Variant variant = f.isRunning(app) ? HubButton.Variant.DANGER : HubButton.Variant.PRIMARY;
            HubButton actBtn = shell.button(actLabel, rightEdge - aw, by, aw, 17, variant, () -> f.onPrimaryAction(shell));
            actBtn.tooltip(f.description());
            rightEdge -= aw + 4;
        }

        // Left: compact keybind capsule if feature has a KeyMapping
        KeyMapping km = f.keyMapping(app);
        if (km != null) {
            String keyLabel = bindingTarget == km ? "请按键…" : (km.isUnbound() ? "未绑键" : km.getTranslatedKeyMessage().getString());
            int kw = Math.min(Math.max(0, rightEdge - (x + 8)), 74);
            if (kw >= 36) {
                HubButton bindBtn = shell.button(keyLabel, x + 8, by, kw, 17,
                    bindingTarget == km ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
                    () -> {
                        bindingTarget = (bindingTarget == km) ? null : km;
                        shell.rebuildPreservingFocus();
                    });
                bindBtn.tooltip("点击后按键绑定快捷键；Esc 取消，退格或 Delete 清除");
            }
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        if (state.assistantFlightOpen || app.flying()) {
            ensureFlightView().render(g, mx, my, partialTick, x, y, w, h);
            return;
        }

        Font font = Minecraft.getInstance().font;
        int pad = 8;
        int cx = x + pad;
        int cy = y + 6;
        int cw = w - pad * 2;

        HubTheme.textRight(g, font, "共 " + visible.size() + " 项功能 · 模块化可扩展", cx + cw, cy + 5, HubTheme.FAINT);

        int pageSize = Math.max(1, cols * rows);
        int start = state.assistantPage * pageSize;
        if (visible.isEmpty()) {
            HubTheme.text(g, font, "没有匹配的助手功能", gridX + 6, gridY + 12, cw - 12, HubTheme.MUTED);
        }
        for (int i = start; i < Math.min(visible.size(), start + pageSize); i++) {
            AssistantFeature f = visible.get(i);
            int idx = i - start;
            int fx = gridX + (idx % cols) * (cardW + CARD_GAP);
            int fy = gridY + (idx / cols) * (CARD_H + CARD_GAP);
            renderFeatureCard(g, font, f, fx, fy, cardW, CARD_H);
        }

        int pageCount = Math.max(1, (visible.size() + pageSize - 1) / pageSize);
        if (pageCount > 1) {
            HubTheme.textCenter(g, font, (state.assistantPage + 1) + " / " + pageCount, cx + cw / 2, y + h - 17, HubTheme.MUTED);
        }
    }

    private void renderFeatureCard(GuiGraphicsExtractor g, Font font, AssistantFeature f, int x, int y, int w, int h) {
        boolean active = f.isRunning(app) || (f.hasToggle() && f.isToggledOn(app));
        int border = active ? HubTheme.ACCENT_BORDER : HubTheme.BORDER;
        HubTheme.panel(g, x, y, w, h, HubTheme.CARD, border);

        // Top row: Icon + Title + Top-right Corner Badge (e.g. 测试中)
        HubTheme.icon(g, f.icon(), x + 8, y + 8, 14);
        String badge = f.cornerBadge(app);
        int rightReserved = !badge.isEmpty() ? (font.width(badge) + 16) : (f.hasToggle() ? 42 : 10);
        HubTheme.text(g, font, f.title(), x + 26, y + 10, Math.max(30, w - 28 - rightReserved), HubTheme.TEXT);

        if (!badge.isEmpty()) {
            HubTheme.badgeRight(g, font, badge, x + w - 6, y + 6, HubTheme.WARN_BG, HubTheme.WARN_BORDER, HubTheme.WARN);
        }

        // Compact 1-line dynamic status summary
        String status = f.statusSummary(app);
        int statusColor = f.isRunning(app) ? HubTheme.ACCENT : HubTheme.MUTED;
        HubTheme.text(g, font, status, x + 8, y + 27, w - 16, statusColor);

        // Thin divider above bottom micro action bar
        g.fill(x + 8, y + h - 26, x + w - 8, y + h - 25, HubTheme.BORDER_SUBTLE);
    }

    @Override
    public void tick() {
        if (state.assistantFlightOpen || app.flying()) {
            ensureFlightView().tick();
            return;
        }
        if (!state.assistantSearch.equals(lastSearch)) {
            lastSearch = state.assistantSearch;
            shell.rebuildPreservingFocus();
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (bindingTarget != null) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                bindingTarget = null;
                shell.rebuildPreservingFocus();
                return true;
            }
            try {
                InputConstants.Key key = (event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE)
                    ? InputConstants.UNKNOWN
                    : InputConstants.getKey(event);
                app.bind(bindingTarget, key);
                bindingTarget = null;
                shell.showMessage("快捷键已更新", false);
                shell.rebuildPreservingFocus();
            } catch (IllegalArgumentException e) {
                shell.showMessage(e.getMessage(), true);
            }
            return true;
        }
        if (state.assistantFlightOpen || app.flying()) {
            return ensureFlightView().keyPressed(event);
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (state.assistantFlightOpen || app.flying()) {
            return ensureFlightView().mouseScrolled(mx, my, horizontal, vertical);
        }
        int pageSize = Math.max(1, cols * rows);
        int pageCount = Math.max(1, (visible.size() + pageSize - 1) / pageSize);
        if (pageCount <= 1 || vertical == 0) return false;
        int next = Math.clamp(state.assistantPage + (vertical < 0 ? 1 : -1), 0, pageCount - 1);
        if (next != state.assistantPage) {
            state.assistantPage = next;
            shell.rebuildPreservingFocus();
        }
        return true;
    }

    @Override
    public void removed() {
        if (flightView != null) flightView.removed();
    }

    @Override
    public String statusText() {
        if (state.assistantFlightOpen || app.flying()) return ensureFlightView().statusText();
        if (!app.general().warning().isEmpty()) return app.general().warning();
        if (app.repairing()) return app.repairStatus();
        return "";
    }

    @Override
    public boolean statusError() {
        if (state.assistantFlightOpen || app.flying()) return ensureFlightView().statusError();
        return !app.general().warning().isEmpty();
    }
}
