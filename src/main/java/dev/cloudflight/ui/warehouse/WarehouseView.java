package dev.cloudflight.ui.warehouse;

import com.mojang.blaze3d.platform.InputConstants;
import com.google.gson.GsonBuilder;
import dev.cloudflight.FlightClient;
import dev.cloudflight.HubItemSearch;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.CompactSlider;
import dev.cloudflight.ui.widget.HubButton;
import dev.cloudflight.ui.widget.HubDropdown;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Refactored Cloud Warehouse view:
 * - Single merged top bar (tabs + warehouse picker + capacity + quick actions) maximizing vertical item space
 * - Smooth vertical scrolling grid (no Prev/Next page buttons) with configurable icon size (36/44/52/60)
 * - Displays quantity-0 Minecraft items alongside cloud stock
 * - Compact upper-right Inspector (Box/Stack/Single + bound Cloud Crafting) + lower-right Quick Withdraw card
 */
public final class WarehouseView implements HubView {
    private static final int DELEGATE_BUTTON_WIDTH = 34;
    private static final int NARROW_CART_BAR_HEIGHT = 46;
    // GLFW modifier bits are also carried unchanged by the legacy key adapter.
    private static final int SHIFT_MODIFIER = 1;
    private static final int SHORTCUT_MODIFIERS = 2 | 4 | 8;
    private final FlightClient app;
    private final HubWarehouse cloud;
    private final HubSessionState state;
    private final WarehouseCatalog catalog = new WarehouseCatalog();
    private final Map<String, String> searchCache = new HashMap<>();

    private HubShellScreen shell;
    private int lastRevision = -1;
    private String lastSearch = "", pendingSearch = "";
    private long searchChangedAt;

    private List<HubWarehouse.Item> shown = List.of();
    private HubWarehouse.Item selected;
    private String boxesText = "0";
    private String stacksText = "0";
    private String singlesText = "0";

    private WarehouseScrollGrid scrollGrid;
    private int inspectorX, inspectorW, inspectorCardH, quickCardY, quickCardH;
    private int quotaX, quotaMaxW, topBarY, pickerY, toolbarHeight;
    private boolean inspectorCompact, narrowCartBar, infoBarWrapped;
    private int cartPage = 0, cartPageCount = 1, infoPage = 0, infoPageCount = 1;

    private final List<HubButton> mutationButtons = new ArrayList<>();
    private HubButton inspectorCraftBtn;
    private HubButton loginButton, cartButton, withdrawButton;
    private EditBox delegateInput;
    private HubButton delegateButton;
    private final PlayerIdSuggestions delegateSuggestions = new PlayerIdSuggestions();
    private String delegateTooltip = "";
    private int inspectorStackSize = 64;

    public WarehouseView(FlightClient app, HubSessionState state) {
        this.app = app;
        this.cloud = app.warehouse();
        this.state = state;
    }

    @Override
    public void init(HubShellScreen shell, int x, int y, int w, int h) {
        this.shell = shell;
        this.mutationButtons.clear();
        this.inspectorCraftBtn = null;
        this.loginButton = this.cartButton = this.withdrawButton = null;
        this.delegateInput = null;
        this.delegateButton = null;
        this.delegateTooltip = "";
        this.scrollGrid = null;
        this.lastRevision = cloud.revision();
        this.lastSearch = state.warehouseSearch;
        if (cloud.privateMode()) state.warehouseInfoKind = "流水";
        catalog.ensureLoaded();

        if (!cloud.canBrowse()) {
            initLoginCard(x, y, w, h);
            return;
        }

        // SINGLE compact top bar when possible; only wrap warehouse picker on ultra-narrow widths
        int pad = w < 460 ? 5 : 8;
        int cx = x + pad;
        int cw = w - pad * 2;
        topBarY = y + (h < 220 ? 3 : 5);

        boolean compactTabs = cw < 600;
        boolean tightTabs = cw < 420;
        int sx = cx;
        int tabStockW = compactTabs ? (tightTabs ? 34 : 40) : 74;
        String cartLabel = (cw < 560 ? "清单" : "取货清单") + (cloud.cart().isEmpty() ? "" : (tightTabs ? "(" + cloud.cart().size() + ")" : " (" + cloud.cart().size() + ")"));
        int tabCartW = compactTabs ? (cloud.cart().isEmpty() ? (tightTabs ? 34 : 42) : (tightTabs ? 48 : 56)) : 78;
        int tabInfoW = compactTabs ? (tightTabs ? 34 : 40) : 74;
        sx += addSubTab(compactTabs ? "库存" : "库存与合成", HubSessionState.WarehouseSubTab.STOCK, sx, topBarY, tabStockW) + 3;
        sx += addSubTab(cartLabel, HubSessionState.WarehouseSubTab.CART, sx, topBarY, tabCartW) + 3;
        sx += addSubTab(compactTabs ? "账本" : "账本与信息", HubSessionState.WarehouseSubTab.INFO, sx, topBarY, tabInfoW) + 5;

        // Right-aligned quick actions
        int rightCursor = cx + cw;
        int refW = tightTabs ? 32 : 36;
        HubButton refreshBtn = shell.button(cloud.loggedIn() ? "刷新" : "登录", rightCursor - refW, topBarY, refW, 19,
            HubButton.Variant.GHOST, () -> runCloud(cloud.loggedIn() ? cloud::refresh : cloud::login));
        if (!cloud.loggedIn()) loginButton = refreshBtn;
        mutationButtons.add(refreshBtn);
        rightCursor -= refW + 3;

        boolean shared = cloud.privateMode(), moving = shared && cloud.areaRunning();
        int depW = moving ? 60 : shared ? 48 : tightTabs ? 32 : 38;
        int depositRight = rightCursor;
        HubButton depositBtn = shell.button(moving ? "停止搬运" : "存货", rightCursor - depW, topBarY, depW, 19,
            moving ? HubButton.Variant.DANGER : HubButton.Variant.SECONDARY, () -> {
                if (moving) runCloud(cloud::stopArea);
                else if (!shared) runCloud(cloud::deposit);
                else shell.openDropdown(depositMenu(depositRight, topBarY + 21));
            });
        depositBtn.chevron(shared && !moving);
        depositBtn.tooltip(moving ? "停止继续取货和传送，机器人会把已经取出的物品带回共享仓。"
            : shared ? "选择普通存货或使用投影模组选区存货" : "呼叫云仓机器人来收取你身上的物品");
        mutationButtons.add(depositBtn);
        rightCursor -= depW + 3;

        boolean hasReceipts = !cloud.craftPending().isEmpty() || !cloud.replies().isEmpty();
        if (hasReceipts) {
            int rw = cloud.craftPending().isEmpty()&&cloud.craftProblem().isEmpty() ? (tightTabs ? 40 : 46) : (tightTabs ? 46 : 56);
            String rLabel = !cloud.craftProblem().isEmpty()?(tightTabs?"异常":"合成异常"):cloud.craftPending().isEmpty() ? ("回执 " + cloud.replies().size()) : "合成中";
            HubButton receiptBtn = shell.button(
                rLabel,
                rightCursor - rw,
                topBarY,
                rw,
                19,
                !cloud.craftProblem().isEmpty()?HubButton.Variant.DANGER:cloud.craftPending().isEmpty() ? HubButton.Variant.GHOST : HubButton.Variant.PRIMARY,
                () -> shell.openModal(WarehouseDetailModal.forReceipts(cloud))
            );
            if (!cloud.craftPending().isEmpty()) receiptBtn.dot(true, HubTheme.WARN);
            if(!cloud.craftProblem().isEmpty())receiptBtn.tooltip(cloud.craftProblem()+"\n"+dev.cloudflight.HubCraftReply.advice(dev.cloudflight.HubCraftReply.kind(cloud.craftProblem())));
            rightCursor -= rw + 3;
        }

        // Put Warehouse Picker on Row 1 whenever >= 86px remains; only wrap to Row 2 on ultra-narrow widths
        boolean wrapPicker = (rightCursor - sx - 4) < 86;
        toolbarHeight = wrapPicker ? 45 : 23;
        pickerY = topBarY + (wrapPicker ? 22 : 0);
        if (wrapPicker) { sx = cx; rightCursor = cx + cw; }
        int midAvail = Math.max(60, rightCursor - sx - 4);
        int quotaReserve = midAvail >= 200 ? 96 : (midAvail >= 148 ? 52 : 0);
        int pickerW = Math.min(182, Math.max(74, midAvail - quotaReserve));
        HubButton picker = shell.button(cloud.ownerLabel(), sx, pickerY, pickerW, 19, HubButton.Variant.SECONDARY,
            () -> shell.openModal(new WarehousePickerModal(cloud)));
        if (pickerW >= 96) picker.icon(new ItemStack(shared ? Items.BARREL : Items.SHULKER_BOX));
        picker.chevron(true);
        if (cloud.privateMode()) {
            picker.tooltip("建造仓库 · 平台仓库，所有登录玩家共用库存。");
            if (pickerW >= 136) picker.badge("平台仓库", HubTheme.ACCENT_BG, HubTheme.ACCENT);
        } else if (pickerW >= 136 && cloud.owner().equals(cloud.defaultOwner()) && !cloud.owner().isEmpty()) {
            picker.badge("默认", HubTheme.ACCENT_BG, HubTheme.ACCENT);
        }
        quotaX = sx + pickerW + 6;
        quotaMaxW = Math.max(0, rightCursor - quotaX - 4);

        int bodyY = topBarY + toolbarHeight;
        int bodyH = Math.max(60, (y + h - (h < 220 ? 3 : 5)) - bodyY);

        switch (state.warehouseTab) {
            case STOCK -> initStockAndCraft(cx, bodyY, cw, bodyH);
            case CART -> initCart(cx, bodyY, cw, bodyH);
            case INFO -> initInfo(cx, bodyY, cw, bodyH);
        }
        updateMutationButtons();
    }

    private HubDropdown depositMenu(int right, int top) {
        String owner = cloud.owner();
        return new HubDropdown(right, top, 92,
            new HubDropdown.Choice("普通存货", "呼叫 Muyuoa 收货。存入共享仓后所有登录玩家都可取用。", () -> runDeposit(owner, cloud::deposit)),
            new HubDropdown.Choice("选区存货", AreaDepositModal.HELP, () -> runDeposit(owner, () -> AreaDepositModal.open(shell))));
    }

