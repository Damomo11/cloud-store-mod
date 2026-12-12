package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import net.minecraft.client.Minecraft;
import java.util.*;

/** Readiness orchestration; actual construction and order recovery stay in the existing controller. */
public final class BuildAutoResume {
    private static Object connection;
    private static String projectId="",status="";
    private static final BuildResumeWait wait=new BuildResumeWait();
    private static boolean requested;
    private static int generation,localRetries;
    private static String retryProject="";
    private static String cancelledProject="";
    private static long retryProgress=-1;
    private BuildAutoResume(){}
    public static boolean enabled(String id){var p=BuildProjects.data().get(id);return p!=null&&BuildProjects.data().autoResume(p.scope());}
    public static String status(){return status;}
    public static boolean waiting(){return !projectId.isEmpty()&&wait.active()&&!GhastBuilder.active();}
    public static boolean noticeSuppressed(String id){return id.equals(cancelledProject)||id.equals(projectId)&&waiting();}
    public static boolean cancelWaiting(){
        if(!waiting())return false;
        cancelledProject=projectId;
        try{disarm(projectId);}catch(Exception e){GhastBuilder.report("保存续建取消失败 · "+FlightClient.message(e));}
        generation++;requested=false;wait.cancel();status="自动续建等待已取消";return true;
    }
    public static void configure(String scope,boolean enabled)throws Exception{
        BuildProjects.data().autoResume(scope,enabled);
        if(!enabled&&waiting())cancelledProject=projectId;
        if(!enabled){for(var p:BuildProjects.data().list(scope))disarm(p.id());}
        else if(GhastBuilder.active())started();
    }
    public static void toggle(String id)throws Exception{
        var project=Objects.requireNonNull(BuildProjects.data().get(id),"建筑不存在");
        configure(project.scope(),!enabled(id));
    }
    public static void started(){
        var p=BuildProjects.running();if(p==null)return;
        if(cancelledProject.equals(p.id()))cancelledProject="";
        if(!enabled(p.id()))return;
        try{var value=BuildProjects.data().continuation(p.id());value.addProperty("armed",true);value.addProperty("owner",FlightClient.instance().warehouse().owner());BuildProjects.data().continuation(p.id(),value);}
        catch(Exception e){throw new IllegalStateException("无法保存自动续建意图",e);}
    }
    static void transientPause(String reason,long confirmed){
        var p=BuildProjects.running();
        if(p==null||!enabled(p.id())){paused(reason);return;}
        if(!p.id().equals(retryProject)||confirmed!=retryProgress){localRetries=0;retryProject=p.id();retryProgress=confirmed;}
        if(++localRetries>2){paused(reason);return;}
        generation++;requested=false;projectId=p.id();wait.begin(System.currentTimeMillis());status="等待现场恢复 · "+reason;
    }
    public static void paused(String reason){
        if(reason.equals("客户端连接变化")||reason.equals("客户端退出"))return;
        finished();wait.cancel();status="";
    }
    public static void disarm(String id)throws Exception {
        var value=BuildProjects.data().continuation(id);value.addProperty("armed",false);BuildProjects.data().continuation(id,value);
        if(id.equals(projectId)){wait.cancel();status="";}
    }
    public static void finished(){
        var p=BuildProjects.running();if(p==null)return;
        try{var value=BuildProjects.data().continuation(p.id());if(value.size()>0){value.addProperty("armed",false);BuildProjects.data().continuation(p.id(),value);}}
        catch(Exception e){throw new IllegalStateException("无法保存续建停止状态",e);}
    }
    public static void tick(Minecraft mc){
        if(!BuildProjects.supported())return;
        var current=mc.getConnection();
        if(current!=connection){connection=current;generation++;requested=false;projectId="";wait.cancel();status="";}
        long now=System.currentTimeMillis();
        if(waiting()&&wait.expired(now)){
            generation++;requested=false;wait.finish();status="自动续建等待超时，工程与原单已保留";GhastBuilder.report(status);return;
        }
        if(current==null||mc.player==null||mc.level==null)return;
        try{
            if(projectId.isEmpty()){
                var candidates=BuildProjects.list().stream().filter(p->enabled(p.id())&&HubCloudApi.flag(BuildProjects.data().continuation(p.id()),"armed")
                    && p.dimension().equals(FlightClient.instance().dimension())&&!p.phase().equals("complete")).toList();
                if(candidates.size()!=1)return;projectId=candidates.getFirst().id();BuildProjects.select(projectId);wait.begin(System.currentTimeMillis());status="重连续建 · 等待世界与实体加载";GhastBuilder.report(status+" · Esc取消，最长等待5分钟");
            }
            if(GhastBuilder.active()||!wait.active()||requested)return;
            if(!wait.poll(now))return;
            var p=BuildProjects.data().get(projectId);var cloud=FlightClient.instance().warehouse();
            if(p==null||!enabled(projectId)){wait.cancel();return;}
            if(!cloud.loggedIn()){status="重连续建 · 等待云仓登录与 Bot 上线";cloud.retryBuildingLogin();return;}
            String owner=HubCloudApi.text(BuildProjects.data().continuation(projectId),"owner","");
            if(!owner.equals(cloud.owner())||!owner.equals(cloud.defaultOwner())){wait.finish();status="自动续建暂停：默认仓库与原工程不同";GhastBuilder.report(status);return;}
            if(cloud.busy())return;
            requested=true;int token=++generation;String id=projectId;
            cloud.buildingRequest("/api/bots/ready",null,result->{
                if(token!=generation || mc.getConnection()!=connection)return;
                requested=false;
                if(mc.player==null || mc.level==null)return;
                if(!wait.active() || !enabled(id) || !HubCloudApi.flag(BuildProjects.data().continuation(id),"armed"))return;
                if(wait.expired(System.currentTimeMillis())){wait.finish();status="自动续建等待超时，原单已保留";GhastBuilder.report(status);return;}
                if(GhastBuilder.active()){wait.finish();return;}
                if(!HubCloudApi.flag(result,"ready")){status="重连续建 · "+HubCloudApi.text(result,"reason","等待机器人就绪");return;}
                try{
                    var gear=GhastEquipment.read(mc.player);
                    if(!p.mount().equals(String.valueOf(gear.mount()))||!gear.harness()||!gear.chest()){status="重连续建 · 等待绑定乐魂和装备就绪";return;}
                    if(!gear.driver()&&gear.onBack()&&!p.unresolvedOrder()){
                        var mount=mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.happyghast.HappyGhast.class,mc.player.getBoundingBox().inflate(3),g->g.getUUID().toString().equals(p.mount())).stream().findFirst();
                        if(mount.isPresent())new GhastFlight().mount(mount.get());status="重连续建 · 正在回到绑定乐魂驾驶位";return;
                    }
                    if(!gear.driver()&&!p.unresolvedOrder()){status="重连续建 · 等待原乐魂驾驶位";return;}
                    if(!cloud.craftPending().isEmpty()||BuildProjects.materialPending(id)){
                        status="重连续建 · 核对原合成任务";
                        if(!BuildProjects.materialBusy())BuildProjects.verifyMaterial(id);return;
                    }
                    if(!BuildProjects.blockers().isEmpty()){
                        BuildProjects.select(id);
                        var blockers=BuildProjects.blockers();
                        if(!blockers.isEmpty()){status="重连续建 · "+blockers.getFirst();return;}
                    }
                    BuildProjects.resume(id);wait.finish();status=GhastBuilder.active()?"已自动恢复施工":"自动续建请求已提交，等待施工确认 · Esc取消";
                }catch(Exception error){wait.finish();status="自动续建暂停 · "+FlightClient.message(error);GhastBuilder.report(status);}
            },reason->{if(token==generation){requested=false;status="重连续建 · 等待云仓恢复 · "+reason;}});
        }catch(Exception error){requested=false;wait.finish();status="自动续建暂停 · "+FlightClient.message(error);GhastBuilder.report(status);}
    }
}
