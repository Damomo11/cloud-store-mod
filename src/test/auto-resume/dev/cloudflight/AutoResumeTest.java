package dev.cloudflight;
import dev.cloudflight.building.*;import com.google.gson.*;import java.nio.file.*;
public final class AutoResumeTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static void poll(net.minecraft.client.Minecraft mc)throws Exception{
        var field=BuildAutoResume.class.getDeclaredField("wait");field.setAccessible(true);var wait=field.get(null);
        var next=BuildResumeWait.class.getDeclaredField("next");next.setAccessible(true);next.setLong(wait,0);BuildAutoResume.tick(mc);
    }
    static void arm()throws Exception{var value=new JsonObject();value.addProperty("enabled",true);value.addProperty("armed",true);value.addProperty("owner","owner-a");BuildProjects.store.continuation(BuildProjects.id,value);}
    public static void main(String[] args)throws Exception{
        BuildProjects.store=new BuildProjectData(Files.createTempDirectory("auto-resume-").resolve("state.json"));
        var p=BuildProjects.store.create("project","a".repeat(24)+"/00000000-0000-0000-0000-000000000001","minecraft:overworld","fp",new JsonObject(),"b".repeat(64),"00000000-0000-0000-0000-000000000002");BuildProjects.id=p.id();arm();
        var mc=new net.minecraft.client.Minecraft();var cloud=FlightClient.instance().cloud;
        BuildAutoResume.tick(mc);check(BuildProjects.resumes==0&&cloud.requests==0,"join skipped world loading wait");
        check(BuildAutoResume.noticeSuppressed(p.id()),"normal automatic recovery would send an immediate failure alert");
        cloud.login=false;poll(mc);check(cloud.loginAttempts==1&&cloud.requests==0,"did not wait for cloud login");
        cloud.login=true;poll(mc);check(BuildProjects.resumes==0,"offline bot resumed construction");
        cloud.ready=true;cloud.defer=true;poll(mc);var stale=cloud.callback;
        mc.connection=new Object();BuildAutoResume.tick(mc);var ready=new JsonObject();ready.addProperty("ready",true);stale.accept(ready);
        check(BuildProjects.resumes==0,"old connection readiness callback resumed a new session");
        cloud.defer=false;BuildProjects.pending=true;poll(mc);check(BuildProjects.verifies==1&&BuildProjects.resumes==0,"resumed before reconciling original material operation");
        poll(mc);check(BuildProjects.resumes==1,"ready connection did not resume the exact project");
        GhastBuilder.active=false;for(int i=0;i<10;i++)poll(mc);check(BuildProjects.resumes==1,"one connection resumed repeatedly");
        mc.connection=new Object();BuildAutoResume.tick(mc);check(BuildAutoResume.cancelWaiting(),"Esc could not cancel waiting");poll(mc);
        check(BuildAutoResume.noticeSuppressed(p.id()),"canceling automatic recovery would generate an exception notification");
        check(BuildProjects.resumes==1&&!HubCloudApi.flag(BuildProjects.store.continuation(p.id()),"armed"),"cancelled resume was replayed");
        arm();cloud.defer=true;mc.connection=new Object();BuildAutoResume.tick(mc);poll(mc);var cancelled=cloud.callback;
        check(BuildAutoResume.cancelWaiting(),"could not cancel in-flight readiness");cancelled.accept(ready);
        check(BuildProjects.resumes==1,"late ready callback ignored Esc cancellation");cloud.defer=false;
        arm();mc.connection=new Object();BuildAutoResume.tick(mc);cloud.owner="other-owner";poll(mc);
        check(BuildProjects.resumes==1,"another warehouse took over the original project");
        cloud.owner="owner-a";arm();BuildAutoResume.paused("玩家按 Esc 退出自动搭建");mc.connection=new Object();BuildAutoResume.tick(mc);poll(mc);
        check(BuildProjects.resumes==1,"manual pause resumed on rejoin");
        var another=BuildProjects.store.create("第二座",p.scope(),"minecraft:overworld","fp2",new JsonObject(),"c".repeat(64),"");
        BuildAutoResume.configure(p.scope(),true);
        check(BuildAutoResume.enabled(p.id())&&BuildAutoResume.enabled(another.id()),"global setting did not cover multiple buildings");
        BuildAutoResume.configure(p.scope(),false);
        check(!BuildAutoResume.enabled(p.id())&&!BuildAutoResume.enabled(another.id()),"global disable left another building armed");
        BuildAutoResume.started();
        check(!BuildAutoResume.noticeSuppressed(p.id()),"new manual run kept suppressing real failures after an earlier canceled recovery");
        System.out.println("Passed actual auto-resume orchestration: join delay, login, offline/ready Bot, stale callbacks, original-order verification, single start, Esc and warehouse identity");
    }
}
