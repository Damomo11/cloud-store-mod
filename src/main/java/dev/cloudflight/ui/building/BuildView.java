package dev.cloudflight.ui.building;

import dev.cloudflight.*;
import dev.cloudflight.building.*;
import dev.cloudflight.ui.shell.*;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Beginner-friendly auto-building workbench: guided next step, root-cause conditions, clear material groups, responsive layout. */
public final class BuildView implements HubView {
    private static final int TAB_OVERVIEW = 0, TAB_CONDITIONS = 1, TAB_MATERIALS = 2;
    private HubShellScreen shell;
    private int left,top,w,h,page,rows,scroll,tab,checkTicks,visible,contentRows;
    private int dx,dw,headerY,bodyY,bodyH,footerY,heroH,listW;
    private boolean narrow,compact,hasBanner,showCraftHint,showPolicy;
    private int policyY,policyH,scopeY,scopeH,materialGridY,materialStride,materialTileH;
    private String selectedId="",message="",revision="";
    private String materialRefreshId="";
    private boolean hasEdits;
    private boolean messageError;
    private List<BuildProjectData.Project> projects=List.of();
    private List<String> blockers=List.of();
    private List<CheckEntry> displayedChecks=List.of();
    private int checkFailCount,checkPassCount,checkPendingCount;
    private record CheckEntry(String name,String state,String detail,String actionLabel,Runnable action){}
    private record MaterialRow(String label,int color,List<BuildMaterialPlan.Material> items){}
    private List<MaterialRow> materialGrid=List.of();
    private HubButton projection,refreshBtn,scanBtn,craftBtn,stopBtn,heroPrimaryBtn;
    private record HeroPlan(String title,String detail,String detail2,int border,int bg,int titleColor,String primaryLabel,HubButton.Variant primaryStyle,boolean primaryEnabled,String primaryTip,Runnable primaryAction,String secondaryLabel,Runnable secondaryAction){}
    private HeroPlan heroPlan;

    private HubButton button(String label,int x,int y,int width,HubButton.Variant style,Runnable action){return shell.button(label,x,y,width,20,style,action);}
    private void failure(Exception error){message=FlightClient.message(error);messageError=true;}
    private void attempt(Runnable action){try{action.run();message="";messageError=false;shell.rebuildPreservingFocus();}catch(RuntimeException e){failure(e);}}
    private void selectTab(int value){tab=Math.clamp(value,0,2);if(tab==TAB_MATERIALS)materialRefreshId="";scroll=0;saveView();shell.rebuildPreservingFocus();}
    private void saveView(){var state=shell.state();state.buildingTab=tab;state.buildingScroll=scroll;state.buildingListPage=page;state.buildingViewedProject=selectedId;}
    private boolean querying(){var job=BuildProjects.checking();return job!=null&&!job.done()&&job.projectId().equals(selectedId);}

    private void refreshState(){
        try{blockers=BuildProjects.blockers();}catch(RuntimeException e){blockers=List.of(FlightClient.message(e));}
        if(projection!=null&&!selectedId.isEmpty()){
            boolean loaded=BuildProjects.projectionLoaded(selectedId);
            projection.setMessage(Component.literal(loaded?"卸载投影":"载入投影"));
            var p=BuildProjects.data().get(selectedId);
            if(p!=null&&p.type()==BuildProjectData.Type.MAP_ART){projection.setMessage(Component.literal("条带投影"));projection.active=false;projection.tooltip("按施工进度载入当前地图画条带");}
            else {
                projection.active=!GhastBuilder.active()&&!querying();
                projection.tooltip(loaded?"隐藏世界中的工程投影（不删除工程）":"在世界中显示此工程的投影位置");
            }
        }
        if(refreshBtn!=null)refreshBtn.active=!querying()&&!BuildProjects.materialBusy();
        if(scanBtn!=null){scanBtn.active=!BuildProjects.materialBusy();scanBtn.setMessage(Component.literal(querying()?"取消检查":"重扫现场"));}
        if(craftBtn!=null&&!selectedId.isEmpty()){
            String why=BuildMaterialsModal.craftBlocker(selectedId,"");
            craftBtn.active=why.isEmpty();
            craftBtn.tooltip(why.isEmpty()?"逐项核对回仓，跳过明确失败的材料，继续合成其余缺料。不自动取货。":why);
        }
        if(stopBtn!=null)stopBtn.active=BuildProjects.materialBusy();
        if(heroPrimaryBtn!=null&&heroPlan!=null){boolean syncing=BuildProjects.syncStarting(selectedId);heroPrimaryBtn.active=!syncing&&heroPlan.primaryEnabled();heroPrimaryBtn.setMessage(Component.literal(syncing?"正在同步并确认施工账号…":heroPlan.primaryLabel()));}
    }

    private void runCheck(boolean fullScan){
        try{
            if(fullScan){
                if(querying()){BuildProjects.cancelCheck();message="已取消检查，未提交任何订单";}
                else{BuildProjects.beginCheck();message="正在重新扫描建筑现场与云仓库存，已有数据仍可查看";}
            }else{
                BuildProjects.prepareCheck();message="正在后台刷新条件与云仓材料，已有结果保留";
            }
            messageError=false;refreshState();
        }catch(Exception e){failure(e);}
    }

    private void triggerHeroPrimary(){
        if(heroPlan!=null&&heroPlan.primaryAction()!=null){
            try{heroPlan.primaryAction().run();refreshState();}
            catch(Exception e){failure(e);refreshState();}
        }
    }

    private List<BuildMaterialPlan.Material> materials(){
        if(selectedId.isEmpty())return List.of();
        try{return BuildProjects.materialRows(selectedId);}catch(RuntimeException e){failure(e);return List.of();}
    }

    private void computeChecks(BuildProjectData.Project p){
        if(p==null){displayedChecks=List.of();checkFailCount=checkPassCount=checkPendingCount=0;return;}
        var raw=BuildInfoModal.checklist(BuildProjects.checkRows(p.id()),BuildProjects.data().check(p.id()).has("summary"),blockers);
        checkPassCount=(int)raw.stream().filter(r->r.state().equals("通过")).count();
        checkPendingCount=(int)raw.stream().filter(r->!r.state().equals("通过")&&!r.state().equals("未通过")).count();
        boolean showAll=shell.state().buildingShowAllChecks;
        var map=new LinkedHashMap<String,BuildStartCheck.Row>();
        for(var r:raw)map.putIfAbsent(r.name(),r);
        boolean ghastFailed=isFailed(map.get("乐魂位置"));
        boolean harnessFailed=isFailed(map.get("挽具附魔"));
        boolean chestFailed=isFailed(map.get("胸部装备"));
        boolean reachFailed=isFailed(map.get("实际交互距离"));
        boolean loginFailed=isFailed(map.get("云仓登录"));
        boolean defaultFailed=isFailed(map.get("默认仓库"));
        var failedNames=new HashSet<String>();
        for(var r:raw)if(r.state().equals("未通过")&&!r.name().equals("当前条件"))failedNames.add(r.name());

        var list=new ArrayList<CheckEntry>();
        int rootFails=0;
        for(var r:raw){
            boolean fail=r.state().equals("未通过");
            boolean pass=r.state().equals("通过");
            if(fail&&r.name().equals("当前条件")&&coveredByNamedCheck(r.detail(),failedNames))continue;
            if(!showAll){
                if(pass)continue;
                if(!fail)continue;
                if(ghastFailed&&r.name().equals("挽具附魔"))continue;
                if(chestFailed&&r.name().equals("实际交互距离"))continue;
                if(loginFailed&&r.name().equals("默认仓库"))continue;
            }
            String detail=r.detail();
            if(!showAll&&fail){
                if(r.name().equals("乐魂位置")&&harnessFailed)detail=detail+" · 需同时配安宁 I、稚形 III 挽具";
                if(r.name().equals("胸部装备")&&reachFailed){
                    var reach=map.get("实际交互距离");
                    detail=detail+"（当前交互距离 "+(reach==null?"不足 6.5 格":reach.detail())+"）";
                }
                if(r.name().equals("云仓登录")&&defaultFailed)detail="请先登录云仓并选择默认仓库";
            }
            String actionLabel="";Runnable action=null;
            if(fail&&(r.name().equals("云仓登录")||r.name().equals("默认仓库"))){
                actionLabel="去登录 →";action=()->shell.openTab(NavTab.WAREHOUSE);
            }else if(fail&&r.name().equals("云仓材料")){
                actionLabel="看缺料 →";action=()->{shell.state().buildingOnlyMissing=true;selectTab(TAB_MATERIALS);};
            }
            list.add(new CheckEntry(r.name(),r.state(),detail,actionLabel,action));
            if(fail)rootFails++;
        }
        // Compute logical root fail count even when showAll is true
        if(showAll){
            rootFails=0;
            for(var r:raw){
                if(!r.state().equals("未通过"))continue;
                if(r.name().equals("当前条件")&&coveredByNamedCheck(r.detail(),failedNames))continue;
                if(ghastFailed&&r.name().equals("挽具附魔"))continue;
                if(chestFailed&&r.name().equals("实际交互距离"))continue;
                if(loginFailed&&r.name().equals("默认仓库"))continue;
                rootFails++;
            }
        }
        checkFailCount=rootFails;
        if(!showAll&&checkPendingCount>0){
            list.add(new CheckEntry("其余 "+checkPendingCount+" 项待检查","提示","点击右上角“显示全部”可查看完整检测清单","",null));
        }
        if(!showAll&&list.isEmpty()){
            list.add(new CheckEntry("所有开工条件已就绪","通过","当前已通过 "+checkPassCount+" 项检查，可回到概览或材料页开工","",null));
        }
        displayedChecks=List.copyOf(list);
    }
    private static boolean isFailed(BuildStartCheck.Row r){return r!=null&&r.state().equals("未通过");}
    private static boolean coveredByNamedCheck(String blocker,Set<String> failedNames){
        if(blocker==null||blocker.isEmpty())return true;
        if(failedNames.contains("乐魂位置")&&blocker.contains("乐魂驾驶位"))return true;
        if(failedNames.contains("挽具附魔")&&blocker.contains("挽具"))return true;
        if(failedNames.contains("胸部装备")&&(blocker.contains("胸甲")||blocker.contains("鞘翅")))return true;
        if(failedNames.contains("实际交互距离")&&blocker.contains("交互距离"))return true;
        if(failedNames.contains("云仓登录")&&blocker.contains("登录云仓"))return true;
        if(failedNames.contains("默认仓库")&&blocker.contains("默认仓库"))return true;
        if(failedNames.contains("建材空间")&&(blocker.contains("27 个空格")||blocker.contains("27 格")))return true;
        if(failedNames.contains("角色安全")&&(blocker.contains("生命值")||blocker.contains("食物")))return true;
        if(failedNames.contains("背包窗口与光标")&&blocker.contains("鼠标上的物品"))return true;
        if(failedNames.contains("其他自动任务")&&(blocker.contains("自动飞行")||blocker.contains("修装备")))return true;
        if(failedNames.contains("服务器与维度")&&blocker.contains("所在维度"))return true;
        if(failedNames.contains("云仓合成回执")&&blocker.contains("合成回执"))return true;
        return false;
    }

