package dev.cloudflight.ui.settings;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.FlightClient;
import dev.cloudflight.FlightOptions;
import dev.cloudflight.HubCloudApi;
import dev.cloudflight.HubUpdater;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.ToggleSwitch;
import dev.cloudflight.ui.widget.UpdateHistoryList;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/**
 * Unified Settings & Updates center with 4 clean sub-tabs:
 * 1) 飞行参数  2) 云仓连接  3) 快捷键总览  4) 版本与更新
 */
public final class SettingsView implements HubView {
    private final FlightClient app;
    private final HubSessionState state;
    private final BuildSettings building;
    private HubShellScreen shell;

    // Flight draft fields
    private String durText, launchTickText, cruiseTickText;
    private boolean fastMode, launchAdaptive, cruiseAdaptive;

    // Cloud draft fields
    private String cloudEndpoint = "", cloudBot = "";
    private boolean cloudLoaded = false;

    private final UpdateHistoryScroll historyScroll=new UpdateHistoryScroll();
    private UpdateHistoryList historyList;
    private HubButton checkUpdateButton, downloadUpdateButton;

    // Keybind capture state
    private KeyMapping bindingTarget;

    public SettingsView(FlightClient app, HubSessionState state) {
        this.app = app;
        this.state = state;
        building=new BuildSettings(app);
        loadFlightFromOptions();
    }

    private void loadFlightFromOptions() {
        FlightOptions opt = app.options();
        durText = Integer.toString(opt.durabilityPercent());
        fastMode = opt.fastMode();
        launchTickText = Integer.toString(opt.launchCharge().ticks());
        cruiseTickText = Integer.toString(opt.cruiseCharge().ticks());
        launchAdaptive = opt.launchCharge().adaptive();
        cruiseAdaptive = opt.cruiseCharge().adaptive();
    }

    private void ensureCloudLoaded() {
        if (!cloudLoaded && app.warehouse().connected()) {
            cloudEndpoint = app.warehouse().preferences().endpoint;
            cloudBot = app.warehouse().preferences().bot;
            cloudLoaded = true;
        }
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        ensureCloudLoaded();

        int pad = 8;
        int cx = x + pad;
        int cy = y + 6;
        int cw = w - pad * 2;

        // Top 4 sub-tabs
        int sx = cx;
        int tabW = Math.min(78,(cw-16)/5);
        sx += subTab("飞行参数", HubSessionState.SettingsSubTab.FLIGHT, sx, cy, tabW, false) + 4;
        sx += subTab("云仓连接", HubSessionState.SettingsSubTab.CLOUD, sx, cy, tabW, false) + 4;
        sx += subTab("自动建造", HubSessionState.SettingsSubTab.BUILDING, sx, cy, tabW, false) + 4;
        sx += subTab("快捷键总览", HubSessionState.SettingsSubTab.KEYS, sx, cy, tabW, false) + 4;
        subTab("版本与更新", HubSessionState.SettingsSubTab.UPDATES, sx, cy, cw-(sx-cx), app.updater().hasUpdate());

        int bodyY = cy + 26;
        int bodyH = Math.max(80, (y + h - 8) - bodyY);
        switch (state.settingsTab) {
            case FLIGHT -> initFlight(cx, bodyY, cw, bodyH);
            case CLOUD -> initCloud(cx, bodyY, cw, bodyH);
            case BUILDING -> building.init(this,shell,cx,bodyY,cw,bodyH);
            case KEYS -> initKeys(cx, bodyY, cw, bodyH);
            case UPDATES -> initUpdates(cx, bodyY, cw, bodyH);
        }
    }

    private int subTab(String label, HubSessionState.SettingsSubTab tab, int x, int y, int w, boolean dot) {
        boolean active = state.settingsTab == tab;
        HubButton b = shell.button(label, x, y, w, 20, active ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST, () -> {
            bindingTarget = null;
            state.settingsTab = tab;
            shell.rebuildPreservingFocus();
        });
        if (dot) b.dot(true, HubTheme.SUCCESS);
        return w;
    }

