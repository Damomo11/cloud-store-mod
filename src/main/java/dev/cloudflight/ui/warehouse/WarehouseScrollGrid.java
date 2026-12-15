package dev.cloudflight.ui.warehouse;

import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.theme.HubTheme;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Smooth vertically scrollable warehouse item grid with scissor clipping,
 * draggable scrollbar, configurable tile/icon size, and hover tooltips.
 */
public final class WarehouseScrollGrid extends AbstractWidget {
    public static final int MIN_TILE_SIZE = 32;
    public static final int MAX_TILE_SIZE = 64;
    public static final int DEFAULT_TILE_SIZE = 48;
    private static final int GAP = 3;
    private static final int SCROLLBAR_W = 6;
    private static final int SCROLLBAR_GAP = 4;

    private final HubWarehouse cloud;
    private final HubSessionState state;
    private List<HubWarehouse.Item> items;
    private final Supplier<HubWarehouse.Item> selectedSupplier;
    private final Consumer<HubWarehouse.Item> onSelect;
    private int tileSize;
    private int iconSize;
    private int step;
    private int cols;
    private int totalRows;
    private int contentHeight;

    private boolean draggingThumb = false;
    private int dragStartOffset = 0;

    public WarehouseScrollGrid(
        int x,
        int y,
        int width,
        int height,
        int tileSize,
        HubWarehouse cloud,
        HubSessionState state,
        List<HubWarehouse.Item> items,
        Supplier<HubWarehouse.Item> selectedSupplier,
        Consumer<HubWarehouse.Item> onSelect
    ) {
        super(x, y, Math.max(40, width), Math.max(40, height), Component.literal("仓库物品列表"));
        this.cloud = cloud;
        this.state = state;
        this.items = items;
        this.selectedSupplier = selectedSupplier;
        this.onSelect = onSelect;
        setTileSize(tileSize);
    }

    public static int iconSizeForTile(int tileSize) {
        return Math.max(20, tileSize - 14);
    }

    public void setTileSize(int size) {
        this.tileSize = Math.max(MIN_TILE_SIZE, Math.min(MAX_TILE_SIZE, size));
        this.iconSize = iconSizeForTile(this.tileSize);
        this.step = this.tileSize + GAP;
        int usableW = Math.max(this.tileSize, width - SCROLLBAR_W - SCROLLBAR_GAP);
        this.cols = Math.max(1, (usableW + GAP) / this.step);
        this.totalRows = (items.size() + this.cols - 1) / this.cols;
        this.contentHeight = Math.max(0, this.totalRows * this.step - GAP);
        clampScroll();
    }

    public int maxScroll() {
        return Math.max(0, contentHeight - height);
    }
    public void items(List<HubWarehouse.Item> value){items=value;setTileSize(tileSize);}

    public void clampScroll() {
        state.warehouseScrollY = Math.max(0, Math.min(state.warehouseScrollY, maxScroll()));
    }

    public boolean scrollByWheel(double vertical) {
        if (vertical == 0 || maxScroll() <= 0) return false;
        int delta = (int) Math.round(-vertical * Math.max(24.0, step * 0.65));
        int next = Math.max(0, Math.min(maxScroll(), state.warehouseScrollY + delta));
        if (next != state.warehouseScrollY) {
            state.warehouseScrollY = next;
            return true;
        }
        return false;
    }

    private int scrollbarX() {
        return getX() + width - SCROLLBAR_W;
    }

    private int thumbHeight() {
        if (contentHeight <= height) return height;
        return Math.max(20, (int) Math.round((double) height * height / contentHeight));
    }

