package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import fi.dy.masa.litematica.util.EasyPlaceProtocol;
import java.util.*;
import me.aleksilassila.litematica.printer.config.Configs;
import me.aleksilassila.litematica.printer.printer.ActionManager;
import me.aleksilassila.litematica.printer.printer.PlayerLook;
import me.aleksilassila.litematica.printer.utils.*;
import net.minecraft.core.*;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.*;

public final class EmtBackendTest {
    private static final BlockPos POS=new BlockPos(0,64,0);
    private static int sequence;
    private static BlockHitResult hit(BlockPos pos,Direction face){return new BlockHitResult(Vec3.atCenterOf(pos),face,pos,false);}
    private static InteractionResult before(BlockHitResult hit){return GhastBuilder.beforeUse(rider,mc.level,InteractionHand.MAIN_HAND,hit);}
    private static ServerboundUseItemOnPacket packet(BlockHitResult hit){return new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit,++sequence);}
    private static void queue()throws Exception{
        var field=field(ActionManager.class,"queuedClick");field.set(ActionManager.INSTANCE,allocate(field.getType()));
    }
    private static boolean empty()throws Exception{return field(ActionManager.class,"queuedClick").get(ActionManager.INSTANCE)==null;}
    private static void settings()throws Exception{
        var protocol=fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL;
        for(var original:List.of(EasyPlaceProtocol.AUTO,EasyPlaceProtocol.V3,EasyPlaceProtocol.NONE)){
            protocol.setOptionListValue(original);Configs.Print.EASY_PLACE_PROTOCOL.setBooleanValue(true);
            Configs.Placement.PRINT_USE_PACKET.setBooleanValue(true);Configs.Print.BREAK_WRONG_BLOCK.setBooleanValue(false);
            Configs.Print.BREAK_WRONG_STATE_BLOCK.setBooleanValue(false);
            Configs.Placement.PLACE_SAME_ITEM_FIRST.setBooleanValue(false);Configs.Placement.ITEM_SWITCH_INTERVAL.setIntegerValue(2);
            Configs.Core.WORK_SWITCH.setBooleanValue(true);
            var range=fi.dy.masa.litematica.data.DataManager.getRenderLayerRange();var mode=range.getLayerMode();var axis=range.getAxis();int below=range.getLayerBelow();
            var gates=new LinkedHashMap<java.lang.reflect.Field,Object>();
            if(dev.cloudflight.BuildTarget.MINECRAFT.equals("26.3")){
                var gate=Class.forName("me.aleksilassila.litematica.printer.compat26_3.PrinterGate");
                for(var name:List.of("allowed","refill","selection")){var member=field(gate,name);gates.put(member,member.get(null));}
            }
            var printer=new GhastPrinter();boolean v3=original!=EasyPlaceProtocol.NONE;
            check(printer.usesEmt() && !Configs.Core.WORK_SWITCH.getBooleanValue(),"constructor started worker");
            check(Configs.Print.EASY_PLACE_PROTOCOL.getBooleanValue()==v3 && (!v3 || fi.dy.masa.litematica.util.PlacementHandler.getEffectiveProtocolVersion()==EasyPlaceProtocol.V3),"effective V3 without Servux / client opt-out");
            check(!Configs.Placement.PRINT_USE_PACKET.getBooleanValue() && Configs.Print.BREAK_WRONG_BLOCK.getBooleanValue() && Configs.Print.BREAK_WRONG_STATE_BLOCK.getBooleanValue(),"unsafe EMT configs");
            check(Configs.Print.PRINT_SELECTION_TYPE.getOptionListValue()==me.aleksilassila.litematica.printer.enums.SelectionType.LITEMATICA_RENDER_LAYER
                && Configs.Print.PLACE_IN_AIR.getBooleanValue() && !Configs.Print.BREAK_EXTRA_BLOCK.getBooleanValue()
                && Configs.Print.PLACE_DEFAULT_DIRECTION.getOptionListValue()==me.aleksilassila.litematica.printer.enums.DefaultPlaceDirectionType.NONE,"wrong selection/placement mode");
            printer.print();check(Configs.Core.WORK_SWITCH.getBooleanValue(),"EMT never enabled");
            queue();printer.pause();check(empty() && !Configs.Core.WORK_SWITCH.getBooleanValue(),"pause did not clear queue/switch");
            printer.disableProtocol();check(!Configs.Print.EASY_PLACE_PROTOCOL.getBooleanValue(),"disableProtocol");
            printer.layer(64);
            check(Configs.Placement.PLACE_SAME_ITEM_FIRST.getBooleanValue() && Configs.Placement.ITEM_SWITCH_INTERVAL.getIntegerValue()==1,"layer lost material batching");
            printer.print();queue();set(BreakUtils.INSTANCE,"breakPos",POS);
            check(printer.mining(),"missing real EMT destroy target");printer.close();printer.close();
            check(!printer.mining() && empty() && !Configs.Core.WORK_SWITCH.getBooleanValue(),"close left EMT running");
            check(protocol.getOptionListValue()==original && Configs.Print.EASY_PLACE_PROTOCOL.getBooleanValue() && Configs.Placement.PRINT_USE_PACKET.getBooleanValue()
                && !Configs.Print.BREAK_WRONG_BLOCK.getBooleanValue() && !Configs.Print.BREAK_WRONG_STATE_BLOCK.getBooleanValue(),"prior configs not restored");
            check(!Configs.Placement.PLACE_SAME_ITEM_FIRST.getBooleanValue() && Configs.Placement.ITEM_SWITCH_INTERVAL.getIntegerValue()==2,"material configs not restored");
            check(range.getLayerMode()==mode && range.getAxis()==axis && range.getLayerBelow()==below,"render range not restored");
            for(var gate:gates.entrySet())check(gate.getKey().get(null)==gate.getValue(),"gate not restored: "+gate.getKey());
        }
        protocol.setOptionListValue(EasyPlaceProtocol.AUTO);
    }
    private static BuildSimEngine fixture(Block... targets)throws Exception{
        var sim=new BuildSimEngine("emt",1,1000);
        for(int index=0;index<targets.length;index++)blueprint.put(POS.east(index),targets[index].defaultBlockState());
        sim.inventory.stock(0,new ItemStack(Items.STONE,32));sim.park(POS.getY());
        check(GhastBuilder.usesEmt() && GhastBuilder.permits(),"parked EMT not permitted");return sim;
    }
    private static void bridge()throws Exception{
        var sim=fixture(Blocks.STONE);var run=sim.run;var air=BuildProtocol.hit(POS,blueprint.get(POS));var support=POS.below();
        check(ConfigUtils.isPrinterEnable(),"ownership denied permitted EMT");
        run.chunkWait="wait";check(!ConfigUtils.isPrinterEnable(),"EMT allowed while not permitted");run.chunkWait="";
        System.setProperty("tslhub.nativeExecutor","true");
        try{check(!ConfigUtils.isPrinterEnable(),"foreign worker in native mode");run.printer.print();check(!Configs.Core.WORK_SWITCH.getBooleanValue(),"native override enabled EMT");}
        finally{System.clearProperty("tslhub.nativeExecutor");}run.printer.print();
        int inputs=inputPackets;ActionManager.INSTANCE.setShift(rider,true);check(inputPackets==inputs,"EMT dismounted rider");
        ActionManager.INSTANCE.setShift(rider,false);check(inputPackets==inputs+1,"shift release suppressed");
        check(before(air)==InteractionResult.PASS && run.cells.placeAttempts.isEmpty(),"unsent callback recorded");
        run.tick();check(run.cells.placeAttempts.isEmpty() && field(GhastBuilder.class,"pendingEmtClick").get(run)==null,"cancelled callback survived tick");
        blocks.put(support,Blocks.CHEST.defaultBlockState());check(before(hit(support,Direction.UP))==InteractionResult.FAIL,"mounted support opened chest");
        blocks.put(support,Blocks.STONE.defaultBlockState());check(before(air)==InteractionResult.PASS,"air hit rejected");
        blocks.put(POS,Blocks.STONE.defaultBlockState());var sent=packet(air);GhastBuilder.sentUse(sent);GhastBuilder.sentUse(sent);
        check(run.cells.placeAttempts.get(POS)==1 && run.cells.awaitingProtocol(POS,run.ticks) && sim.count("place_intent")==1
            && run.cells.pendingEvidence.contains(POS) && run.lastMaterialTarget.equals(POS) && run.lastPrintMaterial==Items.STONE,"lost pre-prediction target / duplicate receipt");
        blocks.remove(POS);run.ticks+=BuildCellLedger.RECEIPT_WINDOW;
        var face=hit(support,Direction.UP);GhastBuilder.sentUse(packet(face));
        check(run.cells.placeAttempts.get(POS)==2 && !run.cells.awaitingProtocol(POS,run.ticks),"direct neighbor packet fallback");
        var direct=hit(POS,Direction.UP);check(before(direct)==InteractionResult.PASS,"vanilla same-cell click rejected");
        GhastBuilder.sentUse(packet(direct));check(!run.cells.awaitingProtocol(POS,run.ticks),"vanilla same-cell click counted as V3");
        for(int attempt=4;attempt<=8;attempt++){check(before(face)==InteractionResult.PASS,"bounded retry "+attempt);GhastBuilder.sentUse(packet(face));}
        check(before(face)==InteractionResult.FAIL && "CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel")) && sim.count("place_intent")==8,"ninth attempt did not defer");
        run.printer.close();
        sim=fixture(Blocks.STRIPPED_OAK_LOG);run=sim.run;blocks.put(POS,Blocks.OAK_LOG.defaultBlockState());sim.inventory.stock(0,new ItemStack(Items.IRON_AXE));
        check(before(air)==InteractionResult.PASS,"axe click incorrectly redirected");GhastBuilder.sentUse(packet(air));
        check(run.cells.placeAttempts.containsKey(POS),"missing in-place axe intent");run.printer.close();
    }
    private static void directionalClick(boolean protocol,boolean fail)throws Exception{
        var sim=new BuildSimEngine("v3_golden",1,1000);sim.minDelay=sim.maxDelay=0;
        var wanted=(protocol?Blocks.OAK_STAIRS:Blocks.CHEST).defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.EAST);
        var support=POS.below();blueprint.put(POS,wanted);blocks.put(support,Blocks.STONE.defaultBlockState());
        var item=wanted.getBlock().asItem();sim.inventory.stock(0,new ItemStack(item,16));BackendTestFixture.cruise(sim,64);
        check(GhastBuilder.contains(POS),"new directional target was excluded from cruise");
        var manager=ActionManager.INSTANCE;var aim=new PlayerLook(Direction.WEST.toYRot(),7);
        float yaw=47,pitch=-9;
        rider.setYRot(yaw);rider.setXRot(pitch);rider.setYHeadRot(22);ghast.setYRot(32);ghast.setXRot(4);
        var velocity=ghast.getDeltaMovement();
        check(manager.queueClick(protocol?POS:support,Direction.UP,new Vec3(.2,0,.3),false,1,new Item[]{item},ActionManager.ActionSource.PRINT,false),"failed to queue real EMT click");
        if(protocol){manager.hitModifier=LitematicaUtils.usePrecisionPlacement(POS,wanted);manager.useProtocol=true;
            check(BuildProtocol.encode(POS,wanted).equals(manager.hitModifier),"EMT V3 hit differs from backend encoder");}
        manager.setLook(aim);
        check(manager.look==null,"queued aim leaked to EMT packet override");
        BackendTestFixture.rotation(new ServerboundMovePlayerPacket.Rot(yaw,pitch,rider.onGround(),rider.horizontalCollision),yaw,pitch);
        if(!protocol){set(manager,"needWaitModifyLook",true);time++;position(ghast.position().add(.85,0,0));}
        var packets=new ArrayList<Packet<?>>();var failure=new IllegalStateException("test click failure");long sendTick=time;
        packetProbe=packet->{
            if(packet instanceof ServerboundMovePlayerPacket.Rot || packet instanceof ServerboundUseItemOnPacket)packets.add(packet);
            if(packet instanceof ServerboundUseItemOnPacket){
                check(time==sendTick && rider.getYRot()==aim.yaw() && rider.getXRot()==aim.pitch() && rider.getYHeadRot()==aim.yaw()
                    && manager.look==null,"EMT use did not see isolated same-tick aim");
                if(fail)throw failure;
            }
        };
        try{check(manager.sendQueue(rider).isSent() && !fail,"EMT wait/stale guard dropped aimed click");}
        catch(IllegalStateException error){if(!fail || error!=failure)throw error;}
        finally{packetProbe=null;}
        check(packets.size()==3 && packets.get(1) instanceof ServerboundUseItemOnPacket,"wrong EMT click sequence: "+packets);
        BackendTestFixture.rotation(packets.getFirst(),aim.yaw(),aim.pitch());BackendTestFixture.rotation(packets.getLast(),yaw,pitch);
        check(time==sendTick && rider.getYRot()==yaw && rider.getXRot()==pitch && rider.getYHeadRot()==22 && manager.look==null
            && ghast.getYRot()==32 && ghast.getXRot()==4 && ghast.getDeltaMovement().equals(velocity),"aim changed rider or mount heading");
        if(!fail){
            if(!protocol)check(sim.lastUse.getLocation().distanceTo(Vec3.atCenterOf(support).add(0,.5,0).add(new Vec3(.2,0,.3).yRot(180f).scale(.5)))<1e-6,
                "isolating look changed native hit offset: "+sim.lastUse.getLocation());
            check(empty() && sim.run.cells.awaitingProtocol(POS,sim.run.ticks)==protocol,"real EMT send was not classified correctly");
            sim.drain();check(sim.serverState(POS)==wanted && serverYaw==yaw && serverPitch==pitch,"wrong server placement or restored aim");
        }
        sim.run.printer.close();
        System.out.println("EMT_ATOMIC_LOOK_OK v3="+protocol+" exception="+fail+" packets="+packets.size());
    }
    private static void fallback()throws Exception{
        var sim=fixture(Blocks.STONE,Blocks.DIRT,Blocks.COBBLESTONE);var run=sim.run;
        for(int attempt=0;attempt<BuildCellLedger.MAX_SILENT_V3;attempt++){
            for(var entry:blueprint.entrySet()){
                sim.inventory.stock(0,new ItemStack(entry.getValue().getBlock().asItem(),16));var air=BuildProtocol.hit(entry.getKey(),entry.getValue());
                check(before(air)==InteractionResult.PASS,"V3 retry blocked");GhastBuilder.sentUse(packet(air));
            }
            run.ticks+=BuildCellLedger.RECEIPT_WINDOW;run.executor.tickEmtCompanion();
        }
        check(!run.motion.continuous && !Configs.Print.EASY_PLACE_PROTOCOL.getBooleanValue() && sim.count("printer_protocol_silent")==1,"silent V3 still enabled");
        check(sim.attempts==0 && sim.miningStarts==0,"companion issued ordinary placement/mining");run.printer.close();
        sim=fixture(Blocks.STONE);run=sim.run;run.cells.recordIntent(POS,run.ticks,null,false);
        check(run.stock.awaitingConfirmation(),"invalid mining fixture");set(BreakUtils.INSTANCE,"breakPos",POS);
        var equipment=GhastEquipment.read(rider);run.motion.print(equipment);check(run.phase().equals("print") && run.printer.mining(),"confirmation interrupted EMT mining");
        BreakUtils.INSTANCE.resetRuntime();run.motion.print(equipment);check(run.phase().equals("confirm"),"confirmation did not resume after mining");run.printer.close();
    }
    private static void companion()throws Exception{
        for(boolean fill:List.of(true,false)){
            var sim=new BuildSimEngine("emt_bucket",1,1000);var run=sim.run;
            var wanted=Blocks.OAK_FENCE.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,fill);var before=wanted.cycle(BlockStateProperties.WATERLOGGED);
            blueprint.put(POS,wanted);blocks.put(POS,before);sim.inventory.stock(0,new ItemStack(fill?Items.WATER_BUCKET:Items.BUCKET));sim.park(64);
            ghast.setDeltaMovement(new Vec3(.05,0,0));run.executor.tickEmtCompanion();check(run.cells.placeAttempts.isEmpty(),"moving bucket click");
            ghast.setDeltaMovement(Vec3.ZERO);check(!GhastBuilder.contains(POS),"EMT claimed bucket");run.executor.tickEmtCompanion();run.executor.tickEmtCompanion();
            check(run.cells.placeAttempts.getOrDefault(POS,0)==1 && run.cells.adjustmentBefore.get(POS)==before && sim.count("place_intent")==1,"bucket dispatch/receipt fill="+fill);run.printer.close();
        }
        var sim=new BuildSimEngine("emt_empty_hand",1,1000);var run=sim.run;var closed=Blocks.OAK_TRAPDOOR.defaultBlockState();
        blueprint.put(POS,closed.cycle(BlockStateProperties.OPEN));blocks.put(POS,closed);
        for(int slot=0;slot<36;slot++)sim.inventory.stock(slot,new ItemStack(Items.STONE));sim.park(64);
        check(run.motion.stationaryPlacement(POS) && !run.executor.reserveSwitchSlot(),"full inventory trapdoor must keep the parked guide");
        run.executor.tickEmtCompanion();check(GhastBuilder.contains(POS) && run.cells.placeAttempts.isEmpty(),"companion stole EMT guide with full inventory");
        sim.inventory.stock(3,ItemStack.EMPTY);check(!GhastBuilder.contains(POS) && !run.motion.stationaryPlacement(POS),"both backends claimed empty hand");run.executor.tickEmtCompanion();run.executor.tickEmtCompanion();
        check(run.cells.placeAttempts.getOrDefault(POS,0)==1 && run.cells.adjustmentBefore.get(POS)==closed && sim.count("place_intent")==1,"empty hand did not record exactly one send");run.printer.close();
    }
    private static void leverWithFullHotbar()throws Exception{
        for(boolean powered:List.of(true,false)){
            var sim=new BuildSimEngine("emt_lever",1,1000);var run=sim.run;sim.minDelay=sim.maxDelay=3;
            var wanted=Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,AttachFace.FLOOR)
                .setValue(BlockStateProperties.POWERED,powered);
            var before=wanted.cycle(BlockStateProperties.POWERED);
            blueprint.put(POS,wanted);blocks.put(POS,before);blocks.put(POS.below(),Blocks.STONE.defaultBlockState());
            for(int slot=0;slot<9;slot++)sim.inventory.stock(slot,new ItemStack(Items.STONE,slot+1));
            BackendTestFixture.cruise(sim,64);
            run.cells.placeAttempts.put(POS,1);run.cells.missed.add(POS);
            check(!run.motion.stationaryPlacement(POS) && before(hit(POS,Direction.UP))==InteractionResult.FAIL,
                "a queued printer action could duplicate a moving adjustment");
            check(!GhastBuilder.contains(POS),"EMT retained the lever when an empty backpack slot was available");
            run.executor.tickEmtCompanion();run.executor.tickEmtCompanion();
            check(sim.inventory.swaps==1 && rider.getMainHandItem().isEmpty() && rider.getInventory().getItem(9).getCount()==1,
                "the occupied hotbar stack was not preserved in the backpack");
            check(sim.count("place_intent")==1 && run.cells.adjustmentBefore.get(POS)==before && sim.serverState(POS)==before,
                "lever switch retried or was confirmed before the server replied");
            time+=3;sim.drain();run.executor.tickEmtCompanion();
            check(sim.toggles==1 && sim.serverState(POS)==wanted && sim.count("place_intent")==1,
                "lever did not settle at the requested state after the server reply, powered="+powered);
            run.printer.close();
        }
    }
    public static void main(String[] args)throws Exception{
        BackendTestFixture.start();Class.forName(Configs.class.getName());settings();bridge();
        directionalClick(false,false);directionalClick(true,false);directionalClick(false,true);
        fallback();companion();leverWithFullHotbar();
        System.out.println("EMT config lifecycle, ownership, mounted shift, send ledger, retry, silent V3 and mining PASS");
    }
}
