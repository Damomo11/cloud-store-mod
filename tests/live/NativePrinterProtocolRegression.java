import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import dev.cloudflight.building.*;
import fi.dy.masa.litematica.util.*;
import me.aleksilassila.litematica.printer.config.Configs;
import me.aleksilassila.litematica.printer.utils.LitematicaUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.Vec3;

/** Read-only encoding regression through the installed, transformed native printer entry point. */
public final class NativePrinterProtocolRegression {
    private static boolean done;
    public static void run(Path out)throws Exception {
        var mc=Minecraft.getInstance();
        if(GhastBuilder.active() || mc.player==null || Configs.Core.WORK_SWITCH.getBooleanValue())
            throw new IllegalStateException("Loaded, paused construction and stopped printer required");
        var protocol=fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL.getOptionListValue();
        boolean enabled=Configs.Print.EASY_PLACE_PROTOCOL.getBooleanValue();
        var pos=mc.player.blockPosition();var base=Vec3.atLowerCornerOf(pos);
        try {
            fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL.setOptionListValue(EasyPlaceProtocol.V3);
            Configs.Print.EASY_PLACE_PROTOCOL.setBooleanValue(true);
            var ladder=Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,Direction.WEST);
            if(!Objects.equals(LitematicaUtils.usePrecisionPlacement(pos,ladder),EasyPlaceUtils.applyPlacementProtocolV3(pos,ladder,base)))
                throw new AssertionError("Manual printer encoding changed outside automatic construction");
        }finally {
            fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL.setOptionListValue(protocol);
            Configs.Print.EASY_PLACE_PROTOCOL.setBooleanValue(enabled);
        }
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            if(done || !GhastBuilder.continuousPrinting())return;
            done=true;
            try {
                var before=GhastInventory.counts(true);var position=mc.player.position();
                var states=new ArrayList<BlockState>();int ladders=0;
                for(var facing:Direction.Plane.HORIZONTAL) {
                    var ladder=Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,facing);
                    if(LitematicaUtils.usePrecisionPlacement(pos,ladder)!=null)throw new AssertionError("Ladder still uses encoded placement: "+facing);
                    ladders++;
                    for(var half:Half.values())states.add(Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,facing).setValue(StairBlock.HALF,half));
                }
                for(var axis:Direction.Axis.values())states.add(Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis));
                for(var type:SlabType.values())states.add(Blocks.NETHER_BRICK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,type));
                for(var state:states)if(!Objects.equals(LitematicaUtils.usePrecisionPlacement(pos,state),EasyPlaceUtils.applyPlacementProtocolV3(pos,state,base)))
                    throw new AssertionError("Other directional states lost encoded placement: "+state);
                if(!before.equals(GhastInventory.counts(true)) || !position.equals(mc.player.position()))throw new AssertionError("Encoding probe changed player or inventory");
                Files.writeString(out.resolve("native-printer-protocol-regression.json"),new GsonBuilder().setPrettyPrinting().create().toJson(Map.of(
                    "at",java.time.Instant.now().toString(),"passed",true,"manualEncodingPreserved",true,"ladderFallbackCases",ladders,
                    "otherEncodedStates",states.size(),"worldChanges",0,"ordersSubmitted",0,"journal",GhastBuilder.logDirectory().toString())));
            }catch(Throwable failure) {
                try{Files.writeString(out.resolve("native-printer-protocol-regression.json"),new Gson().toJson(Map.of("passed",false,"error",failure.toString())));}
                catch(java.io.IOException problem){throw new IllegalStateException(problem);}
            }
        });
    }
}
