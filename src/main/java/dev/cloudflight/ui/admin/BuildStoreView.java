package dev.cloudflight.ui.admin;

import com.google.gson.*;
import dev.cloudflight.*;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.shell.HubView;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.HubButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static dev.cloudflight.HubCloudApi.*;
import static dev.cloudflight.ui.widget.HubButton.Variant.*;

/** The paired OP panel does not use public fleet endpoints or accept arbitrary commands. */
final class BuildStoreView implements HubView {
    private static final List<String> TABS = List.of("队列","最近","操作","接入");
    private static final List<String> AXES = List.of("+X","-X","+Z","-Z");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private final HubWarehouse cloud;
    private final HubBuildStore store;
    private final Runnable fleet;
    private HubShellScreen shell;
    private int tab, page, axis, revision, rowsPerPage;
    private long selected, confirmUntil;
    private String confirmation = "";
    private boolean publicAdmin, first = true;
    private JsonObject state, bot;
    private boolean online, ready, idle;

    BuildStoreView(HubWarehouse cloud, Runnable fleet) {
        this.cloud = cloud; this.store = cloud.buildStore(); this.fleet = fleet;
    }

    private static JsonObject obj(JsonObject value, String field) {
        return value != null && value.has(field) && value.get(field).isJsonObject() ? value.getAsJsonObject(field) : new JsonObject();
    }
    private static String str(JsonObject o,String key) { return text(o,key,""); }
    private static long id(JsonObject row) { return number(row,"id",0); }
    private JsonArray rows() { return array(state,tab == 1 ? "recent" : "queue"); }
    private JsonObject selected() {
        for (var entry : rows()) if (id(entry.getAsJsonObject()) == selected) return entry.getAsJsonObject();
        return null;
    }
    private void rebuild() { shell.rebuildPreservingFocus(); }
    private void select(int target) { tab = target; page = 0; selected = 0; confirmation = ""; rebuild(); }
    private void copy(String value, String title) { shell.setClipboard(value); shell.showMessage(title + "已复制",false); }
    private void switchStore() {
        try {
            cloud.switchWarehouse();
            shell.showMessage(cloud.privateMode() ? "已切至建造仓库" : "已切至公共仓",false);
            rebuild();
        } catch (Exception e) { shell.showMessage(FlightClient.message(e),true); }
    }

    private void action(String name, String label, int x, int y, int w, long task, boolean enabled, String hint, boolean confirm) {
        String key = name + "/" + task + "/" + axis;
        boolean armed = key.equals(confirmation) && System.currentTimeMillis() < confirmUntil;
        var button = shell.button(armed ? "确认" + label : label, x, y, w, 18, armed ? DANGER : SECONDARY, () -> {
            if (store.busy()) { shell.showMessage("正在刷新，请稍后再试",false); return; }
            if (confirm && (!key.equals(confirmation) || System.currentTimeMillis() >= confirmUntil)) {
                confirmation = key; confirmUntil = System.currentTimeMillis() + 8000;
                shell.showMessage(hint + "，再次点击确认",true); rebuild(); return;
            }
            confirmation = ""; shell.clearBanner();
            store.act(name,task,AXES.get(axis));
            rebuild();
        });
        button.active = enabled && store.fresh();
        button.tooltip(hint);
    }

    @Override public void init(HubShellScreen host, int x, int y, int w, int h) {
        shell = host; state = store.snapshot(); bot = obj(state,"bot"); revision = store.revision();
        publicAdmin = cloud.admin(); online = flag(bot,"online"); ready = flag(state,"ready");
        idle = true;
        for (var entry : array(state,"queue")) if (str(entry.getAsJsonObject(),"status").equals("running")) idle = false;
        if (first && store.fresh()) {
            first = false;
            if (obj(state,"home").size() == 0) tab = 3;
        }
        int fleetWidth = publicAdmin ? 49 : 0;
        int width = Math.min(72,(w - 90 - fleetWidth) / 4);
        for (int i = 0; i < TABS.size(); i++) {
            int target = i;
            String label = TABS.get(i);
            if (i == 0 && width >= 48) label += " " + array(state,"queue").size();
            shell.button(label,x + 5 + i * width,y + 4,width - 2,18,i == tab ? PRIMARY : GHOST,() -> select(target));
        }
        if (publicAdmin) shell.button("公仓管理",x + w - 129,y + 4,47,18,GHOST,fleet);
        shell.button(cloud.privateMode() ? "个人与组织仓" : "切到建造仓库",x + w - 79,y + 4,74,18,
            cloud.privateMode() ? SECONDARY : PRIMARY,this::switchStore).active = cloud.privateMode() || store.fresh();
        if (tab < 2) tasks(x,y,w,h);
        else if (tab == 2) controls(x,y,w,h);
        else setup(x,y,w,h);
    }

