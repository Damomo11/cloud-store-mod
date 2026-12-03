package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.ui.shell.HubShellScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class GhastBuildFeature implements AssistantFeature {
    @Override public String id() { return "ghast-build"; }
    @Override public String title() { return "自动建造"; }
    @Override public String description() { return "乐魂投影建造，检查装备、材料、补货与逐层工位"; }
    @Override public String statusSummary(FlightClient app) { return dev.cloudflight.compat.PrinterCapabilities.supported()
        && dev.cloudflight.building.GhastBuilder.active() ? dev.cloudflight.building.GhastBuilder.status() : "乐魂逐层施工与背顶补货"; }
    @Override public boolean isRunning(FlightClient app) { return dev.cloudflight.compat.PrinterCapabilities.supported() && dev.cloudflight.building.GhastBuilder.active(); }
    @Override public String actionLabel(FlightClient app) { return "打开建造"; }
    @Override public ItemStack icon() { return new ItemStack(Items.SCAFFOLDING); }
    @Override public void onPrimaryAction(HubShellScreen shell) {
        if (dev.cloudflight.compat.PrinterCapabilities.supported()) shell.openModal(new GhastBuildModal());
        else shell.showMessage("自动建造需要启用 Litematica 投影和 EMT 打印器", true);
    }
}