    private void runDeposit(String owner, ThrowingAction action) {
        runCloud(() -> {
            if (!cloud.loggedIn() || !cloud.privateMode() || !owner.equals(cloud.owner()) || cloud.areaRunning())
                throw new IllegalStateException("仓库状态已更新，请重新选择存货方式");
            action.run();
        });
    }

    private int addSubTab(String label, HubSessionState.WarehouseSubTab tab, int x, int y, int w) {
        boolean active = state.warehouseTab == tab;
        shell.button(label, x, y, w, 19, active ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST, () -> {
            state.warehouseTab = tab;
            if (tab == HubSessionState.WarehouseSubTab.INFO && cloud.lastInfoJson() == null && !cloud.busy()) {
                runCloud(() -> cloud.information(state.warehouseInfoKind));
            }
            shell.rebuildPreservingFocus();
        });
        return w;
    }

    private void initLoginCard(int x, int y, int w, int h) {
        int cardW = Math.min(360, Math.max(200, w - 16));
        int cardH = Math.min(166, Math.max(122, h - 10));
        int cx = x + (w - cardW) / 2;
        int cy = y + Math.max(5, (h - cardH) / 2);
        boolean compact = cardH < 154;

        HubButton loginBtn = shell.button(
            cloud.challengePending() ? "等待游戏私聊确认中…" : "一键登录云端仓库",
            cx + 14, cy + cardH - (compact ? 50 : 72), cardW - 28, compact ? 21 : 24, HubButton.Variant.PRIMARY,
            () -> runCloud(cloud::login)
        );
        loginBtn.active = !cloud.busy();
        loginButton = loginBtn;
        mutationButtons.add(loginBtn);

        shell.button(cloud.canSwitchWarehouse() ? "选择仓库" : "修改云仓服务器地址",
            cx + 14, cy + cardH - (compact ? 25 : 40), cardW - 28, 20, HubButton.Variant.GHOST,
            () -> {
                if (cloud.canSwitchWarehouse()) shell.openModal(new WarehousePickerModal(cloud));
                else shell.openSettingsTab(HubSessionState.SettingsSubTab.CLOUD);
            });
    }

    private void initStockAndCraft(int x, int y, int w, int h) {
        inspectorW = (w >= 540 && h >= 242) ? (w >= 640 ? 216 : 196) : 0;
        int gridWidth = inspectorW > 0 ? (w - inspectorW - 8) : w;
        inspectorX = x + gridWidth + 8;

        // Always keep Search + Filters on ONE clean row across all resolutions
        int tileSize = cloud.tileSize();
        boolean collapseFilters = gridWidth < 340;
        if (collapseFilters) {
            int filterBtnW = 58;
            int searchW = Math.max(80, gridWidth - filterBtnW - 3);
            shell.editBox("wh-search", "搜索物品 / 拼音 / ID", state.warehouseSearch, x, y, searchW, 19, 128, val -> {
                state.warehouseSearch = val;
                state.warehouseScrollY = 0;
            });
            int activeCount = (!state.warehouseShowZeroStock ? 1 : 0) + (!state.warehouseEnchantment.isEmpty() ? 1 : 0)
                + (!state.warehouseExpandBoxes ? 1 : 0) + (!state.warehouseSortByCount ? 1 : 0);
            HubButton filterBtn = shell.button("筛选", x + searchW + 3, y, filterBtnW, 19,
                activeCount > 0 ? HubButton.Variant.PRIMARY : HubButton.Variant.SECONDARY,
                () -> shell.openModal(new FilterOptionsModal()));
            if (activeCount > 0) filterBtn.badge(Integer.toString(activeCount), HubTheme.CARD_ALT, HubTheme.ACCENT);
            filterBtn.chevron(true);
            filterBtn.tooltip("仅看有货、附魔筛选、盒内展开与排序方式");
        } else {
            boolean tight = gridWidth < 430;
            boolean compact = gridWidth < 515;
            int onlyInStockW = tight ? 38 : (compact ? 50 : 58);
            int enchantW = tight ? 44 : (compact ? 56 : 92);
            int boxW = tight ? 38 : (compact ? 50 : 56);
            int sortW = tight ? 36 : (compact ? 44 : 50);
            int controlsW = onlyInStockW + enchantW + boxW + sortW + 12;
            int searchW = Math.max(76, gridWidth - controlsW);

            shell.editBox("wh-search", tight ? "搜索物品 / 拼音" : "搜索物品名称 / 拼音 / ID / 别名", state.warehouseSearch, x, y, searchW, 19, 128, val -> {
                state.warehouseSearch = val;
                state.warehouseScrollY = 0;
            });

            int fx = x + searchW + 3;
            boolean onlyInStock = !state.warehouseShowZeroStock;
            HubButton stockOnlyBtn = shell.button(
                tight ? "有货" : "仅看有货",
                fx, y, onlyInStockW, 19,
                onlyInStock ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
                () -> {
                    state.warehouseShowZeroStock = !state.warehouseShowZeroStock;
                    state.warehouseScrollY = 0;
                    shell.rebuildPreservingFocus();
                }
            );
            stockOnlyBtn.tooltip(onlyInStock
                ? "当前仅显示仓库有库存的物品；点击关闭以显示全部 Minecraft 物品"
                : "当前显示全部 Minecraft 物品（含无库存项，可直接合成）；点击开启仅看有货");
            fx += onlyInStockW + 3;
            String enchantLabel = compact ? "附魔" : "附魔：" + state.warehouseEnchantmentLabel;
            HubButton enchantFilter = shell.button(enchantLabel, fx, y, enchantW, 19,
                state.warehouseEnchantment.isEmpty() ? HubButton.Variant.GHOST : HubButton.Variant.PRIMARY,
                () -> shell.openModal(new WarehouseEnchantmentModal(cloud, state)));
            enchantFilter.tooltip("当前附魔筛选：" + state.warehouseEnchantmentLabel + "\n按附魔名称筛选附魔书和装备，可叠加搜索及分类");
            fx += enchantW + 3;

            HubButton boxBtn = shell.button(
                tight ? (state.warehouseExpandBoxes ? "展盒" : "原盒") : (state.warehouseExpandBoxes ? "盒内展开" : "原盒模式"),
                fx, y, boxW, 19,
                HubButton.Variant.GHOST,
                () -> {
                    state.warehouseExpandBoxes = !state.warehouseExpandBoxes;
                    state.warehouseScrollY = 0;
                    shell.rebuildPreservingFocus();
                }
            );
            boxBtn.tooltip("盒内展开：散装与盒内物品合并计数\n原盒模式：显示散装与完整潜影盒");
            fx += boxW + 3;

            shell.button(
                tight ? (state.warehouseSortByCount ? "数量" : "名称") : (state.warehouseSortByCount ? "数量序" : "名称序"),
                fx, y, sortW, 19,
                HubButton.Variant.GHOST,
                () -> {
                    state.warehouseSortByCount = !state.warehouseSortByCount;
                    state.warehouseScrollY = 0;
                    shell.rebuildPreservingFocus();
                }
            );
        }

        // Category icon strip + item size slider on its far right (compact height on small resolutions!)
        boolean compactCat = h < 235 || gridWidth < 460;
        int catY = y + 22;
        int sliderW = gridWidth >= 360 ? 68 : 48;
        int sliderX = x + gridWidth - sliderW;
        int catAreaW = Math.max(40, sliderX - x - 6);

        List<WarehouseCatalog.Category> cats = catalog.categories();
        int catW = compactCat ? 26 : 32;
        int catH = compactCat ? 24 : 30;
        int catStep = compactCat ? 28 : 36;
        int catCols = Math.max(1, catAreaW / catStep);
        boolean catPaging = cats.size() > catCols;
        if (catPaging) catCols = Math.max(1, (catAreaW - 40) / catStep);
        int catPages = Math.max(1, (cats.size() + catCols - 1) / catCols);
        state.warehouseCategoryPage = Math.max(0, Math.min(state.warehouseCategoryPage, catPages - 1));
        int catStart = state.warehouseCategoryPage * catCols;
        for (int i = catStart; i < Math.min(cats.size(), catStart + catCols); i++) {
            shell.widget(new CategoryButton(cats.get(i), x + (i - catStart) * catStep, catY, catW, catH));
        }
        int catCtrlY = catY + (catH - 19) / 2;
        if (catPaging) {
            int arrowRight = sliderX - 4;
            HubButton cp = shell.button("‹", arrowRight - 38, catCtrlY, 18, 19, HubButton.Variant.GHOST, () -> {
                state.warehouseCategoryPage--;
                shell.rebuildPreservingFocus();
            });
            cp.active = state.warehouseCategoryPage > 0;
            HubButton cn = shell.button("›", arrowRight - 18, catCtrlY, 18, 19, HubButton.Variant.GHOST, () -> {
                state.warehouseCategoryPage++;
                shell.rebuildPreservingFocus();
            });
            cn.active = state.warehouseCategoryPage + 1 < catPages;
        }

        // Compute merged + filtered + sorted items (including 0-stock Minecraft items)
        List<HubWarehouse.Item> merged = catalog.mergedItems(
            cloud.items(),
            state.warehouseExpandBoxes,
            state.warehouseCategory,
            state.warehouseShowZeroStock
        );
        filterItems(merged);

        // Full-height smooth vertically scrollable grid; reserve compact bottom checkout bar in narrow mode when cart non-empty
        narrowCartBar = inspectorW == 0 && !cloud.cart().isEmpty();
        int gridTop = catY + catH + 3;
        int gridH = Math.max(42, (y + h - (narrowCartBar ? NARROW_CART_BAR_HEIGHT + 4 : 0)) - gridTop);
        int effectiveTile = (gridH < 105 && tileSize > 40) ? 40 : tileSize;
        scrollGrid = shell.widget(new WarehouseScrollGrid(
            x, gridTop, gridWidth, gridH, effectiveTile,
            cloud, state, shown,
            () -> selected,
            this::selectItem
        ));

        // Mount slider on far right of category strip, updating scrollGrid live while dragging
        shell.widget(new CompactSlider(
            sliderX,
            catCtrlY,
            sliderW,
            19,
            WarehouseScrollGrid.MIN_TILE_SIZE,
            WarehouseScrollGrid.MAX_TILE_SIZE,
            effectiveTile,
            val -> { if (scrollGrid != null) scrollGrid.setTileSize(val); },
            cloud::setTileSize,
            val -> "图标大小：" + val + " px"
        ));

        if (narrowCartBar) {
            int barY = y + h - NARROW_CART_BAR_HEIGHT;
            int buttonY = y + h - 20;
            int goW = Math.min(86, gridWidth / 3);
            int viewW = Math.min(62, gridWidth / 4);
            int goX = x + gridWidth - goW - 3;
            int delegateX = goX - DELEGATE_BUTTON_WIDTH - 4;
            initDelegateInput(x + 5, barY + 3, gridWidth - 10, 18);
            initDelegateButton(delegateX, buttonY, 18);
            withdrawButton = shell.button(withdrawLabel(false), goX, buttonY, goW, 18, HubButton.Variant.PRIMARY,
                () -> runCloud(() -> cloud.withdraw("", false)));
            shell.button("查看清单", delegateX - viewW - 4, buttonY, viewW, 18, HubButton.Variant.GHOST, () -> {
                state.warehouseTab = HubSessionState.WarehouseSubTab.CART;
                shell.rebuildPreservingFocus();
            });
        }

        // Compact upper-right Inspector + lower-right Quick Withdraw card
        if (inspectorW > 0) {
            int maxQuickH = Math.max(74, Math.min(110, h / 3));
            inspectorCardH = Math.min(226, h - maxQuickH - 6);
            quickCardY = y + inspectorCardH + 6;
            quickCardH = Math.max(54, (y + h) - quickCardY);

            initCompactInspector(inspectorX, y, inspectorW, inspectorCardH);
            initQuickWithdrawCard(inspectorX, quickCardY, inspectorW, quickCardH);
        }
    }

