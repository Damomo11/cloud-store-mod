package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;

/** Independent record transport: cannot block, cancel or submit warehouse orders. */
public final class HubBuildRecords {
    private final FlightClient app;
    private final Path root;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"tsl-build-cloud");t.setDaemon(true);return t;});
    private final AtomicBoolean busy=new AtomicBoolean();
    private BuildCloudArchive archive;
    private volatile long next;
    private volatile long nextReconcile;
    private int failures;
    private volatile String status="进入服务器并登录云仓后，施工记录会自动同步",scope="";
    private volatile JsonObject summary=new JsonObject();
    private final Map<String,BuildProjectData.Project> pending=new ConcurrentHashMap<>();
    private final Set<String> archived=ConcurrentHashMap.newKeySet();
    public HubBuildRecords(FlightClient app,Path root){this.app=app;this.root=root;}
    public String status(){return status;}
    public boolean busy(){return busy.get();}
    public JsonObject summary(){return summary.deepCopy();}
    public void track(BuildProjectData.Project project,boolean removed){pending.put(project.id(),project);if(removed)archived.add(project.id());}
    private BuildCloudArchive archive()throws Exception{if(archive==null)archive=new BuildCloudArchive(root);return archive;}
    private void persist()throws Exception{
        if(pending.isEmpty())return;var copy=new LinkedHashMap<>(pending);for(var e:copy.entrySet())archive().track(e.getValue(),archived.contains(e.getKey()));archive().save();for(var e:copy.entrySet())pending.remove(e.getKey(),e.getValue());
    }
    void tick(){
        if(!BuildProjects.supported())return;
        var mc=Minecraft.getInstance();String present=mc.player!=null&&mc.level!=null?app.serverScope()+"/"+mc.player.getUUID():"";
        if(!present.equals(scope)){scope=present;summary=new JsonObject();status="等待当前玩家登录云仓 · 本地记录保留";next=nextReconcile=0;failures=0;}
        var session=app.warehouse().recordsSession();long now=System.currentTimeMillis();
        if(now<next||!busy.compareAndSet(false,true))return;
        next=now+10_000;
        var active=new HashSet<String>();if(session!=null)for(var p:BuildProjects.data().list(session.scope())){track(p,false);active.add(p.id());}
        worker.execute(()->{try{
            persist();if(session==null){status="等待当前玩家登录云仓 · 本地记录保留";return;}
            var api=new HubCloudApi(session.endpoint(),Duration.ofSeconds(15));api.session(session.cookie());int records=0;boolean caughtUp=false;
            if(System.currentTimeMillis()>=nextReconcile){archive().restoreDeleted(session.scope(),active);for(var check:archive().checkpoints(session.scope())){if(!session.scope().equals(scope))return;archive().reconcile(check,api.buildRecords("checkpoints",check));}if(session.scope().equals(scope))nextReconcile=System.currentTimeMillis()+3_600_000;}
            for(int i=0;i<8;i++){
                if(!session.scope().equals(scope))break;
                var batch=archive().next(session.scope(),session.player());if(batch==null){caughtUp=true;break;}
                var result=api.buildRecords("events",batch.body());archive().acknowledge(batch,result);records+=HubCloudApi.array(batch.body(),"events").size();
            }
            if(session.scope().equals(scope)){failures=0;status=archive().warning(session.scope()).isEmpty()?(caughtUp?"云端记录已同步":"正在补传历史记录")+(records>0?" · 本批 "+records+" 条":"")+" · "+java.time.LocalTime.now(java.time.ZoneId.of("Asia/Shanghai")).withNano(0):archive().warning(session.scope());}
        }catch(Exception e){if(session==null||session.scope().equals(scope)){failures=Math.min(6,failures+1);next=System.currentTimeMillis()+Math.min(300_000,5000L<<failures);status="云端记录待补传 · "+FlightClient.message(e)+" · 本地记录保留";}}
        finally{busy.set(false);}});
    }
    public void refresh(boolean all){
        refreshRoute("summary"+(all?"?user=all":""));
    }
    public void refreshPlayer(String player){HubWarehouse.player(player);refreshRoute("summary?player="+player);}
    private void refreshRoute(String route){
        var session=app.warehouse().recordsSession();if(session==null)throw new IllegalStateException("请先登录当前玩家的TSL云仓");
        if(!busy.compareAndSet(false,true))throw new IllegalStateException("正在同步或查询记录，请稍候");status="正在查询云端施工档案…";
        worker.execute(()->{try{var api=new HubCloudApi(session.endpoint(),Duration.ofSeconds(15));api.session(session.cookie());var result=api.buildRecords(route,null);if(scope.equals(session.scope())){summary=result;status="云端档案已更新 · 每日按北京时间汇总";}}
        catch(Exception e){if(scope.equals(session.scope()))status="云端查询未完成 · "+FlightClient.message(e);}finally{busy.set(false);}});
    }
    public void export(){
        var session=app.warehouse().recordsSession();if(session==null)throw new IllegalStateException("请先登录当前玩家的TSL云仓");
        if(!busy.compareAndSet(false,true))throw new IllegalStateException("正在同步或查询记录，请稍候");status="正在导出自己的完整云端档案…";
        worker.execute(()->{Path temporary=null;try{
            var api=new HubCloudApi(session.endpoint(),Duration.ofSeconds(30));api.session(session.cookie());Path directory=root.resolve("build-cloud/exports");Files.createDirectories(directory);temporary=Files.createTempFile(directory,"records-",".tmp");
            try(var zip=new ZipOutputStream(Files.newOutputStream(temporary))){
                zip.putNextEntry(new ZipEntry("summary.json"));zip.write(api.buildRecords("summary",null).toString().getBytes(StandardCharsets.UTF_8));zip.closeEntry();zip.putNextEntry(new ZipEntry("projects.jsonl"));long cursor=0;
                while(true){if(!scope.equals(session.scope()))throw new java.io.IOException("玩家已切换，已停止本次导出");var page=api.buildRecords("project-export?after="+cursor,null);for(var project:HubCloudApi.array(page,"projects"))zip.write((project+"\n").getBytes(StandardCharsets.UTF_8));long end=HubCloudApi.number(page,"next",cursor);if(!page.get("more").getAsBoolean())break;if(end<=cursor)throw new java.io.IOException("建筑导出游标未前进");cursor=end;}zip.closeEntry();zip.putNextEntry(new ZipEntry("events.jsonl"));cursor=0;
                while(true){if(!scope.equals(session.scope()))throw new java.io.IOException("玩家已切换，已停止本次导出");var page=api.buildRecords("export?after="+cursor,null);for(var event:HubCloudApi.array(page,"events"))zip.write((event+"\n").getBytes(StandardCharsets.UTF_8));long end=HubCloudApi.number(page,"next",cursor);if(!page.has("more")||!page.get("more").getAsBoolean())break;if(end<=cursor)throw new java.io.IOException("云端导出游标未前进");cursor=end;}zip.closeEntry();
            }
            Path target=directory.resolve("施工纪念-"+session.player()+"-"+java.time.Instant.now().toString().replace(':','-')+".zip");Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE);temporary=null;status="完整档案已导出 · "+target;
            if(java.awt.Desktop.isDesktopSupported())try{java.awt.Desktop.getDesktop().open(directory.toFile());}catch(java.io.IOException e){status="档案已导出，请手动打开 · "+target;}
        }catch(Exception e){status="导出未完成 · "+FlightClient.message(e);}finally{if(temporary!=null)try{Files.deleteIfExists(temporary);}catch(Exception ignored){}busy.set(false);}});
    }
}
