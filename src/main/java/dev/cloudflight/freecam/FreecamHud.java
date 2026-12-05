package dev.cloudflight.freecam;

import dev.cloudflight.compat.MinecraftCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class FreecamHud {
    private FreecamHud(){}
    public static void render(GuiGraphicsExtractor g){
        var mc=Minecraft.getInstance();if(!HubFreecam.active()||MinecraftCompat.screen(mc)!=null)return;
        int y=g.guiHeight()-34;String text="灵魂出窍 · "+HubFreecam.status();
        int width=Math.min(g.guiWidth()-16,mc.font.width(text)+12);if(width<30)return;
        g.fill(8,y-4,8+width,y+14,0xD0111D2C);
        g.text(mc.font,mc.font.plainSubstrByWidth(text,width-12),14,y,HubFreecam.focused()?0xFF72DDC3:0xFFE6EDF6);
    }
}
