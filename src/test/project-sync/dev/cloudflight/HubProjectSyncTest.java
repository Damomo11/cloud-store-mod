package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

public final class HubProjectSyncTest {
    private static final String SERVER="a".repeat(24),A=SERVER+"/11111111-1111-4111-8111-111111111111",B=SERVER+"/22222222-2222-4222-8222-222222222222";
    private static Path root;
    private static FlightClient app;
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static JsonObject json(String value){return JsonParser.parseString(value).getAsJsonObject();}
    private static String owner(String qq)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("tsl-shared-buildings-v1/"+qq).getBytes(StandardCharsets.UTF_8)));}
    private static void setup()throws Exception{
        root=Files.createTempDirectory("project-sync");app=new FlightClient();BuildProjects.store=new BuildProjectData(root.resolve("projects.json"));activate(A);
        HubCloudApi.rows.clear();HubCloudApi.posts=0;HubCloudApi.owner=owner(app.construction.qq);HubCloudApi.entered=HubCloudApi.release=null;
    }
    private static void activate(String scope){BuildProjects.currentScope=scope;BuildProjects.runningId="";GhastBuilder.running=false;GhastBuilder.message="";HubCloudApi.writer=scope.substring(scope.lastIndexOf('/')+1);}
    private static BuildProjectData.Project project(int x)throws Exception{
        var placement=json("{\"name\":\"Palace\",\"schematic\":\"/fixture/palace.litematic\",\"origin\":[0,64,0],\"rotation\":\"NONE\",\"mirror\":\"NONE\",\"placements\":[]}");
        var p=BuildProjects.store.create("Palace "+x,BuildProjects.scope(),"minecraft:overworld","/fixture/palace.litematic|"+x,placement,"b".repeat(64),"");progress(p.id(),80,false);return BuildProjects.store.get(p.id());
    }
    private static void progress(String id,long remaining,boolean unresolved){
        var p=BuildProjects.store.get(id);BuildProjects.store.update(id,GhastBuilder.active()?"building":"paused","fixture",100-remaining,remaining,64,unresolved,"","");p=BuildProjects.store.get(id);
        var cache=json("{\"scanComplete\":true,\"unknown\":0,\"unknownCost\":0,\"materials\":{},\"totalTargets\":100}");var materials=new JsonObject();if(remaining>0)materials.addProperty("minecraft:stone",remaining);cache.add("materials",materials);
        cache.addProperty("scope",BuildProjects.scope());cache.addProperty("sourceSha256",p.sourceSha256());cache.addProperty("remaining",remaining);cache.addProperty("sceneKey",BuildCheckCache.sceneKey(p));cache.addProperty("scanAt",Instant.now().toString());BuildProjects.store.check(id,cache);
    }
    private static void await(HubProjectSync sync)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        while(sync.busy()&&System.nanoTime()<end){net.minecraft.client.Minecraft.getInstance().drain();Thread.sleep(5);}
        net.minecraft.client.Minecraft.getInstance().drain();check(!sync.busy(),"async synchronizer did not finish: "+sync.status());
    }
    private static void refresh(HubProjectSync sync)throws Exception{sync.refresh();sync.tick();await(sync);}
    private static void start(HubProjectSync sync,String id)throws Exception{
        check(sync.start(id,()->{BuildProjects.runningId=id;GhastBuilder.running=true;}),"bound building skipped its lease");sync.tick();await(sync);
    }
    private static JsonObject row(BuildProjectData.Project p){String id=HubCloudApi.text(BuildProjects.store.shared(p.id()),"id",p.id());return HubCloudApi.rows.get(id);}
    private static void handoffAndIndependentBuildings()throws Exception{
        setup();var original=project(10);var syncA=new HubProjectSync(app,root);start(syncA,original.id());
        check(GhastBuilder.active()&&HubCloudApi.posts==1&&HubCloudApi.flag(row(original),"active"),"first tick failed to acquire before starting");
        activate(B);var syncB=new HubProjectSync(app,root);refresh(syncB);
        var alias=BuildProjects.list().getFirst();check(!alias.id().equals(original.id())&&alias.remaining()==80,"account handoff did not import a local alias/cache");
        var other=project(100);start(syncB,other.id());check(GhastBuilder.active()&&HubCloudApi.flag(row(other),"active"),"another leased building blocked independent construction");
        syncB.start(alias.id(),()->{throw new AssertionError("foreign active building was acquired");});syncB.tick();await(syncB);
        check(GhastBuilder.active()&&BuildProjects.runningId.equals(other.id()),"conflict on a different building paused the active one");
        GhastBuilder.running=false;refresh(syncB);row(original).addProperty("active",false);
        var remote=row(original);remote.addProperty("revision",HubCloudApi.number(remote,"revision",0)+1);remote.getAsJsonObject("project").getAsJsonObject("cache").addProperty("remaining",50);remote.getAsJsonObject("project").getAsJsonObject("cache").add("materials",json("{\"minecraft:stone\":50}"));
        start(syncB,alias.id());check(GhastBuilder.active()&&BuildProjects.store.get(alias.id()).remaining()==50,"lease acquisition used stale local progress");
    }
    private static void delayedAcknowledgementAndLoginChange()throws Exception{
        setup();var p=project(10);var sync=new HubProjectSync(app,root);start(sync,p.id());progress(p.id(),70,false);
        HubCloudApi.entered=new CountDownLatch(1);var release=new CountDownLatch(1);HubCloudApi.release=release;
        sync.refresh();sync.tick();check(HubCloudApi.entered.await(3,TimeUnit.SECONDS),"delayed request did not begin");progress(p.id(),60,false);release.countDown();await(sync);
        check(BuildProjects.store.get(p.id()).remaining()==60,"late upload acknowledgement overwrote new local progress");refresh(sync);
        check(HubCloudApi.number(row(p).getAsJsonObject("project").getAsJsonObject("cache"),"remaining",0)==60,"post-ack dirty progress was not uploaded");
        progress(p.id(),60,true);app.construction.qq="";sync.tick();check(!GhastBuilder.active()&&BuildProjects.store.get(p.id()).unresolvedOrder(),"QQ unbind failed to pause or discarded the original order");
        try{sync.start(p.id(),()->{});throw new AssertionError("linked building started without verified binding");}catch(IllegalStateException expected){}
        app.construction.qq="987654321";try{sync.start(p.id(),()->{});throw new AssertionError("linked building crossed QQ namespaces");}catch(IllegalStateException expected){}
    }
    @SuppressWarnings("unchecked") private static void expiredLeaseAndOriginalOrder()throws Exception{
        setup();var p=project(10);var sync=new HubProjectSync(app,root);start(sync,p.id());progress(p.id(),70,true);
        var field=HubProjectSync.class.getDeclaredField("leases");field.setAccessible(true);((Map<String,Long>)field.get(sync)).put(p.id(),0L);sync.tick();await(sync);
        check(!GhastBuilder.active()&&BuildProjects.store.get(p.id()).unresolvedOrder(),"expired lease left printing active or discarded the original order");
        var remote=row(p);remote.addProperty("writer",B.substring(B.lastIndexOf('/')+1));remote.addProperty("revision",HubCloudApi.number(remote,"revision",0)+1);remote.addProperty("active",false);
        var cache=remote.getAsJsonObject("project").getAsJsonObject("cache");cache.addProperty("remaining",50);cache.add("materials",json("{\"minecraft:stone\":50}"));refresh(sync);
        check(BuildProjects.store.get(p.id()).remaining()==70&&HubCloudApi.flag(BuildProjects.store.shared(p.id()),"pendingLocal"),"remote update destroyed the unsettled local order context");
        progress(p.id(),70,false);BuildProjects.runningId=p.id();GhastBuilder.running=true;refresh(sync);
        check(!GhastBuilder.active()&&BuildProjects.store.get(p.id()).remaining()==50&&!HubCloudApi.flag(BuildProjects.store.shared(p.id()),"pendingLocal"),"settled original order did not release remote progress for import");
    }
    private static void pendingDeletionIsDurable()throws Exception{
        setup();var p=project(10);var sync=new HubProjectSync(app,root);refresh(sync);var remote=row(p);remote.addProperty("active",true);remote.addProperty("writer",B.substring(B.lastIndexOf('/')+1));
        sync.delete(p);BuildProjects.store.delete(p.id());refresh(sync);check(BuildProjects.list().isEmpty(),"pending deletion reimported the leased remote building");
        remote.addProperty("active",false);var restarted=new HubProjectSync(app,root);refresh(restarted);
        check(HubCloudApi.flag(HubCloudApi.rows.get(p.id()),"deleted"),"restart lost the persistent cloud deletion queue");refresh(restarted);check(BuildProjects.list().isEmpty(),"deleted cloud building was resurrected");
    }
    private static void cancellationDuringRequest()throws Exception{
        setup();var p=project(10);var sync=new HubProjectSync(app,root);HubCloudApi.entered=new CountDownLatch(1);var release=new CountDownLatch(1);HubCloudApi.release=release;
        sync.start(p.id(),()->{throw new AssertionError("cancelled start executed after its delayed lease response");});sync.tick();check(HubCloudApi.entered.await(3,TimeUnit.SECONDS),"start request did not reach the isolated transport");
        check(sync.cancelStart().equals(p.id()),"pending start could not be cancelled");release.countDown();await(sync);refresh(sync);
        check(!GhastBuilder.active()&&!HubCloudApi.flag(row(p),"active"),"cancelled delayed start retained an active lease");
    }
    private static void unboundRefresh()throws Exception{
        setup();var sync=new HubProjectSync(app,root);app.warehouse.logged=false;sync.refresh();sync.tick();
        check(sync.status().contains("登录")&&!sync.busy(),"manual sync pretended to be running without a warehouse login");
        app.warehouse.logged=true;app.construction.qq="";sync.refresh();sync.tick();
        check(sync.status().contains("QQ 绑定")&&!sync.busy()&&HubCloudApi.posts==0,"manual sync did not explain the missing QQ binding or sent a request anyway");
    }
    private static void deletedBuildingRetainsOriginalOrder()throws Exception{
        setup();var p=project(10);var sync=new HubProjectSync(app,root);refresh(sync);progress(p.id(),80,true);
        var deleted=row(p);deleted.addProperty("deleted",true);deleted.addProperty("writer",B.substring(B.lastIndexOf('/')+1));deleted.addProperty("revision",HubCloudApi.number(deleted,"revision",0)+1);refresh(sync);
        check(BuildProjects.store.get(p.id()).unresolvedOrder()&&HubCloudApi.flag(BuildProjects.store.shared(p.id()),"pendingLocal"),"remote deletion discarded an unresolved original order");
        check(!sync.start(p.id(),()->{throw new AssertionError("deleted project acquired a new construction lease");}),"original-order-only recovery was blocked by a deleted shared row");
        BuildProjects.runningId=p.id();GhastBuilder.running=true;int posts=HubCloudApi.posts;refresh(sync);
        check(GhastBuilder.active()&&HubCloudApi.posts==posts,"deleted project recovery was repeatedly paused or recreated a cloud building");
        progress(p.id(),80,false);refresh(sync);check(!GhastBuilder.active()&&BuildProjects.store.get(p.id())==null,"settled deleted building was not stopped and archived");
    }
    public static void main(String[] args)throws Exception{
        var serverRow=JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject();
        var serverLink=BuildSharedProjects.link(serverRow,owner("123456789"),"");long until=HubCloudApi.number(serverLink,"leaseUntil",0)*1000;
        check(until>System.currentTimeMillis()&&until-Instant.parse(serverRow.get("updatedAt").getAsString()).toEpochMilli()>59000,"real Python server lease became expired when parsed by the exact integer client contract");
        handoffAndIndependentBuildings();delayedAcknowledgementAndLoginChange();expiredLeaseAndOriginalOrder();pendingDeletionIsDurable();cancellationDuringRequest();unboundRefresh();deletedBuildingRetainsOriginalOrder();
        System.out.println("PROJECT_SYNC_OK asynchronous lease-before-start, independent buildings, account handoff, late acknowledgements, QQ isolation, lease expiry, original orders and durable deletions");
    }
}
