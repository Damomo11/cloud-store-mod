package dev.cloudflight;
import dev.cloudflight.building.*;import dev.cloudflight.ui.building.*;import dev.cloudflight.ui.shell.*;import dev.cloudflight.ui.widget.*;import java.nio.file.*;import com.google.gson.*;
public final class BuildUiFlowTest {
 static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
 static HubButton button(HubShellScreen s,String label){return s.buttons.stream().filter(b->b.label.equals(label)).findFirst().orElseThrow(()->new AssertionError("Missing "+label+" in "+s.buttons.stream().map(b->b.label).toList()));}
 static HubButton buttonStartingWith(HubShellScreen s,String prefix){return s.buttons.stream().filter(b->b.label.startsWith(prefix)).findFirst().orElseThrow(()->new AssertionError("Missing prefix "+prefix+" in "+s.buttons.stream().map(b->b.label).toList()));}
 static void layout(HubShellScreen s,int width,int height){for(var a:s.buttons){check(a.x>=0&&a.y>=0&&a.w>0&&a.h>0&&a.x+a.w<=width&&a.y+a.h<=height,"offscreen "+a.label+" at "+width+"x"+height);for(var b:s.buttons)if(a!=b)check(!(a.x<b.x+b.w&&b.x<a.x+a.w&&a.y<b.y+b.h&&b.y<a.y+a.h),"overlap "+a.label+" / "+b.label+" at "+width+"x"+height);}}
 public static void main(String[] args)throws Exception {
  net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
  BuildProjects.store=new BuildProjectData(Files.createTempDirectory("build-ui").resolve("projects.json"));var p=BuildProjects.store.create("宝塔","a".repeat(24)+"/"+java.util.UUID.randomUUID(),"minecraft:overworld","fixture",new JsonObject(),"b".repeat(64),"");BuildProjects.selected="";
  for(int width:new int[]{320,440,490,560,720}){
   var empty=new HubShellScreen();new BuildView().init(empty,0,0,width,300);layout(empty,width,300);
   var begin=button(empty,"+ 新建建筑工程");begin.action.run();
   check(empty.modal instanceof BuildCreateModal&&BuildProjects.starts==0,"first-use entry missing or auto-started");
   empty.buttons.clear();empty.modal.init(empty,0,0,width,292);button(empty,"立体地图画").action.run();
   empty.buttons.clear();empty.modal.init(empty,0,0,width,292);layout(empty,width,292);
   check(button(empty,"旋转 0°").active&&button(empty,"创建并检查").active,"map file workflow inaccessible");
  }
  BuildProjects.selected=p.id();
  var manualPanel=new BuildView();var manualShell=new HubShellScreen();manualPanel.init(manualShell,0,0,560,300);
  var mc=net.minecraft.client.Minecraft.getInstance();int screenChanges=mc.screenChanges;
  GhastBuilder.running=true;
  try{manualPanel.tick();check(mc.screenChanges==screenChanges,"opening the panel during a run was silently dismissed instead of leaving takeover to the coordinator");}
  finally{GhastBuilder.running=false;}
  for(int width:new int[]{320,440,490,560,720}){
   BuildProjects.job=null;int beforeRefresh=BuildProjects.refreshes;
   var shell=new HubShellScreen();var view=new BuildView();view.init(shell,0,0,width,300);layout(shell,width,300);
   for(String tab:new String[]{"概览","条件","材料"}){
    button(shell,tab).action.run();shell.buttons.clear();view.init(shell,0,0,width,300);layout(shell,width,300);
   }
   check(BuildProjects.checks==0&&BuildProjects.refreshes==beforeRefresh+1&&BuildProjects.starts==0&&!BuildProjects.loaded,"material tab did not refresh once without starting construction");
   view.removed();var reopened=new BuildView();shell.buttons.clear();reopened.init(shell,0,0,width,300);check(shell.state().buildingTab==2,"reopening lost active tab");
   check(BuildProjects.refreshes==beforeRefresh+1,"panel rebuild duplicated an in-flight material scan");
  }
  BuildProjects.job=null;BuildProjects.refreshes=0;
  var shell=new HubShellScreen();var view=new BuildView();view.init(shell,0,0,560,300);
  button(shell,"检查材料与现场").action.run();check(BuildProjects.refreshes==1&&BuildProjects.starts==0,"check button did not prepare check");
  shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"取消检查").action.run();check(BuildProjects.job.cancelled,"explicit cancel did not stop detection");
  BuildProjects.current=true;var pass=new JsonObject();pass.addProperty("canPrepare",true);pass.addProperty("remaining",5);pass.addProperty("materialsComplete",true);pass.addProperty("scope",p.scope());pass.addProperty("owner","owner-a");BuildProjects.store.check(p.id(),pass);
  shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"开始自动建造").action.run();check(BuildProjects.starts==1,"passed check did not lead to explicit start");
  BuildProjects.store.update(p.id(),"complete","完成",100,0,10,false,"",Files.createTempDirectory("ui-journal").toString());BuildProjects.current=false;
  shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"复核是否缺块").action.run();check(BuildProjects.starts==1&&BuildProjects.checks==1,"completed audit reused old scene or silently repaired");
  BuildProjects.job=null;BuildProjects.blocked=java.util.List.of("胸甲或鞘翅需要延展 IV");BuildProjects.store.update(p.id(),"ready","待开始",0,0,0,false,"","");
  shell.buttons.clear();view.init(shell,0,0,560,300);int requests=BuildProjects.refreshes;
  buttonStartingWith(shell,"去处理条件").action.run();check(BuildProjects.starts==1&&shell.state().buildingTab==1&&BuildProjects.refreshes==requests,"local equipment failure caused cloud query");
  BuildProjects.blocked=java.util.List.of();
  BuildProjects.reusable=true;BuildProjects.materials=java.util.List.of(new BuildMaterialPlan.Material("minecraft:dirt","泥土",56,0,45,11,"unknown","needs_collection","",java.util.Map.of()));
  BuildProjects.current=true;BuildProjects.store.check(p.id(),pass);
  shell.state().buildingTab=0;shell.buttons.clear();view.init(shell,0,0,560,300);
  var shortageStart=button(shell,"开始自动建造");check(shortageStart.active&&shortageStart.tip.contains("不足"),"known shortage blocked an otherwise ready start or lost its warning");
  button(shell,"查看缺料").action.run();check(shell.state().buildingTab==2&&shell.state().buildingOnlyMissing&&BuildProjects.refreshes==requests,"known shortage was queried again instead of shown");
  shell.state().buildingOnlyMissing=false;shell.buttons.clear();view.init(shell,0,0,560,340);
  check(BuildProjects.refreshes==requests,"opening cached materials unexpectedly started another world scan");
  var tile=button(shell,"泥土");check(tile.style==HubButton.Variant.DANGER&&tile.tileItem.equals("minecraft:dirt")&&tile.tileCount==11&&tile.tilePrefix.equals("-"),"missing material tile did not show missing count/red background");
  if(BuildProjects.job!=null)BuildProjects.job.done=true;shell.buttons.clear();view.init(shell,0,0,560,340);
  button(shell,"刷新库存").action.run();check(BuildProjects.refreshes==requests+1&&BuildProjects.checks==1,"explicit stock refresh did not query independently of a full scan");
  BuildProjects.job=null;
  BuildProjects.materials=java.util.List.of(
   new BuildMaterialPlan.Material("minecraft:diamond","钻石",5,1,4,0,"sufficient","","",java.util.Map.of()),
   new BuildMaterialPlan.Material("minecraft:dirt","泥土",56,0,45,11,"unknown","needs_collection","",java.util.Map.of()),
   new BuildMaterialPlan.Material("minecraft:bookshelf","书架",48,0,0,48,"planned","","owner-a",java.util.Map.of())
  );
  shell.buttons.clear();view.init(shell,0,0,560,420);layout(shell,560,420);
  var missingTile=button(shell,"泥土");var craftTile=button(shell,"书架");var enoughTile=button(shell,"钻石");
  check(missingTile.y<craftTile.y&&craftTile.y<enoughTile.y&&craftTile.style==HubButton.Variant.WARN&&enoughTile.style==HubButton.Variant.SECONDARY&&enoughTile.tileCount==5,"material groups mixed restock/craftable/enough");
  missingTile.action.run();shell.buttons.clear();shell.modal.init(shell,0,0,320,218);layout(shell,320,218);
  var omit=button(shell,"剔除此项");check(omit.active,"cannot omit a block");omit.action.run();
  check(BuildProjects.store.get(p.id()).materialRules().get("minecraft:dirt").getAsString().equals("minecraft:air"),"omit rule not saved");
  shell.buttons.clear();view.init(shell,0,0,560,420);layout(shell,560,420);
  buttonStartingWith(shell,"材料调整").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,320,218);layout(shell,320,218);
  shell.buttons.stream().filter(b->b.label.endsWith("还原")).findFirst().orElseThrow().action.run();
  check(BuildProjects.store.get(p.id()).materialRules().isEmpty(),"could not restore omitted material");
  shell.buttons.clear();view.init(shell,0,0,560,420);button(shell,"泥土").action.run();
  shell.buttons.clear();shell.modal.init(shell,0,0,320,218);button(shell,"替换材料").action.run();
  shell.buttons.clear();shell.modal.init(shell,0,0,320,218);layout(shell,320,218);
  shell.edits.get("搜索替换材料").accept("minecraft:stone");
  shell.buttons.clear();shell.modal.init(shell,0,0,320,218);
  shell.buttons.stream().filter(b->b.label.endsWith("  ·  minecraft:stone")).findFirst().orElseThrow().action.run();
  shell.buttons.clear();shell.modal.init(shell,0,0,320,218);buttonStartingWith(shell,"换为 ").action.run();
  check(BuildProjects.store.get(p.id()).materialRules().get("minecraft:dirt").getAsString().equals("minecraft:stone"),"replacement not saved");
  BuildProjects.store.materialRules(p.id(),new JsonObject());BuildProjects.store.check(p.id(),pass);
  BuildProjects.materials=java.util.List.of();BuildProjects.reusable=false;
  for(boolean fail:new boolean[]{false,true}){
   BuildProjects.checkFails=fail;var create=new BuildCreateModal();shell.buttons.clear();create.init(shell,0,0,460,320);layout(shell,460,320);
   String old=BuildProjects.selected;button(shell,"创建并检查").action.run();
   check(!BuildProjects.selected.equals(old)&&BuildProjects.starts==1,"single-step creation did not save or auto-started");
   check(shell.modal==null&&(fail?shell.message.contains("未启动"):shell.message.contains("后台检查")),"create transition lost project or hid preparation failure");
   BuildProjects.job=null;
  }
  BuildProjects.checkFails=false;BuildChecklistUiTest.run();BuildProjectionLeaseTest.run();deliveryReviewUi();stateAndDeleteUi();cameraSafety();zonePolicyUi();
  System.out.println("Passed redesigned beginner-friendly building dashboard: five widths, guided workflow, deduplicated conditions, grouped materials, single-step create, and safety locks");
 }
 static void zonePolicyUi()throws Exception{
  var project=BuildProjects.store.create("层区工程",BuildProjects.scope(),"minecraft:overworld","zones",new JsonObject(),"d".repeat(64),"");
  String id=project.id();BuildProjects.selected=id;BuildProjects.job=null;BuildProjects.reusable=true;
  BuildProjects.store.check(id,JsonParser.parseString("{\"materialScope\":\"all\",\"materialZoneCount\":4,\"materials\":{\"minecraft:stone\":64},\"materialsComplete\":true}").getAsJsonObject());
  BuildProjects.materials=java.util.List.of(new BuildMaterialPlan.Material("minecraft:stone","石头",64,0,0,64,"planned","","owner-a",java.util.Map.of()));
  var shell=new HubShellScreen();var view=new BuildView();
  view.init(shell,0,0,417,182);layout(shell,417,182);
  check(shell.switches.getLast().checked&&button(shell,"起始层：自动(minY)").active&&!button(shell,"不限").active,"initial policy controls missing");
  button(shell,"+").action.run();check(BuildProjects.zonePolicy(id).buildZoneLimit()==1,"plus did not save build quota");
  shell.buttons.clear();view.init(shell,0,0,417,182);button(shell,"不限").action.run();check(BuildProjects.zonePolicy(id).buildZoneLimit()==0,"unlimited shortcut did not clear quota");
  shell.buttons.clear();view.init(shell,0,0,417,182);button(shell,"连续建造").action.run();check(!BuildProjects.zonePolicy(id).continuousZones(),"continuous toggle did not persist");
  shell.buttons.clear();view.init(shell,0,0,417,182);layout(shell,417,182);button(shell,"按分块").action.run();
  check(BuildProjects.zonePolicy(id).materialByZones()&&!BuildProjects.reusableCheck(id),"scope switch kept the full project cache");
  for(var size:new int[][]{{417,182},{320,300},{720,300},{832,414}}){
   int width=size[0],height=size[1];shell.state().buildingTab=0;shell.buttons.clear();view.init(shell,0,0,width,height);layout(shell,width,height);
   var canvas=new net.minecraft.client.gui.GuiGraphicsExtractor();view.render(canvas,0,0,0,0,0,width,height);
   check(canvas.texts.stream().anyMatch(text->text.text().equals("建造节奏与备料范围"))&&canvas.texts.stream().anyMatch(text->text.text().equals("施工进度")),"policy or progress was clipped at "+width+"x"+height);
   check(canvas.fills.stream().allMatch(fill->fill.bottom()<=height)&&canvas.texts.stream().allMatch(text->text.y()+9<=height),"overview rendered below footer at "+width+"x"+height);
   button(shell,"材料").action.run();shell.buttons.clear();view.init(shell,0,0,width,height);layout(shell,width,height);
   canvas=new net.minecraft.client.gui.GuiGraphicsExtractor();view.render(canvas,0,0,0,0,0,width,height);
   check(!buttonStartingWith(shell,"一键合成缺料").active&&shell.buttons.stream().noneMatch(control->control.tileItem!=null),"stale tiles or crafting survived a mode switch");
  }
  BuildProjects.job=null;
  int refreshes=BuildProjects.refreshes;button(shell,"−").action.run();check(BuildProjects.zonePolicy(id).materialZoneCount()==3,"materials stepper did not save");
  shell.buttons.clear();view.init(shell,0,0,832,414);button(shell,"刷新库存").action.run();check(BuildProjects.refreshes==refreshes+1,"materials did not request a refresh for the new range");
  BuildProjects.job=null;BuildProjects.store.check(id,JsonParser.parseString("{\"materialScope\":\"zones\",\"materialZoneCount\":3,\"materialScopeZones\":3,\"materialScopeTargets\":64,\"materialStartZone\":\"起始 Y65 第 2/4 区 (-1,0)\",\"materialScopeSummary\":\"接下来 3 个层区 · Y65(3区)\",\"materials\":{\"minecraft:stone\":64},\"materialsComplete\":true}").getAsJsonObject());
  shell.buttons.clear();view.init(shell,0,0,417,182);layout(shell,417,182);
  check(buttonStartingWith(shell,"一键合成缺料").active&&shell.buttons.stream().anyMatch(control->"minecraft:stone".equals(control.tileItem)),"fresh scoped results did not unlock matching tile and craft");
  button(shell,"列表明细").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,394,196);layout(shell,394,196);
  var canvas=new net.minecraft.client.gui.GuiGraphicsExtractor();shell.modal.render(canvas,0,0,0,0,0,394,196);
  check(canvas.texts.stream().anyMatch(text->text.text().contains("范围：起始 Y65 第 2/4 区")),"material modal did not show the first zone of the refreshed range");
  GhastBuilder.running=true;try{shell.buttons.clear();view.init(shell,0,0,417,182);check(!button(shell,"全工程").active&&!button(shell,"−").active,"busy construction left range editable");}finally{GhastBuilder.running=false;}
  GhastBuilder.zone="层 Y65 · 本轮第 2/4 区 (-1,0)";
  try{
   shell.state().buildingTab=0;shell.buttons.clear();view.init(shell,0,0,832,414);layout(shell,832,414);
   canvas=new net.minecraft.client.gui.GuiGraphicsExtractor();view.render(canvas,0,0,0,0,0,832,414);
   check(canvas.texts.stream().anyMatch(text->text.text().contains("本轮第 2/4 区")),"project overview did not show the current zone");
  }finally{GhastBuilder.zone="";}
  button(shell,"按层建").action.run();
  check(BuildProjects.zonePolicy(id).buildByLayers()&&BuildProjects.zonePolicy(id).materialByZones()&&BuildProjects.reusableCheck(id),"build mode changed material scope");
  shell.buttons.clear();view.init(shell,0,0,320,300);layout(shell,320,300);button(shell,"按层").action.run();
  var layers=BuildProjects.zonePolicy(id);
  check(layers.buildByLayers()&&layers.materialByLayers()&&layers.materialZoneCount()==1&&!BuildProjects.reusableCheck(id),"layer scope kept the zone cache or used its count");
  shell.buttons.clear();view.init(shell,0,0,320,300);layout(shell,320,300);button(shell,"+").action.run();
  check(BuildProjects.zonePolicy(id).materialZoneCount()==2,"layer material count was not saved");
  shell.buttons.clear();view.init(shell,0,0,320,300);button(shell,"连续建造").action.run();
  shell.buttons.clear();view.init(shell,0,0,320,300);layout(shell,320,300);button(shell,"+").action.run();
  check(BuildProjects.zonePolicy(id).buildZoneLimit()==1&&BuildProjects.zonePolicy(id).materialZoneCount()==2,"layer limits not independent");
  BuildProjects.store.type(id,BuildProjectData.Type.MAP_ART);shell.state().buildingTab=0;shell.buttons.clear();view.init(shell,0,0,417,182);layout(shell,417,182);
  check(shell.buttons.stream().noneMatch(control->control.label.equals("按分块")),"zone strategy controls shown for map art");
 }
 static void deliveryReviewUi(){
  BuildProjects.pending=JsonParser.parseString("{\"requestId\":\"fixture-original\",\"trackedRequest\":false,\"expected\":{\"minecraft:oak_fence\":63,\"minecraft:stone\":566},\"verifiedDelta\":{\"minecraft:stone\":566}}").getAsJsonObject();
  var project=BuildProjects.selected();BuildProjects.job=null;BuildProjects.store.update(project.id(),"paused","原单待核对",0,629,101,true,"","");
  int starts=BuildProjects.starts;var shell=new HubShellScreen();new BuildView().init(shell,0,0,560,300);
  check(shell.buttons.stream().noneMatch(b->b.label.contains("核对原单")),"manual withdrawal gate is still visible");
  var resumeOriginal=button(shell,"继续自动建造");
  resumeOriginal.action.run();check(shell.modal==null && BuildProjects.starts==starts+1 && BuildProjects.partialConfirmations==0,"primary action did not resume the original receipt directly");
  starts=BuildProjects.starts;
  button(shell,"补货详情").action.run();check(shell.modal instanceof BuildDeliveryModal && BuildProjects.starts==starts,"opening original details restarted the order");
  check(BuildMaterialsModal.craftBlocker(project.id(),"").contains("原取货单"),"read-only material preview allowed crafting before original withdrawal reconciliation");
  try{
   var other=BuildProjects.store.create("另一个建筑",project.scope(),"minecraft:overworld","another",new JsonObject(),"c".repeat(64),"");
   BuildProjects.store.check(other.id(),JsonParser.parseString("{\"materials\":{\"minecraft:stone\":8},\"unknown\":0,\"unknownCost\":0}").getAsJsonObject());BuildProjects.reusable=true;
   var prior=BuildProjects.materials;BuildProjects.materials=java.util.List.of(new BuildMaterialPlan.Material("minecraft:stone","石头",8,0,0,8,"planned","","owner-a",java.util.Map.of()));
   GhastBuilder.running=true;check(BuildMaterialsModal.craftBlocker(other.id(),"").isEmpty(),"another building's material preparation was globally blocked by construction or an unrelated original withdrawal");
   GhastBuilder.running=false;BuildProjects.materials=prior;
  }catch(Exception e){throw new AssertionError(e);}finally{GhastBuilder.running=false;}
  var modal=(BuildDeliveryModal)shell.modal;shell.buttons.clear();
  modal.init(shell,0,0,520,300);layout(shell,520,300);
  modal.render(new net.minecraft.client.gui.GuiGraphicsExtractor(),0,0,0,0,0,520,300);
  check(BuildProjects.starts==starts&&BuildProjects.partialConfirmations==0,"opening old-order review changed or restarted the order");
  button(shell,"确认原任务已结束并核对").action.run();check(BuildProjects.starts==starts+1&&BuildProjects.partialConfirmations==1,"explicit partial-review confirmation did not resume reconciliation");
  BuildProjects.pending.addProperty("trackedRequest",true);shell.buttons.clear();modal.init(shell,0,0,520,300);
  check(shell.buttons.stream().noneMatch(b->b.label.startsWith("确认原任务")),"tracked delivery exposed manual receipt bypass");
  check(shell.buttons.stream().noneMatch(b->b.label.contains("查询原单")),"details still exposed a manual restart button");
  BuildProjects.pending=null;int after=BuildProjects.starts;resumeOriginal.action.run();check(BuildProjects.starts==after,"a stale primary button opened a new run");
 }
 static void cameraSafety(){var mc=net.minecraft.client.Minecraft.getInstance();var player=mc.player;check(!dev.cloudflight.compat.AutomationCameraGuard.detached(),"body camera blocked automation");var foreign=new Object();mc.camera=foreign;check(dev.cloudflight.compat.AutomationCameraGuard.detached(),"foreign camera not detected");try{dev.cloudflight.compat.AutomationCameraGuard.requireBody();throw new AssertionError("foreign camera permitted automation");}catch(IllegalStateException expected){}check(mc.camera==foreign,"guard modified another mod's camera");mc.player=null;check(!dev.cloudflight.compat.AutomationCameraGuard.detached(),"disconnected camera treated as active");mc.player=player;mc.camera=player;}
 static void stateAndDeleteUi()throws Exception{
  String id=BuildProjects.selected;var shell=new HubShellScreen();var view=new BuildView();
  for(String phase:new String[]{"ready","scan","paused","complete","shelved"}){
   BuildProjects.store.update(id,phase,"fixture",10,20,64,false,"","");BuildProjects.loaded=false;shell.buttons.clear();view.init(shell,0,0,560,300);layout(shell,560,300);
   button(shell,"更多 ▾").action.run();check(shell.modal!=null,"project menu did not open");
   shell.buttons.clear();shell.modal.init(shell,0,0,360,232);layout(shell,360,232);
   check(button(shell,"删除建筑工程").active,"delete hidden by phase "+phase);
   check(!BuildProjects.loaded,"browsing a project loaded its projection");
   shell.closeModal();
  }
  BuildProjects.store.update(id,"ready","fixture",0,0,0,false,"","");shell.buttons.clear();view.init(shell,0,0,560,300);
  button(shell,"载入投影").action.run();check(BuildProjects.loaded,"manual projection load missing");
  button(shell,"更多 ▾").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,360,232);
  button(shell,"设置起始层").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,320,124);
  shell.edits.get("起始层 Y").accept("66");button(shell,"保存").action.run();check(BuildProjects.store.startLayer(id)==66,"cannot set start layer from project menu");
  shell.buttons.clear();shell.modal.init(shell,0,0,360,232);button(shell,"起始层：Y66").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,320,124);
  shell.edits.get("起始层 Y").accept("");button(shell,"保存").action.run();check(BuildProjects.store.startLayer(id)==null,"cannot clear start layer from project menu");
  shell.buttons.clear();shell.modal.init(shell,0,0,360,232);
  button(shell,"搁置此建筑").action.run();check(BuildProjects.store.get(id).buildingState()==BuildProjectData.BuildingState.SHELVED&&!BuildProjects.loaded,"shelving lost state or kept projection forced");
  BuildProjects.store.update(id,"paused","等待原单",0,0,0,true,"","");shell.buttons.clear();view.init(shell,0,0,560,300);
  button(shell,"更多 ▾").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,360,232);
  var locked=button(shell,"删除建筑工程");check(!locked.active&&locked.tip.contains("原取货单"),"pending deletion hid button or reason");
  BuildProjects.store.update(id,"paused","已暂停",0,0,0,false,"","");shell.buttons.clear();view.init(shell,0,0,560,300);
  button(shell,"更多 ▾").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,360,232);
  button(shell,"删除建筑工程").action.run();check(BuildProjects.store.get(id)!=null&&shell.modal!=null,"delete skipped confirmation");
  shell.buttons.clear();shell.modal.init(shell,0,0,380,160);button(shell,"取消").action.run();check(BuildProjects.store.get(id)!=null&&BuildProjects.deletes==0,"cancel removed project");
  shell.buttons.clear();view.init(shell,0,0,560,300);button(shell,"更多 ▾").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,360,232);
  button(shell,"删除建筑工程").action.run();shell.buttons.clear();shell.modal.init(shell,0,0,380,160);
  button(shell,"删除工程").action.run();check(BuildProjects.store.get(id)==null&&BuildProjects.deletes==1,"confirmed dashboard deletion failed");
 }
}
