package dev.cloudflight.ui.warehouse;

import dev.cloudflight.HubCloudApi;
import dev.cloudflight.HubWarehouse;
import dev.cloudflight.ui.theme.HubTheme;
import java.util.*;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

/** The normal deferred Minecraft tooltip handles placement and screen-edge avoidance. */
public final class WarehouseContainerTooltip implements ClientTooltipComponent {
    public record Data(HubWarehouse.Item item) implements TooltipComponent {}
    private final HubWarehouse.Item parent;
    private final WarehouseContainerContents.Preview preview;

    public WarehouseContainerTooltip(HubWarehouse.Item item) {
        parent = item; preview = WarehouseItemInfo.get(item).contents();
    }
    @Override public int getWidth(Font font) { return preview.exactSlots() ? 180 : 216; }
    @Override public int getHeight(Font font) { return preview.known() ? (preview.exactSlots() ? 60 : 72) + 18 + (preview.incomplete() ? 12 : 0) : 16; }
    @Override public void extractImage(Font font, int x, int y, int width, int height, GuiGraphicsExtractor g) {
        HubTheme.text(g,font,preview.summary(),x,y,getWidth(font),HubTheme.MUTED);
        if (!preview.known()) return;
        int cell = preview.exactSlots() ? 20 : 24;
        drawGrid(g,font,x,y + 13,cell);
        if (preview.incomplete()) HubTheme.text(g,font,"部分内容无法解析，详情查看原始数据",x,y + 13 + cell * 3 + 2,getWidth(font),HubTheme.WARN);
    }
    public void drawGrid(GuiGraphicsExtractor g, Font font, int x, int y, int cell) {
        for (int index = 0; index < 27; index++) {
            int sx = x + index % 9 * cell, sy = y + index / 9 * cell;
            HubTheme.panel(g,sx,sy,cell,cell,HubTheme.SLOT_BG,HubTheme.BORDER_HOVER);
            g.fill(sx + 1,sy + 1,sx + cell - 1,sy + 2,0xFF101720);
        }
        for (var slot : preview.slots()) {
            int sx = x + slot.index() % 9 * cell, sy = y + slot.index() / 9 * cell;
            ItemStack stack = WarehouseItemInfo.get(item(slot)).icon().copy();
            stack.setCount(slot.count());
            int padding = (cell - 16) / 2;
            g.item(stack,sx + padding,sy + padding);
            if (slot.count() <= 99) g.itemDecorations(font,stack,sx + padding,sy + padding);
            else {
                // Summary-only data can exceed a real stack: keep its number inside one cell.
                String count = Integer.toString(slot.count());
                float scale = Math.min(1f,(cell - 3f) / font.width(count));
                g.pose().pushMatrix();
                g.pose().translate(sx + cell - 2f,sy + cell - 2f - 9f * scale);
                g.pose().scale(scale);
                g.text(font,count,-font.width(count),0,HubTheme.TEXT);
                g.pose().popMatrix();
            }
        }
    }
    public Optional<WarehouseContainerContents.Slot> hovered(int mx, int my, int x, int y, int cell) {
        if (mx < x || my < y || mx >= x + cell * 9 || my >= y + cell * 3) return Optional.empty();
        int index = (my - y) / cell * 9 + (mx - x) / cell;
        return preview.slots().stream().filter(slot -> slot.index() == index).findFirst();
    }
    public HubWarehouse.Item item(WarehouseContainerContents.Slot slot) {
        String name = HubCloudApi.text(slot.source(),"displayName",WarehouseCatalog.icon(slot.itemId()).getHoverName().getString());
        return new HubWarehouse.Item(parent.key() + "/slot/" + slot.index(),slot.itemId(),name,"",slot.count(),0,slot.source());
    }
}
