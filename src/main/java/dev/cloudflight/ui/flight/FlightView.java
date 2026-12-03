package dev.cloudflight.ui.flight;

import dev.cloudflight.FlightClient;
import dev.cloudflight.FlightController;
import dev.cloudflight.FlightData;
import dev.cloudflight.FlightEstimate;
import dev.cloudflight.SpeedDiagnostics;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Auto-Flight sub-panel nested inside Daily Assistant (marked with a 测试中 badge).
 * Shows a two-column target + saved places workspace while idle, and switches to an embedded telemetry dashboard while flying.
 */
public final class FlightView implements HubView {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private record Entry(String id, String name, FlightData.Point point, String detail, boolean automaticHeight) {}

    private final FlightClient app;
    private final HubSessionState state;
    private final String scope;

    private HubShellScreen shell;
    private boolean showFavorites = true;
    private String xValue = "", yValue = "", zValue = "", nameValue = "", editingId;
    private double heightHint = 256.0;
    private boolean automaticHeight = true;
    private String search = "";
    private String lastSearch = "";
    private int listPage = 0;
    private int rowsPerPage = 5;
    private EditBox yInput;
    private List<Entry> visibleEntries = List.of();

    public FlightView(FlightClient app, HubSessionState state) {
        this.app = app;
        this.state = state;
        this.scope = app.scope();
        FlightData.Context ctx = app.data().context(scope);
        this.automaticHeight = ctx.automaticHeight();
        FlightData.Point pt = ctx.draft == null ? app.position() : ctx.draft;
        setDraft(pt, ctx.draftName);
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        this.yInput = null;
        int pad = 8;
        int hx = x + pad;
        int hy = y + 6;
        int cw = w - pad * 2;

        // Top sub-header: back to Assistant + title + 测试中 badge
        HubButton back = shell.button("‹ 返回日常助手", hx, hy, 88, 19, HubButton.Variant.GHOST, () -> {
            if (app.flying()) {
                shell.showMessage("飞行中已锁定页面，请先停止飞行", true);
                return;
            }
            saveDraftSilent();
            state.assistantFlightOpen = false;
            shell.rebuildPreservingFocus();
        });
        back.active = !app.flying();

        int bodyY = hy + 25;
        int bodyH = Math.max(80, (y + h - 6) - bodyY);

        if (app.flying()) {
            initTelemetry(hx, bodyY, cw, bodyH);
        } else {
            initStandby(hx, bodyY, cw, bodyH);
        }
    }

    private void initTelemetry(int x, int y, int w, int h) {
        // Primary stop button is also in the shell footer, plus a prominent button here
        shell.button("停止自动飞行 / 手动接管 (F8)", x + w - 176, y + 8, 166, 22, HubButton.Variant.DANGER, () -> {
            app.stop();
            shell.showMessage("已交还手动操作（注意惯性滑翔）", false);
            shell.rebuildPreservingFocus();
        });
    }

