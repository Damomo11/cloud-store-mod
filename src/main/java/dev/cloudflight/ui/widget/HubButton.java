package dev.cloudflight.ui.widget;

import dev.cloudflight.ui.theme.HubTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Unified flat styled button supporting variants, icons, pills, and alert dots. */
public final class HubButton extends AbstractButton {
    public enum Variant { PRIMARY, SECONDARY, DANGER, WARN, GHOST, TAB, TAB_ACTIVE }

    private final Variant variant;
    private final Runnable onClick;
    private ItemStack icon = ItemStack.EMPTY;
    private String badge = "";
    private int badgeBg = HubTheme.ACCENT_BG;
    private int badgeFg = HubTheme.ACCENT;
    private boolean dot;
    private int dotColor = HubTheme.SUCCESS;
    private boolean showChevron;
    private String tileItem;
    private long tileCount;
    private String tilePrefix = "";
    private String tileTag = "";
    private int tileTagBg;
    private int tileTagFg;

    public HubButton materialTile(String itemId,long count){return materialTile(itemId,count,"","",0,0);}
    public HubButton materialTile(String itemId,long count,String prefix,String tag,int tagBg,int tagFg){tileItem=itemId;tileCount=count;tilePrefix=prefix==null?"":prefix;tileTag=tag==null?"":tag;tileTagBg=tagBg;tileTagFg=tagFg;return this;}

    public HubButton(String label, int x, int y, int w, int h, Variant variant, Runnable onClick) {
        super(x, y, Math.max(16, w), Math.max(14, h), Component.literal(label));
        this.variant = variant;
        this.onClick = onClick;
    }

    public HubButton icon(ItemStack stack) {
        this.icon = stack == null ? ItemStack.EMPTY : stack;
        return this;
    }

    public HubButton badge(String text, int bg, int fg) {
        this.badge = text == null ? "" : text;
        this.badgeBg = bg;
        this.badgeFg = fg;
        return this;
    }

    public HubButton dot(boolean visible, int color) {
        this.dot = visible;
        this.dotColor = color;
        return this;
    }

    public HubButton chevron(boolean visible) {
        this.showChevron = visible;
        return this;
    }