    private void initCompactInspector(int x, int y, int w, int h) {
        if (selected == null) return;
        inspectorCompact = h < 208;
        int ix = x + 8;
        int iw = w - 16;
        int stackSize = WarehouseCatalog.maxStackSize(selected.id());
        this.inspectorStackSize = stackSize;
        long perBox = WarehouseQuantity.perBox(stackSize);

        int topBtnY = y + (inspectorCompact ? 4 : 5);
        if (!cloud.privateMode()) shell.button("补", x + w - 70, topBtnY, 20, 17, HubButton.Variant.GHOST,
            () -> openRestock(selected, null, "item")).tooltip("提醒补货：发送至 QQ 群 1036983671，数量可留空");
        HubButton favBtn = shell.button(cloud.favorite(selected) ? "★" : "☆", x + w - 48, topBtnY, 20, 17,
            cloud.favorite(selected) ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
            () -> runCloud(() -> cloud.favoriteToggle(selected)));
        favBtn.tooltip(cloud.favorite(selected) ? "取消收藏" : "加入收藏");

        HubButton infoBtn = shell.button("详", x + w - 26, topBtnY, 20, 17, HubButton.Variant.GHOST,
            () -> shell.openModal(WarehouseDetailModal.forItem(cloud, selected)));
        infoBtn.tooltip("设置个人别名与查看组件 / NBT 元数据");

        // Box / Stack / Single rows — dynamically tightened on short panels so action buttons NEVER overlap
        int rowY = y + (inspectorCompact ? 29 : 66);
        int rowStride = inspectorCompact ? 19 : 20;
        int rowH = inspectorCompact ? 16 : 17;
        int labelW = w < 204 ? 54 : 62;
        int btnW = 18;
        int inputW = Math.max(30, iw - labelW - btnW * 2 - 6);

        shell.button("−", ix + labelW, rowY, btnW, rowH, HubButton.Variant.GHOST, () -> adjustPart("box", -1, stackSize));
        shell.editBox("qty-boxes", "0", boxesText, ix + labelW + btnW + 2, rowY, inputW, rowH, 6, v -> boxesText = v);
        shell.button("+", ix + labelW + btnW + inputW + 4, rowY, btnW, rowH, HubButton.Variant.GHOST, () -> adjustPart("box", 1, stackSize));
        rowY += rowStride;

        shell.button("−", ix + labelW, rowY, btnW, rowH, HubButton.Variant.GHOST, () -> adjustPart("stack", -1, stackSize));
        shell.editBox("qty-stacks", "0", stacksText, ix + labelW + btnW + 2, rowY, inputW, rowH, 6, v -> stacksText = v);
        shell.button("+", ix + labelW + btnW + inputW + 4, rowY, btnW, rowH, HubButton.Variant.GHOST, () -> adjustPart("stack", 1, stackSize));
        rowY += rowStride;

        shell.button("−", ix + labelW, rowY, btnW, rowH, HubButton.Variant.GHOST, () -> adjustPart("single", -1, stackSize));
        shell.editBox("qty-singles", "0", singlesText, ix + labelW + btnW + 2, rowY, inputW, rowH, 8, v -> singlesText = v);
        shell.button("+", ix + labelW + btnW + inputW + 4, rowY, btnW, rowH, HubButton.Variant.GHOST, () -> adjustPart("single", 1, stackSize));
        rowY += rowStride;

        // Presets row
        int qCount = selected.amount() > 0 ? 4 : 3;
        int qw = (iw - (qCount - 1) * 3) / qCount;
        int qx = ix;
        shell.button("清零", qx, rowY, qw, 16, HubButton.Variant.GHOST, () -> {
            applyDecomposedAmount(0, stackSize);
            shell.rebuildPreservingFocus();
        });
        qx += qw + 3;
        shell.button("+1盒", qx, rowY, qw, 16, HubButton.Variant.GHOST, () -> {
            applyDecomposedAmount(Math.max(0, currentRequestedTotal(stackSize)) + perBox, stackSize);
            shell.rebuildPreservingFocus();
        });
        qx += qw + 3;
        shell.button("+1组", qx, rowY, qw, 16, HubButton.Variant.GHOST, () -> {
            applyDecomposedAmount(Math.max(0, currentRequestedTotal(stackSize)) + stackSize, stackSize);
            shell.rebuildPreservingFocus();
        });
        if (selected.amount() > 0) {
            qx += qw + 3;
            shell.button("全部", qx, rowY, qw, 16, HubButton.Variant.GHOST, () -> {
                applyDecomposedAmount(selected.amount(), stackSize);
                shell.rebuildPreservingFocus();
            });
        }

        // Actions anchored cleanly below total readout, never colliding with presets
        int actH = inspectorCompact ? 18 : 19;
        int actGap = inspectorCompact ? 3 : 3;
        int actY = Math.max(rowY + 30, y + h - (actH * 2 + actGap + 4));
        long total = currentRequestedTotal(stackSize);
        boolean isDefaultOwner = cloud.owner().equals(cloud.defaultOwner());
        boolean zeroStock = selected.amount() <= 0 || selected.virtual();
        boolean inCart = cloud.cart().containsKey(selected.key());
        boolean addForCraft = zeroStock && !cloud.botPickup() && !inCart;
        int remW = iw < 190 ? 54 : 64;
        String action = inCart ? "更新取货清单" : addForCraft ? "加入清单待合成" : zeroStock ? "按物品 ID 加入清单" : "加入取货清单";
        cartButton = shell.button(action, ix, actY, iw, actH, HubButton.Variant.PRIMARY, () -> {
            long req = requireValidQuantity(stackSize, false);
            if (req < 0) return;
            runCloud(() -> {
                if (addForCraft) cloud.addCraftTarget(selected.id(), req);
                else cloud.cart(selected, req);
                shell.showMessage("已加入清单：" + selected.name() + " ×" + req, false);
            });
        });
        int secondY = actY + actH + actGap;
        if (!isDefaultOwner && zeroStock) {
            mutationButtons.add(shell.button("设为默认仓", ix, secondY, iw - remW - 4, actH,
                HubButton.Variant.SECONDARY, () -> runCloud(cloud::makeDefault)));
        } else {
            long shortage = Math.max(0, total - selected.amount());
            String craftLabel = !zeroStock && shortage > 0 ? "合成缺口 (" + HubTheme.compactCount(shortage) + ")" : iw < 190 ? "云端合成" : "云端合成此物品";
            inspectorCraftBtn = shell.button(craftLabel, ix, secondY, cloud.privateMode() ? iw : iw - remW - 4, actH, HubButton.Variant.SECONDARY,
                () -> submitCraft(selected, stackSize, currentRequestedTotal(stackSize) > selected.amount()));
            inspectorCraftBtn.tooltip("需求超过库存时合成缺口，未超出时按设定数量合成 " + selected.id());
            mutationButtons.add(inspectorCraftBtn);
        }
        if (!cloud.privateMode()) shell.button(iw < 190 ? "补货" : "提醒补货", ix + iw - remW, secondY, remW, actH,
            HubButton.Variant.GHOST, () -> {
                long missing = Math.max(0, currentRequestedTotal(stackSize) - selected.amount());
                openRestock(selected, missing == 0 ? null : missing, "craft");
            }).tooltip("合成或取货缺料时提醒补货，可编辑数量或留空");
    }

    private void openRestock(HubWarehouse.Item item, Long amount, String source) {
        if (item == null) return;
        shell.openModal(new RestockReminderModal(cloud, item.id(), item.name(), item.virtual() ? "" : item.key(), amount, source));
    }

    private void initQuickWithdrawCard(int x, int y, int w, int h) {
        int ix = x + 8;
        int iw = w - 16;
        int by = y + h - 27;

        if (w >= 204 && !cloud.cart().isEmpty()) cartCraftButton(x + w - 115,y + 5,36,16);
        if (!cloud.cart().isEmpty() && !cloud.cartCraftActive()) {
            shell.button("清空", x + w - 76, y + 5, 32, 16, HubButton.Variant.GHOST, () -> {
                cloud.clearCart();
                shell.showMessage("取货清单已清空", false);
                shell.rebuildPreservingFocus();
            });
        }
        shell.button("详情", x + w - 41, y + 5, 33, 16, HubButton.Variant.GHOST, () -> {
            state.warehouseTab = HubSessionState.WarehouseSubTab.CART;
            shell.rebuildPreservingFocus();
        });

        initDelegateInput(ix, by - 22, iw, 18);
        initDelegateButton(ix, by, 21);
        int mainX = ix + DELEGATE_BUTTON_WIDTH + 4;
        int mainW = iw - DELEGATE_BUTTON_WIDTH - 4 - (cloud.cart().isEmpty() ? 0 : 52);
        withdrawButton = shell.button(
            withdrawLabel(false) + (cloud.cart().isEmpty() ? "" : " (" + cloud.cart().size() + ")"),
            mainX, by, mainW, 21,
            HubButton.Variant.PRIMARY,
            () -> runCloud(() -> cloud.withdraw("", false))
        );
        withdrawButton.tooltip(cloud.cart().isEmpty()
            ? "先在上方将物品加入清单，再点击直接提交取货"
            : "立即向云仓机器人提交当前清单的取货请求");

        if (!cloud.cart().isEmpty()) {
            HubButton wdDep = shell.button("取后存", mainX + mainW + 4, by, 48, 21, HubButton.Variant.SECONDARY,
                () -> runCloud(() -> cloud.withdraw("", true)));
            wdDep.tooltip(returnHint());
            mutationButtons.add(wdDep);
        }
    }

