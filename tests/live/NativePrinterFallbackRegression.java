import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import dev.cloudflight.building.*;
import fi.dy.masa.litematica.util.EasyPlaceUtils;
import me.aleksilassila.litematica.printer.utils.LitematicaUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LadderBlock;

/** Observe a real rejected state; verify the affected block type uses native placement while unrelated types keep V3. */
public final class NativePrinterFallbackRegression {
    private static boolean done;
    private static Object field(Object object,String name)throws Exception {
        var f=GhastBuilder.class.getDeclaredField(name);f.setAccessible(true);return f.get(object);
    }
    public static void run(Path out) {
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(done || !GhastBuilder.continuousPrinting())return;
            try {
                var run=field(null,"instance");
                var positions=(Set<BlockPos>)field(run,"nativePlacement");
                var plan=(GhastProjectionPlan)field(run,"plan");
                for(var pos:new ArrayList<>(positions)) {
                    var state=plan.projectedWorld().getBlockState(pos);
                    if(state.getBlock() instanceof LadderBlock)continue;
                    var before=GhastInventory.counts(true);var position=mc.player.position();
                    if(LitematicaUtils.usePrecisionPlacement(pos,state)!=null)
                        throw new AssertionError("Rejected position still uses encoded placement");
                    var control=pos.above(512);
                    var controlState=net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
                    if(LitematicaUtils.usePrecisionPlacement(control,state)!=null)throw new AssertionError("Known rejected block type did not retain native placement at another position");
                    if(!Objects.equals(LitematicaUtils.usePrecisionPlacement(control,controlState),
                            EasyPlaceUtils.applyPlacementProtocolV3(control,controlState,net.minecraft.world.phys.Vec3.atLowerCornerOf(control))))
                        throw new AssertionError("Fallback changed unrelated block types");
                    var phaseMethod=GhastBuilder.class.getDeclaredMethod("phase");phaseMethod.setAccessible(true);
                    String phase=String.valueOf(phaseMethod.invoke(run));
                    if(phase.equals("cruise") && GhastBuilder.contains(pos))throw new AssertionError("Rejected position remains in moving print selection");
                    if(!before.equals(GhastInventory.counts(true)) || !position.equals(mc.player.position()))
                        throw new AssertionError("Probe changed inventory or position");
                    done=true;
                    Files.writeString(out.resolve("native-printer-fallback-regression.json"),new GsonBuilder().setPrettyPrinting().create().toJson(Map.of(
                        "at",java.time.Instant.now().toString(),"passed",true,"position",pos.toShortString(),"wanted",state.toString(),
                        "phase",phase,"unrelatedBlockTypesPreserved",true,"worldChanges",0,"ordersSubmitted",0,"journal",GhastBuilder.logDirectory().toString())));
                    return;
                }
            }catch(Throwable failure) {
                done=true;
                try{Files.writeString(out.resolve("native-printer-fallback-regression.json"),new Gson().toJson(Map.of("passed",false,"error",failure.toString())));}
                catch(java.io.IOException problem){throw new IllegalStateException(problem);}
            }
        });
    }
}