    private int thumbY() {
        int max = maxScroll();
        if (max <= 0) return getY();
        int th = thumbHeight();
        return getY() + (int) Math.round((double) state.warehouseScrollY / max * (height - th));
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        clampScroll();
        int gx = getX(), gy = getY(), gw = getWidth(), gh = getHeight();
        Font font = Minecraft.getInstance().font;

        if (items.isEmpty()) {
            HubTheme.panel(g, gx, gy, gw - SCROLLBAR_W - SCROLLBAR_GAP, gh, HubTheme.SLOT_ZERO_BG, HubTheme.BORDER_SUBTLE);
            HubTheme.text(g, font, "没有匹配的物品（可关闭「仅看有货」或调整关键词）", gx + 10, gy + 14, gw - 28, HubTheme.MUTED);
            return;
        }

        int clipRight = gx + gw - SCROLLBAR_W - SCROLLBAR_GAP;
        boolean insideGrid = mx >= gx && mx < clipRight && my >= gy && my < gy + gh;
        HubWarehouse.Item hoveredItem = null;
        HubWarehouse.Item selected = selectedSupplier.get();

        g.enableScissor(gx, gy, clipRight, gy + gh);

        int firstRow = Math.max(0, state.warehouseScrollY / step);
        int lastRow = Math.min(Math.max(0, totalRows - 1), (state.warehouseScrollY + gh) / step + 1);

        for (int row = firstRow; row <= lastRow; row++) {
            int sy = gy + row * step - state.warehouseScrollY;
            for (int col = 0; col < cols; col++) {
                int idx = row * cols + col;
                int sx = gx + col * step;
                if (idx >= items.size()) {
                    HubTheme.panel(g, sx, sy, tileSize, tileSize, HubTheme.SLOT_ZERO_BG, HubTheme.BORDER_SUBTLE);
                    continue;
                }
                HubWarehouse.Item item = items.get(idx);
                boolean isHovered = insideGrid && mx >= sx && mx < sx + tileSize && my >= sy && my < sy + tileSize;
                if (isHovered) hoveredItem = item;
                drawTile(g, font, item, sx, sy, selected != null && selected.key().equals(item.key()), isHovered);
            }
        }

        g.disableScissor();

        // Vertical scrollbar on the right edge
        int sbx = scrollbarX();
        HubTheme.panel(g, sbx, gy, SCROLLBAR_W, gh, HubTheme.INPUT_BG, HubTheme.BORDER_SUBTLE);
        if (maxScroll() > 0) {
            int ty = thumbY();
            int th = thumbHeight();
            boolean overBar = draggingThumb || (mx >= sbx - 2 && mx <= sbx + SCROLLBAR_W + 2 && my >= gy && my <= gy + gh);
            g.fill(sbx + 1, ty + 1, sbx + SCROLLBAR_W - 1, ty + th - 1, overBar ? HubTheme.ACCENT : HubTheme.BORDER_HOVER);
        }

        if (hoveredItem != null) {
            cloud.ensureDetails(hoveredItem);
            g.setTooltipForNextFrame(font,buildTooltip(hoveredItem),WarehouseItemInfo.tooltipImage(hoveredItem),mx,my);
        }
    }

    private void drawTile(GuiGraphicsExtractor g, Font font, HubWarehouse.Item item, int x, int y, boolean isSelected, boolean isHovered) {
        boolean zero = item.amount() <= 0;
        int border = isSelected ? HubTheme.ACCENT : isHovered ? HubTheme.BORDER_HOVER : (zero ? HubTheme.BORDER_SUBTLE : HubTheme.BORDER);
        int fill = isSelected ? HubTheme.SLOT_SELECTED : isHovered ? HubTheme.SLOT_HOVER : (zero ? HubTheme.SLOT_ZERO_BG : HubTheme.SLOT_BG);
        HubTheme.panel(g, x, y, tileSize, tileSize, fill, border);

        ItemStack stack = WarehouseItemInfo.get(item).icon();
        int ix = x + (tileSize - iconSize) / 2;
        int iy = y + Math.max(2, (tileSize - iconSize - 6) / 2);
        HubTheme.icon(g, stack, ix, iy, iconSize);

        String label = zero ? "0" : HubTheme.compactCount(item.amount());
        float maxW = Math.max(18f, tileSize - 6f);
        float scale = Math.min(1f, maxW / Math.max(1, font.width(label)));
        int tw = (int) Math.ceil(font.width(label) * scale);
        g.fill(x + tileSize - tw - 4, y + tileSize - 11, x + tileSize - 1, y + tileSize - 1, 0xD409101A);
        g.pose().pushMatrix();
        g.pose().translate(x + tileSize - tw - 2f, y + tileSize - 10f);
        g.pose().scale(scale);
        g.text(font, label, 0, 0, zero ? HubTheme.FAINT : 0xFFFFFFFF);
        g.pose().popMatrix();

        if (cloud.favorite(item)) {
            g.text(font, "★", x + 2, y + 1, HubTheme.WARN);
        }
        if (!item.virtual() && cloud.cart().containsKey(item.key())) {
            g.fill(x + tileSize - 8, y + 2, x + tileSize - 2, y + 8, HubTheme.ACCENT);
            g.fill(x + tileSize - 7, y + 3, x + tileSize - 3, y + 7, HubTheme.ACCENT_BG);
        }
    }