    public HubButton tooltip(String text) {
        if (text != null && !text.isEmpty()) setTooltip(Tooltip.create(Component.literal(text)));
        return this;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        if (active && onClick != null) onClick.run();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hovered = active && isHoveredOrFocused();

        int bg, border, fg;
        if (variant == Variant.TAB_ACTIVE) {
            bg = HubTheme.ACCENT_BG;
            border = HubTheme.ACCENT_BORDER;
            fg = HubTheme.ACCENT_TEXT;
        } else if (!active) {
            bg = HubTheme.BTN_DISABLED_BG;
            border = HubTheme.BTN_DISABLED_BORDER;
            fg = HubTheme.FAINT;
        } else {
            switch (variant) {
                case PRIMARY -> {
                    bg = hovered ? HubTheme.ACCENT_HOVER : HubTheme.ACCENT_BG;
                    border = hovered ? HubTheme.ACCENT : HubTheme.ACCENT_BORDER;
                    fg = HubTheme.ACCENT_TEXT;
                }
                case DANGER -> {
                    bg = hovered ? HubTheme.DANGER_HOVER : HubTheme.DANGER_BG;
                    border = hovered ? HubTheme.DANGER : HubTheme.DANGER_BORDER;
                    fg = HubTheme.DANGER_TEXT;
                }
                case WARN -> {
                    bg = hovered ? 0xFF473617 : HubTheme.WARN_BG;
                    border = hovered ? HubTheme.WARN : HubTheme.WARN_BORDER;
                    fg = HubTheme.WARN;
                }
                case GHOST -> {
                    bg = hovered ? HubTheme.BTN_BG : HubTheme.CARD_ALT;
                    border = hovered ? HubTheme.BTN_BORDER : HubTheme.BORDER_SUBTLE;
                    fg = hovered ? HubTheme.TEXT : HubTheme.MUTED;
                }
                case TAB -> {
                    bg = hovered ? HubTheme.BTN_BG : HubTheme.HEADER;
                    border = hovered ? HubTheme.BTN_BORDER : HubTheme.BORDER_SUBTLE;
                    fg = hovered ? HubTheme.TEXT : HubTheme.MUTED;
                }
                default -> {
                    bg = hovered ? HubTheme.BTN_HOVER : HubTheme.BTN_BG;
                    border = hovered ? HubTheme.BORDER_HOVER : HubTheme.BTN_BORDER;
                    fg = HubTheme.TEXT;
                }
            }
        }

        HubTheme.panel(g, x, y, w, h, bg, border);
        if(tileItem!=null){
            if(icon.isEmpty())icon=dev.cloudflight.ui.warehouse.WarehouseCatalog.icon(tileItem);
            int size=Math.max(16,Math.min(24,Math.min(w-10,h-18)));
            HubTheme.icon(g,icon,x+(w-size)/2,y+7,size);
            Font font=Minecraft.getInstance().font;
            if(!tileTag.isEmpty()){
                int tw=font.width(tileTag)+4;
                int th=10;
                g.fill(x+2,y+2,x+2+tw,y+2+th,tileTagBg);
                g.text(font,tileTag,x+4,y+3,tileTagFg);
            }
            String count=tilePrefix+HubTheme.compactCount(tileCount);
            float scale=Math.min(1f,(w-6f)/Math.max(1,font.width(count)));
            g.pose().pushMatrix();g.pose().translate(x+w-3-font.width(count)*scale,y+h-10);g.pose().scale(scale,scale);
            g.text(font,Component.literal(count),0,0,fg);g.pose().popMatrix();return;
        }
        if (variant == Variant.TAB_ACTIVE) {
            g.fill(x + 2, y + h - 2, x + w - 2, y + h, HubTheme.ACCENT);
        }

        Font font = Minecraft.getInstance().font;
        String label = getMessage().getString();
        boolean hasIcon = !icon.isEmpty();
        int iconSize = Math.min(12, h - 6);
        int extraRight = 0;
        if (!badge.isEmpty()) extraRight += font.width(badge) + 10;
        if (dot) extraRight += 9;
        if (showChevron) extraRight += 12;

        int innerPad = w <= 28 ? 2 : 6;
        int availText = Math.max(10, w - innerPad * 2 - (hasIcon ? iconSize + 4 : 0) - extraRight);
        String clipped = HubTheme.clip(font, label, availText);
        int textW = font.width(clipped);
        int contentW = (hasIcon ? iconSize + 4 : 0) + textW + extraRight;
        int startX = showChevron ? x + innerPad : x + Math.max(innerPad, (w - contentW) / 2);
        int textY = y + (h - 8) / 2;

        int cursor = startX;
        if (hasIcon) {
            HubTheme.icon(g, icon, cursor, y + (h - iconSize) / 2, iconSize);
            cursor += iconSize + 4;
        }
        g.text(font, clipped, cursor, textY, fg);
        cursor += textW;

        if (!badge.isEmpty()) {
            int bx = showChevron ? x + w - 16 - (font.width(badge) + 6) : cursor + 5;
            int bw = font.width(badge) + 6;
            int bh = Math.min(12, h - 4);
            int by = y + (h - bh) / 2;
            g.fill(bx, by, bx + bw, by + bh, badgeBg);
            g.text(font, badge, bx + 3, by + (bh - 8) / 2, badgeFg);
        }
        if (dot) {
            int dx = showChevron ? x + w - 16 : cursor + 5;
            int dy = y + (h - 5) / 2;
            g.fill(dx, dy, dx + 5, dy + 5, dotColor);
        }
        if (showChevron) {
            HubTheme.chevronDown(g, x + w - 9, y + h / 2, HubTheme.MUTED);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
