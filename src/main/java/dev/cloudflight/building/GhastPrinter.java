package dev.cloudflight.building;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.malilib.config.options.*;
import fi.dy.masa.malilib.util.LayerMode;
import java.lang.reflect.Field;
import java.util.*;
import java.util.function.*;
import me.aleksilassila.litematica.printer.compat26_3.PrinterGate;
import me.aleksilassila.litematica.printer.config.Configs;
import me.aleksilassila.litematica.printer.enums.*;
import me.aleksilassila.litematica.printer.printer.ActionManager;
import me.aleksilassila.litematica.printer.utils.BreakUtils;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** One coordinator owns the existing range printer and restores its prior settings. */
public final class GhastPrinter {
    public static boolean requiresLook(BlockState state) {
        return state.getBlock() instanceof ChestBlock || state.hasProperty(BedBlock.PART) || state.getBlock() instanceof DoorBlock;
    }
    public static boolean protocolRejected(BlockState wanted,BlockState actual) {
        return actual.is(wanted.getBlock()) && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD;
    }
    private final Map<ConfigBoolean,Boolean> booleans=new LinkedHashMap<>();
    private final Map<ConfigOptionList,fi.dy.masa.malilib.config.IConfigOptionListEntry> options=new LinkedHashMap<>();
    private final Map<ConfigInteger,Integer> integers=new LinkedHashMap<>();
    private final Map<Field,Object> gate=new LinkedHashMap<>();
    private final LayerMode mode;
    private final Direction.Axis axis;
    private final int layer,below;
    private final boolean follow;
    private boolean closed;

    public GhastPrinter() throws Exception {
        try {
            var type=Class.forName("dev.moar.tsl.CloudLayerPrinter");
            if((boolean)type.getMethod("active").invoke(null))throw new IllegalStateException("请先暂停已有建筑任务");
        }catch(ClassNotFoundException optional){}
        for(String key:List.of("allowed","refill","selection")) {var f=PrinterGate.class.getDeclaredField(key);f.setAccessible(true);gate.put(f,f.get(null));}
        var r=DataManager.getRenderLayerRange();mode=r.getLayerMode();axis=r.getAxis();layer=r.getLayerSingle();below=r.getLayerBelow();follow=r.shouldFollowPlayer();
        try {
            Configs.Core.WORK_SWITCH.setBooleanValue(false);bool(Configs.Core.AUTO_ENABLE_PRINTER,false);bool(Configs.Core.CHECK_PLAYER_INTERACTION_RANGE,true);
            option(Configs.Core.WORK_MODE,WorkingModeType.SINGLE);option(Configs.Core.WORK_MODE_TYPE,PrintModeType.PRINTER);
            boolean v3=GhastPlacement.clientAllowsV3();
            if(v3)option(fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL,fi.dy.masa.litematica.util.EasyPlaceProtocol.V3);
            bool(Configs.Print.EASY_PLACE_PROTOCOL,v3);
            option(Configs.Print.PRINT_SELECTION_TYPE,SelectionType.LITEMATICA_RENDER_LAYER);
            bool(Configs.Print.PLACE_IN_AIR,true);bool(Configs.Print.BREAK_EXTRA_BLOCK,false);
            option(Configs.Print.PLACE_DEFAULT_DIRECTION,DefaultPlaceDirectionType.NONE);
            bool(Configs.Print.BREAK_WRONG_BLOCK,true);bool(Configs.Print.BREAK_WRONG_STATE_BLOCK,true);
            bool(Configs.Placement.PRINT_USE_PACKET,false);
            bool(Configs.Placement.PRINT_CLOUD_STORE_REFILL,false);bool(Configs.Placement.PLACE_SAME_ITEM_FIRST,true);
            integer(Configs.Core.WORK_RANGE,(int)Math.ceil(net.minecraft.client.Minecraft.getInstance().player.blockInteractionRange()));
            integer(Configs.Placement.PLACE_BLOCKS_PER_TICK,4);integer(Configs.Placement.PLACE_INTERVAL,1);integer(Configs.Placement.ITEM_SWITCH_INTERVAL,2);
            PrinterGate.install(()->usesEmt() && GhastBuilder.permits(),(items,count)->false,pos -> pos instanceof BlockPos p && GhastBuilder.contains(p));
        }catch(RuntimeException | LinkageError error){
            try{close();}catch(RuntimeException restore){error.addSuppressed(restore);}
            throw error;
        }
    }
    private void bool(ConfigBoolean config,boolean value){booleans.put(config,config.getBooleanValue());config.setBooleanValue(value);}
    private void option(ConfigOptionList config,fi.dy.masa.malilib.config.IConfigOptionListEntry value){options.put(config,config.getOptionListValue());config.setOptionListValue(value);}
    private void integer(ConfigInteger config,int value){integers.put(config,config.getIntegerValue());config.setIntegerValue(value);}
    public void refreshProjection(){fi.dy.masa.litematica.util.SchematicWorldRefresher.INSTANCE.updateAll();}
    public void refreshProjection(BlockPos pos){fi.dy.masa.litematica.util.SchematicWorldRefresher.INSTANCE.markSchematicChunkForRenderUpdate(pos);}
    public void layer(int y) {
        pause();Configs.Placement.PLACE_SAME_ITEM_FIRST.setBooleanValue(GhastBuilder.stripActive());
        var range=DataManager.getRenderLayerRange();range.setAxis(Direction.Axis.Y);range.setLayerMode(LayerMode.ALL_BELOW);
        if(range.shouldFollowPlayer())range.toggleShouldFollowPlayer();range.setLayerBelow(y);
    }
    boolean enabled;
    public boolean usesEmt(){return !Boolean.getBoolean("tslhub.nativeExecutor");}
    public boolean mining(){return usesEmt() && (BreakUtils.INSTANCE.isNeedHandle() || BreakUtils.INSTANCE.hasActiveDestroyTarget());}
    public void disableProtocol(){Configs.Print.EASY_PLACE_PROTOCOL.setBooleanValue(false);}
    public void print(){enabled=true;Configs.Core.WORK_SWITCH.setBooleanValue(usesEmt());}

    public boolean continuous(){return GhastPlacement.clientAllowsV3();}
    public void pause(){enabled=false;Configs.Core.WORK_SWITCH.setBooleanValue(false);ActionManager.INSTANCE.clearQueue();}
    public void close() {
        if(closed)return;closed=true;
        try {
            pause();BreakUtils.INSTANCE.resetRuntime();
            for(var e:gate.entrySet())try{e.getKey().set(null,e.getValue());}catch(IllegalAccessException e1){throw new IllegalStateException(e1);}
            booleans.forEach(ConfigBoolean::setBooleanValue);options.forEach(ConfigOptionList::setOptionListValue);integers.forEach(ConfigInteger::setIntegerValue);
            var range=DataManager.getRenderLayerRange();range.setAxis(axis);range.setLayerMode(mode);range.setLayerSingle(layer);range.setLayerBelow(below);
            if(range.shouldFollowPlayer()!=follow)range.toggleShouldFollowPlayer();
        } finally {
            // Even a failed settings restore must leave automatic placement disabled.
            pause();
        }
    }
}