    private void tasks(int x,int y,int w,int h) {
        rowsPerPage = Math.max(1,(h - 88) / 21);
        JsonArray rows = rows();
        page = Math.min(page,Math.max(0,(rows.size() - 1) / rowsPerPage));
        int from = page * rowsPerPage, end = Math.min(rows.size(),from + rowsPerPage);
        boolean onPage = false;
        for (int i = from; i < end; i++) if (id(rows.get(i).getAsJsonObject()) == selected) onPage = true;
        if (!onPage) selected = from < end ? id(rows.get(from).getAsJsonObject()) : 0;
        for (int i = from; i < end; i++) {
            var row = rows.get(i).getAsJsonObject();
            long rid = id(row);
            String customer = str(row,"username");
            String line = "#" + rid + "  " + (customer.isEmpty() ? "" : customer + " · ") +
                str(row,"label") + " · " + str(row,"state") + "  " + str(row,"step");
            var progress = obj(row,"progress");
            if (number(progress,"total",0)>0) line += " " + number(progress,"stepIndex",0) + "/" + number(progress,"total",0);
            else if (!str(row,"item").isEmpty()) line += "  " + str(row,"item").replace("minecraft:","") +
                (number(row,"count",0)>1 ? " 等" + number(row,"count",0) + "种" : "") + " ×" + number(row,"amount",0);
            var button = shell.button(line,x+6,y+40+(i-from)*21,w-12,19,rid==selected ? PRIMARY : SECONDARY,
                () -> { selected=rid; confirmation=""; rebuild(); });
            button.tooltip("下单 " + TIME.format(Instant.ofEpochMilli(number(row,"created",0))) + " · " + str(row,"requestId") +
                "\n" + (str(row,"reason").isEmpty() ? line : str(row,"reason")));
        }
        int bottom = y+h-22;
        shell.button("‹",x+5,bottom,19,18,GHOST,() -> { page--; rebuild(); }).active = page>0;
        shell.button("›",x+25,bottom,19,18,GHOST,() -> { page++; rebuild(); }).active = end<rows.size();
        shell.button("刷新",x+w-46,bottom,41,18,GHOST,store::refresh);
        var row = selected();
        if (row == null) return;
        int col = Math.min(104,(w-98)/3);
        long task = id(row);
        int pos = x+48;
        boolean inspected = id(obj(store.evidence(),"job"))==task;
        shell.button(inspected ? "复制凭据" : "查凭据",pos,bottom,col-2,18,SECONDARY,() -> {
            if (inspected) copy(store.evidence().toString(),"原单与最近五步凭据");
            else store.inspect(task);
        }).tooltip("按任务号读取背包、木桶和交接记录");
        pos+=col;
        switch (str(row,"status")) {
            case "queued" -> {
                action("prioritize","置顶",pos,bottom,col-2,task,List.of("withdraw","withdraw-deposit","deposit","area-deposit","craft").contains(str(row,"kind")),"优先执行此单",false);
                boolean area = "area-deposit".equals(str(row,"kind"));
                action("cancel",area?"停止搬运":"取消",pos+col,bottom,col-2,task,true,area?"结束选区搬运，已入库的货物保留":"取消尚未开始的 #" + task,true);
            }
            case "needs_review" -> {
                action("resolved","未交付",pos,bottom,col-2,task,inspected,"复核回仓后确认未交付，不会自动补发",true);
                action("received","已实收",pos+col,bottom,col-2,task,inspected && str(row,"kind").startsWith("withdraw"),"已核对原单逐项实收",true);
            }
            case "running" -> {
                if ("area-deposit".equals(str(row,"kind")))
                    action("cancel","停止搬运",pos,bottom,col-2,task,true,"停止继续取货，将已取物品安全回仓",true);
                if (List.of("calibrating","scanning").contains(str(row,"phase")))
                    action("stopScan","停止盘点",pos,bottom,col-2,task,true,"盘点停止后需重新扫描",true);
            }
        }
    }

