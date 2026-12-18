package dev.cloudflight.ui.shell;

import dev.cloudflight.compat.MinecraftCompat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.FlightClient;
import dev.cloudflight.ui.admin.AdminView;
import dev.cloudflight.ui.assistant.AssistantView;
import dev.cloudflight.ui.building.BuildView;
import dev.cloudflight.ui.mods.ModsView;
import dev.cloudflight.ui.settings.SettingsView;
import dev.cloudflight.ui.settings.UpdateNoticeModal;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.warehouse.WarehouseView;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.HubDropdown;
import dev.cloudflight.ui.widget.ModalDialog;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Single unified screen for Muyu TSL Hub:
 * compact brand + top horizontal navigation bar + active view viewport + status footer + modal layer.
 */
public final class HubShellScreen extends Screen {
    public static final int TOP_BAR_H = 28;
    public static final int FOOTER_H = 22;

    private final FlightClient app;
    private final HubSessionState state;
    private final Object connection;
    private final Map<NavTab, HubView> views = new EnumMap<>(NavTab.class);

    private int shellX, shellY, shellW, shellH;
    private int viewX, viewY, viewW, viewH;
    private int modalX, modalY, modalW, modalH;

    private ModalDialog modal;
    private HubDropdown dropdown;
    private boolean releaseNoticeOffered;
    private String bannerText = "";
    private boolean bannerError = false;
    private long bannerUntil = 0L;
    private boolean lastAdmin;
    private int lastCartSize = -1;
    private boolean lastFlying;
    private boolean lastRepairing;

    public HubShellScreen(FlightClient app, HubSessionState state) {
        super(Component.literal("TSL Hub"));
        this.app = app;
        this.state = state;
        this.connection = net.minecraft.client.Minecraft.getInstance().getConnection();

        if (app.flying()) {
            state.activeTab = NavTab.ASSISTANT;
            state.assistantFlightOpen = true;
        } else if (app.repairing()) {
            state.activeTab = NavTab.ASSISTANT;
            state.assistantFlightOpen = false;
        }
        if (state.activeTab == NavTab.ADMIN && !app.warehouse().opAccess()) {
            state.activeTab = NavTab.WAREHOUSE;
        }

        views.put(NavTab.WAREHOUSE, new WarehouseView(app, state));
        views.put(NavTab.BUILDING, new BuildView());
        views.put(NavTab.ASSISTANT, new AssistantView(app, state));
        views.put(NavTab.MODS, new ModsView(app.mods()));
        views.put(NavTab.ADMIN, new AdminView(app));
        views.put(NavTab.SETTINGS, new SettingsView(app, state));
    }

    public FlightClient app() {
        return app;
    }

    public HubSessionState state() {
        return state;
    }

    public Font fontRenderer() {
        return font;
    }

    public String clipboard() {
        return minecraft == null ? "" : minecraft.keyboardHandler.getClipboard();
    }

    public void setClipboard(String value) {
        if (minecraft != null) minecraft.keyboardHandler.setClipboard(value == null ? "" : value);
    }

    public void showMessage(String message, boolean error) {
        this.bannerText = message == null ? "" : message;
        this.bannerError = error;
        this.bannerUntil = System.currentTimeMillis() + (error ? 8000L : 5000L);
    }

    public void clearBanner() {
        this.bannerText = "";
        this.bannerError = false;
    }

    public void openTab(NavTab tab) {
        if (app.flying() && tab != NavTab.ASSISTANT) {
            showMessage("自动飞行中已锁定页面切换，请先停止或按 F8 接管", true);
            return;
        }
        if (tab == NavTab.ADMIN && !app.warehouse().opAccess()) return;
        closeModalSilent();
        state.activeTab = tab;
        clearBanner();
        rebuildPreservingFocus();
    }

    public void openSettingsTab(HubSessionState.SettingsSubTab subTab) {
        if (app.flying()) {
            showMessage("飞行中无法修改设置，请先停止飞行", true);
            return;
        }
        state.settingsTab = subTab;
        openTab(NavTab.SETTINGS);
    }

    public void openModal(ModalDialog dialog) {
        dropdown = null;
        if (this.modal != null) this.modal.onDismiss();
        this.modal = dialog;
        rebuildWidgets();
    }

    public void closeModal() {
        if (this.modal != null) {
            this.modal.onDismiss();
            this.modal = null;
            rebuildWidgets();
        }
    }

    private void closeModalSilent() {
        if (this.modal != null) {
            this.modal.onDismiss();
            this.modal = null;
        }
    }

