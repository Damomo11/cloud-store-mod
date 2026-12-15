package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;

/** QQ is verified by the server. A lease belongs to one building, never to all accounts on a QQ. */
public final class HubProjectSync {
    private record Local(BuildProjectData.Project project,JsonObject snapshot,JsonObject link,boolean active){}
    private record Ack(Local local,JsonObject row,String stamp,long syncStarted){}
    private record Start(String id,String scope,Runnable ready){}
    private record Failure(String id,String message,boolean conflict){}
    private final FlightClient app;
    private final Path root,deletionFile;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"tsl-project-sync");t.setDaemon(true);return t;});
    private final AtomicBoolean busy=new AtomicBoolean();
    private final Map<String,Long> leases=new HashMap<>();
    private JsonObject deletions=new JsonObject();
    private String scope="",owner="",warning="";
    private volatile String status="绑定同一个 QQ 后，建筑和材料缓存会自动同步";
    private long next;
    private int generation;
    private Start start;
    public HubProjectSync(FlightClient app,Path root){
        this.app=app;this.root=root;deletionFile=root.resolve("build-cloud/project-deletions.json");
        try{if(Files.exists(deletionFile)){if(Files.size(deletionFile)>4_000_000)throw new java.io.IOException("删除同步队列过大");deletions=JsonParser.parseString(Files.readString(deletionFile)).getAsJsonObject();}}
        catch(Exception e){warning="建筑同步索引无法读取，原文件保留 · "+FlightClient.message(e);status=warning;}
    }
    public String status(){return status;}
    public boolean busy(){return busy.get();}
    public boolean starting(String id){return start!=null&&start.id().equals(id);}
    public String cancelStart(){if(start==null)return "";String id=start.id();start=null;next=0;status="已取消开工，建筑与材料缓存保留";return id;}
    private String qqOwner(){
        String qq=HubCloudApi.text(app.construction().preferences(),"qq","");if(!qq.matches("[1-9][0-9]{4,11}"))return "";
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("tsl-shared-buildings-v1/"+qq).getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    public void refresh(){
        next=0;
        if(!warning.isEmpty()){status=warning;return;}
        if(app.warehouse().recordsSession()==null){status="请先登录当前账号的云仓，建筑仍保留在本地";return;}
        if(qqOwner().isEmpty()){status="请先在设置中完成 QQ 绑定，建筑仍保留在本地";return;}
        status="正在同步 QQ 建筑与材料缓存";
    }
    public boolean start(String id,Runnable ready){
        String account=qqOwner();var link=BuildProjects.data().shared(id);
        if(account.isEmpty()){if(!link.isEmpty())throw new IllegalStateException("此建筑已启用 QQ 同步，请恢复原 QQ 绑定和云仓登录后继续");return false;}
        if(!link.isEmpty()&&!account.equals(HubCloudApi.text(link,"owner","")))throw new IllegalStateException("此建筑属于另一个 QQ 同步空间，请切回原 QQ 绑定后继续");
        if(!warning.isEmpty())throw new IllegalStateException(warning);
        String current=BuildProjects.scope();if(!current.equals(scope)||!account.equals(owner)){scope=current;owner=account;generation++;leases.clear();start=null;}
        if(HubCloudApi.flag(link,"deleted")){
            var p=BuildProjects.data().get(id);if(p!=null&&p.unresolvedOrder()){leases.remove(id);status="共享建筑已删除，仅恢复核对本账号原取货单";return false;}
            throw new IllegalStateException("此建筑已从 QQ 清单删除，历史记录保留");
        }
        if(start!=null)throw new IllegalStateException("正在确认另一建筑的施工账号，请稍候");
        start=new Start(id,BuildProjects.scope(),ready);next=0;status="正在同步建筑并确认施工账号";GhastBuilder.report(status+" · Esc 取消");return true;
    }
    public void delete(BuildProjectData.Project p){
        var link=BuildProjects.data().shared(p.id());String account=HubCloudApi.text(link,"owner",qqOwner());if(account.isEmpty())return;
        if(!warning.isEmpty())throw new IllegalStateException(warning);
        var snapshot=BuildSharedProjects.snapshot(p,BuildProjects.data().check(p.id()),link,BuildProjects.data().materials(p.id()));
        var body=BuildSharedProjects.body(p,snapshot,link,false);body.addProperty("deleted",true);
        var row=new JsonObject();row.addProperty("owner",account);row.addProperty("server",p.scope().split("/")[0]);row.add("body",body);
        String key=account+"/"+snapshot.get("id").getAsString();var before=deletions.deepCopy();deletions.add(key,row);
        try{saveDeletions();}catch(Exception e){deletions=before;throw new IllegalStateException("删除同步记录保存失败，建筑尚未删除 · "+FlightClient.message(e));}next=0;
    }
    private void saveDeletions()throws Exception{String json=deletions.toString();if(json.getBytes(StandardCharsets.UTF_8).length>4_000_000)throw new java.io.IOException("删除同步队列已满，请先恢复云端同步");HubCloudSettings.write(deletionFile,json);}
    private boolean localActive(String id){var p=BuildProjects.running();return GhastBuilder.active()&&p!=null&&p.id().equals(id);}
    private static boolean geometry(JsonObject a,JsonObject b){return List.of("serverScope","dimension","sourceHash","transform").stream().allMatch(k->Objects.equals(a.get(k),b.get(k)));}
    private Map<String,JsonObject> read(HubCloudApi api,String server,String expectedOwner)throws Exception{
        var rows=new LinkedHashMap<String,JsonObject>();long after=0;
        for(int pages=0;pages<65;pages++){
            var response=api.buildRecords("shared-buildings?server="+server+"&after="+after,null);
            if(!expectedOwner.equals(HubCloudApi.text(response,"owner","")))throw new IllegalStateException("QQ 绑定已变化，停止本次同步");
            for(var value:HubCloudApi.array(response,"projects")){var row=value.getAsJsonObject();rows.put(row.getAsJsonObject("project").get("id").getAsString(),row);}
            if(!HubCloudApi.flag(response,"more"))return rows;
            long end=HubCloudApi.number(response,"next",after);if(end<=after)throw new IllegalStateException("建筑同步分页未推进");after=end;
        }throw new IllegalStateException("建筑同步数量超过本轮上限");
    }
    void tick(){
        if(!BuildProjects.supported())return;
        var session=app.warehouse().recordsSession();String current=session==null?"":session.scope(),account=session==null?"":qqOwner();
        if(!scope.equals(current)||!owner.equals(account)){
            var previous=BuildProjects.running();
            if(previous!=null&&localActive(previous.id())&&!BuildProjects.data().shared(previous.id()).isEmpty())GhastBuilder.pause("云仓登录或 QQ 绑定已变化，施工进度与原取货单已保留；请同步后继续");
            scope=current;owner=account;generation++;leases.clear();next=0;start=null;
        }
        if(session==null||account.isEmpty()||!warning.isEmpty())return;
        long now=System.currentTimeMillis();var running=BuildProjects.running();
        if(running!=null&&localActive(running.id())&&HubCloudApi.flag(BuildProjects.data().shared(running.id()),"pendingLocal")&&!running.unresolvedOrder()&&!BuildProjects.materialPending(running.id())){
            GhastBuilder.pause("本账号原单已结清，先同步其他账号的施工进度，再继续此建筑");next=0;
        }
        if(running!=null&&localActive(running.id())&&leases.containsKey(running.id())&&now>=leases.get(running.id())){
            GhastBuilder.pause("当前建筑的云端施工确认已过期，进度和原单已保留；请同步后继续");status="施工确认超时，已暂停此建筑";
        }
        if(busy.get()||now<next&&start==null)return;
        var local=new ArrayList<Local>();
        try{for(var p:BuildProjects.list()){
            var link=BuildProjects.data().shared(p.id());if(!link.isEmpty()&&!owner.equals(HubCloudApi.text(link,"owner","")))continue;
            if(HubCloudApi.flag(link,"deleted"))continue;
            local.add(new Local(p,BuildSharedProjects.snapshot(p,BuildProjects.data().check(p.id()),link,BuildProjects.data().materials(p.id())),link,localActive(p.id())));
        }}catch(Exception e){status="建筑同步准备失败 · "+FlightClient.message(e);next=now+15000;return;}
        local.sort(Comparator.comparingInt(entry->start!=null&&start.id().equals(entry.project().id())?0:entry.active()?1:2));
        if(!busy.compareAndSet(false,true))return;
        next=now+15000;int token=generation;String expectedOwner=owner,selected=scope,server=app.serverScope();var intent=start;var removed=deletions.deepCopy();
        worker.execute(()->{
            var acknowledgements=new ArrayList<Ack>();var failures=new ArrayList<Failure>();var deleted=new ArrayList<String>();Map<String,JsonObject> remote=new LinkedHashMap<>();String started="";
            try{
                var api=new HubCloudApi(session.endpoint(),Duration.ofSeconds(20));api.session(session.cookie());remote=read(api,server,expectedOwner);
                var deletedIds=new HashSet<String>();
                for(var e:removed.entrySet()){
                    var record=e.getValue().getAsJsonObject();if(!expectedOwner.equals(HubCloudApi.text(record,"owner",""))||!server.equals(HubCloudApi.text(record,"server","")))continue;
                    var body=record.getAsJsonObject("body").deepCopy();String id=body.getAsJsonObject("project").get("id").getAsString();deletedIds.add(id);var latest=remote.get(id);
                    if(latest!=null&&HubCloudApi.flag(latest,"deleted")){deleted.add(e.getKey());continue;}
                    body.addProperty("revision",latest==null?0:HubCloudApi.number(latest,"revision",0));
                    try{var result=api.buildRecords("shared-buildings",body);remote.put(id,result);deleted.add(e.getKey());}
                    catch(Exception e1){failures.add(new Failure("",FlightClient.message(e1),false));}
                }
                for(var entry:local){
                    String id=entry.snapshot().get("id").getAsString();if(deletedIds.contains(id))continue;
                    var latest=remote.get(id);boolean acquiring=intent!=null&&intent.id().equals(entry.project().id());
                    if(latest==null&&entry.link().isEmpty())for(var candidate:remote.values())if(!HubCloudApi.flag(candidate,"deleted")&&geometry(entry.snapshot(),candidate.getAsJsonObject("project"))){latest=candidate;break;}
                    boolean newer=latest!=null&&HubCloudApi.number(latest,"revision",0)>HubCloudApi.number(entry.link(),"revision",0);
                    if(latest!=null&&HubCloudApi.flag(latest,"deleted"))continue;
                    boolean releasing=!entry.active()&&!acquiring&&latest!=null&&HubCloudApi.flag(latest,"active")&&session.scope().endsWith("/"+HubCloudApi.text(latest,"writer",""));
                    boolean pendingLocal=HubCloudApi.flag(entry.link(),"pendingLocal");
                    if(!acquiring&&!releasing&&(pendingLocal||newer)&&!(pendingLocal&&entry.active()&&latest!=null&&leasesDue(entry.link()))){
                        if(newer&&entry.active()&&!session.scope().endsWith("/"+HubCloudApi.text(latest,"writer","")))failures.add(new Failure(entry.project().id(),"此建筑已由其他账号更新，先同步后继续",true));
                        continue;
                    }
                    String stamp=BuildSharedProjects.stamp(entry.snapshot());
                    boolean changed=!stamp.equals(HubCloudApi.text(entry.link(),"stamp",""));
                    boolean renew=entry.active()&&leasesDue(entry.link());
                    if(!acquiring&&!changed&&!renew&&!releasing)continue;
                    var snapshot=latest!=null&&((acquiring||releasing)&&newer||pendingLocal)?latest.getAsJsonObject("project").deepCopy():entry.snapshot().deepCopy();
                    if(acquiring&&!entry.project().sameMaterials(snapshot.getAsJsonObject("placement"))){
                        failures.add(new Failure(entry.project().id(),"共享材料调整已更新，请核对新清单后再开工",false));continue;
                    }
                    if(acquiring)snapshot.addProperty("phase","building");
                    var body=BuildSharedProjects.body(entry.project(),snapshot,entry.link(),acquiring||entry.active());
                    if(latest!=null)body.addProperty("revision",HubCloudApi.number(latest,"revision",0));
                    try{
                        var result=api.buildRecords("shared-buildings",body);String actual=result.getAsJsonObject("project").get("id").getAsString();remote.put(actual,result);
                        acknowledgements.add(new Ack(entry,result,BuildSharedProjects.stamp(snapshot),now));if(acquiring){started=entry.project().id();break;}
                    }catch(Exception failure){boolean conflict=failure instanceof HubCloudApi.Rejected rejected&&rejected.status==409;failures.add(new Failure(entry.project().id(),FlightClient.message(failure),conflict));}
                }
                if(intent!=null&&started.isEmpty()&&failures.stream().noneMatch(f->f.id().equals(intent.id())))failures.add(new Failure(intent.id(),"建筑已变化或删除，请同步后重新选择",false));
                var rows=remote;String ready=started;
                Minecraft.getInstance().execute(()->{try{apply(token,selected,expectedOwner,session,rows,acknowledgements,deleted,failures,intent,ready);}finally{busy.set(false);}});
            }catch(Exception error){String reason=FlightClient.message(error);Minecraft.getInstance().execute(()->{try{if(token!=generation)return;status="建筑同步待重试 · "+reason;next=System.currentTimeMillis()+5000;if(intent!=null&&start==intent){start=null;GhastBuilder.report("建筑尚未开工 · "+reason);}}finally{busy.set(false);}});}
        });
    }
    // Renew halfway through the 180 s lease so paginated reads and a retry can finish before expiry.
    private static boolean leasesDue(JsonObject link){return HubCloudApi.number(link,"leaseUntil",0)*1000-System.currentTimeMillis()<90000;}
    private void apply(int token,String selected,String account,HubWarehouse.RecordsSession session,Map<String,JsonObject> rows,List<Ack> acknowledgements,List<String> deleted,List<Failure> failures,Start intent,String ready){
        if(token!=generation||!selected.equals(scope)||!account.equals(qqOwner()))return;
        try{
            for(var failure:failures){
                if(failure.conflict()&&localActive(failure.id()))GhastBuilder.pause(failure.message());
                var p=BuildProjects.data().get(failure.id());if(p!=null&&intent!=null&&p.id().equals(intent.id()))BuildProjects.log(p,"shared_start_failed",failure.message(),Map.of("conflict",failure.conflict()));
            }
            var ackIds=new HashSet<String>();
            for(var ack:acknowledgements){
                var p=BuildProjects.data().get(ack.local().project().id());if(p==null)continue;
                var link=BuildSharedProjects.link(ack.row(),account,ack.stamp());if(HubCloudApi.flag(ack.local().link(),"pendingLocal"))link.addProperty("pendingLocal",true);BuildProjects.data().shared(p.id(),link);ackIds.add(ack.row().getAsJsonObject("project").get("id").getAsString());
                if(HubCloudApi.flag(ack.row(),"active"))leases.put(p.id(),HubCloudApi.number(ack.row(),"leaseUntil",0)*1000);else leases.remove(p.id());
                if(ack.local().active() && localActive(p.id()) && leases.containsKey(p.id())){
                    long checked=System.currentTimeMillis(),prior=HubCloudApi.number(ack.local().link(),"leaseUntil",0)*1000;
                    GhastBuilder.record("build_lease_confirmed",Map.of("syncMs",checked-ack.syncStarted(),
                        "previousRemainingMs",prior-ack.syncStarted(),"remainingMs",leases.get(p.id())-checked));
                }
                if(intent!=null&&p.id().equals(ready)){
                    BuildSharedProjects.receive(BuildProjects.data(),root,selected,account,ack.row(),p.unresolvedOrder());
                    BuildProjects.log(p,"shared_building_acquired","已确认当前账号的施工权限",Map.of("revision",HubCloudApi.number(ack.row(),"revision",0)));
                }
            }
            for(var row:rows.values()){
                var project=row.getAsJsonObject("project");String id=project.get("id").getAsString();if(ackIds.contains(id)||deletions.has(account+"/"+id))continue;
                var p=BuildSharedProjects.find(BuildProjects.data(),selected,account,project);var link=p==null?new JsonObject():BuildProjects.data().shared(p.id());
                if(p!=null&&HubCloudApi.number(link,"revision",0)>=HubCloudApi.number(row,"revision",0)&&!HubCloudApi.flag(link,"pendingLocal")&&!HubCloudApi.flag(row,"deleted")){
                    if(HubCloudApi.number(row,"activeMillis",0)>HubCloudApi.number(link,"activeMillis",0)){link.add("activeMillis",row.get("activeMillis"));BuildProjects.data().shared(p.id(),link);}continue;
                }
                if(p!=null&&localActive(p.id())&&!(HubCloudApi.flag(row,"deleted")&&p.unresolvedOrder())&&!HubCloudApi.text(row,"writer","").equals(session.scope().substring(session.scope().lastIndexOf('/')+1)))GhastBuilder.pause("此建筑正在由其他账号更新，先同步后继续");
                var imported=BuildSharedProjects.receive(BuildProjects.data(),root,selected,account,row,p!=null&&localActive(p.id()));
                if(imported!=null){
                    if(HubCloudApi.flag(row,"deleted")&&!imported.unresolvedOrder()&&!BuildProjects.materialPending(imported.id())&&!localActive(imported.id()))BuildProjects.data().delete(imported.id());
                    else if(!localActive(imported.id()))GhastBuilder.sharedSceneChanged(imported.id());
                }
            }
            for(String key:deleted)deletions.remove(key);if(!deleted.isEmpty())saveDeletions();
            status=failures.isEmpty()?"QQ 建筑与材料缓存已同步 · "+rows.size()+" 个建筑":failures.getFirst().message();
            if(intent!=null&&start==intent){start=null;if(!ready.isEmpty())intent.ready().run();else GhastBuilder.report("建筑尚未开工 · "+status);}
        }catch(Exception error){status="建筑缓存保存失败 · "+FlightClient.message(error);if(intent!=null&&start==intent){start=null;GhastBuilder.report(status);}}
    }
}
