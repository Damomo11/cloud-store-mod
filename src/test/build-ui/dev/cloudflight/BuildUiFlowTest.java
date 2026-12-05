package dev.cloudflight;
import dev.cloudflight.building.*;import dev.cloudflight.ui.building.*;import dev.cloudflight.ui.shell.*;import dev.cloudflight.ui.widget.*;import java.nio.file.*;import com.google.gson.*;
public final class BuildUiFlowTest {
 static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
 static HubButton button(HubShellScreen s,String label){return s.buttons.stream().filter(b->b.label.equals(label)).findFirst().orElseThrow(()->new AssertionError("Missing "+label));}
 static void layout(HubShellScreen s,int width,int height){for(var a:s.buttons){check(a.x>=0&&a.y>=0&&a.w>0&&a.h>0&&a.x+a.w<=width&&a.y+a.h<=height,"offscreen "+a.label);for(var b:s.buttons)if(a!=b)check(!(a.x<b.x+b.w&&b.x<a.x+a.w&&a.y<b.y+b.h&&b.y<a.y+a.h),"overlap "+a.label+" / "+b.label);}}
 public static void main(String[] args)throws Exception {
  BuildProjects.store=new BuildProjectData(Files.createTempDirectory("build-ui").resolve("projects.json"));var p=BuildProjects.store.create("宝塔","a".repeat(24)+"/"+java.util.UUID.randomUUID(),"minecraft:overworld","fixture",new JsonObject(),"b".repeat(64),"");BuildProjects.selected=p.id();
  BuildProjects.selected="";
  for(int width:new int[]{320,440,560,720}){var empty=new HubShellScreen();new BuildView().init(empty,0,0,width,300);layout(empty,width,300);var begin=button(empty,"开始建造 · 选投影");check(begin.y==15,"start hidden below details");begin.action.run();check(empty.modal instanceof BuildCreateModal&&BuildProjects.starts==0,"first-use entry missing or auto-started");}
  BuildProjects.selected=p.id();
  for(int width:new int[]{320,440,560,720}){var shell=new HubShellScreen();new BuildView().init(shell,0,0,width,300);layout(shell,width,300);check(button(shell,"开始建造 · 先检测").y==15,"ready entry not in toolbar");check(shell.buttons.stream().noneMatch(b->b.label.equals("删除")),"destructive action adjacent to start");}
  var shell=new HubShellScreen();var view=new BuildView();view.init(shell,0,0,560,300);button(shell,"开始建造 · 先检测").action.run();check(BuildProjects.checks==1&&BuildProjects.starts==0&&shell.modal instanceof BuildInfoModal,"new user skipped read-only detection");
  shell.modal.onDismiss();check(!BuildProjects.job.cancelled,"closing detection cancelled it silently");shell.buttons.clear();shell.modal.init(shell,0,0,440,360);layout(shell,440,360);button(shell,"取消检测").action.run();check(BuildProjects.job.cancelled,"explicit cancel did not stop detection");
  BuildProjects.current=true;var pass=new JsonObject();pass.addProperty("canPrepare",true);pass.addProperty("remaining",5);BuildProjects.store.check(p.id(),pass);shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"开始建造").action.run();check(BuildProjects.starts==1,"passed check did not lead to explicit start");
  BuildProjects.store.update(p.id(),"complete","完成",100,0,10,false,"",Files.createTempDirectory("ui-journal").toString());BuildProjects.current=false;shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"重新复核建筑").action.run();check(BuildProjects.starts==1&&BuildProjects.checks==2,"completed audit silently started repair");
  BuildProjects.job=null;BuildProjects.blocked=java.util.List.of("胸甲或鞘翅需要延展 IV");BuildProjects.selected=p.id();BuildProjects.store.update(p.id(),"ready","待开始",0,0,0,false,"","");shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"开始建造 · 先检测").action.run();check(BuildProjects.starts==1&&shell.modal instanceof BuildInfoModal,"blocked project hid the start/check entry");BuildProjects.blocked=java.util.List.of();BuildProjects.job=null;
  for(boolean fail:new boolean[]{false,true}){
   BuildProjects.checkFails=fail;var create=new BuildCreateModal();shell.buttons.clear();create.init(shell,0,0,440,300);button(shell,"测试投影").action.run();shell.buttons.clear();create.init(shell,0,0,440,300);layout(shell,440,300);String old=BuildProjects.selected;button(shell,"创建并检测").action.run();check(!BuildProjects.selected.equals(old)&&BuildProjects.starts==1,"creation did not save or auto-started");check(fail?shell.modal==null&&shell.message.contains("建筑已创建，检测未开始"):shell.modal instanceof BuildInfoModal,"create-to-check transition lost project or hid failure");BuildProjects.job=null;
  }
  BuildProjects.checkFails=false;BuildChecklistUiTest.run();
  System.out.println("Passed actual building UI: four widths, always-visible start, create-to-check/retry, explicit start, completion audit and condition cards/icons/pagination");
 }
}