    private List<Component> buildTooltip(HubWarehouse.Item item) {
        List<Component> lines = new ArrayList<>(WarehouseItemInfo.tooltip(item));
        if (item.amount() > 0) {
            int maxStack = WarehouseCatalog.maxStackSize(item.id());
            if (item.id().endsWith("shulker_box")) lines.add(Component.literal("仓库可取：" + item.amount() + " 个潜影盒（预览为单盒内容）"));
            else lines.add(Component.literal("可取 " + item.amount() + " 件 (" + WarehouseQuantity.formatSummary(item.amount(), maxStack) + ")"));
            if (item.boxed() > 0) lines.add(Component.literal("散装 " + item.loose() + " · 盒内 " + item.boxed()));
            if (Minecraft.getInstance().options.advancedItemTooltips) lines.add(Component.literal("指纹 #" + item.shortKey()));
            if (cloud.cart().containsKey(item.key())) {
                lines.add(Component.literal("清单已选 " + cloud.cart().get(item.key()) + " 件"));
            }
            lines.add(Component.literal("点击在右侧设置 盒/组/件 取货或合成"));
        } else {
            lines.add(Component.literal(cloud.botPickup() ? "库存待机器人核对" : "当前仓库库存：0 件"));
            lines.add(Component.literal(cloud.botPickup() ? "点击可按物品 ID 加入清单" : "点击可直接发起云端合成"));
        }
        return lines;
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        int sbx = scrollbarX();

        if (maxScroll() > 0 && mx >= sbx - 2 && mx <= getX() + width) {
            int ty = thumbY();
            int th = thumbHeight();
            if (my >= ty && my <= ty + th) {
                draggingThumb = true;
                dragStartOffset = (int) my - ty;
            } else {
                jumpScrollbar(my - th / 2.0);
                draggingThumb = true;
                dragStartOffset = th / 2;
            }
            return;
        }

        int clipRight = sbx - SCROLLBAR_GAP;
        if (mx < getX() || mx >= clipRight || my < getY() || my >= getY() + height) return;
        int relX = (int) (mx - getX());
        int relY = (int) (my - getY()) + state.warehouseScrollY;
        int col = relX / step;
        int row = relY / step;
        if (col < 0 || col >= cols || (relX % step) >= tileSize || (relY % step) >= tileSize) return;
        int idx = row * cols + col;
        if (idx >= 0 && idx < items.size()) {
            onSelect.accept(items.get(idx));
        }
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dx, double dy) {
        if (draggingThumb && maxScroll() > 0) {
            jumpScrollbar(event.y() - dragStartOffset);
        }
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        draggingThumb = false;
    }

    private void jumpScrollbar(double targetThumbTop) {
        int th = thumbHeight();
        int trackRange = Math.max(1, height - th);
        double ratio = Math.max(0.0, Math.min(1.0, (targetThumbTop - getY()) / trackRange));
        state.warehouseScrollY = (int) Math.round(ratio * maxScroll());
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
