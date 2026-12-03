package dev.cloudflight.ui.widget;

import dev.cloudflight.ui.theme.HubTheme;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Minimal flat horizontal slider with no inline text prefix; shows live tooltip on hover. */
public final class CompactSlider extends AbstractWidget {
    private final int min;
    private final int max;
    private int value;
    private final IntConsumer onChange;
    private final IntConsumer onRelease;
    private final IntFunction<String> tooltipProvider;
    private boolean dragging;

    public CompactSlider(
        int x,
        int y,
        int width,
        int height,
        int min,
        int max,
        int initial,
        IntConsumer onChange,
        IntConsumer onRelease,
        IntFunction<String> tooltipProvider
    ) {
        super(x, y, Math.max(36, width), Math.max(14, height), Component.literal("缩放滑动条"));
        this.min = min;
        this.max = Math.max(min + 1, max);
        this.value = Math.max(this.min, Math.min(this.max, initial));
        this.onChange = onChange;
        this.onRelease = onRelease;
        this.tooltipProvider = tooltipProvider;
        refreshTooltip();
    }

    public int value() {
        return value;
    }

    private void refreshTooltip() {
        if (tooltipProvider != null) {
            String tip = tooltipProvider.apply(value);
            if (tip != null && !tip.isEmpty()) setTooltip(Tooltip.create(Component.literal(tip)));
        }
    }

    private void updateFromMouse(double mx) {
        int pad = 4;
        int trackW = Math.max(1, width - pad * 2);
        double ratio = Math.max(0.0, Math.min(1.0, (mx - (getX() + pad)) / trackW));
        int next = min + (int) Math.round(ratio * (max - min));
        if (next != value) {
            value = next;
            refreshTooltip();
            if (onChange != null) onChange.accept(value);
        }
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hot = active && (dragging || isHoveredOrFocused());

        int pad = 4;
        int trackX = x + pad;
        int trackW = Math.max(4, w - pad * 2);
        int trackH = 4;
        int trackY = y + (h - trackH) / 2;

        // Track background
        HubTheme.panel(g, trackX, trackY, trackW, trackH, HubTheme.INPUT_BG, hot ? HubTheme.BORDER_HOVER : HubTheme.BORDER);

        // Filled active segment
        double ratio = (double) (value - min) / (max - min);
        int fillW = (int) Math.round(ratio * (trackW - 2));
        if (fillW > 0) {
            g.fill(trackX + 1, trackY + 1, trackX + 1 + fillW, trackY + trackH - 1, active ? HubTheme.ACCENT_BORDER : HubTheme.FAINT);
        }

        // Thumb knob
        int knobW = 7;
        int knobH = 11;
        int knobX = trackX + (int) Math.round(ratio * trackW) - knobW / 2;
        int knobY = y + (h - knobH) / 2;
        HubTheme.panel(
            g,
            knobX,
            knobY,
            knobW,
            knobH,
            !active ? HubTheme.FAINT : (hot ? HubTheme.ACCENT : HubTheme.TEXT),
            !active ? HubTheme.BORDER_SUBTLE : HubTheme.SHELL
        );
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (!active) return;
        dragging = true;
        updateFromMouse(event.x());
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dx, double dy) {
        if (!active || !dragging) return;
        updateFromMouse(event.x());
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        if (dragging) {
            dragging = false;
            if (onRelease != null) onRelease.accept(value);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