    public boolean hasModal() {
        return modal != null;
    }

    public void openDropdown(HubDropdown menu) {
        setFocused(null);
        dropdown = menu;
    }

    public <T extends AbstractWidget> T widget(T w) {
        return addRenderableWidget(w);
    }

    public HubButton button(String label, int x, int y, int w, int h, HubButton.Variant variant, Runnable action) {
        return addRenderableWidget(new HubButton(label, x, y, w, h, variant, action));
    }

    public EditBox editBox(String id, String hint, String value, int x, int y, int w, int h, int maxLen, Consumer<String> onChange) {
        EditBox box = new EditBox(font, x, y, Math.max(24, w), Math.max(16, h), Component.literal(id));
        box.setMaxLength(maxLen);
        box.setValue(value == null ? "" : value);
        box.setHint(Component.literal(hint));
        box.setResponder(onChange);
        return addRenderableWidget(box);
    }

    public void rebuildPreservingFocus() {
        String focusedId = getFocused() instanceof EditBox box ? box.getMessage().getString() : "";
        int cursor = getFocused() instanceof EditBox box ? box.getCursorPosition() : 0;
        rebuildWidgets();
        if (!focusedId.isEmpty()) {
            for (var child : children()) {
                if (child instanceof EditBox box && focusedId.equals(box.getMessage().getString())) {
                    setFocused(box);
                    int pos = Math.min(cursor, box.getValue().length());
                    box.setCursorPosition(pos);
                    box.setHighlightPos(pos);
                    break;
                }
            }
        }
    }

    private HubView currentView() {
        return views.getOrDefault(state.activeTab, views.get(NavTab.WAREHOUSE));
    }

    @Override
    protected void init() {
        dropdown = null;
        int marginX = width < 640 ? 4 : 10;
        int marginY = height < 340 ? 4 : 8;
        shellW = Math.min(960, width - marginX * 2);
        shellH = Math.min(580, height - marginY * 2);
        shellX = (width - shellW) / 2;
        shellY = (height - shellH) / 2;

        viewX = shellX + 1;
        viewY = shellY + TOP_BAR_H;
        viewW = shellW - 2;
        viewH = shellH - TOP_BAR_H - FOOTER_H;

        lastAdmin = app.warehouse().opAccess();
        lastCartSize = app.warehouse().cart().size();
        lastFlying = app.flying();
        lastRepairing = app.repairing();

        if (modal == null && !releaseNoticeOffered && app.updater().releaseNoticePending()) {
            releaseNoticeOffered = true; modal = new UpdateNoticeModal(app.updater());
        }
        if (modal != null) {
            int padW = shellW < 540 ? 10 : 28;
            int padH = shellH < 320 ? 10 : 28;
            modalW = Math.min(modal.preferredWidth(), Math.max(180, shellW - padW));
            modalH = Math.min(modal.preferredHeight(), Math.max(150, shellH - padH));
            modalX = shellX + (shellW - modalW) / 2;
            modalY = shellY + (shellH - modalH) / 2;
            button("×", modalX + modalW - 24, modalY + 5, 19, 18, HubButton.Variant.GHOST, this::closeModal);
            modal.init(this, modalX, modalY + 26, modalW, modalH - 26);
            return;
        }

        initTopBar();
        initFooterControls();
        currentView().init(this, viewX, viewY, viewW, viewH);
    }

