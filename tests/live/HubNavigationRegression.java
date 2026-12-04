import com.google.gson.*;
import dev.cloudflight.FlightClient;
import dev.cloudflight.building.*;
import dev.cloudflight.compat.MinecraftCompat;
import dev.cloudflight.ui.shell.*;
import dev.cloudflight.ui.widget.HubButton;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/** Exercises real top-bar callbacks; never presses create/resume/rebind or submits orders. */
public final class HubNavigationRegression {
    private static final List<NavTab> ROUTE=List.of(NavTab.WAREHOUSE,NavTab.BUILDING,NavTab.SETTINGS,NavTab.BUILDING,NavTab.ASSISTANT,NavTab.BUILDING,NavTab.WAREHOUSE);
    private static final Gson GSON=new GsonBuilder().setPrettyPrinting().create();
    private static final String DRAFT="导航切换回归草稿";
    private static final List<Object> snapshots=new ArrayList<>();
    private static boolean done;
    private static int ticks,index;
    private static List<Map<String,Object>> baseline;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static Object field(HubButton button,String name)throws Exception {
        var f=HubButton.class.getDeclaredField(name);f.setAccessible(true);return f.get(button);
    }
    private static void screenshot(Path path){
        var mc=Minecraft.getInstance();Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(),image->Thread.ofPlatform().start(()->{
            try(image){image.writeToFile(path);}catch(Exception error){throw new RuntimeException(error);}
        }));
    }
    public static void run(Path out)throws Exception {
        var mc=Minecraft.getInstance();check(!GhastBuilder.active(),"Construction must remain paused");
        check(mc.player.containerMenu.getCarried().isEmpty(),"Do not interrupt a cursor stack");
        Screen previous=mc.gui.screen();var project=BuildProjects.selected();String before=GSON.toJson(project);
        var inventory=GhastInventory.counts(true);var position=mc.player.position();float health=mc.player.getHealth();
        var shell=new HubShellScreen(FlightClient.instance(),new HubSessionState());
        MinecraftCompat.setScreen(mc,shell);if(shell.hasModal())shell.closeModal();
        int[][] sizes={{mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight()},{320,240},{960,580}};
        ClientTickEvents.END_CLIENT_TICK.register(client->{if(done || ++ticks%5!=0)return;try {
            check(!GhastBuilder.active(),"Construction unexpectedly resumed");
            check(mc.gui.screen()==shell,"Tab navigation replaced the shared screen");
            int size=index/ROUTE.size(),step=index%ROUTE.size();var active=ROUTE.get(step);
            check(shell.state().activeTab==active,"Selected tab state differs from the clicked tab");
            var expected=Arrays.stream(NavTab.values()).filter(t->t!=NavTab.ADMIN || FlightClient.instance().warehouse().admin()).map(NavTab::label).toList();
            var buttons=shell.children().stream().filter(x->x instanceof HubButton).map(x->(HubButton)x)
                .filter(b->expected.contains(b.getMessage().getString())).sorted(Comparator.comparingInt(HubButton::getX)).toList();
            check(buttons.stream().map(b->b.getMessage().getString()).toList().equals(expected),"Navigation columns changed or were duplicated");
            var header=new ArrayList<Map<String,Object>>();int selected=0,end=0;
            for(var b:buttons) {
                String label=b.getMessage().getString();boolean highlighted=field(b,"variant")==HubButton.Variant.TAB_ACTIVE;
                check(highlighted==label.equals(active.label()),"Incorrect selected-column highlight");if(highlighted)selected++;
                check(b.getX()>=end && b.getX()+b.getWidth()<=sizes[size][0],"Top navigation overlaps or exceeds the viewport");end=b.getX()+b.getWidth();
                header.add(Map.of("label",label,"x",b.getX(),"y",b.getY(),"width",b.getWidth(),"height",b.getHeight(),"icon",String.valueOf(((ItemStack)field(b,"icon")).getItem())));
            }
            check(selected==1,"Exactly one main column must be highlighted");
            if(step==0)baseline=header;else check(header.equals(baseline),"Header geometry or icons changed between tabs");
            if(active==NavTab.BUILDING) {
                var edit=shell.children().stream().filter(x->x instanceof EditBox e && e.getMessage().getString().equals("建筑名称")).map(x->(EditBox)x).findFirst().orElseThrow();
                if(size==0 && step==1)edit.setValue(DRAFT);else check(edit.getValue().equals(DRAFT),"Building draft was lost when switching tabs");
                for(String control:List.of("创建建筑","更换乐魂"))check(shell.children().stream().anyMatch(x->x instanceof HubButton b && b.getMessage().getString().equals(control)),"Building control missing: "+control);
            }
            snapshots.add(Map.of("viewport",List.of(sizes[size][0],sizes[size][1]),"activeTab",active.name(),"header",header));
            if(size==0 && step<3)screenshot(out.resolve("hub-navigation-0117-"+active.name().toLowerCase()+".png"));
            index++;
            if(index==sizes.length*ROUTE.size()) {
                check(GSON.toJson(BuildProjects.selected()).equals(before),"Navigation changed building identity or progress");
                check(GhastInventory.counts(true).equals(inventory),"Navigation changed carried materials");
                check(mc.player.getHealth()==health && mc.player.position().distanceToSqr(position)<.0004,"Navigation moved or hurt the player");
                done=true;Files.writeString(out.resolve("hub-navigation-regression-0117.json"),GSON.toJson(Map.of("at",java.time.Instant.now().toString(),"pid",ProcessHandle.current().pid(),"passed",true,"sharedScreen",true,"draftPreserved",true,"projectUnchanged",true,"inventoryUnchanged",true,"builderActive",GhastBuilder.active(),"snapshots",snapshots)));
                MinecraftCompat.setScreen(mc,previous);return;
            }
            if(index%ROUTE.size()==0){int[] next=sizes[index/ROUTE.size()];shell.resize(next[0],next[1]);}
            var next=ROUTE.get(index%ROUTE.size());
            shell.children().stream().filter(x->x instanceof HubButton b && b.getMessage().getString().equals(next.label())).map(x->(HubButton)x).findFirst().orElseThrow().onPress(null);
        }catch(Throwable error){done=true;try{Files.writeString(out.resolve("hub-navigation-regression-0117.json"),GSON.toJson(Map.of("passed",false,"error",error.toString(),"index",index,"snapshots",snapshots)));}catch(Exception ignored){}if(!GhastBuilder.active())MinecraftCompat.setScreen(mc,previous);}});
    }
}
