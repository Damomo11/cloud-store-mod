package dev.cloudflight.check;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.world.entity.EquipmentSlot;

/** Actual widget actions and read-only preflight checks. No successful flight can start here. */
public final class UiCheck {
    private static final List<String> checks=new ArrayList<>();
    private static void check(boolean condition,String description){if(!condition)throw new AssertionError(description);checks.add(description);}
    private static Screen screen(){return Minecraft.getInstance().gui.screen();}
    private static Button button(String label){
        return screen().children().stream().filter(child->child instanceof Button b&&b.getMessage().getString().equals(label)).map(child->(Button)child).findFirst().orElseThrow(()->new AssertionError("Missing button: "+label));
    }
    private static void press(Button button){button.onPress(new KeyEvent(InputConstants.KEY_RETURN,InputConstants.KEYCODE_RETURN,0));}
    private static EditBox input(String label){
        return screen().children().stream().filter(child->child instanceof EditBox box&&box.getMessage().getString().equals(label)).map(child->(EditBox)child).findFirst().orElseThrow();
    }
    private static Object field(Object object,String name)throws Exception{Field field=object.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(object);}
    private static void set(Object object,String name,Object value)throws Exception{Field field=object.getClass().getDeclaredField(name);field.setAccessible(true);field.set(object,value);}
    private static void bounds(Screen screen){
        for(var child:screen.children())if(child instanceof AbstractWidget widget)
            check(widget.getX()>=0&&widget.getY()>=0&&widget.getX()+widget.getWidth()<=screen.width&&widget.getY()+widget.getHeight()<=screen.height,"Widget within "+screen.width+"×"+screen.height+": "+widget.getMessage().getString());
    }
    public static Map<String,Object> run()throws Exception{
        checks.clear();
        Minecraft mc=Minecraft.getInstance();FlightClient app=FlightClient.instance();
        check(app!=null&&!app.flying(),"Initialized and idle before verification");
        FlightData.Point origin=app.position();String scope=app.scope();var context=app.data().context(scope);
        FlightData.Point oldDraft=context.draft;String oldName=context.draftName;boolean oldAdaptive=context.automaticHeight();FlightOptions oldOptions=app.options();
        Object oldController=field(app,"controller");String oldNotice=app.notice();
        String prefix="安装验证-"+UUID.randomUUID().toString().substring(0,8);
        Set<String> favoriteIds=new HashSet<>(),historyIds=new HashSet<>();
        context.favorites.forEach(place->favoriteIds.add(place.id()));context.history.forEach(visit->historyIds.add(visit.id()));
        int heldDamage=mc.player.getMainHandItem().getDamageValue(),elytraDamage=mc.player.getItemBySlot(EquipmentSlot.CHEST).getDamageValue();
        float health=mc.player.getHealth();Map<String,Object> report=new LinkedHashMap<>();
        try{
            app.data().draft(scope,oldDraft==null?origin:oldDraft,oldName,true);
            app.open();check(screen() instanceof FlightScreen,"Native FlightScreen opens");
            check(screen().getTitle().getString().equals("Muyu Hub"),"English hub title uses Muyu name");
            check(screen().children().stream().noneMatch(child->child instanceof Button b&&(b.getMessage().getString().contains("预留")||b.getMessage().getString().contains("返回起飞点"))),"Only implemented feature tabs; no round-trip button");
            bounds(screen());
            for(int[] size:new int[][]{{400,260},{320,240},{960,540}}){FlightScreen resized=new FlightScreen(app);resized.init(size[0],size[1]);bounds(resized);}
            check(input("目标 Y").getValue().equals("自动识别"),"Adaptive landing is the default");
            press(button("自动"));check(button("手动")!=null,"Manual landing mode is available");
            input("目标 X").setValue(Double.toString(origin.x()+10000));input("目标 Y").setValue("256");input("目标 Z").setValue(Double.toString(origin.z()));input("坐标名称").setValue(prefix);
            press(button("收藏目标"));
            check(context.favorites.size()==favoriteIds.size()+1,"Favorite created through widget action");
            String savedId=context.favorites.getFirst().id();
            input("坐标名称").setValue(prefix+"-改名");press(button("保存收藏修改"));
            check(context.favorites.size()==favoriteIds.size()+1&&context.favorites.getFirst().id().equals(savedId)&&context.favorites.getFirst().name().endsWith("-改名"),"Rename updates same favorite");
            press(button("记入历史"));check(context.history.getFirst().name().equals(prefix+"-改名"),"Coordinate manually added to history");
            press(button("坐标收藏"));input("按名称或坐标搜索").setValue(prefix);
            Button selected=screen().children().stream().filter(child->child instanceof Button b&&b.getMessage().getString().startsWith(prefix)).map(child->(Button)child).findFirst().orElseThrow();
            press(selected);check(input("坐标名称").getValue().endsWith("-改名"),"Search and load favorite into target form");
            press(button("历史记录"));input("按名称或坐标搜索").setValue(prefix);
            selected=screen().children().stream().filter(child->child instanceof Button b&&b.getMessage().getString().startsWith(prefix)).map(child->(Button)child).findFirst().orElseThrow();
            press(selected);check(input("目标 Y").getValue().equals("256")&&button("手动")!=null,"History loads saved coordinates and manual height mode");
            press(button("手动"));check(input("目标 Y").getValue().equals("自动识别"),"Adaptive mode replaces a stale manual Y");

            press(button("数值设置"));check(screen() instanceof FlightOptionsScreen,"Numeric settings panel opens");bounds(screen());
            for(int[] size:new int[][]{{320,240},{400,260},{960,540}}){FlightOptionsScreen resized=new FlightOptionsScreen(app,new FlightScreen(app));resized.init(size[0],size[1]);bounds(resized);}
            input("耐久保护百分比").setValue("0");press(button("保存并返回"));
            check(screen() instanceof FlightOptionsScreen&&app.options().equals(oldOptions),"Invalid threshold cannot save or leave settings");
            input("耐久保护百分比").setValue("30");press(button("+"));check(input("耐久保护百分比").getValue().equals("31"),"Threshold increment works");
            press(button("−"));check(input("耐久保护百分比").getValue().equals("30"),"Threshold decrement works");
            press(button("快速模式："+(oldOptions.fastMode()?"开":"关")));
            check(button("快速模式："+(oldOptions.fastMode()?"关":"开"))!=null,"Fast mode toggle changes independently of durability");
            input("起飞蓄力 tick").setValue("22");input("巡航蓄力 tick").setValue("101");press(button("保存并返回"));
            check(screen() instanceof FlightOptionsScreen&&app.options().equals(oldOptions),"Invalid cruise charge cannot overwrite settings");
            input("巡航蓄力 tick").setValue("26");
            Button launchMode=screen().children().stream().filter(child->child instanceof Button b&&b.getY()==input("起飞蓄力 tick").getY()).map(child->(Button)child).findFirst().orElseThrow();
            press(launchMode);
            press(button("保存并返回"));check(screen() instanceof FlightScreen&&app.options().durabilityPercent()==30,"Custom threshold saves and returns to the existing hub");
            check(app.options().fastMode()!=oldOptions.fastMode(),"Fast mode is saved through the settings screen");
            check(app.options().launchCharge().ticks()==22&&app.options().cruiseCharge().ticks()==26&&app.options().launchCharge().adaptive()!=oldOptions.launchCharge().adaptive()&&app.options().cruiseCharge().adaptive()==oldOptions.cruiseCharge().adaptive(),"Stage values save independently and only the selected mode changes");

            FlightController simulated=new FlightController();
            try{
                set(simulated,"running",true);set(app,"controller",simulated);
                screen().tick();
                check(!button("关闭").active&&!button("数值设置").active,"Active flight locks close and parameter editing");
                check(button("停止 / 手动接管").active,"Explicit stop remains available");
                Screen active=screen();active.onClose();check(screen()==active,"Close action cannot expose gameplay during a flight");
                active.keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE,0,0));check(screen()==active,"Escape cannot accidentally close an active flight UI");
            }finally{set(simulated,"running",false);set(app,"controller",oldController);screen().tick();}
            check(button("关闭").active,"Normal closing is restored after flight control ends");
            String preflight;
            try{app.check(new FlightData.Point(origin.x()+10000,256,origin.z()));preflight="read-only conditions passed";}
            catch(Exception expected){preflight=FlightClient.message(expected);}
            report.put("read_only_10k_preflight",preflight);
            check(!app.flying()&&!mc.player.isUsingItem(),"Read-only preflight does not start charging");
            input("目标 X").setValue(Double.toString(origin.x()));input("目标 Y").setValue(Double.toString(origin.y()));input("目标 Z").setValue(Double.toString(origin.z()));
            input("坐标名称").setValue(prefix+"-零距离拦截");press(button("开始自动飞行"));
            check(!app.flying()&&screen() instanceof FlightScreen&&!((String)field(screen(),"error")).isEmpty(),"Start rejects a zero-distance route without leaving UI");
            report.put("blocked_start_message",field(screen(),"error"));
            check(app.position().distance(origin)<.001&&Math.abs(app.position().y()-origin.y())<.001,"Verification did not move the player");
            check(mc.player.getMainHandItem().getDamageValue()==heldDamage&&mc.player.getItemBySlot(EquipmentSlot.CHEST).getDamageValue()==elytraDamage,"Verification consumed no durability");
            check(mc.player.getHealth()==health&&!mc.player.isUsingItem(),"Health unchanged and no active item use");
        }finally{
            set(app,"controller",oldController);
            for(var place:List.copyOf(context.favorites))if(!favoriteIds.contains(place.id())&&place.name().startsWith(prefix))app.data().delete(scope,place.id(),true);
            for(var visit:List.copyOf(context.history))if(!historyIds.contains(visit.id())&&visit.name().startsWith(prefix))app.data().delete(scope,visit.id(),false);
            mc.gui.setScreen(null);
            app.data().options(oldOptions);
            app.data().draft(scope,oldDraft==null?origin:oldDraft,oldName,oldAdaptive);
            app.notifyUser(oldNotice);
            app.open();
        }
        report.put("checks",checks);report.put("check_count",checks.size());report.put("flight_started",false);report.put("temporary_test_records_removed",true);
        return report;
    }
}
