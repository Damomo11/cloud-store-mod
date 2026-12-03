package dev.cloudflight.ui.warehouse;

import dev.cloudflight.FlightClient;
import dev.cloudflight.schematic.SchematicMaterials;
import dev.cloudflight.ui.shell.HubShellScreen;
import dev.cloudflight.ui.theme.HubTheme;
import dev.cloudflight.ui.widget.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Browse the local schematic folder instead of requiring a pasted file path. */
public final class SchematicImportModal implements ModalDialog {
    private Path directory;
    private List<Path> entries=List.of();
    private int page,rows=1;
    private boolean onlyMissing=true;
    private String error="";
    public SchematicImportModal(){
        try{directory=SchematicMaterials.directory().toAbsolutePath().normalize();}
        catch(RuntimeException e){directory=net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("schematics").toAbsolutePath().normalize();error=FlightClient.message(e);}
    }
    public String title(){return "本地导入投影材料";}
    public int preferredWidth(){return 480;}
    public int preferredHeight(){return 340;}
    private void load(){
        try(var files=Files.list(directory)) {
            entries=files.filter(p->Files.isDirectory(p)||p.getFileName().toString().toLowerCase(Locale.ROOT).matches(".*\\.(litematic|schematic|schem|nbt)$"))
                .sorted(Comparator.<Path,Boolean>comparing(p->!Files.isDirectory(p)).thenComparing(p->p.getFileName().toString().toLowerCase(Locale.ROOT))).toList();
        }catch(Exception e){entries=List.of();error="无法打开目录："+FlightClient.message(e);}
    }
    public void init(HubShellScreen shell,int x,int y,int w,int h){
        load();rows=Math.max(1,(h-104)/24);int pages=Math.max(1,(entries.size()+rows-1)/rows);page=Math.clamp(page,0,pages-1);
        shell.button("上级目录",x+10,y+27,68,20,HubButton.Variant.GHOST,()->{if(directory.getParent()!=null){directory=directory.getParent();page=0;error="";shell.rebuildPreservingFocus();}});
        shell.button(onlyMissing?"仅补背包缺口":"全部材料",x+82,y+27,Math.max(80,w-92),20,onlyMissing?HubButton.Variant.PRIMARY:HubButton.Variant.SECONDARY,()->{onlyMissing=!onlyMissing;shell.rebuildPreservingFocus();})
            .tooltip("仅补背包缺口：扣除背包及背包内潜影盒已有材料；导入后仍需手动确认取货");
        for(int i=0;i<rows && page*rows+i<entries.size();i++) {
            Path file=entries.get(page*rows+i);boolean folder=Files.isDirectory(file);
            shell.button((folder?"▸ ":"")+file.getFileName(),x+10,y+53+i*24,w-20,21,HubButton.Variant.SECONDARY,()->{
                if(folder){directory=file;page=0;error="";shell.rebuildPreservingFocus();return;}
                try{var materials=SchematicMaterials.read(file,onlyMissing);shell.app().warehouse().importMaterials(materials);shell.closeModal();}
                catch(Exception e){error=FlightClient.message(e);shell.rebuildPreservingFocus();}
            });
        }
        if(pages>1){shell.button("‹",x+10,y+h-43,26,20,HubButton.Variant.GHOST,()->{page=Math.max(0,page-1);shell.rebuildPreservingFocus();});shell.button("›",x+42,y+h-43,26,20,HubButton.Variant.GHOST,()->{page=Math.min(pages-1,page+1);shell.rebuildPreservingFocus();});}
    }
    public void render(GuiGraphicsExtractor g,int mx,int my,float delta,int x,int y,int w,int h){
        var font=Minecraft.getInstance().font;
        HubTheme.text(g,font,directory.toString(),x+10,y+8,w-20,HubTheme.MUTED);
        if(entries.isEmpty())HubTheme.text(g,font,"目录中没有可用原理图",x+10,y+61,w-20,HubTheme.MUTED);
        HubTheme.text(g,font,error.isEmpty()?"本地统计材料，仅发送物品与数量，不上传原理图":error,x+10,y+h-17,w-20,error.isEmpty()?HubTheme.MUTED:HubTheme.WARN);
    }
}
