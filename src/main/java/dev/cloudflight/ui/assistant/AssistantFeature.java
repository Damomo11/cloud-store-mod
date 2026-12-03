package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.ui.shell.HubShellScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.world.item.ItemStack;

/**
 * Pluggable contract for any feature displayed in the Daily Assistant grid.
 * Registering a new AssistantFeature automatically integrates it into search, compact cards, keybinds, and pagination.
 */
public interface AssistantFeature {
    String id();

    String title();

    String description();

    String statusSummary(FlightClient app);

    ItemStack icon();

    /** Optional top-right corner tag, e.g. "测试中". Return empty string if none. */
    default String cornerBadge(FlightClient app) {
        return "";
    }

    /** True if this feature shows a direct ON/OFF ToggleSwitch on its card. */
    default boolean hasToggle() {
        return false;
    }

    default boolean isToggledOn(FlightClient app) {
        return false;
    }

    default boolean isRunning(FlightClient app) {
        return false;
    }

    /** Primary button label when not using a pure toggle (e.g. "打开", "开始", "执行"). */
    default String actionLabel(FlightClient app) {
        return "";
    }

    default void onPrimaryAction(HubShellScreen shell) {}

    default KeyMapping keyMapping(FlightClient app) {
        return null;
    }

    default String settingsLabel() {
        return "";
    }

    default void onOpenSettings(HubShellScreen shell) {}

    default String searchKeywords() {
        return title() + " " + description() + " " + id();
    }
}