    private HeroPlan buildHeroPlan(BuildProjectData.Project p){
        var next=BuildProjects.workflow();
        var cloud=FlightClient.instance().warehouse();
        var list=materials();
        long missingCount=list.stream().filter(r->r.missing()>0).count();
        long craftableCount=list.stream().filter(r->r.craftable(cloud.owner())).count();
        var topMissing=list.stream().filter(r->r.missing()>0&&!r.craftable(cloud.owner())).findFirst().orElse(null);

        if(querying()){
            return new HeroPlan("正在检查现场与云仓材料…",BuildProjects.checking().status(),"检查在后台进行，关闭页面不会中断",
                HubTheme.ACCENT_BORDER,HubTheme.CARD,HubTheme.ACCENT,"取消检查",HubButton.Variant.SECONDARY,true,"取消本次只读检查，不会提交任何订单",
                ()->runCheck(true),"",null);
        }
        if(BuildProjects.materialBusy()){
            return new HeroPlan("正在云仓合成缺料",BuildProjects.materialStatus(p.id()),"完成后会自动核对库存，不会自动取货",
                HubTheme.ACCENT_BORDER,HubTheme.CARD,HubTheme.ACCENT,"停止后续",HubButton.Variant.SECONDARY,true,"停止队列中剩余的合成项；已提交给机器人的任务仍需核对",
                ()->attempt(BuildProjects::stopMaterialWork),"查看材料",()->selectTab(TAB_MATERIALS));
        }
        if(BuildProjects.materialPending(p.id())){
            return new HeroPlan("先核对上次合成结果",BuildProjects.materialStatus(p.id()),"为避免重复下单，请先刷新库存并确认原任务状态",
                HubTheme.WARN_BORDER,HubTheme.WARN_BG,HubTheme.WARN,"核对上次合成",HubButton.Variant.PRIMARY,true,"确认机器人原任务是否结束；不会重复下单",
                ()->BuildMaterialsModal.confirmOriginal(shell,p.id()),"刷新库存",()->runCheck(false));
        }
        if(p.unresolvedOrder()){
            boolean can=blockers.isEmpty();
            return new HeroPlan("先核对未结清的原取货单",can?"在绑定乐魂上核对收货记录，结清后按当前背包备料":"请先解决："+blockers.getFirst(),"系统已锁定原单，不会重复取货",
                HubTheme.WARN_BORDER,HubTheme.WARN_BG,HubTheme.WARN,can?"核对原单并继续":"查看未满足条件",HubButton.Variant.PRIMARY,true,next.hint(),
                ()->{if(can)resumeOriginal(p.id());else selectTab(TAB_CONDITIONS);},"原单明细",()->shell.openModal(new BuildDeliveryModal(p.id())));
        }
        if(p.buildingState()==BuildProjectData.BuildingState.COMPLETE){
            if(p.remaining()>0 && next.action()!=BuildWorkflow.Action.REPAIR)return new HeroPlan("施工流程结束 · 遗留 "+p.remaining()+" 处",p.status(),"遗留位置已记录，不再自动回头；可查看记录或只读复核现场",
                HubTheme.WARN_BORDER,HubTheme.WARN_BG,HubTheme.WARN,"查看遗留记录",HubButton.Variant.SECONDARY,true,"查看坐标及未放置原因",
                ()->shell.openModal(new BuildInfoModal(p.id(),BuildInfoModal.Mode.LOG)),"只读复核",()->runCheck(true));
            if(next.action()==BuildWorkflow.Action.REPAIR){
                return new HeroPlan("复核发现剩余缺块",next.hint(),"点击后重新核料并自动修补缺块",
                    HubTheme.ACCENT_BORDER,HubTheme.CARD,HubTheme.ACCENT,"修补发现的缺块",HubButton.Variant.PRIMARY,true,next.hint(),
                    this::tryStart,"",null);
            }
            return new HeroPlan("建筑已建造完成","如发现局部漏放，可点击只读复核现场","复核不会自动补货或修补，由你决定是否修补",
                HubTheme.SUCCESS,HubTheme.SUCCESS_BG,HubTheme.SUCCESS,"复核是否缺块",HubButton.Variant.SECONDARY,true,next.hint(),
                ()->runCheck(true),"",null);
        }
        if(!blockers.isEmpty()){
            int count=Math.max(1,checkFailCount);
            String line1="• "+displayedChecks.stream().filter(c->c.state().equals("未通过")).map(c->c.name()+"："+c.detail()).findFirst().orElse(blockers.getFirst());
            String line2=displayedChecks.stream().filter(c->c.state().equals("未通过")).skip(1).map(c->"• "+c.name()+"："+c.detail()).findFirst().orElse(missingCount>0?"• 同时缺少 "+missingCount+" 种建材，可切到材料页处理":"解决以上条件即可准备开工");
            if(!cloud.loggedIn()){
                return new HeroPlan("准备中 · 还差 "+count+" 项开工条件",line1,line2,
                    HubTheme.DANGER_BORDER,HubTheme.CARD,HubTheme.DANGER,"去登录云仓",HubButton.Variant.PRIMARY,true,"跳转到云端仓库页面登录账号",
                    ()->shell.openTab(NavTab.WAREHOUSE),"查看全部条件",()->selectTab(TAB_CONDITIONS));
            }
            return new HeroPlan("准备中 · 还差 "+count+" 项开工条件",line1,line2,
                HubTheme.DANGER_BORDER,HubTheme.CARD,HubTheme.DANGER,"去处理条件 ("+count+")",HubButton.Variant.PRIMARY,true,"切换到条件清单逐项查看如何解决",
                ()->selectTab(TAB_CONDITIONS),"刷新检查",()->runCheck(false));
        }
        if(next.action()==BuildWorkflow.Action.START||next.action()==BuildWorkflow.Action.RESUME){
            String label=next.action()==BuildWorkflow.Action.START?"开始自动建造":"继续自动建造";
            var stop=BuildProjects.data().interruption(p.id());
            if(p.phase().equals("paused")&&stop!=null&&Set.of("本轮分块已完成","本轮楼层已完成").contains(stop.advice().title()))
                return new HeroPlan(stop.advice().title(),stop.reason(),stop.advice().next(),HubTheme.ACCENT_BORDER,HubTheme.CARD,HubTheme.ACCENT,
                    label,HubButton.Variant.PRIMARY,true,stop.advice().next(),this::tryStart,"查看材料",()->selectTab(TAB_MATERIALS));
            if(missingCount>0)return new HeroPlan("缺料警告 · 可先施工",missingCount+" 种材料存在缺口；先使用当前可用材料","施工时按路线合成和补货，实际用料不足且无法补齐时自动暂停",
                HubTheme.WARN_BORDER,HubTheme.WARN_BG,HubTheme.WARN,label,HubButton.Variant.PRIMARY,true,next.hint(),
                this::tryStart,"查看缺料",()->{shell.state().buildingOnlyMissing=true;selectTab(TAB_MATERIALS);});
            return new HeroPlan("一切就绪，可以立即开工","开工后会自动关闭面板并切回游戏画面",BuildInput.backgroundLabel()+" 环视 · "+BuildInput.observeLabel()+" 出窍 · B 本批后暂停 · Esc 暂停",
                HubTheme.SUCCESS,HubTheme.SUCCESS_BG,HubTheme.SUCCESS,label,HubButton.Variant.PRIMARY,true,next.hint(),
                this::tryStart,"",null);
        }
        var checked=BuildProjects.data().check(p.id());
        boolean stockFresh=BuildProjects.reusableCheck(p.id())&&BuildCheckCache.stock(checked,p.scope(),cloud.owner(),BuildProjects.zonePolicy(p.id()));
        if(stockFresh&&missingCount>0){
            if(craftableCount>0){
                String why=BuildMaterialsModal.craftBlocker(p.id(),"");
                return new HeroPlan("条件已齐，还缺 "+missingCount+" 种材料","其中 "+craftableCount+" 种可交由云仓机器人自动合成",topMissing==null?"合成完成后即可直接开工":"另有 "+BuildMaterialsModal.display(topMissing)+" ×"+HubTheme.compactCount(topMissing.missing())+" 等需人工补货",
                    HubTheme.WARN_BORDER,HubTheme.CARD,HubTheme.WARN,"一键合成缺料 ("+craftableCount+")",HubButton.Variant.PRIMARY,why.isEmpty(),why.isEmpty()?"交由云仓机器人逐项合成可合成的缺料":why,
                    ()->{try{BuildProjects.craftMaterials(p.id(),"");message="已发起云仓合成队列";messageError=false;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}},"查看缺料",()->{shell.state().buildingOnlyMissing=true;selectTab(TAB_MATERIALS);});
            }
            String sample=topMissing==null?"查看材料页了解缺口":"例如 "+BuildMaterialsModal.display(topMissing)+" 缺 "+HubTheme.compactCount(topMissing.missing())+"，可一键发 QQ 补货提醒";
            return new HeroPlan("条件已齐，还缺 "+missingCount+" 种材料需补货",sample,"补齐材料后点击刷新即可开工",
                HubTheme.DANGER_BORDER,HubTheme.CARD,HubTheme.DANGER,"查看缺料并通知补货",HubButton.Variant.PRIMARY,true,"打开材料页并只看缺料项",
                ()->{shell.state().buildingOnlyMissing=true;selectTab(TAB_MATERIALS);},"刷新库存",()->runCheck(false));
        }
        return new HeroPlan(p.buildingState()==BuildProjectData.BuildingState.SHELVED?"工程已搁置 · 需先复核":"第 2 步：检查现场与云仓材料","只读核对投影剩余方块与云仓库存，不会提交任何订单","检查通过后此按钮会变为“开始自动建造”",
            HubTheme.ACCENT_BORDER,HubTheme.CARD,HubTheme.ACCENT,"检查材料与现场",HubButton.Variant.PRIMARY,true,next.hint(),
            ()->runCheck(false),"",null);
    }

