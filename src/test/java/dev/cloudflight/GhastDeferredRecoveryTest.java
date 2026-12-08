package dev.cloudflight;
import dev.cloudflight.building.*;
import java.nio.file.*;
import com.google.gson.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.*;

public final class GhastDeferredRecoveryTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var lower=new BlockPos(-8,10,-4);var upper=lower.above();var book=new GhastDeferredWork();
        book.defer(lower,"button","missing support",false);book.completed(10);
        check(book.beginRetry().isEmpty(),"retried before Y+1 completed");book.completed(11);
        check(book.beginRetry().contains(lower),"upper layer did not release lower cache");book.retryHeight(13.3);
        book=GhastDeferredWork.read(book.snapshot());check(book.retrying()&&book.beginRetry().contains(lower)&&book.retryHeight()==13.3,"disconnect lost the existing retry round");
        book.defer(lower,"button","no horizontal route",true);book.defer(upper,"lantern","needs next layer",false);book.completed(12);
        check(book.beginRetry().equals(java.util.Set.of(upper)),"archived failure was scheduled again");book.resolved(upper);book.finishRetry();
        var saved=GhastDeferredWork.read(book.snapshot());check(saved.failures()==1&&saved.beginRetry().isEmpty(),"restart resurrected a failed position");
        saved.defer(new BlockPos(2,20,2),"torch","top",false);saved.finishTop();check(saved.failures()==2,"top cache was lost");
        var wait=new BuildResumeWait();wait.begin(1000);check(!wait.poll(10999)&&wait.poll(11000)&&!wait.poll(11001),"world wait or polling backoff broken");
        check(!wait.expired(300999)&&wait.expired(301000),"bot wait is not bounded to five minutes");wait.cancel();check(!wait.poll(500000),"manual stop restarted waiting");
        wait.begin(600000);wait.finish();check(!wait.poll(700000),"one join restarted an already completed resume");
        var wall=new AABB(3,0,-2,5,30,2);var from=new Vec3(0,12,0);var target=new Vec3(8,2,0);
        java.util.function.BiPredicate<Vec3,Vec3> clear=(a,b)->!new AABB(a,b).inflate(.3).intersects(wall);
        var search=new GhastHorizontalRoute.Search(from,target,new AABB(-3,0,-6,12,30,6),1);
        for(int i=0;i<101&&!search.done();i++)search.tick(clear,p->Math.hypot(p.x-target.x,p.z-target.z)<1);
        check(search.done()&&!search.result().isEmpty(),"2D search could not route around a wall");var prev=from;
        for(var point:search.result()){check(point.y==12&&clear.test(prev,point),"horizontal route changed height or clipped a corner");prev=point;}
        var blocked=new GhastHorizontalRoute.Search(from,target,new AABB(-2,0,-1,12,30,1),1);
        for(int i=0;i<101&&!blocked.done();i++)blocked.tick(clear,p->p.x>7);
        check(blocked.done()&&blocked.result().isEmpty(),"impossible fixed-height route was not bounded");
        Path file=Files.createTempDirectory("resume-config-").resolve("projects.json");var data=new BuildProjectData(file);
        var project=data.create("test","a".repeat(24)+"/00000000-0000-0000-0000-000000000001","minecraft:overworld","fp",new JsonObject(),"b".repeat(64),"");
        var config=new JsonObject();config.addProperty("enabled",true);config.addProperty("armed",true);data.continuation(project.id(),config);
        data=new BuildProjectData(file);check(data.continuation(project.id()).get("armed").getAsBoolean(),"client restart lost resume intent");data.delete(project.id());
        check(new BuildProjectData(file).warning().isEmpty(),"deleting a project retained invalid continuation data");
        System.out.println("Passed upper-layer one-shot retry, durable failure exclusion, fixed-height 2D routes, world/Bot wait, cancellation and project restart/deletion");
    }
}
