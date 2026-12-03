package dev.cloudflight.ui.theme;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/** Unified dark flat visual tokens and drawing helpers for Muyu TSL Hub. */
public final class HubTheme {
    private HubTheme() {}

    public static final int BACKDROP = 0xE8070C14;
    public static final int MODAL_SCRIM = 0xB804080F;
    public static final int SHELL = 0xFF0D1522;
    public static final int HEADER = 0xFF111C2D;
    public static final int FOOTER = 0xFF0A121D;
    public static final int CARD = 0xFF152233;
    public static final int CARD_ALT = 0xFF101B2A;
    public static final int SLOT_BG = 0xFF121F2F;
    public static final int SLOT_ZERO_BG = 0xFF0E1622;
    public static final int SLOT_HOVER = 0xFF1D3248;
    public static final int SLOT_SELECTED = 0xFF18363B;
    public static final int INPUT_BG = 0xFF0B131E;

    public static final int BORDER = 0xFF263A50;
    public static final int BORDER_SUBTLE = 0xFF1C2C3F;
    public static final int BORDER_HOVER = 0xFF4D7296;

    public static final int TEXT = 0xFFE6EDF6;
    public static final int MUTED = 0xFF8CA1B8;
    public static final int FAINT = 0xFF5C728A;

    public static final int ACCENT = 0xFF2DD4BF;
    public static final int ACCENT_BG = 0xFF163D3B;
    public static final int ACCENT_HOVER = 0xFF1D4E4B;
    public static final int ACCENT_BORDER = 0xFF2CC5B2;
    public static final int ACCENT_TEXT = 0xFFEAFFF9;

    public static final int SUCCESS = 0xFF34D399;
    public static final int SUCCESS_BG = 0xFF14382B;

    public static final int WARN = 0xFFFBBF24;
    public static final int WARN_BG = 0xFF382A12;
    public static final int WARN_BORDER = 0xFF8A6522;

    public static final int DANGER = 0xFFF87171;
    public static final int DANGER_BG = 0xFF3B1A22;
    public static final int DANGER_HOVER = 0xFF4D222D;
    public static final int DANGER_BORDER = 0xFFC84B55;
    public static final int DANGER_TEXT = 0xFFFFD6D6;

    public static final int OP_BG = 0xFF2C2344;
    public static final int OP_TEXT = 0xFFC4B5FD;

    public static final int BTN_BG = 0xFF1A2A3E;
    public static final int BTN_HOVER = 0xFF233852;
    public static final int BTN_BORDER = 0xFF314862;
    public static final int BTN_DISABLED_BG = 0xFF111C2A;
    public static final int BTN_DISABLED_BORDER = 0xFF1E2D3F;

    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill, int border) {
        if (w <= 0 || h <= 0) return;
        g.fill(x, y, x + w, y + h, border);
        if (w > 2 && h > 2) g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
    }

    public static void card(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String title, String subtitle) {
        panel(g, x, y, w, h, CARD, BORDER);
        if (title != null && !title.isEmpty()) {
            text(g, font, title, x + 10, y + 8, Math.max(20, w - 20), TEXT);
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            textRight(g, font, subtitle, x + w - 10, y + 8, MUTED);
        }
    }

    public static int badge(GuiGraphicsExtractor g, Font font, String label, int x, int y, int bg, int border, int fg) {
        int w = font.width(label) + 8;
        int h = 13;
        panel(g, x, y, w, h, bg, border);
        g.text(font, label, x + 4, y + 2, fg);
        return w;
    }

    public static int badgeRight(GuiGraphicsExtractor g, Font font, String label, int rightX, int y, int bg, int border, int fg) {
        int w = font.width(label) + 8;
        badge(g, font, label, rightX - w, y, bg, border, fg);
        return w;
    }

    public static void betaBadgeRight(GuiGraphicsExtractor g, Font font, int rightX, int y) {
        badgeRight(g, font, "测试中", rightX, y, WARN_BG, WARN_BORDER, WARN);
    }

    public static void progressBar(GuiGraphicsExtractor g, int x, int y, int w, int h, double ratio, int color) {
        if (w <= 2 || h <= 2) return;
        panel(g, x, y, w, h, INPUT_BG, BORDER_SUBTLE);
        double clamped = Math.max(0.0, Math.min(1.0, ratio));
        int fillW = (int) Math.round((w - 2) * clamped);
        if (fillW > 0) g.fill(x + 1, y + 1, x + 1 + fillW, y + h - 1, color);
    }

    public static void icon(GuiGraphicsExtractor g, ItemStack stack, int x, int y, int size) {
        if (stack == null || stack.isEmpty()) return;
        g.pose().pushMatrix();
        g.pose().translate((float) x, (float) y);
        g.pose().scale(size / 16f);
        g.item(stack, 0, 0);
        g.itemDecorations(net.minecraft.client.Minecraft.getInstance().font, stack, 0, 0);
        g.pose().popMatrix();
    }

    public static void text(GuiGraphicsExtractor g, Font font, String value, int x, int y, int maxWidth, int color) {
        if (value == null || value.isEmpty() || maxWidth <= 0) return;
        g.text(font, clip(font, value, maxWidth), x, y, color);
    }

    public static void textRight(GuiGraphicsExtractor g, Font font, String value, int rightX, int y, int color) {
        if (value == null || value.isEmpty()) return;
        g.text(font, value, rightX - font.width(value), y, color);
    }

    public static void textCenter(GuiGraphicsExtractor g, Font font, String value, int centerX, int y, int color) {
        if (value == null || value.isEmpty()) return;
        g.text(font, value, centerX - font.width(value) / 2, y, color);
    }

    public static String clip(Font font, String value, int maxWidth) {
        if (value == null || value.isEmpty() || maxWidth <= 0) return "";
        if (font.width(value) <= maxWidth) return value;
        String ellipsis = "…";
        int ew = font.width(ellipsis);
        if (maxWidth <= ew) return font.plainSubstrByWidth(value, maxWidth);
        return font.plainSubstrByWidth(value, maxWidth - ew) + ellipsis;
    }

    public static void chevronDown(GuiGraphicsExtractor g, int cx, int cy, int color) {
        g.fill(cx - 3, cy - 1, cx + 4, cy, color);
        g.fill(cx - 2, cy, cx + 3, cy + 1, color);
        g.fill(cx - 1, cy + 1, cx + 2, cy + 2, color);
        g.fill(cx, cy + 2, cx + 1, cy + 3, color);
    }

    public static String compactCount(long amount) {
        if (amount >= 100_000_000L) return String.format(java.util.Locale.ROOT, "%.1f亿", amount / 100_000_000.0);
        if (amount >= 1_000_000L) return String.format(java.util.Locale.ROOT, "%.0f万", amount / 10_000.0);
        if (amount >= 10_000L) return String.format(java.util.Locale.ROOT, "%.1f万", amount / 10_000.0);
        return Long.toString(amount);
    }
}
