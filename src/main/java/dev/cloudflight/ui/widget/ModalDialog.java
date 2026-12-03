package dev.cloudflight.ui.widget;

import dev.cloudflight.ui.shell.HubShellScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/** Lightweight centered modal dialog hosted inside HubShellScreen. */
public interface ModalDialog {
    String title();

    int preferredWidth();

    int preferredHeight();

    void init(HubShellScreen shell, int x, int y, int w, int h);

    void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h);

    default void tick() {}

    default boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        return false;
    }

    default boolean keyPressed(KeyEvent event) {
        return false;
    }

    default void onDismiss() {}
}