    private void controls(int x,int y,int w,int h) {
        int col = (w-10)/3;
        boolean paused = flag(state,"paused"), auto = flag(state,"autoRestock"), bound = obj(state,"home").size()>0;
        int top = y+42;
        action(paused?"resume":"pause",paused?"启用接单":"做完暂停",x+5,top,col-3,0,!paused || online && bound && idle && !flag(state,"blocked"),paused?"核对仓库后允许自动接单":"当前任务结束后停止接单",paused);
        action("restock","补散货",x+5+col,top,col-3,0,ready&&idle,"按余量选择一种材料，最多拆一盒",false);
        action("autoRestock",auto?"自动补货 开":"自动补货 关",x+5+col*2,top,col-3,0,true,"余量不超过12组时，空闲25秒后补货",false);
        top+=21;
        action("home","回中心",x+5,top,col-3,0,online&&idle&&bound,"使用共享仓配置的家返回走廊中心",false);
        action("check","核对背包",x+5+col,top,col-3,0,online&&idle,"读取服务端背包、光标和合成格",false);
        action("recover","复核回仓",x+5+col*2,top,col-3,0,online&&idle&&bound,"全仓盘点并将背包遗留物品入库，之后逐单核实",true);
        top+=21;
        action("scan","全仓盘点",x+5,top,col-3,0,online&&idle&&bound,"暂停业务并重新读取所有木桶",true);
        action("calibrate","重新测距",x+5+col,top,col-3,0,online&&idle&&bound,"重新测量中心可达桶并盘点",true);
        action("disconnect","断开连接",x+5+col*2,top,col-3,0,!str(bot,"state").equals("offline")&&idle,"停止连接，保留登录凭据",true);
        if (h>142) shell.button("复制背包明细",x+5,y+h-23,Math.min(100,w/3),18,GHOST,
            () -> copy(array(bot,"items").toString(),"背包明细")).active = online;
        if (h>142 && flag(state,"boxSupply")) {
            boolean spare=flag(state,"spareBox");
            action("supplyBox",spare?"已有空盒":"补空盒",x+5+2*col,y+h-23,col-3,0,
                ready && array(state,"queue").isEmpty() && number(bot,"usedSlots",-1)==0 && !spare,
                "无备用空盒时，由机器人从椰汁橙领取 1 个普通空盒",true);
        }
    }

    private void setup(int x,int y,int w,int h) {
        int col=(w-10)/3;
        JsonObject auth = obj(bot,"auth");
        boolean validCode = number(auth,"expires",0)>System.currentTimeMillis();
        action("authorize","微软授权",x+5,y+42,col-3,0,str(bot,"state").equals("offline"),"授权新机器人，请勿登录本人或公共仓账号",false);
        shell.button("复制登录网址",x+5+col,y+42,col-3,18,SECONDARY,() -> copy("https://www.microsoft.com/link","微软登录网址")).active = validCode;
        shell.button("复制设备码",x+5+col*2,y+42,col-3,18,SECONDARY,() -> {
            if (number(auth,"expires",0)>System.currentTimeMillis()) copy(str(auth,"userCode"),"设备码");
        }).active = validCode;
        int next = y+81;
        action("come","传送到我",x+5,next,col-3,0,online&&idle,"本人站在中间的海晶灯上，手动接受传送",false);
        shell.button("大宗 " + AXES.get(axis),x+5+col,next,col-3,18,SECONDARY,() -> {
            axis=(axis+1)%AXES.size();confirmation="";rebuild();
        }).tooltip("正负号表示坐标增减，另一端继续放散货");
        long expected=number(obj(state,"buckets"),"expected",0);
        action("bind","绑定校准",x+5+col*2,next,col-3,0,online&&idle&&!flag(state,"blocked"),
            "核对回仓位置，实测中心可达范围并盘点" + (expected>0 ? expected+"个木桶" : "所有木桶"),true);
        if (h>=147) action("resume","启用接单",x+5,y+h-23,col-3,0,online&&idle&&flag(state,"paused")&&number(state,"calibrated",0)>0,"已核对分区，允许共享仓接单",true);
    }

