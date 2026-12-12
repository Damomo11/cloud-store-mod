package dev.cloudflight.ui.settings;
import dev.cloudflight.*;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.*;
import dev.cloudflight.ui.widget.*;
import java.nio.file.*;
import com.google.gson.*;
public final class BuildSettingsFlowTest {
 static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
 static HubButton button(HubShellScreen s,String key){return s.buttons.stream().filter(b->b.label.equals(key)).findFirst().orElseThrow();}
 public static void main(String[] args)throws Exception{
  BuildProjects.store=new BuildProjectData(Files.createTempDirectory("settings-ui").resolve("projects.json"));
  var p=BuildProjects.store.create("塔","a".repeat(24)+"/00000000-0000-0000-0000-000000000001","minecraft:overworld","fixture",new JsonObject(),"b".repeat(64),"");
  BuildProjects.selected=p.id();
  for(int width:new int[]{304,424,474,544,704}){
   var client=FlightClient.instance().construction();client.pending="";
   var screen=new HubShellScreen();var view=new BuildSettings(FlightClient.instance());view.init(null,screen,0,0,width,250);
   check(screen.buttons.stream().noneMatch(b->b.label.startsWith("复制绑定")),"copy controls visible without a pending code");
   var graphics=new net.minecraft.client.gui.GuiGraphicsExtractor();view.render(graphics,0,0,width,250);
   var font=net.minecraft.client.Minecraft.getInstance().font;
   check(graphics.texts.stream().anyMatch(t->t.text().startsWith("MC 账号")),"current Minecraft name is missing");
   for(var a:graphics.texts)for(var b:graphics.texts)if(a!=b)
    check(!(a.x()<b.x()+font.width(b.text())&&b.x()<a.x()+font.width(a.text())&&a.y()<b.y()+9&&b.y()<a.y()+9),"rendered text overlaps: "+a.text()+" / "+b.text());
   for(var a:screen.buttons){
    check(a.x>=0&&a.y>=0&&a.x+a.w<=width&&a.y+a.h<=250,"offscreen "+a.label);
    for(var b:screen.buttons)if(a!=b)check(!(a.x<b.x+b.w&&b.x<a.x+a.w&&a.y<b.y+b.h&&b.y<a.y+a.h),"overlap "+a.label+" / "+b.label);
   }
   button(screen,"断线自动续建 · 关").action.run();check(BuildProjects.store.autoResume(p.scope()),"setting not moved to global scope");
   BuildProjects.store.autoResume(p.scope(),false);
   button(screen,"余料自动回存 · 开").action.run();check(!BuildProjects.store.autoReturn(p.scope()),"did not disable automatic return");
   BuildProjects.store.autoReturn(p.scope(),true);
   screen.edits.get("build-qq").accept("123456789");button(screen,"绑定 QQ").action.run();
   check(FlightClient.instance().construction().bound.equals("123456789"),"qq entry not wired");
   screen.edits.get("build-idle").accept("0");button(screen,"保存通知设置").action.run();check(screen.message.contains("一分钟"),"minimum minute bypassed");
   button(screen,"好友二维码").action.run();check(screen.modal!=null,"friend QR inaccessible");
   var pending=new HubShellScreen();view.init(null,pending,0,0,width,250);
   var bindingGraphics=new net.minecraft.client.gui.GuiGraphicsExtractor();view.render(bindingGraphics,0,0,width,250);
   var codeLine=bindingGraphics.texts.stream().filter(t->t.text().contains("1234ABCD")).findFirst().orElseThrow();
   var raw=button(pending,"复制绑定码");var command=button(pending,"复制绑定指令");
   check(codeLine.x()+font.width(codeLine.text())<=raw.x&&raw.x+raw.w<=command.x&&command.x+command.w<=width,"binding row overlaps");
   raw.action.run();check(pending.clipboard.equals("1234ABCD"),"wrong binding code copied");
   command.action.run();check(pending.clipboard.equals("绑定 1234ABCD"),"pasted command cannot be sent to QQ");
   client.pending="";raw.action.run();check(pending.clipboard.equals("绑定 1234ABCD"),"obsolete binding replaced the clipboard");
  }
  System.out.println("Passed global building settings across five widths, QQ binding entry, QR access and one-minute threshold");
 }
}
