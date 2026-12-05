package dev.cloudflight.ui.building;
import java.util.*;import dev.cloudflight.building.*;import dev.cloudflight.ui.shell.HubShellScreen;import dev.cloudflight.ui.theme.HubTheme;import net.minecraft.client.gui.GuiGraphicsExtractor;
public final class BuildChecklistUiTest {
 static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
 public static void run(){
  var raw=List.of(new BuildStartCheck.Row("通过","乐魂位置","驾驶位"),new BuildStartCheck.Row("未通过","建材空间","首次需要 27 空格，当前 26 格"));
  var waiting=BuildInfoModal.checklist(raw,false,List.of("首次需要 27 空格，当前 26 格"));check(waiting.size()==19,"missing conditions or duplicate failure");check(waiting.getFirst().name().equals("建材空间"),"failure not prioritized");check(waiting.stream().filter(r->r.state().equals("待检测")).count()==17,"unfinished checks shown as passed");
  var ended=BuildInfoModal.checklist(raw,true,List.of("请先停止自动飞行"));check(ended.size()==20&&ended.stream().anyMatch(r->r.state().equals("未检测")),"interruption hid unverified checks");
  BuildProjects.job=new BuildStartCheck(BuildProjects.selected);BuildProjects.job.results.addAll(raw);
  for(int width:new int[]{320,440,560}){
   var shell=new HubShellScreen();var modal=new BuildInfoModal(BuildProjects.selected,BuildInfoModal.Mode.CHECK);modal.init(shell,0,0,width,360);var seen=new HashSet<String>();boolean green=false,red=false;
   for(int page=0;page<20;page++){
    var graphics=new GuiGraphicsExtractor();modal.render(graphics,0,0,0,0,0,width,360);
    for(var text:graphics.texts)if(text.text().contains(" · ")&&waiting.stream().anyMatch(r->text.text().equals(r.name()+" · "+r.state())))seen.add(text.text());
    var cards=graphics.fills.stream().filter(f->f.color()==HubTheme.BORDER&&f.x()==10).toList();int last=90;for(var card:cards){check(card.y()>last&&card.bottom()<=312,"condition cut across page or footer");last=card.bottom();}
    green|=graphics.fills.stream().anyMatch(f->f.color()==HubTheme.SUCCESS);red|=graphics.fills.stream().anyMatch(f->f.color()==HubTheme.DANGER);
    var next=shell.buttons.stream().filter(b->b.label.equals("下一页")).findFirst().orElseThrow();if(!next.active)break;next.action.run();check(page<19,"pagination never ended");
   }
   check(seen.size()==19&&green&&red,"conditions or drawn check/cross icons missing at width "+width);
  }
  BuildProjects.job=null;
 }
}
