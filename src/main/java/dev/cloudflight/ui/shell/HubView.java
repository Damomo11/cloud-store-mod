package dev.cloudflight.ui.shell;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/** Lifecycle contract for every main view hosted inside HubShellScreen. */
public interface HubView {
    void init(HubShellScreen shell, int x, int y, int w, int h);

    void render(GuiGraphicsExtractor g, int mx, int my, float partialTick, int x, int y, int w, int h);

    default void tick() {}

    default boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        return false;
    }

    default boolean keyPressed(KeyEvent event) {
        return false;
    }

    default void removed() {}

    default String statusText() {
        return "";
    }

    default boolean statusError() {
        return false;
    }
}
