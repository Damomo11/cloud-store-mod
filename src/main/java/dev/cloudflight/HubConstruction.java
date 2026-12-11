package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Independent QQ transport. A cloud request cannot block a construction or warehouse operation. */
public final class HubConstruction {
    private final FlightClient app;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"tsl-build-qq");t.setDaemon(true);return t;});
    private final AtomicBoolean busy=new AtomicBoolean();
    private volatile JsonObject preferences=new JsonObject(),bot=new JsonObject();
    private volatile String status="登录云仓后可绑定 QQ",scope="",code="",candidate="";
    private long next,refreshAt,sequence,codeExpiresAt;
    private int generation,revision;
    private String lastState="";
    private HubCloudApi transport;
    private String transportEndpoint="";
    public HubConstruction(FlightClient app){
        this.app=app;
        try(var stream=HubConstruction.class.getResourceAsStream("/assets/flight_console/bot-contact.json")){
            if(stream!=null)bot=JsonParser.parseReader(new java.io.InputStreamReader(stream,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        }catch(Exception ignored){/* Public contact is also refreshed from the running bot. */}
    }
    public String status(){return status;}
    public JsonObject preferences(){return preferences.deepCopy();}
    public JsonObject bot(){return bot.deepCopy();}
    public String code(){return System.currentTimeMillis()<codeExpiresAt?code:"";}
    public String candidate(){return candidate;}
    public boolean busy(){return busy.get();}
    public int revision(){return revision;}
    private HubCloudApi api(HubWarehouse.RecordsSession session){
        if(transport==null||!transportEndpoint.equals(session.endpoint())||!transport.session().equals(session.cookie())){
            transport=new HubCloudApi(session.endpoint(),Duration.ofSeconds(15));transport.session(session.cookie());transportEndpoint=session.endpoint();
        }
        return transport;
    }
    private void submit(java.util.function.Function<HubCloudApi,JsonObject> request,java.util.function.Consumer<JsonObject> result){
        var session=app.warehouse().recordsSession();if(session==null)throw new IllegalStateException("请先登录当前 MC 账号的云仓");
        if(!busy.compareAndSet(false,true))throw new IllegalStateException("正在同步 QQ 设置，请稍候");
        int token=generation;String selected=session.scope();status="正在同步 QQ 设置";
        worker.execute(()->{
            try{var value=request.apply(api(session));net.minecraft.client.Minecraft.getInstance().execute(()->{
                if(token!=generation||!selected.equals(scope))return;
                result.accept(value);status=HubCloudApi.text(value,"message","QQ 设置已同步");revision++;
            });}catch(Exception e){net.minecraft.client.Minecraft.getInstance().execute(()->{if(token==generation){status=FlightClient.message(e);revision++;}});}
            finally{busy.set(false);}
        });
    }
    private static JsonObject request(HubCloudApi api,String route,JsonObject body){
        try{return api.construction(route,body);}catch(Exception e){throw new CompletionException(e);}
    }
    private void acceptPreferences(JsonObject value){
        preferences=value;
        if(!candidate.isEmpty()&&candidate.equals(HubCloudApi.text(value,"qq",""))){code=candidate="";}
    }
    public void refresh(){submit(api->request(api,"preferences",null),this::acceptPreferences);}
    public void bind(String qq){
        if(!qq.matches("[1-9][0-9]{4,11}"))throw new IllegalArgumentException("请输入有效的 QQ 号");
        var body=new JsonObject();body.addProperty("qq",qq);
        submit(api->request(api,"binding",body),value->{
            code=HubCloudApi.text(value,"code","");candidate=qq;
            codeExpiresAt=System.currentTimeMillis()+1000L*HubCloudApi.number(value,"expiresIn",600);
        });
    }
    public void unbind(){submit(api->request(api,"unbind",new JsonObject()),value->{preferences=value;code=candidate="";});}
    public void configure(boolean alerts,int minutes){
        if(minutes<1)throw new IllegalArgumentException("无新增方块提醒最少为 1 分钟");
        var body=new JsonObject();body.addProperty("alerts",alerts);body.addProperty("idleMinutes",minutes);
        submit(api->request(api,"preferences",body),value->preferences=value);
    }
    static void savedProgress(JsonObject row,BuildProjectData.Project project){
        row.addProperty("total",project.confirmed()+project.remaining());
        row.addProperty("remaining",project.remaining());
        row.addProperty("retained",project.phase().equals("complete")?project.remaining():0);
    }
    static void liveProgress(JsonObject row,JsonObject live){
        if(HubCloudApi.text(row,"projectId","").equals(HubCloudApi.text(live,"projectId","")))live.entrySet().forEach(entry->row.add(entry.getKey(),entry.getValue()));
    }
    void tick(){
        var session=app.warehouse().recordsSession();String present=session==null?"":session.scope();
        if(!present.equals(scope)){scope=present;generation++;preferences=new JsonObject();code=candidate="";next=refreshAt=0;sequence=0;lastState="";revision++;}
        if(session==null||!BuildProjects.supported())return;
        long now=System.currentTimeMillis();
        if(!code.isEmpty()&&now>=codeExpiresAt){code=candidate="";status="绑定码已过期，请重新点击绑定 QQ";revision++;}
        String state=GhastBuilder.remoteState();
        if(now<next&&state.equals(lastState))return;
        if(busy.get())return;
        var live=GhastBuilder.remoteStatus();
        var rows=new JsonArray();
        for(var p:BuildProjects.list()){
            var row=new JsonObject();
            row.addProperty("projectId",p.id());row.addProperty("serverScope",app.serverScope());row.addProperty("name",p.name());
            row.addProperty("buildingType",p.type().name());row.addProperty("dimension",p.dimension());row.addProperty("phase",p.phase());
            row.addProperty("active",false);row.addProperty("status",p.status());row.addProperty("majorFailure",false);
            savedProgress(row,p);
            row.addProperty("runId",p.journal().isEmpty()?"unstarted":Path.of(p.journal()).getFileName().toString());row.addProperty("layer",p.layer());
            liveProgress(row,live);
            rows.add(row);
        }
        if(!busy.compareAndSet(false,true))return;
        lastState=state;next=now+15000;int token=generation;boolean refresh=now>=refreshAt;refreshAt=refresh?now+60000:refreshAt;
        for(var element:rows)element.getAsJsonObject().addProperty("sequence",sequence=Math.max(sequence+1,now*1000));
        var body=new JsonObject();body.add("projects",rows);body.addProperty("serverScope",app.serverScope());String selected=scope;
        worker.execute(()->{
            try{
                var api=api(session);var reply=request(api,"heartbeat",body);
                var prefs=refresh?request(api,"preferences",null):null;var account=refresh?request(api,"bot",null):null;
                net.minecraft.client.Minecraft.getInstance().execute(()->{
                    if(token!=generation||!selected.equals(scope))return;
                    if(prefs!=null)acceptPreferences(prefs);
                    if(account!=null)bot=account;
                    status="施工进度已同步到 QQ 机器人";revision++;
                });
            }catch(Exception e){net.minecraft.client.Minecraft.getInstance().execute(()->{if(token==generation){status="QQ 同步待重试 · "+FlightClient.message(e);revision++;}});}
            finally{busy.set(false);}
        });
    }
}
