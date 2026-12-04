package dev.cloudflight.ui.building;

import com.google.gson.*;
import dev.cloudflight.*;
import dev.cloudflight.building.BuildProjectHistory;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Personal keepsake and maintenance statistics, backed by the private archive. */
public final class BuildRecordsModal implements ModalDialog {
    private int tab,page,rows=1;
    private boolean all;
    private boolean requested;
    private String error="";
    private String playerQuery="";
    private final HubBuildRecords records=FlightClient.instance().records();
    public BuildRecordsModal(){request();}
    private void request(){if(requested||records.busy())return;requested=true;try{records.refresh(false);}catch(Exception e){error=FlightClient.message(e);}}
    public void tick(){request();}
    public String title(){return "云端施工档案";}
    public int preferredWidth(){return 570;}
    public int preferredHeight(){return 410;}
    public void init(HubShellScreen shell,int x,int y,int w,int h){
        var names=FlightClient.instance().warehouse().admin()?List.of("总览","每日","建筑","用户"):List.of("总览","每日","建筑");int width=(w-20-(names.size()-1)*5)/names.size();
        for(int i=0;i<names.size();i++){int choice=i;shell.button(names.get(i),x+10+i*(width+5),y+3,width,20,tab==i?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{tab=choice;page=0;shell.rebuildPreservingFocus();});}
        shell.button("刷新",x+10,y+29,54,20,HubButton.Variant.SECONDARY,()->{try{records.refresh(all);error="";}catch(Exception e){error=FlightClient.message(e);}});
        shell.button("导出我的档案",x+70,y+29,100,20,HubButton.Variant.SECONDARY,()->{try{records.export();error="";}catch(Exception e){error=FlightClient.message(e);}}).tooltip("导出自己的全部云端事件和汇总为ZIP；下载完成后打开目录");
        shell.button("复制汇总",x+176,y+29,72,20,HubButton.Variant.GHOST,()->shell.setClipboard(new GsonBuilder().setPrettyPrinting().create().toJson(records.summary())));
        if(FlightClient.instance().warehouse().admin())shell.button(all?"范围：所有用户":"范围：自己",x+w-124,y+29,114,20,HubButton.Variant.SECONDARY,()->{try{records.refresh(!all);all=!all;error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}});
        if(tab==3){shell.editBox("records-player","查询游戏玩家名",playerQuery,x+10,y+55,w-104,20,16,value->playerQuery=value);shell.button("查询玩家",x+w-84,y+55,74,20,HubButton.Variant.SECONDARY,()->{try{records.refreshPlayer(playerQuery);tab=0;page=0;error="";shell.rebuildPreservingFocus();}catch(Exception e){error=FlightClient.message(e);}});}
        rows=Math.max(1,(h-(tab==3?131:106))/12);
        shell.button("上一页",x+w-110,y+h-28,46,20,HubButton.Variant.GHOST,()->page=Math.max(0,page-1));shell.button("下一页",x+w-58,y+h-28,46,20,HubButton.Variant.GHOST,()->page++);
    }
    private static long n(JsonObject value,String key){return HubCloudApi.number(value,key,0);}
    private List<String> lines(){
        var data=records.summary();var lines=new ArrayList<String>();lines.add(records.status());if(!error.isEmpty())lines.add("操作未完成 · "+error);
        if(!data.has("lifetime")){lines.add("施工记录保存在你自己的服务器；联网登录后自动补传。");return lines;}
        lines.add("数据范围 · "+HubCloudApi.text(data,"subjectName","当前玩家")+" · 每日按北京时间划分");
        if(tab==0){
            var total=data.getAsJsonObject("lifetime");lines.add("累计施工 · "+BuildProjectHistory.duration(n(total,"activeMillis")));lines.add("本客户端确认放置 · "+n(total,"placedBlocks")+" 方块");lines.add("确认完成 · "+n(total,"confirmedBlocks")+" 方块（含观察到的完成）");
            lines.add("施工启动 · "+n(total,"sessions")+" 次 · 完工记录 "+n(total,"completedRuns")+" 次 · 完成层数 "+n(total,"layersCompleted"));
            lines.add("放置尝试 · "+n(total,"placementAttempts")+" · 放置数据包 "+n(total,"placementPackets"));
            for(var entry:Map.of("printingMillis","打印","movingMillis","移动","supplyMillis","核料与补货","inventoryMillis","背包与盒子整理","verificationMillis","检测与其他").entrySet())lines.add(entry.getValue()+" · "+BuildProjectHistory.duration(n(total,entry.getKey())));
            lines.add("补货请求 · "+n(total,"supplyRequests")+" 次 · 请求物品 "+n(total,"requestedItems")+" 个");lines.add("收货确认 · "+n(total,"deliveries")+" 次 · 累计等待 "+BuildProjectHistory.duration(n(total,"deliveryMillis")));
            lines.add("合成请求 · "+n(total,"craftRequests")+" 次 · 请求产物 "+n(total,"craftItems")+" 个");lines.add("暂停 · "+n(total,"pauses")+" 次 · 异常事件 "+n(total,"errorEvents")+" 条");lines.add("长时间未观测 · "+BuildProjectHistory.duration(n(total,"unobservedMillis"))+"（不计施工时间）");
            lines.add("状态转换 · "+n(total,"stateTransitions")+" 次 · 被阻止 "+n(total,"rejectedTransitions")+" 次");
            lines.add("补货停靠 · "+n(total,"supplyCycles")+" 次 · 多层备料计划 "+n(total,"supplyWindows")+" 次 · 空盒实收 "+n(total,"emptyBoxesReceived")+" 个");
            lines.add("常用建材");for(var item:HubCloudApi.array(data,"items")){var v=item.getAsJsonObject();lines.add("  "+HubCloudApi.text(v,"item","")+" · "+n(v,"count"));}
            lines.add(HubCloudApi.text(data,"definitions",""));
        }else if(tab==1){
            lines.add("最近30天 · 完整历史可通过导出档案保留");var days=HubCloudApi.array(data,"byDay");for(int i=days.size()-1;i>=0;i--){var day=days.get(i).getAsJsonObject();lines.add(HubCloudApi.text(day,"day","")+" · 放置 "+n(day,"placedBlocks")+" · "+BuildProjectHistory.duration(n(day,"activeMillis"))+" · 补货 "+n(day,"supplyRequests")+" · 异常 "+n(day,"errorEvents"));}
        }else if(tab==2){
            for(var item:HubCloudApi.array(data,"projects")){var p=item.getAsJsonObject();lines.add(HubCloudApi.text(p,"name","")+" · "+HubCloudApi.text(p,"phase","")+(p.has("archived")&&p.get("archived").getAsInt()!=0?" · 已归档":""));lines.add("  放置 "+n(p,"placedBlocks")+" · "+BuildProjectHistory.duration(n(p,"activeMillis"))+" · 创建 "+HubCloudApi.text(p,"created_at",""));}
        }else for(var item:HubCloudApi.array(data,"users")){var user=item.getAsJsonObject();lines.add(HubCloudApi.text(user,"name","")+" · 放置 "+n(user,"placedBlocks")+" · "+BuildProjectHistory.duration(n(user,"activeMillis")));}
        return lines;
    }
    public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
        var font=net.minecraft.client.Minecraft.getInstance().font;var text=new ArrayList<net.minecraft.util.FormattedCharSequence>();for(String line:lines())text.addAll(font.split(Component.literal(line),w-24));int pages=Math.max(1,(text.size()+rows-1)/rows);page=Math.clamp(page,0,pages-1);int at=y+(tab==3?84:59);
        for(int i=page*rows;i<Math.min(text.size(),(page+1)*rows);i++){g.text(font,text.get(i),x+12,at,HubTheme.TEXT);at+=12;}HubTheme.text(g,font,(page+1)+" / "+pages,x+12,y+h-22,w-150,HubTheme.MUTED);
    }
    public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){page=Math.max(0,page-(int)Math.signum(vertical));return true;}
}
