package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.reconnect.AutoReconnect;
import dev.cloudflight.ui.shell.HubShellScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class AutoReconnectFeature implements AssistantFeature {
    @Override public String id() { return "auto-reconnect"; }
    @Override public String title() { return "自动重连"; }
    @Override public String description() { return "掉线或加入失败时，返回服务器列表并自动重试"; }
    @Override public String statusSummary(FlightClient app) { return AutoReconnect.status(); }
    @Override public ItemStack icon() { return new ItemStack(Items.COMPASS); }
    @Override public boolean hasToggle() { return true; }
    @Override public boolean isToggledOn(FlightClient app) { return AutoReconnect.enabled(); }
    @Override public boolean isRunning(FlightClient app) { return AutoReconnect.enabled(); }
    @Override public void onPrimaryAction(HubShellScreen shell) {
        try { AutoReconnect.setEnabled(!AutoReconnect.enabled());shell.rebuildPreservingFocus(); }
        catch (RuntimeException error) { shell.showMessage(FlightClient.message(error), true); }
    }
}