    private void initStandby(int x, int y, int w, int h) {
        boolean split = w >= 540;
        int leftW = split ? (int) (w * 0.58) : w;
        int rightX = x + leftW + 8;
        int rightW = w - leftW - 8;

        // Left card header actions: 填入当前 / 粘贴坐标
        shell.button("填入当前", x + leftW - 116, y + 6, 52, 18, HubButton.Variant.GHOST, () -> {
            editingId = null;
            setDraft(app.position(), "");
            shell.showMessage("已填入当前位置", false);
            shell.rebuildPreservingFocus();
        });
        shell.button("粘贴坐标", x + leftW - 60, y + 6, 52, 18, HubButton.Variant.GHOST, this::pasteCoordinates);

        // X / Y / Z inputs
        int innerW = leftW - 16;
        int colW = (innerW - 8) / 3;
        int iy = y + 40;
        shell.editBox("fl-x", "X", xValue, x + 8, iy, colW, 20, 32, v -> xValue = v);
        yInput = shell.editBox("fl-y", automaticHeight ? "自动识别" : "落地脚部 Y", automaticHeight ? "自动识别" : yValue,
            x + 8 + colW + 4, iy, colW - 36, 20, 32, v -> { if (!automaticHeight) yValue = v; });
        yInput.setEditable(!automaticHeight);
        HubButton autoBtn = shell.button(automaticHeight ? "自动" : "手动", x + 8 + colW + 4 + colW - 34, iy, 34, 20,
            automaticHeight ? HubButton.Variant.PRIMARY : HubButton.Variant.SECONDARY,
            () -> {
                automaticHeight = !automaticHeight;
                shell.rebuildPreservingFocus();
            });
        autoBtn.tooltip(automaticHeight ? "自动识别目标 3×3 平坦落地面" : "手动指定落地后脚部 Y（不是巡航高度）");
        shell.editBox("fl-z", "Z", zValue, x + 8 + (colW + 4) * 2, iy, innerW - (colW + 4) * 2, 20, 32, v -> zValue = v);

        // Name + Favorite
        int ny = iy + 36;
        int favBtnW = editingId == null ? 68 : 82;
        shell.editBox("fl-name", "坐标名称（可选）", nameValue, x + 8, ny, innerW - favBtnW - 4, 20, 32, v -> nameValue = v);
        shell.button(editingId == null ? "收藏坐标" : "保存修改", x + leftW - 8 - favBtnW, ny, favBtnW, 20, HubButton.Variant.SECONDARY, this::saveFavorite);

        // Quick parameter strip button -> Settings -> Flight
        int paramY = y + h - 58;
        if (paramY >= ny + 66) {
            shell.button("调整参数", x + leftW - 64, paramY + 3, 52, 18, HubButton.Variant.GHOST,
                () -> shell.openSettingsTab(HubSessionState.SettingsSubTab.FLIGHT));
        }

        // Bottom primary action bar
        int ay = y + h - 28;
        shell.button("检查起飞", x + 8, ay, 66, 22, HubButton.Variant.SECONDARY, this::checkPreflight);
        shell.button("记入历史", x + 78, ay, 60, 22, HubButton.Variant.GHOST, this::recordHistory);
        shell.button("开始自动飞行", x + 142, ay, Math.max(70, leftW - 150), 22, HubButton.Variant.PRIMARY, this::startFlight);

        // Right card: Favorites & History
        if (split) {
            int rw = rightW - 16;
            int half = (rw - 4) / 2;
            FlightData.Context ctx = app.data().context(scope);
            shell.button("收藏 (" + ctx.favorites.size() + ")", rightX + 8, y + 8, half, 19,
                showFavorites ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST,
                () -> { showFavorites = true; listPage = 0; shell.rebuildPreservingFocus(); });
            shell.button("历史 (" + ctx.history.size() + ")", rightX + 8 + half + 4, y + 8, rw - half - 4, 19,
                !showFavorites ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST,
                () -> { showFavorites = false; listPage = 0; shell.rebuildPreservingFocus(); });

            lastSearch = search;
            shell.editBox("fl-search", "搜索地点名称或坐标…", search, rightX + 8, y + 32, rw, 19, 64, v -> {
                search = v;
                listPage = 0;
            });

            visibleEntries = filteredEntries();
            int listTop = y + 56;
            int listH = Math.max(30, h - 86);
            rowsPerPage = Math.max(1, listH / 32);
            int pageCount = Math.max(1, (visibleEntries.size() + rowsPerPage - 1) / rowsPerPage);
            listPage = Math.max(0, Math.min(listPage, pageCount - 1));

            int start = listPage * rowsPerPage;
            for (int i = start; i < Math.min(visibleEntries.size(), start + rowsPerPage); i++) {
                Entry entry = visibleEntries.get(i);
                int ry = listTop + (i - start) * 32;
                boolean isEditing = showFavorites && entry.id().equals(editingId);
                HubButton pick = shell.button(
                    (showFavorites ? "★ " : "") + entry.name(),
                    rightX + 8, ry, rw - 24, 28,
                    isEditing ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
                    () -> {
                        automaticHeight = entry.automaticHeight();
                        setDraft(entry.point(), entry.name());
                        editingId = showFavorites ? entry.id() : null;
                        shell.showMessage("已载入坐标：" + entry.name(), false);
                        shell.rebuildPreservingFocus();
                    }
                );
                pick.tooltip(entry.name() + "\n" + formatCoords(entry.point(), entry.automaticHeight()) + "\n" + entry.detail());

                shell.button("×", rightX + rightW - 28, ry, 20, 28, HubButton.Variant.GHOST, () -> {
                    try {
                        app.data().delete(scope, entry.id(), showFavorites);
                        if (entry.id().equals(editingId)) editingId = null;
                        shell.showMessage("已删除记录", false);
                        shell.rebuildPreservingFocus();
                    } catch (Exception e) {
                        shell.showMessage(FlightClient.message(e), true);
                    }
                });
            }

            int pgy = y + h - 24;
            HubButton prev = shell.button("‹", rightX + 8, pgy, 24, 18, HubButton.Variant.GHOST, () -> { listPage--; shell.rebuildPreservingFocus(); });
            prev.active = listPage > 0;
            HubButton next = shell.button("›", rightX + rightW - 32, pgy, 24, 18, HubButton.Variant.GHOST, () -> { listPage++; shell.rebuildPreservingFocus(); });
            next.active = listPage + 1 < pageCount;
        }
    }

