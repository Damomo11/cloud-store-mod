package dev.cloudflight.ui.widget;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.ui.theme.HubTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** A transient menu above the existing screen. Only the menu receives input while open. */
public final class HubDropdown {
    public record Choice(String title, String help, Runnable run) {}
    private final int left, top, width;
    private final Choice[] choices;
    private final HubButton[] rows;
    private int selected = -1;

    public HubDropdown(int right, int top, int width, Choice... choices) {
        this.left = Math.max(2, right - width);
        this.top = top;
        this.width = width;
        this.choices = choices.clone();
        this.rows = new HubButton[choices.length];
        for (int i = 0; i < rows.length; i++) {
            var item = choices[i];
            rows[i] = new HubButton(item.title(), left + 2, top + 2 + i * 21, width - 4, 20,
                HubButton.Variant.SECONDARY, item.run()).tooltip(item.help());
        }
    }

    public void render(GuiGraphicsExtractor g, int mx, int my, float tick) {
        HubTheme.panel(g, left, top, width, 3 + rows.length * 21, HubTheme.CARD, HubTheme.BORDER_HOVER);
        for (int i = 0; i < rows.length; i++) {
            rows[i].setFocused(selected == i);
            rows[i].extractRenderState(g, mx, my, tick);
        }
    }

    public Runnable click(double mx, double my, int button) {
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return null;
        for (int i = 0; i < rows.length; i++) {
            if (rows[i].isMouseOver(mx, my)) return choices[i].run();
        }
        return null;
    }

    /** Return null while navigating. Dismissals consume the key without selecting a row. */
    public Runnable key(int key) {
        if (key == InputConstants.KEY_ESCAPE) return () -> {};
        if (key == InputConstants.KEY_DOWN || key == InputConstants.KEY_TAB) selected = (selected + 1) % rows.length;
        if (key == InputConstants.KEY_UP) selected = selected <= 0 ? rows.length - 1 : selected - 1;
        if (selected >= 0 && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_SPACE))
            return choices[selected].run();
        return null;
    }
}
