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
  for(int width:new int[]{320,440,560,720}){var shell=new HubShellScreen();new BuildView().init(shell,0,0,width,300);layout(shell,width,300);check(button(shell,"开始建造 · 先检测").y==15,"ready entry not in toolbar");check(button(shell,"删除建筑").y>button(shell,"开始建造 · 先检测").y+30,"delete missing or adjacent to start");}
  var shell=new HubShellScreen();var view=new BuildView();view.init(shell,0,0,560,300);button(shell,"开始建造 · 先检测").action.run();check(BuildProjects.checks==1&&BuildProjects.starts==0&&shell.modal instanceof BuildInfoModal,"new user skipped read-only detection");
  shell.modal.onDismiss();check(!BuildProjects.job.cancelled,"closing detection cancelled it silently");shell.buttons.clear();shell.modal.init(shell,0,0,440,360);layout(shell,440,360);button(shell,"取消检测").action.run();check(BuildProjects.job.cancelled,"explicit cancel did not stop detection");
  BuildProjects.current=true;var pass=new JsonObject();pass.addProperty("canPrepare",true);pass.addProperty("remaining",5);BuildProjects.store.check(p.id(),pass);shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"开始建造").action.run();check(BuildProjects.starts==1,"passed check did not lead to explicit start");
  BuildProjects.store.update(p.id(),"complete","完成",100,0,10,false,"",Files.createTempDirectory("ui-journal").toString());BuildProjects.current=false;shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"重新复核建筑").action.run();check(BuildProjects.starts==1&&BuildProjects.checks==2,"completed audit silently started repair");
  BuildProjects.job=null;BuildProjects.blocked=java.util.List.of("胸甲或鞘翅需要延展 IV");BuildProjects.selected=p.id();BuildProjects.store.update(p.id(),"ready","待开始",0,0,0,false,"","");shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"开始建造 · 先检测").action.run();check(BuildProjects.starts==1&&shell.modal instanceof BuildInfoModal,"blocked project hid the start/check entry");BuildProjects.blocked=java.util.List.of();BuildProjects.job=null;
  for(boolean fail:new boolean[]{false,true}){
   BuildProjects.checkFails=fail;var create=new BuildCreateModal();shell.buttons.clear();create.init(shell,0,0,440,300);button(shell,"测试投影").action.run();shell.buttons.clear();create.init(shell,0,0,440,300);layout(shell,440,300);String old=BuildProjects.selected;button(shell,"创建并检测").action.run();check(!BuildProjects.selected.equals(old)&&BuildProjects.starts==1,"creation did not save or auto-started");check(fail?shell.modal==null&&shell.message.contains("建筑已创建，检测未开始"):shell.modal instanceof BuildInfoModal,"create-to-check transition lost project or hid failure");BuildProjects.job=null;
  }
  BuildProjects.checkFails=false;BuildChecklistUiTest.run();BuildProjectionLeaseTest.run();stateAndDeleteUi();
  System.out.println("Passed actual building UI: four widths, visible start/delete, four states, shelving/projection controls, explicit confirmation/order locks, temporary projection restoration and condition cards");
 }
 static void stateAndDeleteUi()throws Exception{
  String id=BuildProjects.selected;var shell=new HubShellScreen();var view=new BuildView();
  for(String phase:new String[]{"ready","scan","paused","complete","shelved"}){
   BuildProjects.store.update(id,phase,"fixture",10,20,64,false,"","");BuildProjects.loaded=false;shell.buttons.clear();view.init(shell,0,0,560,300);layout(shell,560,300);check(button(shell,"删除建筑").active,"delete hidden by phase "+phase);
   var graphics=new net.minecraft.client.gui.GuiGraphicsExtractor();view.render(graphics,0,0,0,0,0,560,300);String label=BuildProjects.store.get(id).buildingState().label();check(graphics.texts.stream().anyMatch(t->t.text().equals(label)),"state not visible in project list: "+phase);check(!BuildProjects.loaded,"browsing a project loaded its projection");
  }
  BuildProjects.store.update(id,"ready","fixture",0,0,0,false,"","");shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"载入投影").action.run();check(BuildProjects.loaded,"manual projection load missing");button(shell,"搁置建筑").action.run();check(BuildProjects.store.get(id).buildingState()==BuildProjectData.BuildingState.SHELVED&&!BuildProjects.loaded,"shelving lost state or kept projection forced");
  BuildProjects.store.update(id,"paused","等待原单",0,0,0,true,"","");shell.buttons.clear();view.init(shell,0,0,560,300);var locked=button(shell,"删除建筑");check(!locked.active&&locked.tip.contains("原取货单"),"pending deletion hid button or reason");
  BuildProjects.store.update(id,"paused","已暂停",0,0,0,false,"","");shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"删除建筑").action.run();check(BuildProjects.store.get(id)!=null&&shell.modal!=null,"delete skipped confirmation");shell.buttons.clear();shell.modal.init(shell,0,0,380,160);button(shell,"取消").action.run();check(BuildProjects.store.get(id)!=null&&BuildProjects.deletes==0,"cancel removed project");
  shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"删除建筑").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,380,160);button(shell,"删除工程").action.run();check(BuildProjects.store.get(id)==null&&BuildProjects.deletes==1,"confirmed dashboard deletion failed");
 }
}
