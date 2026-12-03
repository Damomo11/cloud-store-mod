package dev.cloudflight.ui.widget;

import dev.cloudflight.ui.theme.HubTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

/** Crisp pill-style ON/OFF switch for compact cards and settings rows. */
public final class ToggleSwitch extends AbstractButton {
    private boolean checked;
    private final Runnable onToggle;

    public ToggleSwitch(String label, int x, int y, boolean checked, Runnable onToggle) {
        super(x, y, 30, 15, Component.literal(label));
        this.checked = checked;
        this.onToggle = onToggle;
    }

    public ToggleSwitch tooltip(String text) {
        if (text != null && !text.isEmpty()) setTooltip(Tooltip.create(Component.literal(text)));
        return this;
    }

    public void setChecked(boolean value) {
        this.checked = value;
    }

    public boolean checked() {
        return checked;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        if (active && onToggle != null) onToggle.run();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        int trackBg = !active ? HubTheme.BTN_DISABLED_BG : checked ? HubTheme.ACCENT_BG : HubTheme.CARD_ALT;
        int trackBorder = !active ? HubTheme.BTN_DISABLED_BORDER
            : checked ? (isHoveredOrFocused() ? HubTheme.ACCENT : HubTheme.ACCENT_BORDER)
            : (isHoveredOrFocused() ? HubTheme.BORDER_HOVER : HubTheme.BORDER);
        HubTheme.panel(g, x, y, w, h, trackBg, trackBorder);

        int knobSize = h - 4;
        int kx = checked ? x + w - knobSize - 2 : x + 2;
        int knobColor = !active ? HubTheme.FAINT : checked ? HubTheme.ACCENT : HubTheme.MUTED;
        g.fill(kx, y + 2, kx + knobSize, y + 2 + knobSize, knobColor);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
