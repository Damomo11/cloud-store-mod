package net.minecraft.client.gui;
public final class Gui {
    private net.minecraft.client.gui.screens.Screen screen;
    public net.minecraft.client.gui.screens.Screen screen(){return screen;}
    public void setScreen(net.minecraft.client.gui.screens.Screen value){screen=value;net.minecraft.client.Minecraft.getInstance().screenChanges++;}
}