    private String returnHint() {
        return cloud.privateMode() ? "共享仓分两次传送。先拾取货物，等机器人再次到达并显示「收取余料」后再交货。"
            : "取完清单物品后顺便让机器人存货（仅支持本人）";
    }

    private void initDelegateInput(int x, int y, int w, int h) {
        if (cloud.privateMode()) {
            shell.button("共享库存 · 仅本人收货", x, y, w, h, HubButton.Variant.GHOST, () -> {}).active = false;
            return;
        }
        delegateInput = shell.editBox("wh-delegate-recipient", "代取玩家 ID", cloud.delegateRecipient(), x, y, w, h, 16, value -> {
            if (HubWarehouse.validPlayerIdInput(value)) {
                try { cloud.setDelegateRecipient(value); }
                catch (IOException error) { shell.showMessage(FlightClient.message(error), true); }
            }
            updateDelegateButton();
            updateDelegateSuggestions();
        });
        delegateInput.setTooltip(Tooltip.create(Component.literal("代取玩家 ID 需为 3–16 位字母、数字或下划线，输入会自动保存\nTab 补全在线 ID，连续 Tab 切换，Shift+Tab 反向切换")));
    }

    private void updateDelegateSuggestions() {
        if (delegateInput == null) { delegateSuggestions.clear(); return; }
        String tip = "代取玩家 ID 需为 3–16 位字母、数字或下划线，输入会自动保存\nTab 补全在线 ID，连续 Tab 切换，Shift+Tab 反向切换";
        if (delegateInput.isFocused()) {
            var connection = Minecraft.getInstance().getConnection();
            var online = connection == null ? List.<String>of()
                : connection.getOnlinePlayers().stream().map(info -> info.getProfile().name()).toList();
            delegateSuggestions.update(delegateInput.getValue(), online);
            String suffix = delegateSuggestions.suffix();
            delegateInput.setSuggestion(suffix != null && delegateInput.getCursorPosition() == delegateInput.getValue().length()
                && delegateInput.getHighlighted().isEmpty() ? suffix + " [Tab]" : null);
            var matches = delegateSuggestions.matches();
            tip += matches.isEmpty() ? "\n没有匹配的在线玩家 ID"
                : "\n在线推荐（" + matches.size() + "）：\n" + String.join("\n", matches.stream().limit(8).toList())
                    + (matches.size() > 8 ? "\n… 其余 ID 可继续按 Tab 切换" : "");
        } else {
            delegateSuggestions.clear();
            delegateInput.setSuggestion(null);
        }
        if (!tip.equals(delegateTooltip)) {
            delegateTooltip = tip;
            delegateInput.setTooltip(Tooltip.create(Component.literal(tip)));
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() != InputConstants.KEY_TAB || (event.modifiers() & SHORTCUT_MODIFIERS) != 0
            || delegateInput == null || !delegateInput.active || !delegateInput.visible || !delegateInput.isFocused()
            || delegateInput.getCursorPosition() != delegateInput.getValue().length() || !delegateInput.getHighlighted().isEmpty()) return false;
        updateDelegateSuggestions();
        String name = delegateSuggestions.complete((event.modifiers() & SHIFT_MODIFIER) != 0);
        if (name == null) return false;
        delegateInput.setValue(name);
        delegateInput.setCursorPosition(name.length());
        delegateInput.setHighlightPos(name.length());
        return true;
    }

    private String withdrawLabel(boolean tight) {
        return cloud.botPickup() ? (tight ? "私聊取" : "私聊取货") : (tight ? "取货" : "开始取货");
    }

    private void initDelegateButton(int x, int y, int h) {
        if (cloud.privateMode()) return;
        delegateButton = shell.button("代取", x, y, DELEGATE_BUTTON_WIDTH, h, HubButton.Variant.SECONDARY,
            () -> runCloud(() -> cloud.withdrawFor(delegateInput.getValue())));
        delegateButton.tooltip(cloud.botPickup() ? "私聊机器人取货并传送到所填的玩家 ID" : "按当前清单取货并传送到所填的玩家 ID");
    }

    private void updateDelegateButton() {
        if (delegateButton != null) delegateButton.active = cloud.canPickUp() && !cloud.cart().isEmpty()
            && HubWarehouse.validPlayerId(delegateInput.getValue());
    }

    private void resolveSelected(List<HubWarehouse.Item> pool) {
        if (state.warehouseSelectedKey.isEmpty()) {
            selected = null;
            return;
        }
        for (HubWarehouse.Item item : pool) {
            if (item.key().equals(state.warehouseSelectedKey)) {
                selected = item;
                return;
            }
        }
        // Keep ID-based orders editable even when a refresh changed the visible stock variants.
        if (state.warehouseSelectedKey.startsWith("item:") && cloud.cart().containsKey(state.warehouseSelectedKey)) {
            selected = cloud.itemByKey(state.warehouseSelectedKey);
            return;
        }
        for (HubWarehouse.Item item : pool) {
            if (item.id().equals(state.warehouseSelectedKey)) {
                selected = item;
                state.warehouseSelectedKey = item.key();
                return;
            }
        }
        selected = null;
    }

    private void selectItem(HubWarehouse.Item item) { selectItem(item,false); }
    private void selectItem(HubWarehouse.Item item, boolean editCart) {
        selected = item;
        state.warehouseSelectedKey = item.key();
        int stackSize = WarehouseCatalog.maxStackSize(item.id());
        long initial = editCart ? cloud.cart().getOrDefault(item.key(),0L) : 0;
        applyDecomposedAmount(initial, stackSize);
        if (inspectorW == 0) {
            shell.openModal(new NarrowItemActionModal(item));
        } else {
            shell.rebuildPreservingFocus();
        }
    }

    private void applyDecomposedAmount(long total, int stackSize) {
        WarehouseQuantity.Parts parts = WarehouseQuantity.decompose(total, stackSize);
        boxesText = Long.toString(parts.boxes());
        stacksText = Long.toString(parts.stacks());
        singlesText = Long.toString(parts.singles());
    }

    private long currentRequestedTotal(int stackSize) {
        try {
            long b = WarehouseQuantity.parseNonNegative(boxesText);
            long s = WarehouseQuantity.parseNonNegative(stacksText);
            long g = WarehouseQuantity.parseNonNegative(singlesText);
            return WarehouseQuantity.total(b, s, g, stackSize);
        } catch (IllegalArgumentException invalid) {
            return -1L;
        }
    }

    private void adjustPart(String which, long delta, int stackSize) {
        try {
            long b = WarehouseQuantity.parseNonNegative(boxesText);
            long s = WarehouseQuantity.parseNonNegative(stacksText);
            long g = WarehouseQuantity.parseNonNegative(singlesText);
            switch (which) {
                case "box" -> b = Math.max(0L, b + delta);
                case "stack" -> s = Math.max(0L, s + delta);
                case "single" -> g = Math.max(0L, g + delta);
            }
            boxesText = Long.toString(b);
            stacksText = Long.toString(s);
            singlesText = Long.toString(g);
            shell.rebuildPreservingFocus();
        } catch (IllegalArgumentException e) {
            shell.showMessage(e.getMessage(), true);
        }
    }

    private long requireValidQuantity(int stackSize, boolean allowZero) {
        try {
            long total = currentRequestedTotal(stackSize);
            if (total < (allowZero ? 0 : 1)) {
                shell.showMessage("请先设置大于 0 的数量（盒 / 组 / 件）", true);
                return -1;
            }
            return total;
        } catch (IllegalArgumentException e) {
            shell.showMessage(e.getMessage(), true);
            return -1;
        }
    }

    private void submitCraft(HubWarehouse.Item target, int stackSize, boolean onlyShortage) {
        long total = requireValidQuantity(stackSize, false);
        if (total <= 0) return;
        long craftAmount = onlyShortage ? Math.max(1L, total - target.amount()) : total;
        if (craftAmount > 1_000_000L) {
            shell.showMessage("单次合成数量上限为 1,000,000 件", true);
            return;
        }
        runCloud(() -> {
            cloud.craft(target.id(), craftAmount);
            shell.showMessage("正在核对云端合成：" + target.name() + " ×" + craftAmount, false);
        });
    }

    private void initCart(int x, int y, int w, int h) {
        boolean split = w >= 540;
        if (!split) {
            // Narrow mode: clean top switcher so small screens can access BOTH Cart List and Shortage Preview!
            WarehouseResponseParser.PlanSummary plan = WarehouseResponseParser.parsePlan(cloud.lastPlanJson());
            int half = (w - 4) / 2;
            HubButton listTab = shell.button("清单列表 (" + cloud.cart().size() + ")", x, y, half, 19,
                !state.warehouseNarrowCartPreview ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST, () -> {
                    state.warehouseNarrowCartPreview = false;
                    shell.rebuildPreservingFocus();
                });
            HubButton prevTab = shell.button("缺料预览", x + half + 4, y, w - half - 4, 19,
                state.warehouseNarrowCartPreview ? HubButton.Variant.TAB_ACTIVE : HubButton.Variant.GHOST, () -> {
                    state.warehouseNarrowCartPreview = true;
                    shell.rebuildPreservingFocus();
                });
            if (!plan.shortages().isEmpty()) {
                prevTab.badge("缺" + plan.shortages().size(), HubTheme.WARN_BG, HubTheme.WARN);
            }
            if (state.warehouseNarrowCartPreview) {
                initCartPreviewPanel(x, y + 22, w, Math.max(60, h - 22));
                return;
            }
            initCartListPanel(x, y + 22, w, Math.max(60, h - 22), false);
            return;
        }
        int leftW = (int) (w * 0.58);
        int rightX = x + leftW + 8;
        int rightW = w - leftW - 8;
        initCartListPanel(x, y, leftW, h, true);
        initCartPreviewPanel(rightX, y, rightW, h);
    }

