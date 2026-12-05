package dev.cloudflight.ui.assistant;

import dev.cloudflight.FlightClient;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.freecam.HubFreecam;
import dev.cloudflight.ui.shell.HubShellScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.world.item.*;

public final class FreecamFeature implements AssistantFeature {
    public String id(){return "freecam";}
    public String title(){return "灵魂出窍";}
    public String description(){return "自由视角，在本体交互范围内放置和拆除；共用已有出窍开关";}
    public String statusSummary(FlightClient app){return HubFreecam.status();}
    public String actionLabel(FlightClient app){return HubFreecam.active()?"回魂":"出窍";}
    public boolean isRunning(FlightClient app){return HubFreecam.active();}
    public String cornerBadge(FlightClient app){return HubFreecam.externalInstalled()?"共用":"内置";}
    public ItemStack icon(){return new ItemStack(Items.ENDER_EYE);}
    public KeyMapping keyMapping(FlightClient app){return app.freecamKey();}
    public void onPrimaryAction(HubShellScreen shell){
        try{HubFreecam.toggle();MinecraftCompat.setScreen(Minecraft.getInstance(),null);}
        catch(RuntimeException error){shell.showMessage(FlightClient.message(error),true);}
    }
}