    private void initTopBar() {
        boolean showAdmin = app.warehouse().opAccess();
        List<NavTab> tabs = new ArrayList<>();
        tabs.add(NavTab.WAREHOUSE);
        tabs.add(NavTab.BUILDING);
        tabs.add(NavTab.ASSISTANT);
        tabs.add(NavTab.MODS);
        if (showAdmin) tabs.add(NavTab.ADMIN);
        tabs.add(NavTab.SETTINGS);

        // Compact brand width on the left; keep name small so nav has plenty of room
        int brandReserved = shellW < 400 ? 54 : shellW < 540 ? 64 : 74;
        int closeW = 22;
        int availNavW = shellW - brandReserved - closeW - 14;
        int gap = shellW < 440 ? 3 : 5;
        int maxTabW = Math.clamp((availNavW - gap * (tabs.size()-1)) / tabs.size(), 1, 118);

        int tx = shellX + brandReserved;
        int ty = shellY + 4;
        for (NavTab tab : tabs) {
            boolean activeTab = (tab == state.activeTab);
            HubButton btn = button(
                tab.label(),
                tx,
                ty,
                maxTabW,
                20,
                activeTab ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.TAB,
                () -> openTab(tab)
            );
            if (maxTabW >= 86) btn.icon(tab.icon());
            else btn.tooltip(tab.label());
            if (tab == NavTab.WAREHOUSE && app.warehouse().cart().size() > 0 && maxTabW >= 70) {
                btn.badge(Integer.toString(app.warehouse().cart().size()), HubTheme.CARD_ALT, HubTheme.ACCENT);
            } else if (tab == NavTab.ASSISTANT && (app.flying() || app.repairing())) {
                btn.dot(true, app.flying() ? HubTheme.ACCENT : HubTheme.WARN);
            } else if (tab == NavTab.ADMIN && maxTabW >= 65) {
                btn.badge("OP", HubTheme.OP_BG, HubTheme.OP_TEXT);
            } else if (tab == NavTab.SETTINGS && app.updater().hasUpdate()) {
                btn.dot(true, HubTheme.SUCCESS);
            }
            if (app.flying() && tab != NavTab.ASSISTANT) {
                btn.active = false;
            }
            tx += maxTabW + gap;
        }

        HubButton closeBtn = button("×", shellX + shellW - closeW - 5, ty, closeW, 20, HubButton.Variant.GHOST, this::onClose);
        closeBtn.active = !app.flying();
        closeBtn.tooltip(app.flying() ? "自动飞行中已锁定关闭；请先停止或按 F8 接管" : "关闭面板 (Esc)");
    }

    private void initFooterControls() {
        int fy = shellY + shellH - FOOTER_H;
        if (app.flying() || app.repairing()) {
            button(
                app.flying() ? "停止飞行 (F8)" : "停止修装备 (F8)",
                shellX + shellW - 104,
                fy + 2,
                98,
                18,
                HubButton.Variant.DANGER,
                () -> {
                    app.stop();
                    showMessage("已交还手动操作", false);
                    rebuildWidgets();
                }
            );
        }
    }

    @Override
    public void tick() {
        if (minecraft == null || minecraft.player == null || minecraft.level == null || minecraft.getConnection() != connection) {
            if (minecraft != null) MinecraftCompat.setScreen(minecraft,null);
            return;
        }
        if (app.flying() && (state.activeTab != NavTab.ASSISTANT || !state.assistantFlightOpen)) {
            closeModalSilent();
            state.activeTab = NavTab.ASSISTANT;
            state.assistantFlightOpen = true;
            rebuildWidgets();
            return;
        }
        boolean adminNow = app.warehouse().opAccess();
        int cartNow = app.warehouse().cart().size();
        boolean flyingNow = app.flying();
        boolean repairingNow = app.repairing();
        if (adminNow != lastAdmin || cartNow != lastCartSize || flyingNow != lastFlying || repairingNow != lastRepairing) {
            if (state.activeTab == NavTab.ADMIN && !adminNow) state.activeTab = NavTab.WAREHOUSE;
            rebuildPreservingFocus();
            return;
        }
        if (modal != null) modal.tick();
        else if (dropdown == null) currentView().tick();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        g.fill(0, 0, width, height, HubTheme.BACKDROP);

        // Outer shell
        HubTheme.panel(g, shellX, shellY, shellW, shellH, HubTheme.SHELL, HubTheme.BORDER);

        // Top horizontal bar
        g.fill(shellX + 1, shellY + 1, shellX + shellW - 1, shellY + TOP_BAR_H, HubTheme.HEADER);
        g.fill(shellX + 1, shellY + TOP_BAR_H - 1, shellX + shellW - 1, shellY + TOP_BAR_H, HubTheme.BORDER);

        // Compact brand logo + small scaled "TSL Hub"
        HubTheme.icon(g, new ItemStack(Items.ENDER_EYE), shellX + 6, shellY + 8, 12);
        g.pose().pushMatrix();
        g.pose().translate(shellX + 21f, shellY + 11f);
        float brandScale = shellW < 540 ? 0.80f : 0.86f;
        g.pose().scale(brandScale);
        g.text(font, "TSL Hub", 0, 0, HubTheme.TEXT);
        g.pose().popMatrix();

        // Bottom unified status bar
        int fy = shellY + shellH - FOOTER_H;
        g.fill(shellX + 1, fy, shellX + shellW - 1, shellY + shellH - 1, HubTheme.FOOTER);
        g.fill(shellX + 1, fy, shellX + shellW - 1, fy + 1, HubTheme.BORDER);

        String status = resolveStatusText();
        boolean isErr = resolveStatusError();
        int dotColor = isErr ? HubTheme.DANGER : (app.flying() || app.repairing() ? HubTheme.WARN : HubTheme.ACCENT);
        g.fill(shellX + 9, fy + 9, shellX + 14, fy + 14, dotColor);
        int rightReserve;
        if (!app.flying() && !app.repairing()) {
            String rightMeta = shellW < 460 ? (app.dimensionLabel() + " · V/F8") : (app.dimensionLabel() + " · V 面板 · F8 停止 · by Muyu");
            rightReserve = font.width(rightMeta) + 14;
            HubTheme.textRight(g, font, rightMeta, shellX + shellW - 8, fy + 7, HubTheme.FAINT);
        } else {
            rightReserve = 164;
            HubTheme.textRight(g, font, "by Muyu", shellX + shellW - 110, fy + 7, HubTheme.FAINT);
        }
        HubTheme.text(g, font, status, shellX + 19, fy + 7, Math.max(40, shellW - rightReserve - 24), isErr ? HubTheme.WARN : HubTheme.MUTED);

        if (modal == null) {
            int px = dropdown == null ? mx : -1, py = dropdown == null ? my : -1;
            currentView().render(g, px, py, partialTick, viewX, viewY, viewW, viewH);
            super.extractRenderState(g, px, py, partialTick);
            if (dropdown != null) dropdown.render(g, mx, my, partialTick);
        } else {
            g.fill(shellX + 1, shellY + TOP_BAR_H, shellX + shellW - 1, fy, HubTheme.MODAL_SCRIM);
            HubTheme.panel(g, modalX, modalY, modalW, modalH, HubTheme.CARD, HubTheme.BORDER_HOVER);
            g.fill(modalX + 1, modalY + 1, modalX + modalW - 1, modalY + 26, HubTheme.HEADER);
            g.fill(modalX + 1, modalY + 25, modalX + modalW - 1, modalY + 26, HubTheme.BORDER);
            HubTheme.text(g, font, modal.title(), modalX + 10, modalY + 9, modalW - 40, HubTheme.TEXT);
            modal.render(g, mx, my, partialTick, modalX, modalY + 26, modalW, modalH - 26);
            super.extractRenderState(g, mx, my, partialTick);
        }
    }

