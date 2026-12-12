package dev.cloudflight.ui.building;

import com.google.gson.JsonObject;
import dev.cloudflight.FlightClient;
import dev.cloudflight.building.BuildMaterialRules;
import dev.cloudflight.building.BuildProjects;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;

/** Search compatible block items, or review and undo edits even when the source is no longer in demand. */
final class BuildMaterialEditModal implements ModalDialog {
    private record Choice(String id,String label){}
    private final String id,source;
    private final JsonObject before;
    private final Runnable back;
    private final List<Choice> choices=new ArrayList<>();
    private HubShellScreen host;
    private String search="",selected="",error="";
    private int page,pages;
    private boolean rebuild;

    BuildMaterialEditModal(String id,String source,JsonObject before,Runnable back){
        this.id=id;this.source=source;this.before=before;this.back=back;
        if(source==null){
            for(var entry:before.entrySet()){
                String to=entry.getValue().getAsString();
                choices.add(new Choice(entry.getKey(),name(entry.getKey())+" → "+(BuildMaterialRules.OMIT.equals(to)?"已剔除":name(to))));
            }
        }else{
            var from=BuildMaterialRules.blockItem(source);
            for(var item:BuiltInRegistries.ITEM){
                if(!(item instanceof BlockItem block)||!BuildMaterialRules.compatible(from,block))continue;
                String key=BuiltInRegistries.ITEM.getKey(item).toString();
                if(!before.has(key))choices.add(new Choice(key,name(key)));
            }
            choices.sort(Comparator.comparing(Choice::label).thenComparing(Choice::id));
        }
    }
    private static String name(String id){return BuildMaterialsModal.displayItem(id,id);}
    public String title(){return source==null?"材料调整 · "+choices.size()+" 项":"替换材料 · "+name(source);}
    public int preferredWidth(){return 410;}
    public int preferredHeight(){return 300;}
    public void init(HubShellScreen shell,int x,int y,int w,int h){
        host=shell;
        int top=source==null?24:49;
        if(source!=null)shell.editBox("搜索替换材料","输入方块名称或物品 ID",search,x+10,y+23,w-20,20,128,value->{
            search=value;page=0;selected="";rebuild=true;
        });
        String filter=search.strip().toLowerCase(Locale.ROOT);
        var matches=choices.stream().filter(c->c.label().toLowerCase(Locale.ROOT).contains(filter)||c.id().contains(filter))
            .sorted(Comparator.comparing(c->!(c.id().equals(filter)||c.id().equals("minecraft:"+filter)||c.label().equalsIgnoreCase(filter)))).toList();
        int rows=Math.max(1,(h-top-44)/23);
        pages=Math.max(1,(matches.size()+rows-1)/rows);page=Math.clamp(page,0,pages-1);
        String blocker=BuildProjects.materialEditBlocker(id);
        for(int at=page*rows;at<Math.min(matches.size(),(page+1)*rows);at++){
            var c=matches.get(at);int cy=y+top+23*(at%rows);
            if(source==null){
                var restore=shell.button(c.label()+"  ·  还原",x+10,cy,w-20,20,HubButton.Variant.SECONDARY,()->apply(c.id(),null));
                restore.active=blocker.isEmpty();restore.tooltip(blocker.isEmpty()?c.id()+"\n还原此项并重新核算":blocker);
            }else{
                shell.button(c.label()+"  ·  "+c.id(),x+10,cy,w-20,20,selected.equals(c.id())?HubButton.Variant.TAB_ACTIVE:HubButton.Variant.SECONDARY,()->{
                    selected=c.id();host.rebuildPreservingFocus();
                }).tooltip(c.id());
            }
        }
        int footer=y+h-26;
        shell.button("返回",x+10,footer,42,19,HubButton.Variant.GHOST,back);
        if(pages>1){
            shell.button("◀",x+55,footer,19,19,HubButton.Variant.GHOST,()->turn(-1)).active=page>0;
            shell.button("▶",x+77,footer,19,19,HubButton.Variant.GHOST,()->turn(1)).active=page+1<pages;
        }
        if(source!=null){
            int width=Math.min(140,w-110);
            var ok=shell.button(selected.isEmpty()?"确认替换":"换为 "+name(selected),x+w-width-10,footer,width,19,HubButton.Variant.PRIMARY,()->apply(source,selected));
            ok.active=!selected.isEmpty()&&blocker.isEmpty();ok.tooltip(blocker.isEmpty()?"仅修改当前工程，按新投影重新核算。已有异种方块会按正常纠错规则处理。":blocker);
        }
        error=!blocker.isEmpty()?blocker:matches.isEmpty()?"没有匹配的兼容方块":"";
    }
    private void apply(String from,String to){
        try{BuildProjects.changeMaterial(id,from,to,before);host.closeModal();}
        catch(Exception e){error=FlightClient.message(e);}
    }
    public void render(GuiGraphicsExtractor g,int mx,int my,float time,int x,int y,int w,int h){
        var font=host.fontRenderer();
        HubTheme.text(g,font,source==null?"点击还原原材料，不回退已施工方块":"本工程全部分区 · 只列出状态兼容的方块",x+10,y+7,w-20,HubTheme.MUTED);
        String status=source==null?"仅对当前工程生效":"替换后重新核算，施工时按新方块纠错";
        HubTheme.text(g,font,error.isEmpty()?(page+1)+" / "+pages+"  ·  "+status:error,x+10,y+h-40,w-20,error.isEmpty()?HubTheme.MUTED:HubTheme.WARN);
    }
    public void tick(){if(rebuild){rebuild=false;host.rebuildPreservingFocus();}}
    private void turn(int by){page=Math.clamp(page+by,0,pages-1);host.rebuildPreservingFocus();}
    public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){turn(-(int)Math.signum(vertical));return true;}
}
