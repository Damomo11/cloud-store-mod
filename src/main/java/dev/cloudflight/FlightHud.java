package dev.cloudflight;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Same compact diagnostic panel in the world and above the flight console. */
final class FlightHud {
    static void render(FlightClient app, GuiGraphicsExtractor graphics, int top) {
        FlightController flight=app.controller();
        Minecraft mc=Minecraft.getInstance();
        if(flight==null||mc.player==null)return;
        var notices=flight.speedNotices();
        if(!flight.running()&&notices.isEmpty())return;
        int panelWidth=Math.min(282,graphics.guiWidth()-16),right=graphics.guiWidth()-8,left=right-panelWidth;
        var lines=new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
        String status=flight.running()?String.format(Locale.ROOT,"%s · 水平 %.0f / 下降 %.0f 格/秒",FlightClient.phaseLabel(flight.phase()),flight.speed(),flight.downwardSpeed()):"飞行已结束 · 最近观测";
        lines.addAll(mc.font.split(Component.literal(status),panelWidth-12));
        if(flight.running()){
            String charge=switch(flight.phase()){
                case "fast_drop","fast_settle" -> "快速下降 · 已停止蓄力推进";
                case "approach_brake","approach_align","land" -> "落地控制 · 已停止蓄力推进";
                default -> (flight.phase().equals("launch")?"起飞蓄力 · ":"巡航蓄力 · ")+flight.chargeSettings().label();
            };
            lines.addAll(mc.font.split(Component.literal(charge),panelWidth-12));
        }
        int headingLines=lines.size();
        // All six retained observations remain readable; no timeout tied to render frame count.
        for(var notice:notices)lines.addAll(mc.font.split(Component.literal("• "+notice.text()),panelWidth-12));
        graphics.fill(left,top,right,top+10+lines.size()*10,0xED111D2C);
        for(int i=0;i<lines.size();i++)graphics.text(mc.font,lines.get(i),left+6,top+5+i*10,i<headingLines?0xFF72DDC3:0xFFFFBD86);
    }
}