    @Override public void tick() {
        store.tick();
        if (!confirmation.isEmpty() && System.currentTimeMillis()>=confirmUntil) { confirmation=""; rebuild(); return; }
        if (revision!=store.revision() || publicAdmin!=cloud.admin()) rebuild();
    }
    @Override public String statusText() {
        if (!store.error().isEmpty()) return store.error();
        if (!store.paired()) return "本机没有该角色的共享仓配对，请选择个人或组织仓库";
        if (store.busy()) return "正在读取建造仓库…";
        if (!store.fresh()) return "等待建造仓库响应";
        return (cloud.privateMode()?"正在使用建造仓库":"正在使用公共仓") + " · " +
            (store.message().isEmpty() ? "仅本机配对角色可管理共享仓" : store.message());
    }
    @Override public boolean statusError() { return !store.error().isEmpty(); }
    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int w,int h) {
        var font = Minecraft.getInstance().font;
        String title = text(bot,"name","").isEmpty() ? "建造仓库" : str(bot,"name");
        String note = title + " · " + (ready ? "可接单" : text(state,"reason","连接中"));
        if (online) note += "  " + str(bot,"position") + "  背包 " + number(bot,"usedSlots",0) + "/36";
        HubTheme.text(g,font,note,x+8,y+27,w-16,ready?HubTheme.SUCCESS:HubTheme.WARN);
        if (tab<2) {
            JsonObject row=selected();
            if (row==null) {
                HubTheme.text(g,font,tab==0 ? "目前没有任务" : "暂无历史任务",x+10,y+51,w-20,HubTheme.MUTED);
                if (h>=130) HubTheme.text(g,font,online?"可在「操作」中盘点或补货":"请先在「接入」中授权机器人",x+10,y+67,w-20,HubTheme.TEXT);
                return;
            }
            var progress=obj(row,"progress");
            String info=str(row,"reason");
            if (info.isEmpty()) info="更新 " + TIME.format(Instant.ofEpochMilli(number(row,"updated",0))) +
                "  " + str(row,"step") + "  " + str(progress,"barrel") + " " + str(progress,"itemId");
            if (id(obj(store.evidence(),"job"))==selected && !array(store.evidence(),"steps").isEmpty()) {
                var step = array(store.evidence(),"steps").get(0).getAsJsonObject();
                info = "最近一步 " + str(step,"action") + (number(step,"finished",0)>0 ? " · 已确认" : " · 未确认") + "  " + info;
            }
            HubTheme.text(g,font,info,x+7,y+h-37,w-14,"needs_review".equals(str(row,"status"))?HubTheme.WARN:HubTheme.MUTED);
        } else if (tab==2) {
            var counts=obj(state,"buckets");var home=obj(state,"home");
            String areas="中心 " + number(counts,"center",0) + "  延伸散货 " + number(counts,"loose",0) +
                "  大宗 " + number(counts,"bulk",0) + " " + str(home,"direction");
            HubTheme.text(g,font,areas,x+7,y+109,w-14,HubTheme.TEXT);
            if (h>=157) HubTheme.text(g,font,"仓库中心 " + str(home,"x") + " " + str(home,"y") + " " + str(home,"z") +
                "  " + str(home,"dimension"),x+7,y+122,w-14,HubTheme.MUTED);
            if (h>150) HubTheme.text(g,font,"生命 " + str(bot,"health") + "  饱食 " + str(bot,"food"),
                x+10+Math.min(100,w/3),y+h-18,(w-10)/3-7,HubTheme.MUTED);
        } else {
            var auth=obj(bot,"auth");
            String code=number(auth,"expires",0)>System.currentTimeMillis() ? "microsoft.com/link    " + str(auth,"userCode") +
                "  · " + ((number(auth,"expires",0)-System.currentTimeMillis())/1000) + " 秒" : text(bot,"message","等待授权");
            HubTheme.text(g,font,code,x+7,y+66,w-14,HubTheme.ACCENT);
            HubTheme.text(g,font,"站在正中海晶灯上接传送，选好大宗方向再绑定。",x+7,y+106,w-14,HubTheme.TEXT);
            if(h>=147) HubTheme.text(g,font,"盘点完成后启用并切到建造仓库",x+9+(w-10)/3,y+h-18,w*2/3-16,HubTheme.MUTED);
        }
    }
}