    private void cartCraftButton(int x, int y, int craftW, int height) {
        String label = cloud.cartCraftActive() ? (craftW < 50 ? "进度" : "合成进度") : (craftW < 50 ? "合成" : "清单合成");
        HubButton craft = shell.button(label, x, y, craftW, height, HubButton.Variant.PRIMARY, () -> {
            try {
                var work = cloud.cartCraft();
                if (work == null || work.preview()) work = cloud.prepareCartCraft();
                shell.openModal(new CartCraftModal(cloud, work));
            } catch (RuntimeException e) { shell.showMessage(FlightClient.message(e), true); }
        });
        craft.active = !cloud.cart().isEmpty();
        craft.tooltip("先预览再逐项合成，可选只补缺口或按清单全量合成。不会自动取货。");
    }

    private void initCartListPanel(int x, int y, int leftW, int h, boolean split) {
        boolean tight = leftW < 360;
        int importW = tight ? 34 : 62;
        int clearW = tight ? 34 : 48;
        int craftW = leftW < 238 ? 36 : 64;
        int recW = leftW - 16 - importW - clearW - craftW - 12;
        initDelegateInput(x + 8, y + 6, recW, 19);
        int craftX = x + 8 + recW + 4;
        cartCraftButton(craftX,y + 6,craftW,19);
        HubButton importBtn = shell.button(tight ? "导入" : "导入投影", craftX + craftW + 4, y + 6, importW, 19, HubButton.Variant.SECONDARY, () -> {
            shell.openModal(new SchematicImportModal());
        });
        importBtn.tooltip("浏览本地原理图并统计材料，无需粘贴路径或上传文件；无需打印器");
        mutationButtons.add(importBtn);

        shell.button("清空", x + leftW - 8 - clearW, y + 6, clearW, 19, HubButton.Variant.DANGER, () -> {
            cloud.clearCart();
            shell.showMessage("取货清单已清空", false);
            shell.rebuildPreservingFocus();
        }).active = !cloud.cartCraftActive();

        List<Map.Entry<String, Long>> entries = List.copyOf(cloud.cart().entrySet());
        int listTop = y + 30;
        int rowStride = h < 170 ? 28 : 34;
        int rowH = rowStride - 4;
        int listH = Math.max(rowStride, h - 62);
        int rowsPerPage = Math.max(1, listH / rowStride);
        cartPageCount = Math.max(1, (entries.size() + rowsPerPage - 1) / rowsPerPage);
        cartPage = Math.max(0, Math.min(cartPage, cartPageCount - 1));

        int start = cartPage * rowsPerPage;
        int editW = tight ? 30 : 36;
        int delW = tight ? 20 : 26;
        int btnYOff = Math.max(2, (rowH - 18) / 2);
        for (int i = start; i < Math.min(entries.size(), start + rowsPerPage); i++) {
            var entry = entries.get(i);
            int ry = listTop + (i - start) * rowStride;
            HubWarehouse.Item item = cloud.itemByKey(entry.getKey());
            int stackSize = item == null ? 64 : WarehouseCatalog.maxStackSize(item.id());

            int rx = x + leftW - 10;
            shell.button("×", rx - delW, ry + btnYOff, delW, 18, HubButton.Variant.DANGER, () -> {
                cloud.removeCart(entry.getKey());
                shell.rebuildPreservingFocus();
            }).active = !cloud.cartCraftActive();
            rx -= delW + 3;
            shell.button("+", rx - 18, ry + btnYOff, 18, 18, HubButton.Variant.GHOST, () -> {
                long next = Math.min(WarehouseQuantity.MAX_AMOUNT, entry.getValue() + stackSize);
                runCloud(() -> cloud.setCartAmount(entry.getKey(), next));
            }).active = !cloud.cartCraftActive();
            rx -= 20;
            shell.button("−", rx - 18, ry + btnYOff, 18, 18, HubButton.Variant.GHOST, () -> {
                long next = Math.max(0L, entry.getValue() - stackSize);
                runCloud(() -> cloud.setCartAmount(entry.getKey(), next));
            }).active = !cloud.cartCraftActive();
            rx -= 21;
            HubButton editBtn = shell.button("改量", rx - editW, ry + btnYOff, editW, 18, HubButton.Variant.GHOST, () -> {
                if (item != null) {
                    state.warehouseTab = HubSessionState.WarehouseSubTab.STOCK;
                    selectItem(item,true);
                }
            });
            editBtn.tooltip("在物品检视器中按 盒 / 组 / 件 调整数量");
            editBtn.active = !cloud.cartCraftActive();
        }

        int ay = y + h - 26;
        int pagerW = cartPageCount > 1 ? 46 : 0;
        if (cartPageCount > 1) {
            HubButton cp = shell.button("‹", x + 8, ay, 20, 20, HubButton.Variant.GHOST, () -> { cartPage = Math.max(0, cartPage - 1); shell.rebuildPreservingFocus(); });
            cp.active = cartPage > 0;
            HubButton cn = shell.button("›", x + 30, ay, 20, 20, HubButton.Variant.GHOST, () -> { cartPage = Math.min(cartPageCount - 1, cartPage + 1); shell.rebuildPreservingFocus(); });
            cn.active = cartPage + 1 < cartPageCount;
        }
        int ax = x + 8 + pagerW;
        int aw = leftW - 16 - pagerW;
        int part = (aw - DELEGATE_BUTTON_WIDTH - 12) / 3;
        HubButton previewBtn = shell.button("预览缺料", ax, ay, part, 20, HubButton.Variant.SECONDARY, () -> {
            if (!split) state.warehouseNarrowCartPreview = true;
            runCloud(() -> cloud.preview(""));
        });
        HubButton wdDepBtn = shell.button(tight ? "取后存" : "取后存货", ax + part + 4, ay, part, 20, HubButton.Variant.SECONDARY,
            () -> runCloud(() -> cloud.withdraw("", true)));
        wdDepBtn.tooltip(returnHint());
        int delegateX = ax + (part + 4) * 2;
        initDelegateButton(delegateX, ay, 20);
        int goX = delegateX + DELEGATE_BUTTON_WIDTH + 4;
        withdrawButton = shell.button(withdrawLabel(tight) + " (" + cloud.cart().size() + ")", goX, ay, ax + aw - goX, 20, HubButton.Variant.PRIMARY,
            () -> runCloud(() -> cloud.withdraw("", false)));
        mutationButtons.add(previewBtn);
        mutationButtons.add(wdDepBtn);
    }

    private void initCartPreviewPanel(int rightX, int y, int rightW, int h) {
        if (cloud.lastPlanJson() != null) {
            shell.button("复制JSON", rightX + rightW - 68, y + 5, 60, 18, HubButton.Variant.GHOST, () -> {
                shell.setClipboard(new GsonBuilder().setPrettyPrinting().create().toJson(cloud.lastPlanJson()));
                shell.showMessage("已复制预览 JSON", false);
            });
        }
        WarehouseResponseParser.PlanSummary plan = WarehouseResponseParser.parsePlan(cloud.lastPlanJson());
        int sy = y + (plan.notes().isEmpty() ? 40 : 54);
        int maxShortages = Math.min(plan.shortages().size(), Math.max(1, (h - (sy - y) - 10) / 28));
        for (int i = 0; i < maxShortages; i++) {
            WarehouseResponseParser.ShortageEntry s = plan.shortages().get(i);
            if (!s.itemId().isEmpty() && s.missing() > 0) {
                HubButton craftShortage = shell.button("合成", rightX + rightW - 46, sy + 3, 36, 18, HubButton.Variant.PRIMARY, () -> {
                    long amt = Math.min(1_000_000L, s.missing());
                    runCloud(() -> cloud.craft(s.itemId(), amt));
                });
                craftShortage.tooltip("向默认仓库发起 !合成 " + s.itemId() + " " + s.missing());
                mutationButtons.add(craftShortage);
                if (!cloud.privateMode()) shell.button("补货", rightX + rightW - 88, sy + 3, 38, 18, HubButton.Variant.GHOST,
                    () -> shell.openModal(new RestockReminderModal(cloud, s.itemId(), s.name(), "", s.missing(), "shortage")))
                    .tooltip("向 QQ 群提醒补货，缺少数量可以修改或留空");
            }
            sy += 28;
        }
    }

