package dev.cloudflight.compat;
import java.util.*;import net.minecraft.client.gui.Font;import net.minecraft.client.gui.GuiGraphics;import net.minecraft.network.chat.Component;import net.minecraft.world.inventory.tooltip.TooltipComponent;
/** Older immediate renderers draw the last hovered tooltip after the whole Hub screen. */
public final class LegacyTooltips {
 private record Entry(Font font,List<Component> lines,Optional<TooltipComponent> image,int x,int y){}
 private static Entry pending;
 private LegacyTooltips(){}
 public static void beginFrame(){pending=null;}
 public static void queue(Font font,List<Component> lines,Optional<TooltipComponent> image,int x,int y){pending=new Entry(font,List.copyOf(lines),image,x,y);}
 public static void draw(GuiGraphics graphics){var item=pending;pending=null;if(item!=null)graphics.renderTooltip(item.font(),item.lines(),item.image(),item.x(),item.y());}
}