    private String resolveStatusText() {
        if (!bannerText.isEmpty() && System.currentTimeMillis() < bannerUntil) return bannerText;
        String viewStatus = currentView().statusText();
        if (viewStatus != null && !viewStatus.isEmpty()) return viewStatus;
        if (app.flying()) return "自动飞行进行中 · 按 F8 随时手动接管";
        if (app.repairing()) return app.repairStatus();
        if (!app.notice().isEmpty()) return app.notice();
        return "TSL Hub 就绪";
    }

    private boolean resolveStatusError() {
        if (!bannerText.isEmpty() && System.currentTimeMillis() < bannerUntil) return bannerError;
        return currentView().statusError();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (dropdown == null) {
            boolean handled = super.mouseClicked(event, doubleClick);
            if (dropdown != null) setFocused(null);
            return handled;
        }
        var action = dropdown.click(event.x(), event.y(), event.button());
        dropdown = null;
        if (action != null) action.run();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (dropdown != null) return true;
        if (modal != null) {
            if (modal.mouseScrolled(mx, my, horizontal, vertical)) return true;
            return super.mouseScrolled(mx, my, horizontal, vertical);
        }
        if (currentView().mouseScrolled(mx, my, horizontal, vertical)) return true;
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (app.stopKey().matches(event)) {
            app.stop();
            showMessage("已交还手动操作", false);
            rebuildWidgets();
            return true;
        }
        if (modal != null) {
            if (modal.keyPressed(event)) return true;
            if (event.key() == InputConstants.KEY_ESCAPE) {
                closeModal();
                return true;
            }
            return super.keyPressed(event);
        }
        if (dropdown != null) {
            var action = dropdown.key(event.key());
            if (action != null) {
                dropdown = null;
                action.run();
            }
            return true;
        }
        if (currentView().keyPressed(event)) return true;
        return super.keyPressed(event);
    }

    @Override
    public void removed() {
        closeModalSilent();
        for (HubView view : views.values()) view.removed();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !app.flying();
    }

    @Override
    public void onClose() {
        if (dropdown != null) {
            dropdown = null;
            return;
        }
        if (modal != null) {
            closeModal();
            return;
        }
        if (!app.flying() && minecraft != null) {
            MinecraftCompat.setScreen(minecraft,null);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