    private void initInfo(int x, int y, int w, int h) {
        String[] kinds = cloud.privateMode() ? new String[]{"流水"} : new String[]{"流水", "组织仓库", "订阅", "在线玩家"};
        infoBarWrapped = w < 430;
        if (infoBarWrapped) {
            int kw = (w - 9) / 4;
            for (int i = 0; i < kinds.length; i++) {
                String kind = kinds[i];
                boolean active = kind.equals(state.warehouseInfoKind);
                int bw = i == kinds.length - 1 ? (w - (kw + 3) * i) : kw;
                HubButton b = shell.button(kind, x + i * (kw + 3), y, bw, 19, active ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
                    state.warehouseInfoKind = kind;
                    infoPage = 0;
                    runCloud(() -> cloud.information(kind));
                });
                mutationButtons.add(b);
            }
            int row2Y = y + 22;
            HubButton ref = shell.button("刷新", x + w - 108, row2Y, 48, 18, HubButton.Variant.SECONDARY,
                () -> runCloud(() -> cloud.information(state.warehouseInfoKind)));
            mutationButtons.add(ref);
            shell.button("复制JSON", x + w - 56, row2Y, 56, 18, HubButton.Variant.GHOST, () -> {
                if (cloud.lastInfoJson() != null) {
                    shell.setClipboard(new GsonBuilder().setPrettyPrinting().create().toJson(cloud.lastInfoJson()));
                    shell.showMessage("已复制原始 JSON", false);
                }
            });
        } else {
            int kw = w >= 500 ? 68 : 56;
            int kx = x;
            for (String kind : kinds) {
                boolean active = kind.equals(state.warehouseInfoKind);
                HubButton b = shell.button(kind, kx, y, kw, 20, active ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
                    state.warehouseInfoKind = kind;
                    infoPage = 0;
                    runCloud(() -> cloud.information(kind));
                });
                mutationButtons.add(b);
                kx += kw + 4;
            }
            HubButton ref = shell.button("查询刷新", x + w - 122, y, 58, 20, HubButton.Variant.SECONDARY,
                () -> runCloud(() -> cloud.information(state.warehouseInfoKind)));
            mutationButtons.add(ref);
            shell.button("复制JSON", x + w - 60, y, 60, 20, HubButton.Variant.GHOST, () -> {
                if (cloud.lastInfoJson() != null) {
                    shell.setClipboard(new GsonBuilder().setPrettyPrinting().create().toJson(cloud.lastInfoJson()));
                    shell.showMessage("已复制原始 JSON", false);
                }
            });
        }

        List<WarehouseResponseParser.InfoRow> rows = WarehouseResponseParser.parseInfo(state.warehouseInfoKind, cloud.lastInfoJson());
        int topUsed = infoBarWrapped ? 44 : 26;
        int rowsPerPage = Math.max(1, (h - topUsed - 24) / 26);
        infoPageCount = Math.max(1, (rows.size() + rowsPerPage - 1) / rowsPerPage);
        infoPage = Math.max(0, Math.min(infoPage, infoPageCount - 1));
        if (infoPageCount > 1) {
            int fy = y + h - 20;
            HubButton prev = shell.button("‹ 上一页", x, fy, 56, 19, HubButton.Variant.GHOST, () -> { infoPage--; shell.rebuildPreservingFocus(); });
            prev.active = infoPage > 0;
            HubButton next = shell.button("下一页 ›", x + 60, fy, 56, 19, HubButton.Variant.GHOST, () -> { infoPage++; shell.rebuildPreservingFocus(); });
            next.active = infoPage + 1 < infoPageCount;
        }
    }

    private void filterItems(List<HubWarehouse.Item> merged) {
        Comparator<HubWarehouse.Item> order = state.warehouseSortByCount
            ? Comparator.<HubWarehouse.Item>comparingInt(i -> i.amount() > 0 ? 0 : 1)
                .thenComparing(Comparator.comparingLong(HubWarehouse.Item::amount).reversed())
                .thenComparing(HubWarehouse.Item::name)
                .thenComparing(HubWarehouse.Item::key)
            : Comparator.comparing(HubWarehouse.Item::name)
                .thenComparingInt(i -> i.amount() > 0 ? 0 : 1)
                .thenComparing(HubWarehouse.Item::key);

        shown = merged.stream().filter(this::matchesItem).sorted(order).toList();
        resolveSelected(merged);
    }

    private boolean matchesItem(HubWarehouse.Item item) {
        if ("favorites".equals(state.warehouseCategory) && !cloud.favorite(item)) return false;
        if ("boxes".equals(state.warehouseCategory) && !item.id().endsWith("shulker_box")) return false;
        WarehouseCatalog.Category cat = catalog.category(state.warehouseCategory);
        if (!cat.contents().isEmpty() && !cat.contents().contains(WarehouseCatalog.icon(item.id()).getItem())) return false;
        if (!state.warehouseEnchantment.isEmpty()) {
            var enchantments = WarehouseItemInfo.enchantments(item);
            if (state.warehouseEnchantment.equals("any") && enchantments.isEmpty()) return false;
            if (state.warehouseEnchantment.equals("none") && !enchantments.isEmpty()) return false;
            if (!state.warehouseEnchantment.equals("any") && !state.warehouseEnchantment.equals("none") && !enchantments.containsKey(state.warehouseEnchantment)) return false;
        }
        String q = state.warehouseSearch.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return true;
        String cacheKey = item.key() + "|" + item.name() + "|" + item.detail() + "|" + dev.cloudflight.HubCloudApi.text(item.source(),"detailsVersion","");
        String hay = searchCache.computeIfAbsent(cacheKey, ignored -> HubItemSearch.terms(item.name() + " " + item.id() + " " + item.shortKey() + " " + item.detail() + " " + WarehouseItemInfo.searchText(item)));
        return hay.contains(q);
    }

    private void runCloud(ThrowingAction action) {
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

    private void updateMutationButtons() {
        for (HubButton b : mutationButtons) b.active = !cloud.cartCraftActive() && !cloud.busy() && (b == loginButton || cloud.loggedIn());
        if (cartButton != null) cartButton.active = cloud.canPickUp();
        if (withdrawButton != null) {
            withdrawButton.active = cloud.canPickUp() && !cloud.cart().isEmpty();
            if (cloud.botPickup()) withdrawButton.tooltip("网站刷新失败，按缓存清单私聊机器人，实际库存和权限由机器人核对");
        }
        updateDelegateButton();
    }

    @Override
    public void tick() {
        cloud.watch(true);
        if (lastRevision != cloud.revision()) {
            lastRevision = cloud.revision();
            lastSearch = state.warehouseSearch;
            shell.rebuildPreservingFocus();
            return;
        }
        if (state.warehouseTab == HubSessionState.WarehouseSubTab.STOCK && scrollGrid != null) {
            if (!pendingSearch.equals(state.warehouseSearch)) { pendingSearch=state.warehouseSearch;searchChangedAt=System.currentTimeMillis(); }
            if (!lastSearch.equals(pendingSearch) && System.currentTimeMillis()-searchChangedAt>=120) {
                lastSearch=pendingSearch;
                filterItems(catalog.mergedItems(cloud.items(),state.warehouseExpandBoxes,state.warehouseCategory,state.warehouseShowZeroStock));
                scrollGrid.items(shown);
            }
        }
        updateMutationButtons();
        updateDelegateSuggestions();
        if (inspectorCraftBtn != null && selected != null && selected.amount() > 0) {
            long total = currentRequestedTotal(inspectorStackSize);
            long shortage = total > selected.amount() ? (total - selected.amount()) : 0L;
            String expected = shortage > 0 ? ("合成缺口 (" + HubTheme.compactCount(shortage) + ")") : "云端合成此物品";
            if (!expected.equals(inspectorCraftBtn.getMessage().getString())) {
                inspectorCraftBtn.setMessage(Component.literal(expected));
            }
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        if (!cloud.canBrowse()) {
            renderLoginCard(g, font, x, y, w, h);
            return;
        }

        // Render capacity indicator right next to Warehouse Picker on the single top bar
        if (quotaMaxW >= 48) {
            if (cloud.quotaTotal() > 0) {
                String qText = cloud.quotaUsed() + "/" + cloud.quotaTotal();
                int tw = font.width(qText);
                HubTheme.text(g, font, qText, quotaX, pickerY + 6, quotaMaxW, HubTheme.MUTED);
                if (quotaMaxW - tw >= 32) {
                    double ratio = (double) cloud.quotaUsed() / Math.max(1L, cloud.quotaTotal());
                    int barW = Math.min(44, quotaMaxW - tw - 6);
                    HubTheme.progressBar(g, quotaX + tw + 4, pickerY + 7, barW, 5, ratio, ratio > 0.9 ? HubTheme.WARN : HubTheme.ACCENT);
                }
            } else if (!cloud.liveStock()) {
                HubTheme.badge(g, font, "缓存", quotaX, pickerY + 3, HubTheme.WARN_BG, HubTheme.WARN_BORDER, HubTheme.WARN);
            }
        }

        int pad = w < 460 ? 5 : 8;
        int cx = x + pad;
        int cw = w - pad * 2;
        int bodyY = topBarY + toolbarHeight;
        int bodyH = Math.max(60, (y + h - (h < 220 ? 3 : 5)) - bodyY);

        switch (state.warehouseTab) {
            case STOCK -> renderStockAndCraft(g, font, cx, bodyY, cw, bodyH);
            case CART -> renderCart(g, font, cx, bodyY, cw, bodyH);
            case INFO -> renderInfo(g, font, cx, bodyY, cw, bodyH);
        }
    }

    private void renderLoginCard(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        int cardW = Math.min(360, Math.max(200, w - 16));
        int cardH = Math.min(166, Math.max(122, h - 10));
        int cx = x + (w - cardW) / 2;
        int cy = y + Math.max(5, (h - cardH) / 2);
        boolean compact = cardH < 154;
        HubTheme.panel(g, cx, cy, cardW, cardH, HubTheme.CARD, HubTheme.BORDER);
        HubTheme.icon(g, new ItemStack(Items.CHEST), cx + 14, cy + (compact ? 10 : 16), compact ? 20 : 24);
        int textX = cx + (compact ? 40 : 48);
        HubTheme.text(g, font, "连接云端仓库", textX, cy + (compact ? 10 : 16), cardW - (compact ? 52 : 64), HubTheme.TEXT);
        HubTheme.text(g, font, "登录后浏览库存、按盒/组/件取货及发起云端合成", textX, cy + (compact ? 22 : 30), cardW - (compact ? 52 : 64), HubTheme.MUTED);

        String endpoint = cloud.connected() ? cloud.preferences().endpoint : "未连接服务器";
        int boxY = cy + (compact ? 36 : 50);
        int boxH = compact ? 30 : 34;
        HubTheme.panel(g, cx + 14, boxY, cardW - 28, boxH, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
        HubTheme.text(g, font, "云仓地址：" + endpoint, cx + 22, boxY + (compact ? 4 : 6), cardW - 44, HubTheme.TEXT);
        HubTheme.text(g, font, "角色：" + (cloud.selfName().isEmpty() ? "—" : cloud.selfName()) + " · 会话仅存内存", cx + 22, boxY + (compact ? 16 : 20), cardW - 44, HubTheme.FAINT);
    }

    private void renderStockAndCraft(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        if (inspectorW > 0) {
            renderCompactInspector(g, font, inspectorX, y, inspectorW, inspectorCardH);
            renderQuickWithdrawCard(g, font, inspectorX, quickCardY, inspectorW, quickCardH);
        } else if (narrowCartBar) {
            int barY = y + h - NARROW_CART_BAR_HEIGHT;
            HubTheme.panel(g, x, barY, w, NARROW_CART_BAR_HEIGHT, HubTheme.CARD, HubTheme.ACCENT_BORDER);
            int rightReserve = Math.min(86, w / 3) + Math.min(62, w / 4) + DELEGATE_BUTTON_WIDTH + 19;
            if (w > rightReserve) HubTheme.text(g, font, "待取清单 (" + cloud.cart().size() + " 项)", x + 8, y + h - 15, w - rightReserve, HubTheme.ACCENT);
        }
    }

    private void renderCompactInspector(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubTheme.panel(g, x, y, w, h, HubTheme.CARD, HubTheme.BORDER);
        int ix = x + 8;
        int iw = w - 16;

        if (selected == null) {
            HubTheme.icon(g, new ItemStack(Items.CHEST), x + (w - 28) / 2, y + Math.max(16, h / 2 - 40), 28);
            HubTheme.textCenter(g, font, "点击左侧物品", x + w / 2, y + Math.max(50, h / 2 - 4), HubTheme.TEXT);
            HubTheme.textCenter(g, font, "按 盒/组/件 取货或云端合成", x + w / 2, y + Math.max(64, h / 2 + 10), HubTheme.MUTED);
            return;
        }

        ItemStack stack = WarehouseItemInfo.get(selected).icon();
        int stackSize = WarehouseCatalog.maxStackSize(selected.id());
        long perBox = WarehouseQuantity.perBox(stackSize);

        if (inspectorCompact) {
            HubTheme.icon(g, stack, ix, y + 4, 18);
            HubTheme.text(g, font, selected.name(), ix + 23, y + 4, iw - 86, HubTheme.TEXT);
            String stockLine = selected.amount() > 0
                ? ("可取 " + HubTheme.compactCount(selected.amount()) + "（散" + HubTheme.compactCount(selected.loose()) + " 盒" + HubTheme.compactCount(selected.boxed()) + "）")
                : cloud.botPickup() ? "库存待机器人核对" : "库存 0 · 可直接云端合成";
            HubTheme.text(g, font, stockLine, ix + 23, y + 14, iw - 86, selected.amount() > 0 ? HubTheme.ACCENT : HubTheme.WARN);
        } else {
            HubTheme.icon(g, stack, ix, y + 6, 24);
            HubTheme.text(g, font, selected.name(), ix + 29, y + 6, iw - 96, HubTheme.TEXT);
            String subId = selected.virtual() ? selected.id() : ("#" + selected.shortKey() + " · " + selected.id());
            HubTheme.text(g, font, subId, ix + 29, y + 18, iw - 96, HubTheme.FAINT);

            HubTheme.panel(g, ix, y + 33, iw, 28, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            if (selected.amount() > 0) {
                HubTheme.text(g, font, "可取 " + String.format(Locale.ROOT, "%,d", selected.amount()) + " 件", ix + 6, y + 37, iw - 12, HubTheme.ACCENT);
                HubTheme.text(g, font, "散装 " + selected.loose() + " · 盒内 " + selected.boxed(), ix + 6, y + 48, iw - 12, HubTheme.MUTED);
            } else {
                HubTheme.text(g, font, cloud.botPickup() ? "库存待机器人核对" : "当前库存 0 · 可直接云端合成", ix + 6, y + 37, iw - 12, HubTheme.WARN);
                HubTheme.text(g, font, cloud.botPickup() ? "按物品 ID 取货，不指定物品属性" : "原料取自默认仓库散装库存", ix + 6, y + 48, iw - 12, HubTheme.MUTED);
            }
        }

        int rowY = y + (inspectorCompact ? 29 : 66);
        int rowStride = inspectorCompact ? 19 : 20;
        int labelW = w < 204 ? 52 : 60;
        HubTheme.text(g, font, "盒 (×" + perBox + ")", ix, rowY + 4, labelW, HubTheme.TEXT);
        HubTheme.text(g, font, "组 (×" + stackSize + ")", ix, rowY + rowStride + 4, labelW, HubTheme.TEXT);
        HubTheme.text(g, font, "件 (×1)", ix, rowY + rowStride * 2 + 4, labelW, HubTheme.TEXT);

        int totalY = rowY + rowStride * 3 + 19;
        long total = currentRequestedTotal(stackSize);
        if (total < 0) {
            HubTheme.text(g, font, "请输入有效的非负整数", ix, totalY, iw, HubTheme.DANGER);
        } else {
            String extra = "";
            int color = HubTheme.ACCENT;
            if (selected.amount() > 0 && total > selected.amount()) {
                extra = " · 缺 " + HubTheme.compactCount(total - selected.amount());
                color = HubTheme.WARN;
            } else if (cloud.cart().containsKey(selected.key())) {
                extra = " · 已选 " + HubTheme.compactCount(cloud.cart().get(selected.key()));
            }
            if (inspectorCompact) {
                HubTheme.text(g, font, "总计：" + WarehouseQuantity.formatSummary(total, stackSize) + extra, ix, totalY, iw, color);
            } else {
                HubTheme.text(g, font, "总计：" + WarehouseQuantity.formatSummary(total, stackSize), ix, totalY, iw, HubTheme.ACCENT);
                if (selected.amount() > 0 && total > selected.amount()) {
                    HubTheme.text(g, font, "超出库存 · 缺口 " + (total - selected.amount()) + " 件", ix, totalY + 11, iw, HubTheme.WARN);
                } else if (cloud.cart().containsKey(selected.key())) {
                    HubTheme.text(g, font, "清单已选：" + cloud.cart().get(selected.key()) + " 件", ix, totalY + 11, iw, HubTheme.MUTED);
                }
            }
        }
    }

    private void renderQuickWithdrawCard(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubTheme.panel(g, x, y, w, h, HubTheme.CARD, cloud.cart().isEmpty() ? HubTheme.BORDER : HubTheme.ACCENT_BORDER);
        HubTheme.text(g, font, "待取清单 (" + cloud.cart().size() + ")", x + 8, y + 8, w - (w >= 204 ? 126 : 90), HubTheme.TEXT);

        int listTop = y + 24;
        int maxLines = Math.max(0, (h - 73) / 13);
        if (maxLines == 0) return;
        if (cloud.cart().isEmpty()) {
            HubTheme.text(g, font, "清单为空，选择物品加入后", x + 8, listTop + 2, w - 16, HubTheme.MUTED);
            if (maxLines > 1) HubTheme.text(g, font, "点击下方「开始取货」直接发单", x + 8, listTop + 15, w - 16, HubTheme.FAINT);
            return;
        }
        boolean overflow = cloud.cart().size() > maxLines;
        int itemLimit = overflow ? Math.max(0, maxLines - 1) : maxLines;
        int shownCount = 0;
        for (var entry : cloud.cart().entrySet()) {
            if (shownCount >= itemLimit) break;
            HubWarehouse.Item item = cloud.itemByKey(entry.getKey());
            String name = item == null ? entry.getKey() : item.name();
            String line = "• " + name + " ×" + HubTheme.compactCount(entry.getValue());
            HubTheme.text(g, font, line, x + 8, listTop + shownCount * 13, w - 16, HubTheme.TEXT);
            shownCount++;
        }
        if (overflow) {
            HubTheme.text(g, font, "… 还有 " + (cloud.cart().size() - shownCount) + " 种物品", x + 8, listTop + shownCount * 13, w - 16, HubTheme.FAINT);
        }
    }

    private void renderCart(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        boolean split = w >= 540;
        if (!split) {
            int subY = y + 22, subH = Math.max(60, h - 22);
            if (state.warehouseNarrowCartPreview) renderCartPreviewPanel(g, font, x, subY, w, subH);
            else renderCartListPanel(g, font, x, subY, w, subH);
            return;
        }
        int leftW = (int) (w * 0.58);
        int rightX = x + leftW + 8;
        int rightW = w - leftW - 8;
        renderCartListPanel(g, font, x, y, leftW, h);
        renderCartPreviewPanel(g, font, rightX, y, rightW, h);
    }

    private void renderCartListPanel(GuiGraphicsExtractor g, Font font, int x, int y, int leftW, int h) {
        HubTheme.panel(g, x, y, leftW, h, HubTheme.CARD, HubTheme.BORDER);
        List<Map.Entry<String, Long>> entries = List.copyOf(cloud.cart().entrySet());
        int listTop = y + 30;
        int rowStride = h < 170 ? 28 : 34;
        int rowH = rowStride - 4;
        int listH = Math.max(rowStride, h - 62);
        int rowsPerPage = Math.max(1, listH / rowStride);
        int start = cartPage * rowsPerPage;
        boolean tight = leftW < 360;
        int controlsReserve = (tight ? 104 : 122) + 42;

        if (entries.isEmpty()) {
            HubTheme.text(g, font, "取货清单为空。可在「库存」添加物品，或点击「导入」。", x + 10, listTop + 12, leftW - 20, HubTheme.MUTED);
        }
        for (int i = start; i < Math.min(entries.size(), start + rowsPerPage); i++) {
            var entry = entries.get(i);
            int ry = listTop + (i - start) * rowStride;
            HubWarehouse.Item item = cloud.itemByKey(entry.getKey());
            boolean shortage = item != null && entry.getValue() > item.amount();
            HubTheme.panel(g, x + 8, ry, leftW - 16, rowH, shortage ? HubTheme.WARN_BG : HubTheme.CARD_ALT, shortage ? HubTheme.WARN_BORDER : HubTheme.BORDER_SUBTLE);
            int textW = Math.max(40, leftW - controlsReserve);
            if (item != null) {
                int iconSize = rowH < 26 ? 16 : 20;
                HubTheme.icon(g, WarehouseItemInfo.get(item).icon(), x + 12, ry + (rowH - iconSize) / 2, iconSize);
                int stackSize = WarehouseCatalog.maxStackSize(item.id());
                String title = item.name() + " ×" + HubTheme.compactCount(entry.getValue());
                String sub = WarehouseQuantity.formatSummary(entry.getValue(), stackSize) + " · 存 " + HubTheme.compactCount(item.amount());
                int tx = x + 16 + iconSize;
                HubTheme.text(g, font, title, tx, ry + (rowH < 26 ? 3 : 5), textW, HubTheme.TEXT);
                HubTheme.text(g, font, sub, tx, ry + (rowH < 26 ? 13 : 17), textW, shortage ? HubTheme.WARN : HubTheme.MUTED);
            } else {
                HubTheme.text(g, font, entry.getKey() + " ×" + entry.getValue(), x + 14, ry + 8, textW, HubTheme.TEXT);
            }
        }
    }

    private void renderCartPreviewPanel(GuiGraphicsExtractor g, Font font, int rightX, int y, int rightW, int h) {
        HubTheme.card(g, font, rightX, y, rightW, h, "取货与缺料预览", null);
        WarehouseResponseParser.PlanSummary plan = WarehouseResponseParser.parsePlan(cloud.lastPlanJson());
        HubTheme.text(g, font, plan.headline(), rightX + 10, y + 25, rightW - 20,
            plan.shortages().isEmpty() ? HubTheme.ACCENT : HubTheme.WARN);
        int py = y + 40;
        if (!plan.notes().isEmpty()) {
            HubTheme.text(g, font, String.join(" · ", plan.notes()), rightX + 10, py, rightW - 20, HubTheme.MUTED);
            py += 14;
        }
        int maxShortages = Math.min(plan.shortages().size(), Math.max(1, (h - (py - y) - 10) / 28));
        for (int i = 0; i < maxShortages; i++) {
            WarehouseResponseParser.ShortageEntry s = plan.shortages().get(i);
            HubTheme.panel(g, rightX + 10, py, rightW - 20, 24, HubTheme.WARN_BG, HubTheme.WARN_BORDER);
            HubTheme.text(g, font, s.name() + " 缺 " + s.missing(), rightX + 14, py + 3, Math.max(40, rightW - 110), HubTheme.WARN);
            HubTheme.text(g, font, "需 " + s.requested() + " / 有 " + s.available(), rightX + 14, py + 13, Math.max(40, rightW - 110), HubTheme.MUTED);
            py += 28;
        }
        if (!plan.ready().isEmpty() && py + 22 < y + h - 8) {
            HubTheme.text(g, font, "可取项 (" + plan.ready().size() + ")", rightX + 10, py + 2, rightW - 20, HubTheme.SUCCESS);
            py += 14;
            for (WarehouseResponseParser.ReadyEntry r : plan.ready()) {
                if (py + 12 > y + h - 8) break;
                String line = "• " + r.name() + " ×" + r.amount() + (r.note().isEmpty() ? "" : " (" + r.note() + ")");
                HubTheme.text(g, font, line, rightX + 12, py, rightW - 24, HubTheme.TEXT);
                py += 12;
            }
        }
    }

    private void renderInfo(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        int listY = y + (infoBarWrapped ? 44 : 26);
        int bottomReserve = infoPageCount > 1 ? 24 : 2;
        int listH = Math.max(36, (y + h - bottomReserve) - listY);
        if (infoBarWrapped) {
            HubTheme.text(g, font, state.warehouseInfoKind + (infoPageCount > 1 ? (" · " + (infoPage + 1) + "/" + infoPageCount) : ""), x + 2, y + 27, w - 116, HubTheme.MUTED);
        }
        HubTheme.panel(g, x, listY, w, listH, HubTheme.CARD, HubTheme.BORDER);
        List<WarehouseResponseParser.InfoRow> rows = WarehouseResponseParser.parseInfo(state.warehouseInfoKind, cloud.lastInfoJson());
        if (rows.isEmpty()) {
            HubTheme.text(g, font, cloud.busy() ? "正在查询 " + state.warehouseInfoKind + "…" : "点击上方「" + state.warehouseInfoKind + "」或「刷新」加载数据",
                x + 12, listY + 14, w - 24, HubTheme.MUTED);
            return;
        }
        int rowsPerPage = Math.max(1, (listH - 8) / 26);
        int start = infoPage * rowsPerPage;
        for (int i = start; i < Math.min(rows.size(), start + rowsPerPage); i++) {
            WarehouseResponseParser.InfoRow row = rows.get(i);
            int ry = listY + 5 + (i - start) * 26;
            HubTheme.panel(g, x + 6, ry, w - 12, 23, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            int badgeW = row.badge().isEmpty() ? 0 : font.width(row.badge()) + 16;
            HubTheme.text(g, font, row.primary(), x + 12, ry + 3, Math.max(40, w - 24 - badgeW), HubTheme.TEXT);
            if (!row.secondary().isEmpty()) {
                HubTheme.text(g, font, row.secondary(), x + 12, ry + 13, Math.max(40, w - 24 - badgeW), HubTheme.MUTED);
            }
            if (!row.badge().isEmpty()) {
                HubTheme.badgeRight(g, font, row.badge(), x + w - 12, ry + 5,
                    row.highlight() ? HubTheme.WARN_BG : HubTheme.ACCENT_BG,
                    row.highlight() ? HubTheme.WARN_BORDER : HubTheme.ACCENT_BORDER,
                    row.highlight() ? HubTheme.WARN : HubTheme.ACCENT);
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (vertical == 0 || !cloud.canBrowse()) return false;
        if (state.warehouseTab == HubSessionState.WarehouseSubTab.STOCK && scrollGrid != null && scrollGrid.isMouseOver(mx, my)) {
            return scrollGrid.scrollByWheel(vertical);
        }
        if (state.warehouseTab == HubSessionState.WarehouseSubTab.CART && cartPageCount > 1) {
            int next = Math.max(0, Math.min(cartPageCount - 1, cartPage + (vertical < 0 ? 1 : -1)));
            if (next != cartPage) { cartPage = next; shell.rebuildPreservingFocus(); return true; }
        }
        if (state.warehouseTab == HubSessionState.WarehouseSubTab.INFO && infoPageCount > 1) {
            int next = Math.max(0, Math.min(infoPageCount - 1, infoPage + (vertical < 0 ? 1 : -1)));
            if (next != infoPage) { infoPage = next; shell.rebuildPreservingFocus(); return true; }
        }
        return false;
    }

    @Override
    public void removed() {
        cloud.watch(false);
    }

    @Override
    public String statusText() {
        if (cloud.cartCraftActive() && cloud.cartCraft() != null) return "清单合成 · " + cloud.cartCraft().status();
        if(!cloud.craftProblem().isEmpty())return "合成异常 · "+cloud.craftProblem();
        String active = cloud.activeTaskMessage();
        if (!active.isEmpty()) return "机器人任务：" + active;
        if (!cloud.craftPending().isEmpty()) return "等待合成回执：" + cloud.craftPending();
        String base = (cloud.busy() ? "正在请求云仓… " : "") + cloud.stockStatus()+" · "+cloud.status();
        if (state.warehouseTab == HubSessionState.WarehouseSubTab.STOCK && !shown.isEmpty()) {
            return base + " · 显示 " + shown.size() + " 种（滚轮上下滑动）";
        }
        return base;
    }
    @Override public boolean statusError(){return !cloud.craftProblem().isEmpty();}

    private final class CategoryButton extends AbstractButton {
        private final WarehouseCatalog.Category cat;

        CategoryButton(WarehouseCatalog.Category cat, int x, int y, int w, int h) {
            super(x, y, w, h, Component.literal(cat.name()));
            this.cat = cat;
            setTooltip(Tooltip.create(Component.literal(cat.name())));
        }

        @Override
        public void onPress(InputWithModifiers input) {
            state.warehouseCategory = cat.key();
            state.warehouseScrollY = 0;
            shell.rebuildPreservingFocus();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
            int x = getX(), y = getY();
            boolean current = state.warehouseCategory.equals(cat.key());
            int bg = current ? HubTheme.ACCENT_BG : isHoveredOrFocused() ? HubTheme.SLOT_HOVER : HubTheme.CARD_ALT;
            int border = current ? HubTheme.ACCENT_BORDER : HubTheme.BORDER_SUBTLE;
            HubTheme.panel(g, x, y, width, height, bg, border);
            int iconSize = Math.min(24, Math.min(width - 6, height - 6));
            HubTheme.icon(g, cat.icon(), x + (width - iconSize) / 2, y + (height - iconSize) / 2, iconSize);
            if (current) g.fill(x + 2, y + height - 2, x + width - 2, y + height, HubTheme.ACCENT);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    private final class FilterOptionsModal implements dev.cloudflight.ui.widget.ModalDialog {
        @Override public String title() { return "筛选与排序"; }
        @Override public int preferredWidth() { return 280; }
        @Override public int preferredHeight() { return 196; }
        @Override public void init(HubShellScreen s, int x, int y, int w, int h) {
            int bw = w - 20;
            boolean onlyInStock = !state.warehouseShowZeroStock;
            s.button(onlyInStock ? "仅看有货：开" : "仅看有货：关（含0库存可合成）", x + 10, y + 10, bw, 22,
                onlyInStock ? HubButton.Variant.PRIMARY : HubButton.Variant.SECONDARY, () -> {
                    state.warehouseShowZeroStock = !state.warehouseShowZeroStock;
                    state.warehouseScrollY = 0;
                    s.rebuildPreservingFocus();
                });
            s.button("附魔筛选：" + state.warehouseEnchantmentLabel, x + 10, y + 38, bw, 22,
                state.warehouseEnchantment.isEmpty() ? HubButton.Variant.SECONDARY : HubButton.Variant.PRIMARY,
                () -> s.openModal(new WarehouseEnchantmentModal(cloud, state)));
            s.button(state.warehouseExpandBoxes ? "盒内模式：盒内展开" : "盒内模式：原盒模式", x + 10, y + 66, bw, 22,
                HubButton.Variant.SECONDARY, () -> {
                    state.warehouseExpandBoxes = !state.warehouseExpandBoxes;
                    state.warehouseScrollY = 0;
                    s.rebuildPreservingFocus();
                });
            s.button(state.warehouseSortByCount ? "排序方式：数量优先" : "排序方式：名称排序", x + 10, y + 94, bw, 22,
                HubButton.Variant.SECONDARY, () -> {
                    state.warehouseSortByCount = !state.warehouseSortByCount;
                    state.warehouseScrollY = 0;
                    s.rebuildPreservingFocus();
                });
            s.button("完成", x + w - 76, y + h - 26, 66, 20, HubButton.Variant.PRIMARY, s::closeModal);
        }
        @Override public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {}
    }

    private final class NarrowItemActionModal implements dev.cloudflight.ui.widget.ModalDialog {
        private final HubWarehouse.Item item;

        NarrowItemActionModal(HubWarehouse.Item item) {
            this.item = item;
        }

        @Override public String title() { return item.name() + " · 数量与合成"; }
        @Override public int preferredWidth() { return 316; }
        @Override public int preferredHeight() { return 248; }

        @Override
        public void init(HubShellScreen s, int x, int y, int w, int h) {
            selected = item;
            initCompactInspector(x, y, w, h);
        }

        @Override
        public void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h) {
            renderCompactInspector(g, Minecraft.getInstance().font, x, y, w, h);
        }
    }
}
