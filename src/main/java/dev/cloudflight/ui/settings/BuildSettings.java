package dev.cloudflight.ui.settings;

import com.google.gson.*;
import dev.cloudflight.*;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class BuildSettings {
    private final FlightClient app;
    private HubShellScreen shell;
    private String qq="",minutes="5";
    private boolean alerts,loaded;
    private int revision=-1;
    private String player="";
    BuildSettings(FlightClient app){this.app=app;}
    private void attempt(Runnable action){try{action.run();}catch(Exception e){shell.showMessage(FlightClient.message(e),true);}}
    void init(SettingsView settings,HubShellScreen shell,int x,int y,int w,int h){
        this.shell=shell;var client=app.construction();var prefs=client.preferences();
        String current=HubCloudApi.text(prefs,"player","");
        if(!player.equals(current)){player=current;loaded=false;qq="";minutes="5";alerts=false;}
        if(!loaded&&!prefs.isEmpty()){qq=HubCloudApi.text(prefs,"qq","");minutes=Long.toString(HubCloudApi.number(prefs,"idleMinutes",5));alerts=HubCloudApi.flag(prefs,"alerts");loaded=true;}
        boolean connected=Minecraft.getInstance().player!=null&&Minecraft.getInstance().level!=null;
        boolean returns=connected&&BuildProjects.data().autoReturn(BuildProjects.scope());
        var returnButton=shell.button("余料自动回存 · "+(returns?"开":"关"),x+w-126,y+4,114,19,returns?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->attempt(()->{
            try{BuildProjects.data().autoReturn(BuildProjects.scope(),!returns);shell.rebuildPreservingFocus();}
            catch(Exception e){throw new IllegalStateException(e.getMessage(),e);}
        }));
        returnButton.active=connected;
        returnButton.tooltip("当前账号与服务器 · 普通建筑补货或完工时，把本次领到的多余建材和用出的空桶交给收货机器人。保护开工前的数量。关闭后仍核对已交出的物品。");
        boolean enabled=connected&&BuildProjects.data().autoResume(BuildProjects.scope());
        var observer=BuildInput.observeKey();
        int resumeWidth=observer==null?w-24:(w-28)/2;
        var resume=shell.button("断线自动续建 · "+(enabled?"开":"关"),x+12,y+28,resumeWidth,20,enabled?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->attempt(()->{
            try{BuildAutoResume.configure(BuildProjects.scope(),!enabled);shell.rebuildPreservingFocus();}
            catch(Exception e){throw new IllegalStateException(e.getMessage(),e);}
        }));
        resume.active=connected;resume.tooltip("应用于当前 MC 账号在此服务器的所有建筑。重连后核对原乐魂和原单再续建；主动暂停会取消本轮续建。");
        if(observer!=null)settings.bindingButton(observer,"出窍观察 · ",x+16+resumeWidth,y+28,w-28-resumeWidth)
            .tooltip("点击后按新键。施工时按该键出窍，再按一次回到本体。");
        boolean debug=connected&&BuildProjects.data().buildDebug(BuildProjects.scope());
        var debugButton=shell.button("建造 Debug · "+(debug?"开":"关"),x+w-126,y+51,114,19,debug?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->attempt(()->{
            try{BuildProjects.data().buildDebug(BuildProjects.scope(),!debug);shell.rebuildPreservingFocus();}
            catch(Exception e){throw new IllegalStateException(e.getMessage(),e);}
        }));
        debugButton.active=connected;
        debugButton.tooltip("当前账号与服务器，下次开工或续建生效。逐刻记录耗时、坐标、操控与放置判断，仅保存在本地。按原始数据每 32 MiB 压缩分卷，保留所有分卷，可导出。剩余空间不足 1 GiB 时停止调试记录。");
        shell.button("好友二维码",x+12,y+74,100,20,HubButton.Variant.SECONDARY,()->shell.openModal(new BotQrModal(client)));
        var copy=shell.button("复制机器人 QQ",x+116,y+74,Math.min(122,w-140),20,HubButton.Variant.SECONDARY,()->shell.setClipboard(HubCloudApi.text(client.bot(),"qq","")));
        copy.active=!HubCloudApi.text(client.bot(),"qq","").isEmpty();
        int bindW=60,unbindW=52,editW=w-32-bindW-unbindW;
        shell.editBox("build-qq","你的 QQ 号",qq,x+12,y+118,editW,20,12,v->qq=v);
        var bind=shell.button("绑定 QQ",x+16+editW,y+118,bindW,20,HubButton.Variant.PRIMARY,()->attempt(()->client.bind(qq.strip())));
        var unbind=shell.button("解绑",x+w-12-unbindW,y+118,unbindW,20,HubButton.Variant.GHOST,()->attempt(client::unbind));
        bind.active=!client.busy()&&app.warehouse().loggedIn();unbind.active=bind.active&&!HubCloudApi.text(prefs,"qq","").isEmpty();
        if(!client.code().isEmpty()){
            shell.button("复制绑定码",x+w-172,y+141,72,20,HubButton.Variant.SECONDARY,()->copyBinding(false));
            shell.button("复制绑定指令",x+w-96,y+141,84,20,HubButton.Variant.PRIMARY,()->copyBinding(true))
                .tooltip("用申请绑定的 QQ 私聊机器人，粘贴并发送完整指令。");
        }
        var toggle=shell.button("大异常通知 · "+(alerts?"开":"关"),x+12,y+164,Math.min(144,w-100),20,alerts?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->{alerts=!alerts;shell.rebuildPreservingFocus();});
        toggle.tooltip("异常暂停、客户端停止上报，或施工及当前流程都无进展时私聊提醒。正常合成、收货、扫描、赶路有进展时不报停滞；同一停滞只提醒一次。");
        shell.editBox("build-idle","分钟",minutes,x+w-78,y+164,66,20,4,v->minutes=v);
        var save=shell.button("保存通知设置",x+12,y+190,112,20,HubButton.Variant.PRIMARY,()->attempt(()->client.configure(alerts,Integer.parseInt(minutes.strip()))));
        save.active=!client.busy()&&app.warehouse().loggedIn();
        var refresh=shell.button("刷新绑定状态",x+130,y+190,112,20,HubButton.Variant.SECONDARY,()->attempt(()->{loaded=false;client.refresh();}));
        refresh.active=save.active;
        revision=client.revision();
    }
    private void copyBinding(boolean command){
        String code=app.construction().code();
        if(code.isEmpty()){shell.showMessage("当前没有待确认的绑定码",true);return;}
        shell.setClipboard(command?"绑定 "+code:code);
        shell.showMessage(command?"绑定指令已复制，可粘贴到 QQ 私聊":"绑定码已复制",false);
    }
    void tick(){if(shell!=null&&revision!=app.construction().revision())shell.rebuildPreservingFocus();}
    void render(GuiGraphicsExtractor g,int x,int y,int w,int h){
        var font=Minecraft.getInstance().font;var client=app.construction();var prefs=client.preferences();
        HubTheme.card(g,font,x,y,w,h,null,null);
        String name=Minecraft.getInstance().player==null?"未进入服务器":Minecraft.getInstance().player.getGameProfile().name();
        HubTheme.text(g,font,"MC 账号 · "+name,x+12,y+10,w-144,HubTheme.TEXT);
        HubTheme.text(g,font,"机器人 QQ · "+HubCloudApi.text(client.bot(),"qq","读取中"),x+12,y+57,w-144,HubTheme.TEXT);
        String code=client.code();
        String binding=code.isEmpty()?"绑定 QQ · "+HubCloudApi.text(prefs,"qq","").replaceFirst("^$","未绑定")+" · 支持多个建筑":"请用 QQ "+client.candidate()+" 私聊机器人确认绑定";
        HubTheme.text(g,font,binding,x+12,y+102,w-24,HubTheme.MUTED);
        if(code.isEmpty())HubTheme.text(g,font,"无新方块且当前流程无进展时提醒（至少 1 分钟）",x+12,y+146,w-24,HubTheme.MUTED);
        else HubTheme.text(g,font,"绑定码 "+code,x+12,y+146,w-188,HubTheme.ACCENT);
        if(h>=236)HubTheme.text(g,font,client.status(),x+12,y+221,w-24,HubTheme.FAINT);
    }
    private static final class BotQrModal implements ModalDialog {
        private final HubConstruction client;
        BotQrModal(HubConstruction client){this.client=client;}
        public String title(){return "添加 QQ 机器人";}
        public int preferredWidth(){return 320;}
        public int preferredHeight(){return 310;}
        public void init(HubShellScreen shell,int x,int y,int w,int h){
            shell.button("复制 QQ",x+12,y+h-28,88,20,HubButton.Variant.SECONDARY,()->shell.setClipboard(HubCloudApi.text(client.bot(),"qq","")));
            shell.button("关闭",x+w-88,y+h-28,76,20,HubButton.Variant.GHOST,shell::closeModal);
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int w,int h){
            var info=client.bot();var font=Minecraft.getInstance().font;var rows=HubCloudApi.array(info,"qr");
            int size=rows.size();if(size>0&&size<=177){
                int scale=Math.max(1,Math.min((w-32)/(size+8),(h-88)/(size+8))),side=(size+8)*scale,left=x+(w-side)/2,top=y+10;
                g.fill(left,top,left+side,top+side,0xffffffff);
                for(int z=0;z<size;z++){
                    String row=rows.get(z).getAsString();
                    for(int col=0;col<Math.min(size,row.length());col++)if(row.charAt(col)=='1')
                        g.fill(left+(col+4)*scale,top+(z+4)*scale,left+(col+5)*scale,top+(z+5)*scale,0xff000000);
                }
            }
            HubTheme.text(g,font,"QQ · "+HubCloudApi.text(info,"qq","尚未获取"),x+12,y+h-61,w-24,HubTheme.TEXT);
            HubTheme.text(g,font,"使用手机 QQ 扫码，或搜索 QQ 号添加好友",x+12,y+h-46,w-24,HubTheme.MUTED);
        }
    }
}
