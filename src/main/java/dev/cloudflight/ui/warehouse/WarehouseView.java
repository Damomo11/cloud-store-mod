package dev.cloudflight.ui.warehouse;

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
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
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
    private int cartPage = 0, infoPage = 0;

    private final List<HubButton> mutationButtons = new ArrayList<>();
    private HubButton inspectorCraftBtn;
    private HubButton loginButton;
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
        this.loginButton = null;
        this.scrollGrid = null;
        this.lastRevision = cloud.revision();
        this.lastSearch = state.warehouseSearch;
        catalog.ensureLoaded();

        if (!cloud.canBrowse()) {
            initLoginCard(x, y, w, h);
            return;
        }

        // SINGLE compact top bar: [库存与合成] [取货清单] [账本与信息] [仓库选择 ▾] [容量] ... [回执] [存货] [刷新]
        int pad = 8;
        int cx = x + pad;
        int cw = w - pad * 2;
        topBarY = y + 5;

        boolean narrowToolbar = cw < 620;
        toolbarHeight = narrowToolbar ? 48 : 24;
        pickerY = topBarY + (narrowToolbar ? 24 : 0);
        int sx = cx;
        int tabStockW = narrowToolbar ? 42 : 74;
        int tabCartW = narrowToolbar ? 52 : 78;
        int tabInfoW = narrowToolbar ? 42 : 74;
        sx += addSubTab(narrowToolbar ? "库存" : "库存与合成", HubSessionState.WarehouseSubTab.STOCK, sx, topBarY, tabStockW) + 3;
        String cartLabel = "清单" + (cloud.cart().isEmpty() ? "" : " (" + cloud.cart().size() + ")");
        sx += addSubTab(cw < 560 ? cartLabel : ("取货" + cartLabel), HubSessionState.WarehouseSubTab.CART, sx, topBarY, tabCartW) + 3;
        sx += addSubTab(narrowToolbar ? "账本" : "账本与信息", HubSessionState.WarehouseSubTab.INFO, sx, topBarY, tabInfoW) + 6;

        // Right-aligned quick actions
        int rightCursor = cx + cw;
        HubButton refreshBtn = shell.button(cloud.loggedIn() ? "刷新" : "登录", rightCursor - 36, topBarY, 36, 19,
            HubButton.Variant.GHOST, () -> runCloud(cloud.loggedIn() ? cloud::refresh : cloud::login));
        if (!cloud.loggedIn()) loginButton = refreshBtn;
        mutationButtons.add(refreshBtn);
        rightCursor -= 39;

        HubButton depositBtn = shell.button("存货", rightCursor - 38, topBarY, 38, 19, HubButton.Variant.SECONDARY, () -> runCloud(cloud::deposit));
        depositBtn.tooltip("呼叫云仓机器人来收取你身上的物品");
        mutationButtons.add(depositBtn);
        rightCursor -= 41;

        boolean hasReceipts = !cloud.craftPending().isEmpty() || !cloud.replies().isEmpty();
        if (hasReceipts) {
            int rw = cloud.craftPending().isEmpty()&&cloud.craftProblem().isEmpty() ? 46 : 56;
            String rLabel = !cloud.craftProblem().isEmpty()?"合成异常":cloud.craftPending().isEmpty() ? ("回执 " + cloud.replies().size()) : "合成中";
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

        // Warehouse selector + capacity placed directly to the right of 账本与信息
        if(narrowToolbar){sx=cx;rightCursor=cx+cw;}
        int midAvail = Math.max(0, rightCursor - sx - 4);
        int pickerW = Math.min(182, Math.max(82, midAvail - (midAvail >= 220 ? 110 : 0)));
        HubButton picker = shell.button(cloud.ownerLabel(), sx, pickerY, pickerW, 19, HubButton.Variant.SECONDARY,
            () -> shell.openModal(new WarehousePickerModal(cloud)));
        picker.icon(new ItemStack(Items.SHULKER_BOX)).chevron(true);
        if (pickerW >= 136 && cloud.owner().equals(cloud.defaultOwner()) && !cloud.owner().isEmpty()) {
            picker.badge("默认", HubTheme.ACCENT_BG, HubTheme.ACCENT);
        }
        quotaX = sx + pickerW + 6;
        quotaMaxW = Math.max(0, rightCursor - quotaX - 4);

        int bodyY = topBarY + toolbarHeight;
        int bodyH = Math.max(80, (y + h - 5) - bodyY);

        switch (state.warehouseTab) {
            case STOCK -> initStockAndCraft(cx, bodyY, cw, bodyH);
            case CART -> initCart(cx, bodyY, cw, bodyH);
            case INFO -> initInfo(cx, bodyY, cw, bodyH);
        }
        updateMutationButtons();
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
        int cardW = Math.min(360, w - 24);
        int cardH = 166;
        int cx = x + (w - cardW) / 2;
        int cy = y + Math.max(16, (h - cardH) / 2);

        HubButton loginBtn = shell.button(
            cloud.challengePending() ? "等待游戏私聊确认中…" : "一键登录云端仓库",
            cx + 16, cy + 94, cardW - 32, 24, HubButton.Variant.PRIMARY,
            () -> runCloud(cloud::login)
        );
        loginBtn.active = !cloud.busy();
        loginButton = loginBtn;
        mutationButtons.add(loginBtn);

        shell.button("修改云仓服务器地址", cx + 16, cy + 126, cardW - 32, 20, HubButton.Variant.GHOST,
            () -> shell.openSettingsTab(HubSessionState.SettingsSubTab.CLOUD));
    }

    private void initStockAndCraft(int x, int y, int w, int h) {
        inspectorW = w >= 540 ? 216 : 0;
        int gridWidth = inspectorW > 0 ? (w - inspectorW - 8) : w;
        inspectorX = x + gridWidth + 8;

        // Compact Filter Row: [Search] [仅看有货] [盒内展开] [数量序]
        int tileSize = cloud.tileSize();
        boolean compactFilters = gridWidth < 360;
        int onlyInStockW = compactFilters ? 50 : 58;
        int enchantW = compactFilters ? 62 : 96;
        int boxW = compactFilters ? 50 : 56;
        int sortW = compactFilters ? 44 : 50;
        int controlsW = onlyInStockW + enchantW + boxW + sortW + 12;
        boolean filterWrap = gridWidth < controlsW + 120;
        int searchW = filterWrap ? gridWidth : gridWidth - controlsW;

        shell.editBox("wh-search", "搜索物品名称 / 拼音 / ID / 别名", state.warehouseSearch, x, y, searchW, 19, 128, val -> {
            state.warehouseSearch = val;
            state.warehouseScrollY = 0;
        });

        int filterY = y + (filterWrap ? 22 : 0);
        int fx = filterWrap ? x : x + searchW + 3;
        boolean onlyInStock = !state.warehouseShowZeroStock;
        HubButton stockOnlyBtn = shell.button(
            "仅看有货",
            fx, filterY, onlyInStockW, 19,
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
        String enchantLabel = compactFilters ? "附魔筛选" : "附魔：" + state.warehouseEnchantmentLabel;
        HubButton enchantFilter = shell.button(enchantLabel, fx, filterY, enchantW, 19,
            state.warehouseEnchantment.isEmpty() ? HubButton.Variant.GHOST : HubButton.Variant.PRIMARY,
            () -> shell.openModal(new WarehouseEnchantmentModal(cloud, state)));
        enchantFilter.tooltip("当前附魔筛选：" + state.warehouseEnchantmentLabel + "\n按附魔名称筛选附魔书和装备，可叠加搜索及分类");
        fx += enchantW + 3;

        HubButton boxBtn = shell.button(
            state.warehouseExpandBoxes ? "盒内展开" : "原盒模式",
            fx, filterY, boxW, 19,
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
            state.warehouseSortByCount ? "数量序" : "名称序",
            fx, filterY, sortW, 19,
            HubButton.Variant.GHOST,
            () -> {
                state.warehouseSortByCount = !state.warehouseSortByCount;
                state.warehouseScrollY = 0;
                shell.rebuildPreservingFocus();
            }
        );

        // Category icon strip + item size slider on its far right (no text label prefix)
        int catY = y + (filterWrap ? 44 : 22);
        int sliderW = gridWidth >= 340 ? 74 : 52;
        int sliderX = x + gridWidth - sliderW;
        int catAreaW = Math.max(46, sliderX - x - 6);

        List<WarehouseCatalog.Category> cats = catalog.categories();
        int catStep = 36;
        int catCols = Math.max(1, catAreaW / catStep);
        boolean catPaging = cats.size() > catCols;
        if (catPaging) catCols = Math.max(1, (catAreaW - 42) / catStep);
        int catPages = Math.max(1, (cats.size() + catCols - 1) / catCols);
        state.warehouseCategoryPage = Math.max(0, Math.min(state.warehouseCategoryPage, catPages - 1));
        int catStart = state.warehouseCategoryPage * catCols;
        for (int i = catStart; i < Math.min(cats.size(), catStart + catCols); i++) {
            shell.widget(new CategoryButton(cats.get(i), x + (i - catStart) * catStep, catY));
        }
        if (catPaging) {
            int arrowRight = sliderX - 6;
            HubButton cp = shell.button("‹", arrowRight - 40, catY + 5, 19, 19, HubButton.Variant.GHOST, () -> {
                state.warehouseCategoryPage--;
                shell.rebuildPreservingFocus();
            });
            cp.active = state.warehouseCategoryPage > 0;
            HubButton cn = shell.button("›", arrowRight - 19, catY + 5, 19, 19, HubButton.Variant.GHOST, () -> {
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

        // Full-height smooth vertically scrollable grid — NO bottom pagination bar!
        int gridTop = catY + 34;
        int gridH = Math.max(48, (y + h) - gridTop);
        scrollGrid = shell.widget(new WarehouseScrollGrid(
            x, gridTop, gridWidth, gridH, tileSize,
            cloud, state, shown,
            () -> selected,
            this::selectItem
        ));

        // Mount slider on far right of category strip, updating scrollGrid live while dragging
        shell.widget(new CompactSlider(
            sliderX,
            catY + 5,
            sliderW,
            19,
            WarehouseScrollGrid.MIN_TILE_SIZE,
            WarehouseScrollGrid.MAX_TILE_SIZE,
            tileSize,
            val -> { if (scrollGrid != null) scrollGrid.setTileSize(val); },
            cloud::setTileSize,
            val -> "图标大小：" + val + " px"
        ));

        // Compact upper-right Inspector + lower-right Quick Withdraw card (with 开始取货 button!)
        if (inspectorW > 0) {
            int maxQuickH = Math.max(66, Math.min(112, h / 3));
            inspectorCardH = Math.min(226, h - maxQuickH - 6);
            quickCardY = y + inspectorCardH + 6;
            quickCardH = Math.max(58, (y + h) - quickCardY);

            initCompactInspector(inspectorX, y, inspectorW, inspectorCardH);
            initQuickWithdrawCard(inspectorX, quickCardY, inspectorW, quickCardH);
        }
    }

    private void initCompactInspector(int x, int y, int w, int h) {
        if (selected == null) return;
        int ix = x + 8;
        int iw = w - 16;
        int stackSize = WarehouseCatalog.maxStackSize(selected.id());
        this.inspectorStackSize = stackSize;
        long perBox = WarehouseQuantity.perBox(stackSize);

        shell.button("补", x + w - 69, y + 5, 19, 17, HubButton.Variant.GHOST,
            () -> openRestock(selected, null, "item")).tooltip("提醒补货：发送至 QQ 群 1036983671，数量可留空");
        HubButton favBtn = shell.button(cloud.favorite(selected) ? "★" : "☆", x + w - 46, y + 5, 19, 17,
            cloud.favorite(selected) ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST,
            () -> runCloud(() -> cloud.favoriteToggle(selected)));
        favBtn.tooltip(cloud.favorite(selected) ? "取消收藏" : "加入收藏");

        HubButton infoBtn = shell.button("详", x + w - 24, y + 5, 18, 17, HubButton.Variant.GHOST,
            () -> shell.openModal(WarehouseDetailModal.forItem(cloud, selected)));
        infoBtn.tooltip("设置个人别名与查看组件 / NBT 元数据");

        // Tight Box / Stack / Single rows tucked up
        int rowY = y + 66;
        int labelW = 62;
        int btnW = 18;
        int inputW = Math.max(32, iw - labelW - btnW * 2 - 6);

        shell.button("−", ix + labelW, rowY, btnW, 17, HubButton.Variant.GHOST, () -> adjustPart("box", -1, stackSize));
        shell.editBox("qty-boxes", "0", boxesText, ix + labelW + btnW + 2, rowY, inputW, 17, 6, v -> boxesText = v);
        shell.button("+", ix + labelW + btnW + inputW + 4, rowY, btnW, 17, HubButton.Variant.GHOST, () -> adjustPart("box", 1, stackSize));
        rowY += 20;

        shell.button("−", ix + labelW, rowY, btnW, 17, HubButton.Variant.GHOST, () -> adjustPart("stack", -1, stackSize));
        shell.editBox("qty-stacks", "0", stacksText, ix + labelW + btnW + 2, rowY, inputW, 17, 6, v -> stacksText = v);
        shell.button("+", ix + labelW + btnW + inputW + 4, rowY, btnW, 17, HubButton.Variant.GHOST, () -> adjustPart("stack", 1, stackSize));
        rowY += 20;

        shell.button("−", ix + labelW, rowY, btnW, 17, HubButton.Variant.GHOST, () -> adjustPart("single", -1, stackSize));
        shell.editBox("qty-singles", "0", singlesText, ix + labelW + btnW + 2, rowY, inputW, 17, 8, v -> singlesText = v);
        shell.button("+", ix + labelW + btnW + inputW + 4, rowY, btnW, 17, HubButton.Variant.GHOST, () -> adjustPart("single", 1, stackSize));
        rowY += 20;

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

        // Actions tucked directly below total readout (shrunk upwards!)
        int actY = y + h - 46;
        long total = currentRequestedTotal(stackSize);
        boolean isDefaultOwner = cloud.owner().equals(cloud.defaultOwner());
        boolean zeroStock = selected.amount() <= 0 || selected.virtual();

        if (zeroStock) {
            if (!isDefaultOwner) {
                HubButton mkDef = shell.button("设为默认仓（合成必需）", ix, actY, iw, 18, HubButton.Variant.SECONDARY, () -> runCloud(cloud::makeDefault));
                mutationButtons.add(mkDef);
                HubButton craftBtn = shell.button("云端合成此物品", ix, actY + 21, iw - 68, 19, HubButton.Variant.PRIMARY, () -> submitCraft(selected, stackSize, false));
                mutationButtons.add(craftBtn);
            } else {
                HubButton craftBtn = shell.button("云端合成此物品", ix, actY + 14, iw - 68, 22, HubButton.Variant.PRIMARY, () -> submitCraft(selected, stackSize, false));
                craftBtn.tooltip("向机器人发起 !合成 " + selected.id() + "，原料取自默认仓库散料");
                mutationButtons.add(craftBtn);
            }
        } else {
            String cartAction = cloud.cart().containsKey(selected.key()) ? "更新取货清单" : "加入取货清单";
            HubButton addCart = shell.button(cartAction, ix, actY, iw, 19, HubButton.Variant.PRIMARY, () -> {
                long req = requireValidQuantity(stackSize, false);
                if (req < 0) return;
                runCloud(() -> cloud.cart(selected, req));
                shell.showMessage("已加入清单：" + selected.name() + " ×" + req, false);
            });
            mutationButtons.add(addCart);

            long shortage = total > selected.amount() ? (total - selected.amount()) : 0L;
            String craftLabel = shortage > 0 ? ("合成缺口 (" + HubTheme.compactCount(shortage) + ")") : "云端合成此物品";
            HubButton craftBtn = shell.button(craftLabel, ix, actY + 22, iw - 68, 18, HubButton.Variant.SECONDARY, () -> {
                long nowTotal = currentRequestedTotal(stackSize);
                submitCraft(selected, stackSize, nowTotal > selected.amount());
            });
            craftBtn.tooltip("需求超过库存时自动合成缺口；未超出时按设定数量发起 !合成 " + selected.id());
            this.inspectorCraftBtn = craftBtn;
            mutationButtons.add(craftBtn);
        }
        int reminderY = zeroStock ? (isDefaultOwner ? actY + 14 : actY + 21) : actY + 22;
        shell.button("提醒补货", ix + iw - 64, reminderY, 64, zeroStock && isDefaultOwner ? 22 : 18,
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

        // Top-right mini action on Quick Withdraw header: 清空 / 管理
        if (!cloud.cart().isEmpty()) {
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

        // Prominent direct 开始取货 button right on the Stock page!
        int mainW = cloud.cart().isEmpty() ? iw : (iw - 52);
        HubButton startWithdraw = shell.button(
            cloud.cart().isEmpty() ? "开始取货" : ("开始取货 (" + cloud.cart().size() + ")"),
            ix, by, mainW, 21,
            HubButton.Variant.PRIMARY,
            () -> runCloud(() -> cloud.withdraw(state.warehouseRecipient, false))
        );
        startWithdraw.tooltip(cloud.cart().isEmpty()
            ? "先在上方将物品加入清单，再点击直接提交取货"
            : "立即向云仓机器人提交当前清单的取货请求");
        startWithdraw.active = !cloud.busy() && !cloud.cart().isEmpty();
        mutationButtons.add(startWithdraw);

        if (!cloud.cart().isEmpty()) {
            HubButton wdDep = shell.button("取后存", ix + mainW + 4, by, 48, 21, HubButton.Variant.SECONDARY,
                () -> runCloud(() -> cloud.withdraw(state.warehouseRecipient, true)));
            wdDep.tooltip("取完清单物品后顺便让机器人存货（仅支持本人）");
            mutationButtons.add(wdDep);
        }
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
        runCloud(() -> cloud.craft(target.id(), craftAmount));
        shell.showMessage("已提交云端合成：" + target.name() + " ×" + craftAmount, false);
    }

    private void initCart(int x, int y, int w, int h) {
        boolean split = w >= 540;
        int leftW = split ? (int) (w * 0.58) : w;
        int rightX = x + leftW + 8;
        int rightW = w - leftW - 8;

        shell.editBox("wh-recipient", "领取玩家（留空为自己）", state.warehouseRecipient, x + 8, y + 8, leftW - 134, 20, 16, v -> state.warehouseRecipient = v);
        HubButton importBtn = shell.button("导入投影", x + leftW - 122, y + 8, 62, 20, HubButton.Variant.SECONDARY, () -> {
            shell.openModal(new SchematicImportModal());
        });
        importBtn.tooltip("浏览本地原理图并统计材料，无需粘贴路径或上传文件；无需打印器");
        mutationButtons.add(importBtn);

        shell.button("清空", x + leftW - 56, y + 8, 48, 20, HubButton.Variant.DANGER, () -> {
            cloud.clearCart();
            shell.showMessage("取货清单已清空", false);
            shell.rebuildPreservingFocus();
        });

        List<Map.Entry<String, Long>> entries = List.copyOf(cloud.cart().entrySet());
        int listTop = y + 34;
        int listH = Math.max(36, h - 72);
        int rowsPerPage = Math.max(1, listH / 34);
        int pageCount = Math.max(1, (entries.size() + rowsPerPage - 1) / rowsPerPage);
        cartPage = Math.max(0, Math.min(cartPage, pageCount - 1));

        int start = cartPage * rowsPerPage;
        for (int i = start; i < Math.min(entries.size(), start + rowsPerPage); i++) {
            var entry = entries.get(i);
            int ry = listTop + (i - start) * 34;
            HubWarehouse.Item item = cloud.itemByKey(entry.getKey());
            int stackSize = item == null ? 64 : WarehouseCatalog.maxStackSize(item.id());

            HubButton editBtn = shell.button("改量", x + leftW - 118, ry + 6, 36, 18, HubButton.Variant.GHOST, () -> {
                if (item != null) {
                    state.warehouseTab = HubSessionState.WarehouseSubTab.STOCK;
                    selectItem(item,true);
                }
            });
            editBtn.tooltip("在物品检视器中按 盒 / 组 / 件 调整数量");

            shell.button("−", x + leftW - 78, ry + 6, 18, 18, HubButton.Variant.GHOST, () -> {
                long next = Math.max(0L, entry.getValue() - stackSize);
                runCloud(() -> cloud.setCartAmount(entry.getKey(), next));
            });
            shell.button("+", x + leftW - 58, ry + 6, 18, 18, HubButton.Variant.GHOST, () -> {
                long next = Math.min(WarehouseQuantity.MAX_AMOUNT, entry.getValue() + stackSize);
                runCloud(() -> cloud.setCartAmount(entry.getKey(), next));
            });
            shell.button("×", x + leftW - 36, ry + 6, 26, 18, HubButton.Variant.DANGER, () -> {
                cloud.removeCart(entry.getKey());
                shell.rebuildPreservingFocus();
            });
        }

        int ay = y + h - 28;
        int part = (leftW - 16 - 8) / 3;
        HubButton previewBtn = shell.button("预览缺料", x + 8, ay, part, 20, HubButton.Variant.SECONDARY,
            () -> runCloud(() -> cloud.preview(state.warehouseRecipient)));
        HubButton wdDepBtn = shell.button("取后存货", x + 8 + part + 4, ay, part, 20, HubButton.Variant.SECONDARY,
            () -> runCloud(() -> cloud.withdraw(state.warehouseRecipient, true)));
        HubButton wdBtn = shell.button("开始取货 (" + cloud.cart().size() + ")", x + 8 + (part + 4) * 2, ay, leftW - 16 - (part + 4) * 2, 20, HubButton.Variant.PRIMARY,
            () -> runCloud(() -> cloud.withdraw(state.warehouseRecipient, false)));
        mutationButtons.add(previewBtn);
        mutationButtons.add(wdDepBtn);
        mutationButtons.add(wdBtn);

        if (split) {
            if (cloud.lastPlanJson() != null) {
                shell.button("复制JSON", rightX + rightW - 60, y + 6, 52, 18, HubButton.Variant.GHOST, () -> {
                    shell.setClipboard(new GsonBuilder().setPrettyPrinting().create().toJson(cloud.lastPlanJson()));
                    shell.showMessage("已复制预览 JSON", false);
                });
            }
            WarehouseResponseParser.PlanSummary plan = WarehouseResponseParser.parsePlan(cloud.lastPlanJson());
            int sy = y + 54;
            int maxShortages = Math.min(plan.shortages().size(), Math.max(1, (h - 110) / 30));
            for (int i = 0; i < maxShortages; i++) {
                WarehouseResponseParser.ShortageEntry s = plan.shortages().get(i);
                if (!s.itemId().isEmpty() && s.missing() > 0) {
                    HubButton craftShortage = shell.button("合成", rightX + rightW - 50, sy + 4, 36, 18, HubButton.Variant.PRIMARY, () -> {
                        long amt = Math.min(1_000_000L, s.missing());
                        runCloud(() -> cloud.craft(s.itemId(), amt));
                    });
                    craftShortage.tooltip("向默认仓库发起 !合成 " + s.itemId() + " " + s.missing());
                    mutationButtons.add(craftShortage);
                    shell.button("补货", rightX + rightW - 96, sy + 4, 42, 18, HubButton.Variant.GHOST,
                        () -> shell.openModal(new RestockReminderModal(cloud, s.itemId(), s.name(), "", s.missing(), "shortage")))
                        .tooltip("向 QQ 群提醒补货，缺少数量可以修改或留空");
                }
                sy += 30;
            }
        }
    }

    private void initInfo(int x, int y, int w, int h) {
        String[] kinds = {"流水", "组织仓库", "订阅", "在线玩家"};
        int kx = x;
        for (String kind : kinds) {
            boolean active = kind.equals(state.warehouseInfoKind);
            HubButton b = shell.button(kind, kx, y, 68, 20, active ? HubButton.Variant.PRIMARY : HubButton.Variant.GHOST, () -> {
                state.warehouseInfoKind = kind;
                infoPage = 0;
                runCloud(() -> cloud.information(kind));
            });
            mutationButtons.add(b);
            kx += 72;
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

        List<WarehouseResponseParser.InfoRow> rows = WarehouseResponseParser.parseInfo(state.warehouseInfoKind, cloud.lastInfoJson());
        int rowsPerPage = Math.max(1, (h - 54) / 28);
        int pageCount = Math.max(1, (rows.size() + rowsPerPage - 1) / rowsPerPage);
        infoPage = Math.max(0, Math.min(infoPage, pageCount - 1));
        if (pageCount > 1) {
            int fy = y + h - 20;
            HubButton prev = shell.button("‹ 上一页", x, fy, 56, 20, HubButton.Variant.GHOST, () -> { infoPage--; shell.rebuildPreservingFocus(); });
            prev.active = infoPage > 0;
            HubButton next = shell.button("下一页 ›", x + 60, fy, 56, 20, HubButton.Variant.GHOST, () -> { infoPage++; shell.rebuildPreservingFocus(); });
            next.active = infoPage + 1 < pageCount;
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
        for (HubButton b : mutationButtons) {
            if (b.getMessage().getString().startsWith("开始取货") && cloud.cart().isEmpty()) {
                b.active = false;
            } else {
                b.active = !cloud.busy() && (b == loginButton || cloud.loggedIn());
            }
        }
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

        int pad = 8;
        int cx = x + pad;
        int cw = w - pad * 2;
        int bodyY = topBarY + toolbarHeight;
        int bodyH = Math.max(80, (y + h - 5) - bodyY);

        switch (state.warehouseTab) {
            case STOCK -> renderStockAndCraft(g, font, cx, bodyY, cw, bodyH);
            case CART -> renderCart(g, font, cx, bodyY, cw, bodyH);
            case INFO -> renderInfo(g, font, cx, bodyY, cw, bodyH);
        }
    }

    private void renderLoginCard(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        int cardW = Math.min(360, w - 24);
        int cardH = 166;
        int cx = x + (w - cardW) / 2;
        int cy = y + Math.max(16, (h - cardH) / 2);
        HubTheme.panel(g, cx, cy, cardW, cardH, HubTheme.CARD, HubTheme.BORDER);
        HubTheme.icon(g, new ItemStack(Items.CHEST), cx + 16, cy + 16, 24);
        HubTheme.text(g, font, "连接云端仓库", cx + 48, cy + 16, cardW - 64, HubTheme.TEXT);
        HubTheme.text(g, font, "登录后浏览库存、按盒/组/件取货及发起云端合成", cx + 48, cy + 30, cardW - 64, HubTheme.MUTED);

        String endpoint = cloud.connected() ? cloud.preferences().endpoint : "未连接服务器";
        HubTheme.panel(g, cx + 16, cy + 50, cardW - 32, 34, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
        HubTheme.text(g, font, "云仓地址：" + endpoint, cx + 24, cy + 56, cardW - 48, HubTheme.TEXT);
        HubTheme.text(g, font, "游戏角色：" + (cloud.selfName().isEmpty() ? "—" : cloud.selfName()) + "  ·  会话仅存于内存", cx + 24, cy + 70, cardW - 48, HubTheme.FAINT);
    }

    private void renderStockAndCraft(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        if (inspectorW > 0) {
            renderCompactInspector(g, font, inspectorX, y, inspectorW, inspectorCardH);
            renderQuickWithdrawCard(g, font, inspectorX, quickCardY, inspectorW, quickCardH);
        }
    }

    private void renderCompactInspector(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubTheme.panel(g, x, y, w, h, HubTheme.CARD, HubTheme.BORDER);
        int ix = x + 8;
        int iw = w - 16;

        if (selected == null) {
            HubTheme.icon(g, new ItemStack(Items.CHEST), x + (w - 28) / 2, y + 34, 28);
            HubTheme.textCenter(g, font, "点击左侧物品", x + w / 2, y + 72, HubTheme.TEXT);
            HubTheme.textCenter(g, font, "按 盒/组/件 取货或云端合成", x + w / 2, y + 86, HubTheme.MUTED);
            HubTheme.textCenter(g, font, "支持滚轮上下滑动浏览全部物品", x + w / 2, y + 100, HubTheme.FAINT);
            return;
        }

        ItemStack stack = WarehouseItemInfo.get(selected).icon();
        int stackSize = WarehouseCatalog.maxStackSize(selected.id());
        long perBox = WarehouseQuantity.perBox(stackSize);

        HubTheme.icon(g, stack, ix, y + 6, 24);
        HubTheme.text(g, font, selected.name(), ix + 29, y + 6, iw - 98, HubTheme.TEXT);
        String subId = selected.virtual() ? selected.id() : ("#" + selected.shortKey() + " · " + selected.id());
        HubTheme.text(g, font, subId, ix + 29, y + 18, iw - 98, HubTheme.FAINT);

        // Compact stock summary strip
        HubTheme.panel(g, ix, y + 33, iw, 28, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
        if (selected.amount() > 0) {
            HubTheme.text(g, font, "可取 " + String.format(Locale.ROOT, "%,d", selected.amount()) + " 件", ix + 6, y + 37, iw - 12, HubTheme.ACCENT);
            HubTheme.text(g, font, "散装 " + selected.loose() + " · 盒内 " + selected.boxed(), ix + 6, y + 48, iw - 12, HubTheme.MUTED);
        } else {
            HubTheme.text(g, font, "当前库存 0 · 可直接云端合成", ix + 6, y + 37, iw - 12, HubTheme.WARN);
            HubTheme.text(g, font, "原料取自默认仓库散装库存", ix + 6, y + 48, iw - 12, HubTheme.MUTED);
        }

        // Labels for Box / Stack / Single rows
        int rowY = y + 66;
        HubTheme.text(g, font, "盒 (×" + perBox + ")", ix, rowY + 4, 60, HubTheme.TEXT);
        HubTheme.text(g, font, "组 (×" + stackSize + ")", ix, rowY + 24, 60, HubTheme.TEXT);
        HubTheme.text(g, font, "件 (×1)", ix, rowY + 44, 60, HubTheme.TEXT);

        // Live calculated total summary tightly above action buttons
        int totalY = rowY + 80;
        long total = currentRequestedTotal(stackSize);
        if (total < 0) {
            HubTheme.text(g, font, "请输入有效的非负整数", ix, totalY, iw, HubTheme.DANGER);
        } else {
            HubTheme.text(g, font, "总计：" + WarehouseQuantity.formatSummary(total, stackSize), ix, totalY, iw, HubTheme.ACCENT);
            if (selected.amount() > 0 && total > selected.amount()) {
                HubTheme.text(g, font, "超出库存 · 缺口 " + (total - selected.amount()) + " 件", ix, totalY + 11, iw, HubTheme.WARN);
            } else if (!selected.virtual() && cloud.cart().containsKey(selected.key())) {
                HubTheme.text(g, font, "清单已选：" + cloud.cart().get(selected.key()) + " 件", ix, totalY + 11, iw, HubTheme.MUTED);
            }
        }
    }

    private void renderQuickWithdrawCard(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        HubTheme.panel(g, x, y, w, h, HubTheme.CARD, cloud.cart().isEmpty() ? HubTheme.BORDER : HubTheme.ACCENT_BORDER);
        HubTheme.text(g, font, "待取清单 (" + cloud.cart().size() + ")", x + 8, y + 8, w - 90, HubTheme.TEXT);

        int listTop = y + 24;
        int maxLines = Math.max(1, (h - 54) / 13);
        if (cloud.cart().isEmpty()) {
            HubTheme.text(g, font, "清单为空，选择物品加入后", x + 8, listTop + 2, w - 16, HubTheme.MUTED);
            HubTheme.text(g, font, "点击下方「开始取货」直接发单", x + 8, listTop + 15, w - 16, HubTheme.FAINT);
            return;
        }
        int shownCount = 0;
        for (var entry : cloud.cart().entrySet()) {
            if (shownCount >= maxLines) break;
            HubWarehouse.Item item = cloud.itemByKey(entry.getKey());
            String name = item == null ? entry.getKey() : item.name();
            String line = "• " + name + " ×" + HubTheme.compactCount(entry.getValue());
            HubTheme.text(g, font, line, x + 8, listTop + shownCount * 13, w - 16, HubTheme.TEXT);
            shownCount++;
        }
        if (cloud.cart().size() > maxLines) {
            HubTheme.text(g, font, "… 还有 " + (cloud.cart().size() - maxLines) + " 种物品", x + 8, listTop + maxLines * 13, w - 16, HubTheme.FAINT);
        }
    }

    private void renderCart(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        boolean split = w >= 540;
        int leftW = split ? (int) (w * 0.58) : w;
        int rightX = x + leftW + 8;
        int rightW = w - leftW - 8;

        HubTheme.panel(g, x, y, leftW, h, HubTheme.CARD, HubTheme.BORDER);
        List<Map.Entry<String, Long>> entries = List.copyOf(cloud.cart().entrySet());
        int listTop = y + 34;
        int listH = Math.max(36, h - 72);
        int rowsPerPage = Math.max(1, listH / 34);
        int start = cartPage * rowsPerPage;

        if (entries.isEmpty()) {
            HubTheme.text(g, font, "取货清单为空。可在「库存与合成」添加物品，或点击上方「导入投影」。", x + 12, listTop + 14, leftW - 24, HubTheme.MUTED);
        }
        for (int i = start; i < Math.min(entries.size(), start + rowsPerPage); i++) {
            var entry = entries.get(i);
            int ry = listTop + (i - start) * 34;
            HubWarehouse.Item item = cloud.itemByKey(entry.getKey());
            boolean shortage = item != null && entry.getValue() > item.amount();
            HubTheme.panel(g, x + 8, ry, leftW - 16, 30, shortage ? HubTheme.WARN_BG : HubTheme.CARD_ALT, shortage ? HubTheme.WARN_BORDER : HubTheme.BORDER_SUBTLE);
            if (item != null) {
                HubTheme.icon(g, WarehouseItemInfo.get(item).icon(), x + 13, ry + 5, 20);
                int stackSize = WarehouseCatalog.maxStackSize(item.id());
                String title = item.name() + "  ×" + entry.getValue();
                String sub = WarehouseQuantity.formatSummary(entry.getValue(), stackSize) + " · 库存 " + item.amount();
                HubTheme.text(g, font, title, x + 38, ry + 5, leftW - 162, HubTheme.TEXT);
                HubTheme.text(g, font, sub, x + 38, ry + 17, leftW - 162, shortage ? HubTheme.WARN : HubTheme.MUTED);
            } else {
                HubTheme.text(g, font, entry.getKey() + " ×" + entry.getValue(), x + 14, ry + 10, leftW - 140, HubTheme.TEXT);
            }
        }

        if (split) {
            HubTheme.card(g, font, rightX, y, rightW, h, "取货与缺料预览", null);
            WarehouseResponseParser.PlanSummary plan = WarehouseResponseParser.parsePlan(cloud.lastPlanJson());
            HubTheme.text(g, font, plan.headline(), rightX + 10, y + 26, rightW - 20,
                plan.shortages().isEmpty() ? HubTheme.ACCENT : HubTheme.WARN);
            int py = y + 40;
            if (!plan.notes().isEmpty()) {
                HubTheme.text(g, font, String.join(" · ", plan.notes()), rightX + 10, py, rightW - 20, HubTheme.MUTED);
                py += 14;
            }
            int maxShortages = Math.min(plan.shortages().size(), Math.max(1, (h - 110) / 30));
            for (int i = 0; i < maxShortages; i++) {
                WarehouseResponseParser.ShortageEntry s = plan.shortages().get(i);
                HubTheme.panel(g, rightX + 10, py, rightW - 20, 26, HubTheme.WARN_BG, HubTheme.WARN_BORDER);
                HubTheme.text(g, font, s.name() + " 缺 " + s.missing(), rightX + 16, py + 4, rightW - 122, HubTheme.WARN);
                HubTheme.text(g, font, "需 " + s.requested() + " / 有 " + s.available(), rightX + 16, py + 15, rightW - 122, HubTheme.MUTED);
                py += 30;
            }
            if (!plan.ready().isEmpty() && py + 24 < y + h - 8) {
                HubTheme.text(g, font, "可取项 (" + plan.ready().size() + ")", rightX + 10, py + 2, rightW - 20, HubTheme.SUCCESS);
                py += 15;
                for (WarehouseResponseParser.ReadyEntry r : plan.ready()) {
                    if (py + 12 > y + h - 8) break;
                    String line = "• " + r.name() + " ×" + r.amount() + (r.note().isEmpty() ? "" : " (" + r.note() + ")");
                    HubTheme.text(g, font, line, rightX + 12, py, rightW - 24, HubTheme.TEXT);
                    py += 13;
                }
            }
        }
    }

    private void renderInfo(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h) {
        int listY = y + 26;
        int listH = Math.max(40, h - 50);
        HubTheme.panel(g, x, listY, w, listH, HubTheme.CARD, HubTheme.BORDER);
        List<WarehouseResponseParser.InfoRow> rows = WarehouseResponseParser.parseInfo(state.warehouseInfoKind, cloud.lastInfoJson());
        if (rows.isEmpty()) {
            HubTheme.text(g, font, cloud.busy() ? "正在查询 " + state.warehouseInfoKind + "…" : "点击上方「" + state.warehouseInfoKind + "」或「查询刷新」加载数据",
                x + 12, listY + 14, w - 24, HubTheme.MUTED);
            return;
        }
        int rowsPerPage = Math.max(1, (listH - 8) / 28);
        int start = infoPage * rowsPerPage;
        for (int i = start; i < Math.min(rows.size(), start + rowsPerPage); i++) {
            WarehouseResponseParser.InfoRow row = rows.get(i);
            int ry = listY + 6 + (i - start) * 28;
            HubTheme.panel(g, x + 6, ry, w - 12, 24, HubTheme.CARD_ALT, HubTheme.BORDER_SUBTLE);
            HubTheme.text(g, font, row.primary(), x + 12, ry + 4, w - 90, HubTheme.TEXT);
            if (!row.secondary().isEmpty()) {
                HubTheme.text(g, font, row.secondary(), x + 12, ry + 14, w - 90, HubTheme.MUTED);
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
        return false;
    }

    @Override
    public void removed() {
        cloud.watch(false);
    }

    @Override
    public String statusText() {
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

        CategoryButton(WarehouseCatalog.Category cat, int x, int y) {
            super(x, y, 32, 30, Component.literal(cat.name()));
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
            HubTheme.icon(g, cat.icon(), x + 4, y + 3, 24);
            if (current) g.fill(x + 2, y + height - 2, x + width - 2, y + height, HubTheme.ACCENT);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    private final class NarrowItemActionModal implements dev.cloudflight.ui.widget.ModalDialog {
        private final HubWarehouse.Item item;

        NarrowItemActionModal(HubWarehouse.Item item) {
            this.item = item;
        }

        @Override public String title() { return item.name() + " · 数量与合成"; }
        @Override public int preferredWidth() { return 256; }
        @Override public int preferredHeight() { return 254; }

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