    private void initFlight(int x, int y, int w, int h) {
        shell.button("恢复默认", x + w - 70, y + 6, 62, 18, HubButton.Variant.GHOST, () -> {
            durText = "20";
            launchTickText = "10";
            cruiseTickText = "26";
            fastMode = false;
            launchAdaptive = false;
            cruiseAdaptive = false;
            shell.rebuildPreservingFocus();
        });

        int half = (w - 28) / 2;
        int r1y = y + 32;
        // Durability stepper
        shell.button("−", x + 16, r1y + 24, 20, 20, HubButton.Variant.SECONDARY, () -> adjustDurability(-1));
        shell.editBox("set-dur", "20", durText, x + 39, r1y + 24, 42, 20, 3, v -> durText = v);
        shell.button("+", x + 84, r1y + 24, 20, 20, HubButton.Variant.SECONDARY, () -> adjustDurability(1));

        // Fast mode toggle
        ToggleSwitch fastSwitch = shell.widget(new ToggleSwitch("快速下降模式", x + w - 48, r1y + 10, fastMode, () -> {
            fastMode = !fastMode;
            shell.rebuildPreservingFocus();
        }));
        fastSwitch.tooltip("省去普通进近减速，直接俯冲落地；起飞前需背包携带原版不死图腾");

        // Launch & Cruise charge rows
        int r2y = r1y + 72;
        shell.button("固定间隔", x + 76, r2y + 24, 66, 20, !launchAdaptive ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
            launchAdaptive = false;
            shell.rebuildPreservingFocus();
        });
        shell.button("自适应", x + 146, r2y + 24, 58, 20, launchAdaptive ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
            launchAdaptive = true;
            shell.rebuildPreservingFocus();
        });
        shell.editBox("set-lt", "10", launchTickText, x + 258, r2y + 24, 46, 20, 3, v -> launchTickText = v);

        shell.button("固定间隔", x + 76, r2y + 50, 66, 20, !cruiseAdaptive ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
            cruiseAdaptive = false;
            shell.rebuildPreservingFocus();
        });
        shell.button("自适应", x + 146, r2y + 50, 58, 20, cruiseAdaptive ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
            cruiseAdaptive = true;
            shell.rebuildPreservingFocus();
        });
        shell.editBox("set-ct", "26", cruiseTickText, x + 258, r2y + 50, 46, 20, 3, v -> cruiseTickText = v);

        // Save button
        HubButton save = shell.button("保存飞行参数", x + w - 110, y + h - 28, 100, 22, HubButton.Variant.PRIMARY, this::saveFlight);
        save.active = !app.flying();
    }

    private void adjustDurability(int delta) {
        int cur;
        try { cur = Integer.parseInt(durText.strip()); } catch (NumberFormatException e) { cur = app.options().durabilityPercent(); }
        durText = Integer.toString(Math.max(1, Math.min(95, cur + delta)));
        shell.rebuildPreservingFocus();
    }

    private FlightOptions parseFlightOptions() {
        try {
            return new FlightOptions(
                Integer.parseInt(durText.strip()),
                fastMode,
                new FlightOptions.Charge(launchAdaptive ? FlightOptions.ChargeMode.ADAPTIVE : FlightOptions.ChargeMode.FIXED, Integer.parseInt(launchTickText.strip())),
                new FlightOptions.Charge(cruiseAdaptive ? FlightOptions.ChargeMode.ADAPTIVE : FlightOptions.ChargeMode.FIXED, Integer.parseInt(cruiseTickText.strip()))
            );
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("请输入有效整数：耐久 1–95%，蓄力 10–100 tick");
        }
    }

    private void saveFlight() {
        try {
            if (app.flying()) throw new IllegalStateException("飞行中不能更改参数，请先停止");
            app.data().options(parseFlightOptions());
            shell.showMessage("飞行参数已保存：" + app.options().launchCharge().label() + " / " + app.options().cruiseCharge().label(), false);
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    private void initCloud(int x, int y, int w, int h) {
        HubWarehouse cloud = app.warehouse();
        shell.editBox("set-ep", "云仓服务地址，例如 " + HubCloudApi.DEFAULT_ENDPOINT, cloudEndpoint, x + 12, y + 40, w - 24, 20, 512, v -> cloudEndpoint = v);
        shell.editBox("set-bot", "指定机器人 ID（留空使用云仓自动分配的机器人）", cloudBot, x + 12, y + 84, w - 24, 20, 32, v -> cloudBot = v);

        HubButton save = shell.button("保存连接设置", x + 12, y + 114, 112, 22, HubButton.Variant.PRIMARY, () -> {
            try {
                cloud.configure(cloudEndpoint, cloudBot);
                shell.showMessage("云仓连接设置已保存", false);
                shell.rebuildPreservingFocus();
            } catch (Exception e) {
                shell.showMessage(FlightClient.message(e), true);
            }
        });
        save.active = !cloud.busy();

        HubButton logout = shell.button("退出云仓登录", x + 130, y + 114, 102, 22, HubButton.Variant.DANGER, () -> {
            try {
                cloud.logout();
                shell.showMessage("已退出云仓登录", false);
                shell.rebuildPreservingFocus();
            } catch (Exception e) {
                shell.showMessage(FlightClient.message(e), true);
            }
        });
        logout.active = cloud.loggedIn() && !cloud.busy();

        // Warehouse item icon size slider (36-64 px)
        dev.cloudflight.ui.widget.CompactSlider sizeSlider = shell.widget(new dev.cloudflight.ui.widget.CompactSlider(
            x + 112,
            y + 150,
            160,
            20,
            dev.cloudflight.ui.warehouse.WarehouseScrollGrid.MIN_TILE_SIZE,
            dev.cloudflight.ui.warehouse.WarehouseScrollGrid.MAX_TILE_SIZE,
            cloud.tileSize(),
            null,
            sz -> {
                cloud.setTileSize(sz);
                shell.showMessage("仓库物品显示大小已设为 " + sz + " px", false);
            },
            sz -> "图标大小：" + sz + " px"
        ));
        sizeSlider.active = cloud.connected();
    }

    HubButton bindingButton(KeyMapping km,String prefix,int x,int y,int width){
        String label=bindingTarget==km?"请按新快捷键…":prefix+(km.isUnbound()?"未绑定":km.getTranslatedKeyMessage().getString());
        return shell.button(label,x,y,width,20,bindingTarget==km?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->{
            bindingTarget=bindingTarget==km?null:km;
            shell.rebuildPreservingFocus();
        });
    }
    private void initKeys(int x, int y, int w, int h) {
        KeyMapping[] mappings = {
            app.openKey(),
            app.stopKey(),
            app.comeKey(),
            app.travelKey(),
            app.repairKey()
        };
        for (int i = 0; i < mappings.length; i++) {
            KeyMapping km = mappings[i];
            int ry = y + 32 + i * 28;
            bindingButton(km,"",x+w-178,ry+2,114);
            HubButton clear = shell.button("清除", x + w - 58, ry + 2, 48, 20, HubButton.Variant.GHOST, () -> {
                app.bind(km, InputConstants.UNKNOWN);
                if (bindingTarget == km) bindingTarget = null;
                shell.showMessage("已清除快捷键绑定", false);
                shell.rebuildPreservingFocus();
            });
            clear.active = !km.isUnbound();
        }
    }

    private void initUpdates(int x, int y, int w, int h) {
        HubUpdater updater = app.updater();
        shell.widget(new ToggleSwitch("Beta 模式", x + w - 43, y + 42, updater.betaEnabled(), () -> {
            try {
                updater.setBetaEnabled(!updater.betaEnabled());
                shell.showMessage(updater.status(), false);
            } catch (Exception error) { shell.showMessage(FlightClient.message(error), true); }
            shell.rebuildPreservingFocus();
        }).tooltip("开启后接收正式版和测试版。关闭会取消待安装的测试版，已安装版本不会降级。"));
        int bw = (w - 36) / 3;
        checkUpdateButton = shell.button("立即检查更新", x + 12, y + 66, bw, 22, HubButton.Variant.PRIMARY, () -> {
            try { updater.check(); shell.showMessage("正在检查新版本…", false); }
            catch (Exception error) { shell.showMessage(FlightClient.message(error), true); }
        });
        downloadUpdateButton = shell.button("下载新版", x + 18 + bw, y + 66, bw, 22, HubButton.Variant.SECONDARY, () -> {
            try { updater.download(); shell.showMessage("开始下载更新包…", false); }
            catch (Exception error) { shell.showMessage(FlightClient.message(error), true); }
        });
        shell.button("打开插件管理 →", x + 24 + 2 * bw, y + 66, bw, 22, HubButton.Variant.GHOST,
            () -> shell.openTab(dev.cloudflight.ui.shell.NavTab.MODS));
        historyList=h>146?shell.widget(new UpdateHistoryList(x+12,y+124,w-24,h-134,shell.fontRenderer(),updater::history,historyScroll)):null;
        updateVersionButtons();
    }

    private void updateVersionButtons() {
        HubUpdater updater = app.updater();
        if (checkUpdateButton == null) return;
        checkUpdateButton.active = !updater.busy();
        downloadUpdateButton.active = !updater.busy() && !updater.latestVersion().isEmpty();
    }

    @Override
    public void tick() {
        if (state.settingsTab == HubSessionState.SettingsSubTab.UPDATES) updateVersionButtons();
        if (state.settingsTab == HubSessionState.SettingsSubTab.BUILDING) building.tick();
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int pad = 8;
        int cx = x + pad;
        int cy = y + 32;
        int cw = w - pad * 2;
        int ch = Math.max(80, (y + h - 8) - cy);

        switch (state.settingsTab) {
            case FLIGHT -> renderFlight(g, font, cx, cy, cw, ch);
            case CLOUD -> renderCloud(g, font, cx, cy, cw, ch);
            case BUILDING -> building.render(g,cx,cy,cw,ch);
            case KEYS -> renderKeys(g, font, cx, cy, cw, ch);
            case UPDATES -> renderUpdates(g, font, cx, cy, cw, ch);
        }
    }

    private void renderFlight(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubTheme.card(g, font, x, y, w, h, "飞行安全与蓄力参数", null);
        int half = (w - 28) / 2;
        int r1y = y + 32;
        HubTheme.panel(g, x + 10, r1y, half, 64, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
        HubTheme.text(g, font, "装备耐久保护下限 (%)", x + 16, r1y + 8, half - 12, HubTheme.TEXT);
        HubTheme.text(g, font, "1–95%", x + 110, r1y + 30, 60, HubTheme.MUTED);
        try {
            HubTheme.text(g, font, app.durabilityPreview(parseFlightOptions()), x + 16, r1y + 49, half - 12, HubTheme.ACCENT);
        } catch (IllegalArgumentException e) {
            HubTheme.text(g, font, e.getMessage(), x + 16, r1y + 49, half - 12, HubTheme.WARN);
        }

        int rx = x + 18 + half;
        int rw = w - 28 - half;
        HubTheme.panel(g, rx, r1y, rw, 64, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
        HubTheme.text(g, font, "快速下降模式", rx + 8, r1y + 12, rw - 52, HubTheme.TEXT);
        HubTheme.text(g, font, "确认落点后直接俯冲，省去悬停减速", rx + 8, r1y + 30, rw - 16, HubTheme.MUTED);
        HubTheme.text(g, font, "起飞前需背包携带原版不死图腾", rx + 8, r1y + 44, rw - 16, HubTheme.WARN);

        int r2y = r1y + 72;
        HubTheme.panel(g, x + 10, r2y, w - 20, 88, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
        HubTheme.text(g, font, "三叉戟蓄力策略（20 tick ≈ 1 秒，起飞时锁定快照）", x + 16, r2y + 8, w - 32, HubTheme.TEXT);
        HubTheme.text(g, font, "起飞阶段", x + 16, r2y + 30, 56, HubTheme.TEXT);
        HubTheme.text(g, font, "目标 tick", x + 210, r2y + 30, 46, HubTheme.MUTED);
        HubTheme.text(g, font, "巡航阶段", x + 16, r2y + 56, 56, HubTheme.TEXT);
        HubTheme.text(g, font, "目标 tick", x + 210, r2y + 56, 46, HubTheme.MUTED);
        HubTheme.text(g, font, "固定按本地 tick 释放；自适应按服务端时间推进 + RTT 学习余量释放。", x + 16, r2y + 74, w - 32, HubTheme.FAINT);
    }

    private void renderCloud(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubWarehouse cloud = app.warehouse();
        HubTheme.card(g, font, x, y, w, h, "云端仓库连接设置", cloud.loggedIn() ? "状态：已登录" : "状态：未登录");
        HubTheme.text(g, font, "云仓服务地址（按当前服务器与角色独立保存）", x + 12, y + 28, w - 24, HubTheme.MUTED);
        HubTheme.text(g, font, "自定义机器人 ID（可选，留空自动使用云仓分配机器人）", x + 12, y + 72, w - 24, HubTheme.MUTED);
        HubTheme.text(g, font, "仓库物品图标大小：", x + 12, y + 156, 98, HubTheme.TEXT);
        HubTheme.text(g, font, "当前生效机器人：" + (cloud.effectiveBot().isEmpty() ? "未获取" : cloud.effectiveBot())
            + " · 角色：" + (cloud.selfName().isEmpty() ? "—" : cloud.selfName()), x + 12, y + 184, w - 24, HubTheme.FAINT);
        HubTheme.text(g, font, "官方直连 " + HubCloudApi.DEFAULT_ENDPOINT + " · 域名 " + HubCloudApi.DOMAIN_ENDPOINT, x + 12, y + 198, w - 24, HubTheme.FAINT);
    }

    private void renderKeys(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubTheme.card(g, font, x, y, w, h, "TSL Hub 快捷键总览", "Esc 取消 · Backspace/Delete 清除");
        String[][] rows = {
            {"打开 TSL Hub 主面板", "默认 V"},
            {"紧急停止飞行 / 停止修装备 / 手动接管", "默认 F8"},
            {"切换「同意传送到我 (TPA)」开关", "即时生效"},
            {"切换「同意请求我过去 (TPAHere)」开关", "即时生效"},
            {"开始或停止「修自己装备」", "需站在安全地面"}
        };
        for (int i = 0; i < rows.length; i++) {
            int ry = y + 32 + i * 28;
            HubTheme.panel(g, x + 10, ry, w - 20, 24, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            HubTheme.text(g, font, rows[i][0], x + 16, ry + 5, w - 210, HubTheme.TEXT);
            HubTheme.text(g, font, rows[i][1], x + 16, ry + 14, w - 210, HubTheme.FAINT);
        }
    }

    private void renderUpdates(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubUpdater updater = app.updater();
        HubTheme.card(g, font, x, y, w, h, "版本与自动更新", "当前版本 v" + updater.current());
        HubTheme.text(g, font, updater.status(), x + 12, y + 28, w - 24, HubTheme.ACCENT);
        HubTheme.text(g, font, (updater.betaEnabled() ? "正式版和测试版" : "仅正式版") + " · 每分钟检查更新", x + 12, y + 46, w - 130, HubTheme.MUTED);
        HubTheme.text(g, font, "Beta 模式", x + w - 105, y + 46, 60, updater.betaEnabled() ? HubTheme.ACCENT : HubTheme.MUTED);
        HubTheme.text(g,font,"版本更新记录 · 已显示 "+historyScroll.shown(updater.history().size())+" / "+updater.history().size()+" 个",x+12,y+105,w-24,HubTheme.TEXT);
        if(historyList==null)HubTheme.text(g,font,"放大窗口后可滚动查看更新记录",x+12,y+124,w-24,HubTheme.MUTED);
    }

    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){
        return state.settingsTab==HubSessionState.SettingsSubTab.UPDATES&&historyList!=null&&historyList.mouseScrolled(mx,my,horizontal,vertical);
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
                shell.showMessage("快捷键已保存", false);
                shell.rebuildPreservingFocus();
            } catch (IllegalArgumentException e) {
                shell.showMessage(e.getMessage(), true);
            }
            return true;
        }
        return false;
    }
}
