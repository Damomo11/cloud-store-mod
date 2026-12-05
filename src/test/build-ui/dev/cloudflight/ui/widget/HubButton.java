package dev.cloudflight.ui.widget;
import net.minecraft.network.chat.Component;
public final class HubButton {public enum Variant{PRIMARY,SECONDARY,DANGER,GHOST,TAB_ACTIVE}public final int x,y,w,h;public final Variant style;public boolean active=true;public String label,tip="";public final Runnable action;public HubButton(String l,int x,int y,int w,int h,Variant s,Runnable a){label=l;this.x=x;this.y=y;this.w=w;this.h=h;style=s;action=a;}public HubButton tooltip(String s){tip=s;return this;}public void setMessage(Component c){label=c.getString();}}