    private List<Entry> filteredEntries() {
        String filter = search.strip().toLowerCase(Locale.ROOT);
        List<Entry> result = new ArrayList<>();
        FlightData.Context ctx = app.data().context(scope);
        if (showFavorites) {
            for (FlightData.Place p : ctx.favorites) {
                result.add(new Entry(p.id(), p.name(), p.point(), "当前服务器 · " + app.dimensionLabel(), p.automaticHeight()));
            }
        } else {
            for (FlightData.Visit v : ctx.history) {
                String det = DATE.format(Instant.ofEpochMilli(v.at())) + " · " + v.result()
                    + (v.seconds() > 0 ? " · " + FlightEstimate.duration(v.seconds()) : "");
                result.add(new Entry(v.id(), v.name(), v.point(), det, v.automaticHeight()));
            }
        }
        if (filter.isEmpty()) return result;
        return result.stream().filter(e -> (e.name() + " " + formatCoords(e.point(), e.automaticHeight()) + " " + e.detail())
            .toLowerCase(Locale.ROOT).contains(filter)).toList();
    }

    private void pasteCoordinates() {
        try {
            String clip = shell.clipboard();
            if (clip.contains("/execute in ")) {
                String[] parts = clip.strip().split("\\s+");
                if (parts.length > 2 && !parts[2].equals(app.dimension())) {
                    throw new IllegalArgumentException("剪贴板坐标属于其他维度，请切换维度后使用");
                }
            }
            setDraft(FlightData.Point.pasted(clip), nameValue);
            editingId = null;
            shell.showMessage("已粘贴坐标", false);
            shell.rebuildPreservingFocus();
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    private void saveFavorite() {
        try {
            FlightData.Point pt = parsePoint();
            FlightData.Place place = app.data().favorite(scope, editingId, nameValue, pt, automaticHeight);
            editingId = place.id();
            app.data().draft(scope, pt, nameValue, automaticHeight);
            shell.showMessage("收藏已保存", false);
            shell.rebuildPreservingFocus();
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    private void recordHistory() {
        try {
            app.data().visit(scope, nameValue, parsePoint(), "已记录坐标", automaticHeight);
            shell.showMessage("已记入飞行历史", false);
            shell.rebuildPreservingFocus();
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    private void checkPreflight() {
        try {
            app.check(parsePoint(), automaticHeight);
            shell.showMessage("起飞条件通过；远处落点会在接近后核验", false);
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    private void startFlight() {
        try {
            FlightData.Point pt = parsePoint();
            app.data().draft(scope, pt, nameValue, automaticHeight);
            app.start(pt, nameValue, automaticHeight);
            shell.showMessage("自动飞行已开始，按 F8 或点击停止按钮接管", false);
            shell.rebuildPreservingFocus();
        } catch (Exception e) {
            shell.showMessage(FlightClient.message(e), true);
        }
    }

    private FlightData.Point parsePoint() {
        return FlightData.Point.parse(xValue, automaticHeight ? Double.toString(heightHint) : yValue, zValue);
    }

    private void setDraft(FlightData.Point pt, String name) {
        heightHint = pt.y();
        xValue = fmtNum(pt.x());
        yValue = fmtNum(pt.y());
        zValue = fmtNum(pt.z());
        nameValue = name == null ? "" : name;
    }

    private static String fmtNum(double v) {
        return String.format(Locale.ROOT, "%.3f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String formatCoords(FlightData.Point pt, boolean autoH) {
        return autoH ? String.format(Locale.ROOT, "%.1f · 自动 · %.1f", pt.x(), pt.z()) : pt.label();
    }

    private void saveDraftSilent() {
        try {
            app.data().draft(scope, parsePoint(), nameValue, automaticHeight);
        } catch (IllegalArgumentException | IOException ignored) {}
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int pad = 8;
        int hx = x + pad;
        int hy = y + 6;
        int cw = w - pad * 2;

        // Sub-header title + 测试中 badge + live coordinates
        HubTheme.text(g, font, "自动飞行", hx + 96, hy + 6, 80, HubTheme.TEXT);
        HubTheme.badge(g, font, "测试中", hx + 96 + font.width("自动飞行") + 6, hy + 3, HubTheme.WARN_BG, HubTheme.WARN_BORDER, HubTheme.WARN);
        String pos = "当前 " + app.position().label() + " · " + app.dimensionLabel();
        HubTheme.textRight(g, font, pos, hx + cw, hy + 6, HubTheme.MUTED);

        int bodyY = hy + 25;
        int bodyH = Math.max(80, (y + h - 6) - bodyY);
        if (app.flying()) {
            renderTelemetry(g, font, hx, bodyY, cw, bodyH);
        } else {
            renderStandby(g, font, hx, bodyY, cw, bodyH);
        }
    }

    private void renderStandby(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        boolean split = w >= 540;
        int leftW = split ? (int) (w * 0.58) : w;
        int rightX = x + leftW + 8;
        int rightW = w - leftW - 8;

        HubTheme.card(g, font, x, y, leftW, h, "目标与发车", null);
        int innerW = leftW - 16;
        int colW = (innerW - 8) / 3;
        HubTheme.text(g, font, "目标 X", x + 8, y + 29, colW, HubTheme.MUTED);
        HubTheme.text(g, font, "落点高度 Y", x + 8 + colW + 4, y + 29, colW, HubTheme.MUTED);
        HubTheme.text(g, font, "目标 Z", x + 8 + (colW + 4) * 2, y + 29, colW, HubTheme.MUTED);
        HubTheme.text(g, font, editingId == null ? "坐标名称" : "收藏名称（编辑中）", x + 8, y + 65, innerW, HubTheme.MUTED);

        // Estimate & Equipment sub-card
        int estY = y + 102;
        int estH = Math.max(46, Math.min(76, (y + h - 64) - estY));
        if (estH >= 42) {
            HubTheme.panel(g, x + 8, estY, innerW, estH, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            try {
                FlightData.Point pt = parsePoint();
                double dist = app.position().distance(pt);
                String line = String.format(Locale.ROOT, "距离 %,.0f 格 · 预计 %s%s",
                    dist, FlightEstimate.duration(FlightEstimate.seconds(dist)),
                    (dist > 0.2 && !FlightEstimate.calibrated(dist)) ? "（外推）" : "");
                HubTheme.text(g, font, line, x + 14, estY + 7, innerW - 12, HubTheme.ACCENT);
            } catch (IllegalArgumentException e) {
                HubTheme.text(g, font, "请输入有效的目标 X、Y、Z 坐标", x + 14, estY + 7, innerW - 12, HubTheme.MUTED);
            }
            renderEquipmentBars(g, font, x + 14, estY + 23, innerW - 12);
        }

        // Parameter summary strip
        int paramY = y + h - 58;
        if (paramY >= y + 142) {
            HubTheme.panel(g, x + 8, paramY, innerW, 24, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            String summary = "耐久 " + app.options().durabilityPercent() + "% · "
                + (app.options().fastMode() ? "快速下降" : "普通降落") + " · "
                + app.options().launchCharge().label() + " / " + app.options().cruiseCharge().label();
            HubTheme.text(g, font, summary, x + 14, paramY + 8, innerW - 72, HubTheme.MUTED);
        }

        if (split) {
            HubTheme.panel(g, rightX, y, rightW, h, HubTheme.CARD, HubTheme.BORDER);
            if (visibleEntries.isEmpty()) {
                HubTheme.text(g, font, showFavorites ? "暂无收藏坐标" : "暂无飞行历史", rightX + 12, y + 66, rightW - 24, HubTheme.MUTED);
            }
            int pageCount = Math.max(1, (visibleEntries.size() + rowsPerPage - 1) / rowsPerPage);
            HubTheme.textCenter(g, font, (listPage + 1) + " / " + pageCount, rightX + rightW / 2, y + h - 19, HubTheme.MUTED);
        }
    }

    private void renderTelemetry(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        FlightController fc = app.controller();
        if (fc == null) return;

        // Top hero telemetry card
        int heroH = 92;
        HubTheme.panel(g, x, y, w, heroH, HubTheme.CARD, HubTheme.ACCENT_BORDER);
        String phase = FlightClient.phaseLabel(fc.phase());
        int bw = HubTheme.badge(g, font, phase, x + 10, y + 12, HubTheme.ACCENT_BG, HubTheme.ACCENT_BORDER, HubTheme.ACCENT);
        String goalLabel = nameValue.isBlank() ? formatCoords(fc.target(), fc.automaticHeight()) : nameValue;
        HubTheme.text(g, font, goalLabel, x + 16 + bw, y + 14, Math.max(40, w - 204 - bw), HubTheme.TEXT);

        double remaining = app.position().distance(fc.target());
        int mw = (w - 20 - 18) / 4;
        int my = y + 36;
        String[][] metrics = {
            {"水平速度", String.format(Locale.ROOT, "%.0f 格/秒", fc.speed())},
            {"下降速度", String.format(Locale.ROOT, "%.1f 格/秒", fc.downwardSpeed())},
            {"剩余距离", String.format(Locale.ROOT, "%,.0f 格", remaining)},
            {"已飞 / 蓄力", FlightEstimate.duration(fc.elapsed()) + " · " + fc.chargeSettings().label()}
        };
        for (int i = 0; i < 4; i++) {
            int mx = x + 10 + i * (mw + 6);
            HubTheme.panel(g, mx, my, mw, 44, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            HubTheme.text(g, font, metrics[i][0], mx + 7, my + 7, mw - 14, HubTheme.MUTED);
            HubTheme.text(g, font, metrics[i][1], mx + 7, my + 22, mw - 14, i == 0 ? HubTheme.ACCENT : HubTheme.TEXT);
        }

        // Bottom split: Left Equipment & Protection | Right Embedded Diagnostics (no HUD overlap!)
        int by = y + heroH + 8;
        int bh = Math.max(60, h - heroH - 8);
        int lw = (w - 8) / 2;
        int rx = x + lw + 8;
        int rw = w - lw - 8;

        HubTheme.card(g, font, x, by, lw, bh, "装备与安全状态", null);
        renderEquipmentBars(g, font, x + 10, by + 26, lw - 20);
        HubTheme.text(g, font, "• 实时避障与生命保护运行中", x + 10, by + 68, lw - 20, HubTheme.SUCCESS);
        HubTheme.text(g, font, "• 落点确认：" + (fc.targetVerified() ? "已验证安全落点" : "接近后核验"), x + 10, by + 82, lw - 20, HubTheme.MUTED);

        HubTheme.card(g, font, rx, by, rw, bh, "实时诊断观测", "5 Hz");
        List<SpeedDiagnostics.Notice> notices = fc.speedNotices();
        if (notices.isEmpty()) {
            HubTheme.text(g, font, "巡航状态平稳，最近 10 秒无异常观测。", rx + 10, by + 28, rw - 20, HubTheme.SUCCESS);
        } else {
            int ny = by + 26;
            for (SpeedDiagnostics.Notice n : notices) {
                if (ny + 12 > by + bh - 6) break;
                HubTheme.text(g, font, "• " + n.text(), rx + 10, ny, rw - 20, HubTheme.WARN);
                ny += 13;
            }
        }
    }

    private void renderEquipmentBars(GuiGraphicsExtractor g, Font font, int x, int y, int w) {
        FlightClient.EquipmentStatus eq = app.equipmentStatus();
        int half = (w - 10) / 2;
        HubTheme.icon(g, new ItemStack(Items.TRIDENT), x, y, 14);
        String tLabel = eq.tridentMax() > 0 ? ("三叉戟 " + eq.tridentRemaining() + "/" + eq.tridentMax()) : "三叉戟 未就绪";
        HubTheme.text(g, font, tLabel, x + 18, y + 1, half - 18, eq.tridentMax() > 0 ? HubTheme.TEXT : HubTheme.WARN);
        if (eq.tridentMax() > 0) {
            double r = (double) eq.tridentRemaining() / eq.tridentMax();
            HubTheme.progressBar(g, x + 18, y + 12, Math.max(30, half - 22), 5, r, r < 0.25 ? HubTheme.WARN : HubTheme.SUCCESS);
        }

        int ex = x + half + 10;
        HubTheme.icon(g, new ItemStack(Items.ELYTRA), ex, y, 14);
        String eLabel = eq.elytraMax() > 0 ? ("鞘翅 " + eq.elytraRemaining() + "/" + eq.elytraMax()) : "鞘翅 未穿戴";
        HubTheme.text(g, font, eLabel, ex + 18, y + 1, half - 18, eq.elytraMax() > 0 ? HubTheme.TEXT : HubTheme.WARN);
        if (eq.elytraMax() > 0) {
            double r = (double) eq.elytraRemaining() / eq.elytraMax();
            HubTheme.progressBar(g, ex + 18, y + 12, Math.max(30, half - 22), 5, r, r < 0.25 ? HubTheme.WARN : HubTheme.SUCCESS);
        }
    }

    @Override
    public void tick() {
        if (automaticHeight && yInput != null && !app.flying()) {
            if (!"自动识别".equals(yInput.getValue())) yInput.setValue("自动识别");
        }
        if (!app.flying() && !search.equals(lastSearch)) {
            lastSearch = search;
            shell.rebuildPreservingFocus();
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (app.flying() || vertical == 0 || visibleEntries.isEmpty()) return false;
        int pageCount = Math.max(1, (visibleEntries.size() + rowsPerPage - 1) / rowsPerPage);
        if (pageCount <= 1) return false;
        int next = Math.clamp(listPage + (vertical < 0 ? 1 : -1), 0, pageCount - 1);
        if (next != listPage) {
            listPage = next;
            shell.rebuildPreservingFocus();
        }
        return true;
    }

    @Override
    public void removed() {
        saveDraftSilent();
    }

    @Override
    public String statusText() {
        if (!app.data().warning().isEmpty()) return app.data().warning();
        if (app.flying()) {
            FlightController fc = app.controller();
            return String.format(Locale.ROOT, "%s · 剩余 %.0f 格 · 已飞 %s",
                FlightClient.phaseLabel(fc.phase()), app.position().distance(fc.target()), FlightEstimate.duration(fc.elapsed()));
        }
        return "";
    }

    @Override
    public boolean statusError() {
        return !app.data().warning().isEmpty();
    }
}