    private void resumeOriginal(String id){
        try{
            if(BuildProjects.pendingSupply(id)==null)throw new IllegalStateException("原取货单已经结清，请刷新工程状态");
            BuildProjects.resume(id);message="";messageError=false;
        }catch(Exception e){failure(e);}
    }
    private void tryStart(){
        try{BuildProjects.resumeSelected();message="";messageError=false;}
        catch(Exception e){failure(e);}
    }

    @Override public void init(HubShellScreen shell,int x,int y,int width,int height){
        this.shell=shell;left=x;top=y;w=width;h=height;
        projection=refreshBtn=scanBtn=craftBtn=stopBtn=heroPrimaryBtn=null;heroPlan=null;
        if (!BuildProjects.supported()) {
            int guideX = left + Math.max(10, (w - 480) / 2);
            button("前往插件管理一键安装 →", guideX + 12, top + 80, Math.min(186, w - 46), HubButton.Variant.PRIMARY,
                () -> shell.openTab(NavTab.MODS)).tooltip("打开插件目录，查看当前 Minecraft 版本可用的建造模组。安装变更重启后生效。");
            return;
        }
        var state=shell.state();projects=BuildProjects.list();var selected=BuildProjects.selected();selectedId=selected==null?"":selected.id();
        if(!selectedId.equals(state.buildingViewedProject)){state.buildingTab=state.buildingScroll=0;materialGrid=List.of();}
        tab=Math.clamp(state.buildingTab,0,2);scroll=state.buildingScroll;page=state.buildingListPage;
        if(tab==TAB_MATERIALS&&selected!=null&&!selectedId.equals(materialRefreshId)&&!GhastBuilder.active()&&!BuildProjects.materialBusy()){
            materialRefreshId=selectedId;try{BuildProjects.ensureMaterials(selectedId);}catch(Exception e){failure(e);}
        }
        if(!BuildProjects.warning().isEmpty()){message=BuildProjects.warning();messageError=true;}
        if(selected!=null)BuildProjects.requestHistory(selectedId);

        narrow=w<540;
        compact=h<235&&selected!=null;
        showPolicy=selected!=null&&selected.type()==BuildProjectData.Type.BUILDING;
        if(!narrow){
            listW=Math.min(184,Math.max(138,w/4));
            int sbW=listW-4;
            button("+ 新建建筑",left+10,top+10,sbW,projects.isEmpty()?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->shell.openModal(new BuildCreateModal())).tooltip("选择普通建筑投影或本地立体地图画");
            int listTop=top+38,archiveY=top+h-30,syncY=archiveY-24,listAreaH=Math.max(34,syncY-listTop-6);
            int maxRows=Math.max(1,listAreaH/34);
            boolean needPager=projects.size()>maxRows;
            rows=needPager?Math.max(1,(listAreaH-24)/34):maxRows;
            page=Math.clamp(page,0,Math.max(0,(projects.size()-1)/Math.max(1,rows)));
            for(int i=0;i<rows&&page*rows+i<projects.size();i++){
                var p=projects.get(page*rows+i);
                boolean active=p.id().equals(selectedId);
                var btn=shell.button(p.name(),left+10,listTop+i*34,sbW,28,active?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                    try{BuildProjects.select(p.id());message="";messageError=false;shell.rebuildPreservingFocus();}catch(Exception e){failure(e);}
                });
                var st=p.buildingState();
                btn.badge(shortState(st),stateBg(st),stateColor(st));
                btn.tooltip(p.name()+"\n状态："+p.stateLabel()+(p.status().isEmpty()?"":"\n"+p.status()));
            }
            if(needPager){
                int pw=(sbW-4)/2,py=syncY-24;
                var prev=shell.button("上一页",left+10,py,pw,18,HubButton.Variant.GHOST,()->{page--;saveView();shell.rebuildPreservingFocus();});prev.active=page>0;
                var next=shell.button("下一页",left+14+pw,py,sbW-pw-4,18,HubButton.Variant.GHOST,()->{page++;saveView();shell.rebuildPreservingFocus();});next.active=(page+1)*rows<projects.size();
            }
            button("同步建筑",left+10,syncY,sbW,HubButton.Variant.SECONDARY,()->{BuildProjects.synchronize();message=BuildProjects.syncStatus();messageError=false;}).tooltip(BuildProjects.syncStatus());
            button("云端施工档案",left+10,archiveY,sbW,HubButton.Variant.GHOST,()->shell.openModal(new BuildRecordsModal())).tooltip("查看历史施工统计与每日记录");
            dx=left+listW+22;dw=w-listW-32;headerY=top+10;
        }else{
            dx=left+8;dw=w-16;headerY=top+34;
            if(compact){
                headerY=top+3;
                int pickerW=dw-250;
                button(selected.name(),dx,headerY,pickerW,HubButton.Variant.SECONDARY,this::openProjectPicker)
                    .chevron(true).tooltip(selected.name()+" · "+selected.stateLabel());
                button("+ 新建",dx+pickerW+4,headerY,52,HubButton.Variant.GHOST,()->shell.openModal(new BuildCreateModal()));
            }else if(projects.isEmpty()){
                int newW=Math.min(136,dw-82);
                button("+ 新建建筑",dx,top+8,newW,HubButton.Variant.PRIMARY,()->shell.openModal(new BuildCreateModal()));
                button("云端档案",dx+dw-76,top+8,76,HubButton.Variant.GHOST,()->shell.openModal(new BuildRecordsModal()));
            }else{
                int newW=dw<360?52:66,arcW=dw<380?0:62;
                int pickerW=dw-newW-(arcW>0?arcW+8:4);
                var picker=button((selected==null?"选择建筑":selected.name())+" ("+projects.size()+")",dx,top+8,pickerW,HubButton.Variant.SECONDARY,this::openProjectPicker);
                picker.chevron(true);
                picker.tooltip("点击切换建筑工程或查看云端档案");
                button(dw<360?"+ 新建":"+ 新建",dx+pickerW+4,top+8,newW,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildCreateModal()));
                if(arcW>0)button("云端档案",dx+dw-arcW,top+8,arcW,HubButton.Variant.GHOST,()->shell.openModal(new BuildRecordsModal()));
            }
        }

        if(selected==null){
            int btnY=top+h-38;
            boolean loggedIn=FlightClient.instance().warehouse().loggedIn();
            int createW=Math.min(188,loggedIn?dw-24:(dw-32)/2+20);
            heroPrimaryBtn=button("+ 新建建筑工程",dx+12,btnY,createW,HubButton.Variant.PRIMARY,()->shell.openModal(new BuildCreateModal()));
            if(!loggedIn&&dw-createW-36>=88){
                button("去登录云仓",dx+18+createW,btnY,Math.min(112,dw-createW-30),HubButton.Variant.SECONDARY,()->shell.openTab(NavTab.WAREHOUSE));
            }
            refreshState();saveView();return;
        }

        try{blockers=BuildProjects.blockers();}catch(RuntimeException e){blockers=List.of(FlightClient.message(e));}
        computeChecks(selected);
        var list=materials();
        long missingCount=list.stream().filter(r->r.missing()>0).count();
        long craftableCount=list.stream().filter(r->r.craftable(FlightClient.instance().warehouse().owner())).count();

        // Header right utility controls
        int moreW=52,projW=dw<320?58:66;
        projection=button("载入投影",dx+dw-moreW-4-projW,headerY,projW,HubButton.Variant.SECONDARY,()->{try{BuildProjects.toggleProjection(selectedId);refreshState();}catch(Exception e){failure(e);}});
        button("更多 ▾",dx+dw-moreW,headerY,moreW,HubButton.Variant.GHOST,()->openProjectMenu(selected)).tooltip("工程详情日志、搁置或删除建筑");

        var type=button(selected.type().label,compact&&narrow?dx+dw-190:dx,headerY,compact&&narrow?66:Math.min(100,dw-projW-moreW-12),HubButton.Variant.SECONDARY,()->shell.openModal(new BuildTypeModal(selected.id())));
        type.tooltip("建筑类型 · 点击查看或切换普通建筑与立体地图画");

        // 3 clear workflow tabs with live count badges
        int tabY=headerY+(compact?22:25),tabW=(dw-8)/3;
        String[] tabNames={"概览","条件","材料"};
        for(int i=0;i<3;i++){
            int idx=i;
            int tw=i==2?dw-2*(tabW+4):tabW;
            var tb=button(tabNames[i],dx+i*(tabW+4),tabY,tw,tab==i?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->selectTab(idx));
            if(i==TAB_CONDITIONS){
                if(checkFailCount>0)tb.badge("差"+checkFailCount,HubTheme.DANGER_BG,HubTheme.DANGER);
                else if(checkPassCount>0)tb.badge("✓",HubTheme.SUCCESS_BG,HubTheme.SUCCESS);
            }else if(i==TAB_MATERIALS){
                if(missingCount>0)tb.badge("缺"+missingCount,craftableCount==missingCount?HubTheme.WARN_BG:HubTheme.DANGER_BG,craftableCount==missingCount?HubTheme.WARN:HubTheme.DANGER);
                else if(!list.isEmpty())tb.badge("✓",HubTheme.SUCCESS_BG,HubTheme.SUCCESS);
            }
            tb.tooltip("切换标签查看已有数据，不会自动下单或重扫现场");
        }

        // Contextual persistent alert banner on non-overview tabs (overview already shows it in Hero Card)
        hasBanner=tab!=TAB_OVERVIEW&&(BuildProjects.materialBusy()||BuildProjects.materialPending(selectedId)||selected.unresolvedOrder());
        int bannerY=tabY+(compact?22:25);
        int bannerH=compact?20:26,bannerPad=compact?1:4;
        if(hasBanner){
            int bw=68;
            if(BuildProjects.materialBusy()){
                stopBtn=shell.button("停止后续",dx+dw-bw-6,bannerY+bannerPad,bw,18,HubButton.Variant.SECONDARY,()->attempt(BuildProjects::stopMaterialWork));
            }else if(BuildProjects.materialPending(selectedId)){
                shell.button("核对结果",dx+dw-bw-6,bannerY+bannerPad,bw,18,HubButton.Variant.PRIMARY,()->BuildMaterialsModal.confirmOriginal(shell,selectedId));
            }else{
                shell.button("查看详情",dx+dw-bw-6,bannerY+bannerPad,bw,18,HubButton.Variant.SECONDARY,()->shell.openModal(new BuildInfoModal(selectedId,BuildInfoModal.Mode.DETAILS)));
            }
        }

        bodyY=hasBanner?bannerY+bannerH+3:tabY+(compact?22:26);
        footerY=top+h-(compact?21:26);
        bodyH=Math.max(40,footerY-bodyY-6);

        if(tab==TAB_OVERVIEW)initOverview(selected);
        else if(tab==TAB_CONDITIONS)initConditions(selected);
        else initMaterials(selected,list,missingCount,craftableCount);

        refreshState();saveView();
    }

    private void initOverview(BuildProjectData.Project selected){
        heroPlan=buildHeroPlan(selected);
        heroH=compact?30:bodyH>=250||!showPolicy&&bodyH>=168?92:58;
        int btnY=bodyY+heroH-(compact?25:24);
        boolean hasSec=!heroPlan.secondaryLabel().isEmpty()&&heroPlan.secondaryAction()!=null;
        int pW=Math.min(compact?126:156,hasSec?(dw-32)/2+16:dw-24);
        int sW=hasSec?Math.min(compact?78:110,dw-28-pW):0;
        int rightEdge=dx+dw-10;
        heroPrimaryBtn=button(heroPlan.primaryLabel(),rightEdge-pW,btnY,pW,heroPlan.primaryStyle(),this::triggerHeroPrimary);
        heroPrimaryBtn.active=heroPlan.primaryEnabled();
        heroPrimaryBtn.tooltip(heroPlan.primaryTip());
        if(hasSec&&sW>=56){
            button(heroPlan.secondaryLabel(),rightEdge-pW-6-sW,btnY,sW,HubButton.Variant.SECONDARY,heroPlan.secondaryAction());
        }
        heroTextWidth=compact?rightEdge-pW-(hasSec&&sW>=56?sW+6:0)-dx-19:dw-24;
        policyY=bodyY+heroH+(compact?3:6);policyH=showPolicy?(compact?55:74):0;
        if(showPolicy)initZonePolicy(selected);
        int scanW=dw<340?64:74,refW=dw<340?64:74;
        scanBtn=button("重扫现场",dx+dw-scanW,footerY,scanW,HubButton.Variant.GHOST,()->runCheck(true));
        scanBtn.tooltip("重新扫描建筑投影范围内所有方块（改动过建筑或投影后使用）");
        refreshBtn=button("刷新状态",dx+dw-scanW-6-refW,footerY,refW,HubButton.Variant.SECONDARY,()->runCheck(false));
        refreshBtn.tooltip("复用有效现场，快速刷新云仓库存与开工条件");
    }

    private int heroTextWidth,scopeTextX,scopeTextY;
    private void changePolicy(String id,BuildProjectData.ZonePolicy policy){
        try{
            if(!id.equals(selectedId))return;
            boolean rangeChanged=!BuildProjects.zonePolicy(id).sameMaterialRange(policy);
            BuildProjects.setZonePolicy(id,policy);
            message=rangeChanged?"备料范围已保存，请刷新库存":"建造节奏已保存";messageError=false;
            if(rangeChanged)scroll=0;
            saveView();shell.rebuildPreservingFocus();
        }catch(Exception error){failure(error);}
    }
    private void initZonePolicy(BuildProjectData.Project project){
        String id=project.id();var policy=BuildProjects.zonePolicy(id);boolean editable=BuildProjects.canSetZonePolicy(id);
        int inset=dx+8,axis=dx+174,paceY=policyY+(compact?19:24),rangeY=policyY+(compact?37:48),controlH=compact?16:20;
        boolean layers=policy.buildByLayers();
        var toggle=shell.widget(new ToggleSwitch("连续建造",inset,paceY+(controlH-15)/2,policy.continuousZones(),()->changePolicy(id,
            policy.withBuild(layers,!policy.continuousZones(),policy.buildZoneLimit()))));
        toggle.active=editable;toggle.tooltip(editable?"关闭后每次完成一"+(layers?"层":"个分块")+"就暂停。开启后可指定数量，0 为不限":"暂停施工并结清合成任务后可以修改");
        for(boolean byLayer:new boolean[]{false,true}){
            var unit=shell.button(byLayer?"按层建":"按区建",dx+(byLayer?125:78),paceY,45,controlH,
                layers==byLayer?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->changePolicy(id,
                    policy.withBuild(byLayer,policy.continuousZones(),policy.buildZoneLimit())));
            unit.active=editable;
            unit.tooltip(byLayer?"每个有待建目标的 Y 层算一次，完成本层各区、接缝和到期补放后计数":"以一个 64×64 层区为单位计数");
        }
        if(policy.continuousZones()){
            stepper(axis,paceY,controlH,policy.buildZoneLimit(),0,editable,layers?"建造层数":"建造分块数",value->changePolicy(id,
                policy.withBuild(layers,true,value)));
            var unlimited=shell.button("不限",axis+89,paceY,36,controlH,HubButton.Variant.GHOST,()->changePolicy(id,
                policy.withBuild(layers,true,0)));
            unlimited.active=editable&&policy.buildZoneLimit()!=0;unlimited.tooltip("取消本轮建造限额，连续建造至完工");
        }
        initScopeControls(id,policy,inset,rangeY,controlH,editable);
        if(project.journals().isEmpty()){
            var start=BuildProjects.data().startLayer(id);
            var button=shell.button(start==null?"起始层：自动(minY)":"起始层：Y"+start,dx+dw-137,policyY+2,129,compact?16:19,HubButton.Variant.SECONDARY,
                ()->openStartLayer(project,start,shell::closeModal));
            button.active=editable&&!project.unresolvedOrder();button.tooltip("首次开工前可指定 Y；低于起始层的方块不进入施工");
        }
    }
    private void initScopeControls(String id,BuildProjectData.ZonePolicy policy,int controlX,int controlY,int controlH,boolean editable){
        for(int index=0;index<3;index++){
            boolean zones=index==1,layers=index==2,chosen=policy.materialByZones()==zones&&policy.materialByLayers()==layers;
            var mode=shell.button(layers?"按层":zones?"按分块":"全工程",controlX+index*54,controlY,layers?40:52,controlH,
                chosen?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->changePolicy(id,
                    policy.withMaterials(zones,layers,layers&&!chosen?1:policy.materialZoneCount())));
            mode.active=editable;mode.tooltip((layers?"从续建进度开始，核对接下来指定层数的剩余用料":zones?"按接下来的 64×64 层区核料":"按整座工程核料")
                +(chosen&&policy.scopedMaterials()?"\n"+BuildMaterialsModal.scopeSummary(id,false):"")+(editable?"":"\n暂停施工并结清合成后可修改"));
        }
        if(policy.scopedMaterials())stepper(controlX+154,controlY,controlH,policy.materialZoneCount(),1,editable,policy.materialByLayers()?"备料层数":"备料分块数",value->changePolicy(id,
            policy.withMaterials(policy.materialByZones(),policy.materialByLayers(),value)));
    }
    private void stepper(int controlX,int controlY,int height,int value,int min,boolean editable,String label,java.util.function.IntConsumer save){
        var minus=shell.button("−",controlX,controlY,22,height,HubButton.Variant.SECONDARY,()->save.accept(value-1));
        var plus=shell.button("+",controlX+64,controlY,22,height,HubButton.Variant.SECONDARY,()->save.accept(value+1));
        minus.active=editable&&value>min;plus.active=editable&&value<256;
        minus.tooltip(label+"减一（最少 "+(min==0?"不限":min)+"）");plus.tooltip(label+"加一（最多 256）");
    }
    private static void renderStepValue(GuiGraphicsExtractor graphics,net.minecraft.client.gui.Font font,int controlX,int controlY,int height,int value){
        HubTheme.panel(graphics,controlX+25,controlY,36,height,HubTheme.CARD_ALT,HubTheme.BORDER);
        HubTheme.textCenter(graphics,font,value==0?"不限":Integer.toString(value),controlX+43,controlY+(height-8)/2,HubTheme.ACCENT_TEXT);
    }

    private void initConditions(BuildProjectData.Project selected){
        boolean showAll=shell.state().buildingShowAllChecks;
        int totalAll=checkFailCount+checkPassCount+checkPendingCount;
        int toggleW=Math.min(112,dw/2);
        button(showAll?"只看待处理":"显示全部 ("+totalAll+")",dx+dw-toggleW,bodyY,toggleW,HubButton.Variant.GHOST,()->{
            shell.state().buildingShowAllChecks=!showAll;scroll=0;saveView();shell.rebuildPreservingFocus();
        }).tooltip(showAll?"折叠已通过项和待检测项，只看当前需要解决的根因":"展开查看全部检测项（含已通过和待检测）");

        int listY=bodyY+24,listH=Math.max(36,footerY-listY-6);
        int stride=38;
        visible=Math.max(1,listH/stride);
        contentRows=displayedChecks.size();
        scroll=Math.clamp(scroll,0,Math.max(0,contentRows-visible));
        for(int i=0;i<visible&&i+scroll<displayedChecks.size();i++){
            var row=displayedChecks.get(i+scroll);
            if(!row.actionLabel().isEmpty()&&row.action()!=null){
                int aw=Math.min(78,dw/3);
                shell.button(row.actionLabel(),dx+dw-aw-6,listY+i*stride+8,aw,18,row.state().equals("未通过")?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,row.action());
            }
        }
        int refW=dw<340?64:74,scanW=dw<340?64:74,rawW=Math.min(92,dw-refW-scanW-12);
        refreshBtn=button("刷新检查",dx,footerY,refW,HubButton.Variant.SECONDARY,()->runCheck(false));
        refreshBtn.tooltip("刷新装备、背包、云仓状态与库存");
        scanBtn=button("重扫现场",dx+refW+6,footerY,scanW,HubButton.Variant.GHOST,()->runCheck(true));
        scanBtn.tooltip("重新扫描投影区域内的方块（只读，不下单）");
        if(rawW>=60){
            button("完整检测清单",dx+dw-rawW,footerY,rawW,HubButton.Variant.GHOST,()->shell.openModal(new BuildInfoModal(selectedId,BuildInfoModal.Mode.CHECK))).tooltip("打开完整检测弹窗与诊断复制");
        }
    }

    private void initMaterials(BuildProjectData.Project selected,List<BuildMaterialPlan.Material> allList,long missingCount,long craftableCount){
        String owner=FlightClient.instance().warehouse().owner();
        String craftWhy=BuildMaterialsModal.craftBlocker(selectedId,"");
        showCraftHint=!compact&&!craftWhy.isEmpty()&&missingCount>0;
        int unit=(dw-8)/2;
        String craftLabel=craftableCount>0?"一键合成缺料 ("+craftableCount+")":"一键合成缺料";
        craftBtn=button(craftLabel,dx,bodyY,unit,HubButton.Variant.PRIMARY,()->{
            try{BuildProjects.craftMaterials(selectedId,"");message="已发起云仓合成队列，进度在顶部显示";messageError=false;shell.rebuildPreservingFocus();}
            catch(Exception e){failure(e);}
        });
        craftBtn.active=craftWhy.isEmpty();
        craftBtn.tooltip(craftWhy.isEmpty()?"逐项核对回仓，跳过明确失败的材料，继续合成其余缺料。不自动取货。":craftWhy);

        boolean onlyMissing=shell.state().buildingOnlyMissing;
        button(onlyMissing?"当前：只看缺料 ("+missingCount+")":"当前：全部材料 ("+allList.size()+")",dx+unit+8,bodyY,dw-unit-8,HubButton.Variant.SECONDARY,()->{
            shell.state().buildingOnlyMissing=!onlyMissing;scroll=0;saveView();shell.rebuildPreservingFocus();
        });

        var restock=new ArrayList<BuildMaterialPlan.Material>();
        var craftable=new ArrayList<BuildMaterialPlan.Material>();
        var enough=new ArrayList<BuildMaterialPlan.Material>();
        for(var r:allList){
            if(r.missing()>0){if(r.craftable(owner))craftable.add(r);else restock.add(r);}
            else if(!onlyMissing)enough.add(r);
        }
        Comparator<BuildMaterialPlan.Material> cmp=Comparator.comparing(BuildMaterialPlan.Material::name).thenComparing(BuildMaterialPlan.Material::itemId);
        restock.sort(cmp);craftable.sort(cmp);enough.sort(cmp);

        int columns=Math.max(1,dw/50),tile=Math.min(46,(dw-(columns-1)*4)/columns);
        var grid=new ArrayList<MaterialRow>();
        addGroup(grid,restock,"需人工补货 · "+restock.size()+" 种",HubTheme.DANGER,columns);
        addGroup(grid,craftable,"缺料 · 可云仓合成 · "+craftable.size()+" 种",HubTheme.WARN,columns);
        addGroup(grid,enough,"已备齐（随身+云仓） · "+enough.size()+" 种",HubTheme.SUCCESS,columns);
        materialGrid=List.copyOf(grid);

        scopeY=bodyY+23;scopeH=0;
        if(showPolicy){
            var policy=BuildProjects.zonePolicy(selected.id());
            boolean wrap=!compact&&dw<530;
            scopeH=wrap?43:24;
            initScopeControls(selected.id(),policy,dx+46,scopeY+2,20,BuildProjects.canSetZonePolicy(selected.id()));
            scopeTextX=wrap?dx+9:dx+(policy.scopedMaterials()?295:202);
            scopeTextY=scopeY+(wrap?29:8);
        }
        materialGridY=scopeY+scopeH+(showCraftHint?15:3);
        materialTileH=compact?36:44;materialStride=materialTileH+18;
        visible=Math.max(0,(footerY-materialGridY-2)/materialStride);
        contentRows=grid.size();
        scroll=Math.clamp(scroll,0,Math.max(0,contentRows-visible));
        for(int i=0;i<visible&&i+scroll<grid.size();i++){
            var line=grid.get(i+scroll);
            for(int col=0;col<line.items().size();col++){
                var row=line.items().get(col);
                boolean isMissing=row.missing()>0,isCraft=row.craftable(owner);
                long num=isMissing?row.missing():row.required();
                HubButton.Variant v=isMissing?(isCraft?HubButton.Variant.WARN:HubButton.Variant.DANGER):HubButton.Variant.SECONDARY;
                String prefix=isMissing?"-":"";
                String tag=isMissing?(isCraft?"合":"缺"):"✓";
                int tagBg=isMissing?(isCraft?HubTheme.WARN_BG:HubTheme.DANGER_BG):HubTheme.SUCCESS_BG;
                int tagFg=isMissing?(isCraft?HubTheme.WARN:HubTheme.DANGER):HubTheme.SUCCESS;
                shell.button(BuildMaterialsModal.display(row),dx+col*(tile+4),materialGridY+14+i*materialStride,tile,materialTileH,v,()->BuildMaterialsModal.inspect(shell,selectedId,row.itemId()))
                    .materialTile(row.itemId(),num,prefix,tag,tagBg,tagFg)
                    .tooltip(BuildMaterialsModal.display(row)+"\n"+row.itemId()
                        +"\n工程还需 "+row.required()+" · 随身 "+row.carried()+" · 云仓可分配 "+row.warehouse()
                        +"\n"+(isMissing?(isCraft?"缺 "+row.missing()+"（可由云仓自动合成）":"缺 "+row.missing()+"（需人工补货，点击可发 QQ 提醒）"):"已备齐（格内为工程剩余需求）")
                        +"\n点击查看明细、剔除或替换材料");
            }
        }
        int edits=selected.materialRules().size();hasEdits=edits>0;
        int refW=Math.min(84,edits==0?(dw-8)/2:(dw-10)/3),listWBtn=edits==0?Math.min(96,dw-refW-8):refW;
        if(edits>0)button("材料调整 ("+edits+")",dx+refW+5,footerY,dw-refW-listWBtn-10,HubButton.Variant.SECONDARY,
            ()->BuildMaterialsModal.adjustments(shell,selectedId,shell::closeModal)).tooltip("查看剔除和替换规则，点击可还原");
        refreshBtn=button("刷新库存",dx,footerY,refW,HubButton.Variant.SECONDARY,()->runCheck(false));
        refreshBtn.tooltip("按当前备料范围刷新随身与云仓库存；范围改变时重新核算");
        button("列表明细",dx+dw-listWBtn,footerY,listWBtn,HubButton.Variant.GHOST,()->shell.openModal(new BuildMaterialsModal(selectedId))).tooltip("以文字列表查看全部材料与数量分项");
    }

    private static void addGroup(List<MaterialRow> out,List<BuildMaterialPlan.Material> group,String label,int color,int columns){
        for(int at=0;at<group.size();at+=columns)out.add(new MaterialRow(at==0?label:label+"（续）",color,group.subList(at,Math.min(group.size(),at+columns))));
    }

    private void openProjectMenu(BuildProjectData.Project project){
        shell.openModal(new ModalDialog(){
            @Override public String title(){return project.name()+" · 工程管理";}
            @Override public int preferredWidth(){return 360;}
            @Override public int preferredHeight(){return 232;}
            @Override public void init(HubShellScreen host,int x,int y,int mw,int mh){
                int bw=mw-24;
                host.button("工程详情与施工日志",x+12,y+12,bw,24,HubButton.Variant.SECONDARY,()->host.openModal(new BuildInfoModal(project.id(),BuildInfoModal.Mode.DETAILS)))
                    .tooltip("查看详细施工指标、日志事件、复制诊断或导出日志包");
                var shelve=host.button("搁置此建筑",x+12,y+44,bw,24,HubButton.Variant.SECONDARY,()->{
                    try{BuildProjects.shelve(project.id());host.closeModal();message="建筑已搁置，进度与原任务已保留";messageError=false;host.rebuildPreservingFocus();}
                    catch(Exception e){host.showMessage(FlightClient.message(e),true);}
                });
                shelve.active=project.buildingState()!=BuildProjectData.BuildingState.COMPLETE&&project.buildingState()!=BuildProjectData.BuildingState.SHELVED&&!BuildProjects.materialBusy();
                shelve.tooltip(shelve.active?"保存进度并暂时隐藏投影；之后可随时恢复":"建筑已完成或已处于搁置状态");
                host.button("云端施工档案",x+12,y+76,bw,24,HubButton.Variant.GHOST,()->host.openModal(new BuildRecordsModal()))
                    .tooltip("查看个人或全局的历史施工统计");
                var del=host.button("删除建筑工程",x+12,y+116,bw,24,HubButton.Variant.DANGER,()->confirmDelete(host,project));
                String reason=BuildProjects.deleteBlocker(project.id());
                del.active=reason.isEmpty();
                del.tooltip(reason.isEmpty()?"仅从列表移除，保留现场建筑、投影文件与历史日志":reason);
                if(project.type()==BuildProjectData.Type.BUILDING && project.journals().isEmpty() && !project.unresolvedOrder()){
                    var start=BuildProjects.data().startLayer(project.id());
                    host.button(start==null?"设置起始层":"起始层：Y"+start,x+12,y+170,bw,22,HubButton.Variant.SECONDARY,()->openStartLayer(project,start));
                }
                host.button("关闭",x+mw-76,y+mh-28,64,20,HubButton.Variant.GHOST,host::closeModal);
            }
            @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int mw,int mh){
                var font=Minecraft.getInstance().font;
                g.fill(x+12,y+107,x+mw-12,y+108,HubTheme.BORDER_SUBTLE);
                String reason=BuildProjects.deleteBlocker(project.id());
                if(!reason.isEmpty())HubTheme.text(g,font,"暂不可删除："+reason,x+12,y+146,mw-24,HubTheme.WARN);
                else HubTheme.text(g,font,"删除仅移出列表，不会破坏已建成的方块。",x+12,y+146,mw-24,HubTheme.MUTED);
            }
        });
    }

    private void openStartLayer(BuildProjectData.Project project,Integer current){
        openStartLayer(project,current,()->openProjectMenu(project));
    }
    private void openStartLayer(BuildProjectData.Project project,Integer current,Runnable back){
        shell.openModal(new ModalDialog(){
            private String value=current==null?"":current.toString(),error="";
            @Override public String title(){return "首次施工起始层";}
            @Override public int preferredWidth(){return 320;}
            @Override public int preferredHeight(){return 124;}
            @Override public void init(HubShellScreen host,int x,int y,int width,int height){
                host.editBox("起始层 Y","世界坐标 Y，留空恢复自动",value,x+12,y+18,width-24,20,11,text->value=text);
                host.button("取消",x+12,y+height-30,70,20,HubButton.Variant.GHOST,back);
                host.button("保存",x+width-82,y+height-30,70,20,HubButton.Variant.PRIMARY,()->{
                    try{BuildProjects.setStartLayer(project.id(),value.isBlank()?null:Integer.valueOf(value.strip()));back.run();}
                    catch(NumberFormatException invalid){error="请输入整数 Y，或留空清除。";}
                    catch(Exception failure){error=FlightClient.message(failure);}
                });
            }
            @Override public void render(GuiGraphicsExtractor graphics,int mx,int my,float tick,int x,int y,int width,int height){
                HubTheme.text(graphics,Minecraft.getInstance().font,error.isEmpty()?"指定后只核对该层及以上，低层不计入总量。":error,
                    x+12,y+48,width-24,error.isEmpty()?HubTheme.MUTED:HubTheme.WARN);
            }
        });
    }

    private void openProjectPicker(){
        shell.openModal(new ModalDialog(){
            private int pickerPage;
            @Override public String title(){return "切换建筑工程（共 "+projects.size()+" 个）";}
            @Override public int preferredWidth(){return 380;}
            @Override public int preferredHeight(){return 280;}
            @Override public void init(HubShellScreen host,int x,int y,int mw,int mh){
                int r=Math.max(1,(mh-54)/32);
                pickerPage=Math.clamp(pickerPage,0,Math.max(0,(projects.size()-1)/r));
                for(int i=0;i<r&&pickerPage*r+i<projects.size();i++){
                    var p=projects.get(pickerPage*r+i);
                    var btn=host.button(p.name(),x+12,y+8+i*32,mw-24,26,p.id().equals(selectedId)?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                        try{BuildProjects.select(p.id());message="";messageError=false;host.closeModal();}
                        catch(Exception e){host.showMessage(FlightClient.message(e),true);}
                    });
                    var st=p.buildingState();
                    btn.badge(shortState(st),stateBg(st),stateColor(st));
                }
                int actionW=Math.min(80,Math.max(34,(mw-156)/2));
                host.button("云端档案",x+12,y+mh-28,actionW,20,HubButton.Variant.GHOST,()->host.openModal(new BuildRecordsModal()));
                host.button("同步建筑",x+16+actionW,y+mh-28,actionW,20,HubButton.Variant.SECONDARY,()->{BuildProjects.synchronize();host.showMessage(BuildProjects.syncStatus(),false);}).tooltip(BuildProjects.syncStatus());
                if(projects.size()>r){
                    var prev=host.button("◀",x+mw-124,y+mh-28,24,20,HubButton.Variant.GHOST,()->{pickerPage--;host.rebuildPreservingFocus();});prev.active=pickerPage>0;
                    var next=host.button("▶",x+mw-96,y+mh-28,24,20,HubButton.Variant.GHOST,()->{pickerPage++;host.rebuildPreservingFocus();});next.active=(pickerPage+1)*r<projects.size();
                }
                host.button("关闭",x+mw-68,y+mh-28,56,20,HubButton.Variant.GHOST,host::closeModal);
            }
            @Override public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int mw,int mh){}
        });
    }

    @Override public void tick(){
        if(!BuildProjects.supported())return;
        if(++checkTicks%5!=0)return;
        refreshState();
        var check=BuildProjects.data().check(selectedId);
        String key=selectedId+tab+narrow+querying()+BuildProjects.materialBusy()+BuildProjects.materialPending(selectedId)
            +FlightClient.instance().warehouse().loggedIn()+blockers.hashCode()+check.toString().hashCode();
        key+=BuildProjects.zonePolicy(selectedId).toString()+(!selectedId.isEmpty()&&BuildProjects.canSetZonePolicy(selectedId));
        key+=BuildProjects.list().stream().map(p->p.id()+p.updatedAt()).toList()+BuildProjects.syncStatus();
        if(tab==TAB_MATERIALS)key+=materials().stream().map(r->r.itemId()+":"+r.missing()+":"+r.carried()+":"+r.warehouse()).toList();
        if(!key.equals(revision)){revision=key;shell.rebuildPreservingFocus();}
    }

    private static String shortState(BuildProjectData.BuildingState st){
        return switch(st){case BUILDING->"建造中";case COMPLETE->"已完成";case SHELVED->"搁置中";default->"未开始";};
    }
    private static int stateColor(BuildProjectData.BuildingState st){
        return switch(st){case BUILDING->HubTheme.ACCENT;case COMPLETE->HubTheme.SUCCESS;case SHELVED->HubTheme.WARN;default->HubTheme.MUTED;};
    }
    private static int stateBg(BuildProjectData.BuildingState st){
        return switch(st){case BUILDING->HubTheme.ACCENT_BG;case COMPLETE->HubTheme.SUCCESS_BG;case SHELVED->HubTheme.WARN_BG;default->HubTheme.CARD_ALT;};
    }
    private static String time(com.google.gson.JsonObject value,String key){
        String text=HubCloudApi.text(value,key,"");if(text.isEmpty())return "尚未检查";
        try{return java.time.Instant.parse(text).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"));}
        catch(RuntimeException e){return text;}
    }

    @Override public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int width,int height){
        var font=shell.fontRenderer();
        if (!BuildProjects.supported()) {
            int guideX = left + Math.max(10, (w - 480) / 2), guideY = top + 12;
            int guideW = Math.min(480, w - 20);
            var fabric = net.fabricmc.loader.api.FabricLoader.getInstance();
            var missing = new ArrayList<String>();
            if (!fabric.isModLoaded("malilib")) missing.add("MaLiLib");
            if (!fabric.isModLoaded("litematica")) missing.add("Litematica 投影");
            if (!BuildTarget.MINECRAFT.equals("26.2") && !fabric.isModLoaded("litematica-printer")) missing.add("EMT 打印器");
            HubTheme.panel(g, guideX, guideY, guideW, 98, HubTheme.CARD, HubTheme.WARN_BORDER);
            HubTheme.badge(g, font, "自动建造 · 环境检查", guideX + 12, guideY + 8, HubTheme.WARN_BG, HubTheme.WARN_BORDER, HubTheme.WARN);
            HubTheme.text(g, font, missing.isEmpty() ? "当前自动建造环境不兼容" : "缺少自动建造依赖模组",
                guideX + 12, guideY + 28, guideW - 24, HubTheme.TEXT);
            HubTheme.text(g, font, missing.isEmpty() ? dev.cloudflight.compat.PrinterCapabilities.unavailableReason()
                : "缺少：" + String.join("、", missing), guideX + 12, guideY + 41, guideW - 24, HubTheme.MUTED);
            HubTheme.text(g, font, "在插件管理查看当前版本支持范围；云端仓库不受影响。",
                guideX + 12, guideY + 54, guideW - 24, HubTheme.MUTED);
            return;
        }
        if(!narrow)g.fill(left+listW+12,top+8,left+listW+13,top+h-8,HubTheme.BORDER);
        var p=BuildProjects.selected();
        if(p==null){renderEmptyGuide(g,font);return;}

        int typeWidth=Math.min(100,dw-(dw<320?58:66)-52-12);
        if(!(compact&&narrow)&&dw-typeWidth-(dw<320?58:66)-52>92)HubTheme.badge(g,font,p.stateLabel(),dx+typeWidth+6,headerY+3,stateBg(p.buildingState()),stateColor(p.buildingState()),stateColor(p.buildingState()));

        // Contextual task/pending alert banner
        if(hasBanner){
            int bannerY=headerY+(compact?44:50);
            boolean busy=BuildProjects.materialBusy();
            HubTheme.panel(g,dx,bannerY,dw,compact?20:26,busy?HubTheme.ACCENT_BG:HubTheme.WARN_BG,busy?HubTheme.ACCENT_BORDER:HubTheme.WARN_BORDER);
            String bText=busy?"云仓合成中 · "+BuildProjects.materialStatus(p.id()):BuildProjects.materialPending(p.id())?"上次合成待核对 · 不会自动重发，请先核对结果":"原取货单待核对 · 继续时先在原乐魂核对实收";
            HubTheme.text(g,font,bText,dx+8,bannerY+(compact?6:9),dw-86,busy?HubTheme.ACCENT_TEXT:HubTheme.WARN);
        }

        if(tab==TAB_OVERVIEW)renderOverview(g,font,p);
        else if(tab==TAB_CONDITIONS)renderConditions(g,font);
        else renderMaterials(g,font);
    }

    private void renderEmptyGuide(GuiGraphicsExtractor g,net.minecraft.client.gui.Font font){
        HubTheme.panel(g,dx,headerY,dw,Math.max(120,top+h-headerY-10),HubTheme.CARD,HubTheme.BORDER);
        HubTheme.text(g,font,"欢迎使用自动建造 · 3 步轻松上手",dx+12,headerY+12,dw-24,HubTheme.ACCENT);
        HubTheme.text(g,font,"第一次使用？跟着下面三步即可让乐魂自动帮你搭完整个投影：",dx+12,headerY+28,dw-24,HubTheme.MUTED);
        int placements=BuildProjects.placements().size();
        boolean loggedIn=FlightClient.instance().warehouse().loggedIn();
        String[][] steps={
            {"1","用 Litematica 摆好投影",placements>0?"已检测到 "+placements+" 个已放置投影，可直接创建":"按 M 打开 Litematica 载入原理图并放置到世界中"},
            {"2","准备好乐魂、装备与云仓",loggedIn?"云仓已登录 · 开工需乐魂驾驶位、延展 IV 胸甲/鞘翅与 27 格背包":"当前云仓未登录 · 可点击下方按钮先登录云仓"},
            {"3","检查材料并一键开工","缺料支持云仓一键合成或 QQ 提醒；施工中随时按 Esc 暂停"}
        };
        int at=headerY+48,maxAt=top+h-50;
        for(int i=0;i<steps.length&&at+26<=maxAt;i++){
            HubTheme.panel(g,dx+12,at,dw-24,34,HubTheme.CARD_ALT,HubTheme.BORDER_SUBTLE);
            HubTheme.badge(g,font,steps[i][0],dx+20,at+10,HubTheme.ACCENT_BG,HubTheme.ACCENT_BORDER,HubTheme.ACCENT);
            HubTheme.text(g,font,steps[i][1],dx+42,at+6,dw-64,HubTheme.TEXT);
            int subColor=(i==0&&placements>0)||(i==1&&loggedIn)?HubTheme.SUCCESS:(i==1&&!loggedIn?HubTheme.WARN:HubTheme.MUTED);
            HubTheme.text(g,font,steps[i][2],dx+42,at+19,dw-64,subColor);
            at+=40;
        }
    }

    private void renderOverview(GuiGraphicsExtractor g,net.minecraft.client.gui.Font font,BuildProjectData.Project p){
        // 1. Hero Next-Step Card
        if(heroPlan!=null){
            HubTheme.panel(g,dx,bodyY,dw,heroH,heroPlan.bg(),heroPlan.border());
            g.fill(dx+1,bodyY+1,dx+4,bodyY+heroH-1,heroPlan.border());
            HubTheme.text(g,font,heroPlan.title(),dx+12,bodyY+(compact?4:7),heroTextWidth,heroPlan.titleColor());
            HubTheme.text(g,font,heroPlan.detail(),dx+12,bodyY+(compact?17:21),heroTextWidth,HubTheme.TEXT);
            if(heroH>=82)HubTheme.text(g,font,heroPlan.detail2(),dx+12,bodyY+40,dw-24,HubTheme.MUTED);
        }
        // 2. Progress & Material Summary Cards
        if(showPolicy)renderZonePolicy(g,font,p);
        int cardsY=policyY+policyH+(showPolicy?(compact?3:6):0);
        int cardsH=Math.min(54,footerY-cardsY-3);
        if(cardsH>=18){
            var checked=BuildProjects.data().check(p.id());
            long total=BuildProjects.metric(checked,"totalTargets");
            boolean legacyPreview=checked.has("legacyResumeLayer")&&BuildProjects.reusableCheck(p.id());
            long remaining=p.journals().isEmpty()||legacyPreview?BuildProjects.metric(checked,"remaining"):p.remaining();
            if(p.unresolvedOrder() && p.confirmed()==0 && remaining==0)total=0;
            var stock=materials();
            long need=stock.stream().mapToLong(BuildMaterialPlan.Material::required).sum();
            long missingSum=stock.stream().mapToLong(BuildMaterialPlan.Material::missing).sum();
            long missingKinds=stock.stream().filter(r->r.missing()>0).count();
            long craftKinds=stock.stream().filter(r->r.craftable(FlightClient.instance().warehouse().owner())).count();
            double built=total>0?Math.clamp((double)(total-remaining)/total,0,1):0;
            double covered=need>0?Math.clamp((double)(need-missingSum)/need,0,1):0;

            int gap=8,half=(dw-gap)/2;
            // Left: Build progress
            HubTheme.panel(g,dx,cardsY,half,cardsH,HubTheme.CARD,HubTheme.BORDER);
            HubTheme.text(g,font,"施工进度",dx+8,cardsY+4,half-48,HubTheme.MUTED);
            HubTheme.textRight(g,font,total>0?Math.round(built*100)+"%":"未核算",dx+half-8,cardsY+4,HubTheme.ACCENT);
            HubTheme.progressBar(g,dx+8,cardsY+15,half-16,Math.min(5,cardsH-16),built,HubTheme.ACCENT);
            String buildSub=total>0?"剩 "+HubTheme.compactCount(remaining)+" 格 · 累计 "+BuildProjectHistory.duration(BuildProjects.totalActiveMillis(p.id())):"首次检查后显示剩余方块数，后续使用缓存";
            String currentZone=GhastBuilder.currentZone(p.id());
            if(currentZone.isEmpty()&&legacyPreview)currentZone="从 Y"+BuildProjects.metric(checked,"legacyResumeLayer")+" 续建";
            if(cardsH>=39)HubTheme.text(g,font,cardsH<52&&!currentZone.isEmpty()?currentZone:buildSub,dx+8,cardsY+26,half-16,HubTheme.TEXT);
            if(cardsH>=52&&!currentZone.isEmpty())HubTheme.text(g,font,currentZone,dx+8,cardsY+40,half-16,HubTheme.MUTED);

            // Right: Material coverage
            int rx=dx+half+gap,rw=dw-half-gap;
            HubTheme.panel(g,rx,cardsY,rw,cardsH,HubTheme.CARD,HubTheme.BORDER);
            HubTheme.text(g,font,BuildProjects.zonePolicy(p.id()).scopedMaterials()?"备料范围覆盖":"材料覆盖",rx+8,cardsY+4,rw-48,HubTheme.MUTED);
            HubTheme.textRight(g,font,stock.isEmpty()?"待刷新":Math.round(covered*100)+"%",rx+rw-8,cardsY+4,missingKinds>0?HubTheme.WARN:HubTheme.SUCCESS);
            HubTheme.progressBar(g,rx+8,cardsY+15,rw-16,Math.min(5,cardsH-16),covered,missingKinds>0?HubTheme.WARN:HubTheme.SUCCESS);
            String matSub=stock.isEmpty()?"刷新后查看随身与云仓可用配额":missingKinds==0?"已备齐（随身 + 云仓可覆盖全部）":"缺 "+missingKinds+" 种（可合 "+craftKinds+" · 需补 "+(missingKinds-craftKinds)+"）";
            if(cardsH>=39)HubTheme.text(g,font,matSub,rx+8,cardsY+26,rw-16,missingKinds>0?HubTheme.WARN:HubTheme.SUCCESS);
        }
        // 3. Footer freshness note on left
        var checked=BuildProjects.data().check(p.id());
        boolean stale=checked.has("materialsComplete")&&(!BuildCheckCache.stock(checked,p.scope(),FlightClient.instance().warehouse().owner(),BuildProjects.zonePolicy(p.id()))||!BuildProjects.reusableCheck(p.id()));
        int leftMax=Math.max(40,dw-(dw<340?138:158));
        if(!message.isEmpty())HubTheme.text(g,font,message,dx,footerY+6,leftMax,messageError?HubTheme.DANGER:HubTheme.ACCENT);
        else if(stale)HubTheme.text(g,font,"⚠ 快照已过期，建议点刷新",dx,footerY+6,leftMax,HubTheme.WARN);
        else HubTheme.text(g,font,"上次检查："+time(checked,"materialsQueriedAt"),dx,footerY+6,leftMax,HubTheme.MUTED);
    }

    private void renderZonePolicy(GuiGraphicsExtractor graphics,net.minecraft.client.gui.Font font,BuildProjectData.Project project){
        var policy=BuildProjects.zonePolicy(project.id());
        int paceY=policyY+(compact?19:24),rangeY=policyY+(compact?37:48),controlH=compact?16:20;
        HubTheme.panel(graphics,dx,policyY,dw,policyH,HubTheme.CARD,HubTheme.BORDER);
        HubTheme.text(graphics,font,"建造节奏与备料范围",dx+8,policyY+6,dw-(project.journals().isEmpty()?150:16),HubTheme.TEXT);
        HubTheme.text(graphics,font,"连续",dx+44,paceY+(controlH-8)/2,32,HubTheme.TEXT);
        if(policy.continuousZones())renderStepValue(graphics,font,dx+174,paceY,controlH,policy.buildZoneLimit());
        else HubTheme.badge(graphics,font,policy.buildByLayers()?"每建 1 层暂停":"每建 1 个分块暂停",dx+174,paceY+(controlH-14)/2,HubTheme.ACCENT_BG,HubTheme.ACCENT_BORDER,HubTheme.ACCENT_TEXT);
        if(policy.scopedMaterials())renderStepValue(graphics,font,dx+162,rangeY,controlH,policy.materialZoneCount());
        int summaryX=dx+(policy.scopedMaterials()?255:165);
        int summaryWidth=dx+dw-8-summaryX;
        String summary=BuildMaterialsModal.scopeSummary(project.id(),true);
        HubTheme.text(graphics,font,font.width(summary)>summaryWidth?summary.replace(" ",""):summary,summaryX,rangeY+(controlH-8)/2,summaryWidth,HubTheme.MUTED);
    }

    private void renderConditions(GuiGraphicsExtractor g,net.minecraft.client.gui.Font font){
        String summary=checkFailCount>0?"还差 "+checkFailCount+" 项即可开工 · 已通过 "+checkPassCount+" 项":"所有必备条件已通过 · 共 "+checkPassCount+" 项";
        HubTheme.text(g,font,summary,dx,bodyY+6,Math.max(40,dw-118),checkFailCount>0?HubTheme.DANGER:HubTheme.SUCCESS);

        int listY=bodyY+24,stride=38;
        for(int i=0;i<visible&&i+scroll<displayedChecks.size();i++){
            var row=displayedChecks.get(i+scroll);
            int at=listY+i*stride;
            int color=row.state().equals("通过")?HubTheme.SUCCESS:row.state().equals("未通过")?HubTheme.DANGER:HubTheme.WARN;
            int bg=row.state().equals("未通过")?HubTheme.DANGER_BG:row.state().equals("通过")?HubTheme.CARD_ALT:HubTheme.CARD;
            int border=row.state().equals("未通过")?HubTheme.DANGER_BORDER:HubTheme.BORDER;
            HubTheme.panel(g,dx,at,dw,34,bg,border);
            BuildInfoModal.checkIcon(g,dx+8,at+6,row.state(),color);
            int textW=row.actionLabel().isEmpty()?dw-32:dw-Math.min(78,dw/3)-40;
            HubTheme.text(g,font,row.name()+" · "+row.state(),dx+24,at+5,textW,color);
            HubTheme.text(g,font,row.detail(),dx+24,at+19,textW,HubTheme.TEXT);
        }
        if(contentRows>visible){
            HubTheme.textRight(g,font,"滚轮查看 "+(scroll+1)+"/"+contentRows,dx+dw,footerY-12,HubTheme.MUTED);
        }
    }

    private void renderMaterials(GuiGraphicsExtractor g,net.minecraft.client.gui.Font font){
        if(showPolicy){
            var policy=BuildProjects.zonePolicy(selectedId);
            HubTheme.panel(g,dx,scopeY,dw,scopeH,HubTheme.CARD,HubTheme.BORDER);
            HubTheme.text(g,font,"范围：",dx+8,scopeY+8,36,HubTheme.MUTED);
            if(policy.scopedMaterials())renderStepValue(g,font,dx+200,scopeY+2,20,policy.materialZoneCount());
            HubTheme.text(g,font,BuildMaterialsModal.scopeSummary(selectedId,compact||scopeTextX!=dx+9&&dw<660),scopeTextX,scopeTextY,dx+dw-8-scopeTextX,HubTheme.TEXT);
        }
        if(showCraftHint){
            String why=BuildMaterialsModal.craftBlocker(selectedId,"");
            HubTheme.text(g,font,"暂不可自动合成："+why,dx,scopeY+scopeH+2,dw,HubTheme.WARN);
        }
        for(int i=0;i<visible&&i+scroll<materialGrid.size();i++){
            var row=materialGrid.get(i+scroll);
            HubTheme.text(g,font,row.label(),dx,materialGridY+2+i*materialStride,dw,row.color());
        }
        if((materialGrid.isEmpty()||visible==0)&&materialGridY+14<footerY){
            boolean scopeReady=BuildProjects.reusableCheck(selectedId);
            String emptyText=querying()?"正在核对当前范围…":!scopeReady?"请按当前范围刷新库存":!materialGrid.isEmpty()?"打开列表明细查看材料":shell.state().buildingOnlyMissing?"当前清单没有缺少的材料":"当前范围没有剩余材料需求";
            HubTheme.text(g,font,emptyText,dx,materialGridY+4,dw,HubTheme.MUTED);
        }
        if(hasEdits)return;
        if(!message.isEmpty()&&(messageError||contentRows<=visible)){
            int leftEdge=dx+92;HubTheme.text(g,font,message,leftEdge,footerY+6,Math.max(0,dw-192),messageError?HubTheme.DANGER:HubTheme.ACCENT);
        }else if(contentRows>visible&&visible>0){
            HubTheme.textCenter(g,font,"滚轮 "+(scroll+1)+"/"+contentRows,dx+dw/2,footerY+6,HubTheme.MUTED);
        }
    }

    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){
        if(mx<dx||my<bodyY||my>footerY)return false;
        int max=Math.max(0,contentRows-visible);
        if(max==0)return false;
        scroll=Math.clamp(scroll-(int)Math.signum(vertical),0,max);
        saveView();
        if(tab==TAB_MATERIALS||tab==TAB_CONDITIONS)shell.rebuildPreservingFocus();
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event){
        if(BuildProjects.supported()&&BuildInput.resumeKey()!=null&&BuildInput.resumeKey().matches(event)){triggerHeroPrimary();return true;}
        return false;
    }

    @Override public String statusText(){
        if(!message.isEmpty())return message;
        if(querying())return BuildProjects.checking().status();
        return "B 本批后暂停 · Esc 暂停 · "+BuildInput.backgroundLabel()+" 切换锁定 · "+BuildInput.resumeLabel()+" 恢复";
    }

    @Override public boolean statusError(){return !message.isEmpty()&&messageError;}
    @Override public void removed(){if(shell!=null)saveView();}

    public static void confirmDelete(HubShellScreen shell,BuildProjectData.Project project){shell.openModal(new ModalDialog(){
        private String error="";
        public String title(){return "删除建筑工程";}public int preferredWidth(){return 380;}public int preferredHeight(){return 190;}
        public void init(HubShellScreen host,int x,int y,int width,int height){
            int half=(width-30)/2;host.button("取消",x+10,y+height-28,half,20,HubButton.Variant.GHOST,host::closeModal);
            host.button("删除工程",x+20+half,y+height-28,half,20,HubButton.Variant.DANGER,()->{try{BuildProjects.delete(project.id());host.closeModal();host.showMessage("工程已移出列表，现场建筑和历史日志已保留",false);}catch(Exception e){error=FlightClient.message(e);}});
        }
        public void render(GuiGraphicsExtractor g,int mx,int my,float tick,int x,int y,int width,int height){int at=y+8;String text="删除“"+project.name()+"”？\n仅移出工程列表，保留现场建筑、投影源文件、历史施工日志与工程归档。\n"+error;for(var line:Minecraft.getInstance().font.split(Component.literal(text),width-24)){if(at>y+height-43)break;g.text(Minecraft.getInstance().font,line,x+12,at,error.isEmpty()?HubTheme.TEXT:HubTheme.WARN);at+=13;}}
    });}
}
