package dev.cloudflight.building;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimEnvironmentTest {
    static void run()throws Throwable{
        check(Items.OAK_SIGN.getDefaultInstance().getMaxStackSize()==16
            && Items.WATER_BUCKET.getDefaultInstance().getMaxStackSize()==1,"vanilla item components missing");
        checkImportedTargets();
        checkServerReach();
        checkStairStand();
        checkRidingLatency(0);
        checkRidingLatency(5);
        System.out.println("Environment: vanilla tags/components, strict schematic, packet reach and riding latency PASS");
    }

    private static void checkImportedTargets()throws Throwable{
        var path=Files.createTempFile("sim-soil-", ".litematic");
        var soil=new BlockPos(0,64,0);
        try{
            writePlant(path,"dirt");
            var sim=BuildSimEngine.replay(path,2000);
            check(sim.serverState(soil).is(Blocks.DIRT) && sim.serverState(soil.above()).is(Blocks.OAK_SAPLING),"dirt/sapling server result");
            writePlant(path,"stone");
            try{BuildSimEngine.replay(path,2000);}
            catch(AssertionError failure){
                if(!failure.getMessage().startsWith("unbuilt target "+soil.above()+" expected=Block{minecraft:oak_sapling}"))throw failure;
                return;
            }
            throw new AssertionError("an imported schematic passed with a missing sapling");
        }finally{Files.deleteIfExists(path);}
    }

    private static void writePlant(Path path,String soil)throws Exception{
        var region=new CompoundTag();
        var position=new CompoundTag();var size=new CompoundTag();
        for(String axis:List.of("x","y","z")){position.putInt(axis,0);size.putInt(axis,axis.equals("y")?2:1);}
        region.put("Position",position);region.put("Size",size);
        var palette=new ListTag();
        for(String block:List.of("air",soil,"oak_sapling")){
            var state=new CompoundTag();state.putString("Name","minecraft:"+block);palette.add(state);
        }
        region.put("BlockStatePalette",palette);region.putLongArray("BlockStates",new long[]{1 | (2 << 2)});
        var regions=new CompoundTag();regions.put("plant",region);
        var root=new CompoundTag();root.putInt("Version",6);root.put("Regions",regions);
        NbtIo.writeCompressed(root,path);
    }

    private static void checkServerReach()throws Exception{
        var sim=new BuildSimEngine("environment",1,100);
        sim.minDelay=sim.maxDelay=5;
        var near=new BlockPos(0,64,0);var far=near.east(50);var stale=near.south();var leave=near.west();
        for(var target:List.of(near,far,stale,leave)){
            blueprint.put(target,Blocks.STONE.defaultBlockState());
            blocks.put(target.below(),Blocks.STONE.defaultBlockState());
        }
        sim.add(Items.STONE,4);sim.start();
        for(var target:List.of(near,far,stale)){
            clickTop(sim,target.below());
        }
        sim.server.remove(stale.below());
        time=5;sim.drain();
        check(sim.serverState(near).is(Blocks.STONE) && sim.serverState(far).isAir() && sim.serverState(stale).isAir(),
            "server accepted an out-of-range click or a stale support, or rejected a nearby click");
        clickTop(sim,leave.below());position(ghast.position().add(50,0,0));
        time=10;sim.drain();
        check(sim.serverState(leave).isAir() && rider.getInventory().countItem(Items.STONE)==3,
            "a rejected request changed inventory or world after the rider left reach");
        position(new Vec3(-2,65.8,0));clickTop(sim,leave.below());
        var inventory=rider.getInventory();inventory.setItem(inventory.getSelectedSlot(),ItemStack.EMPTY);
        time=15;sim.drain();check(sim.serverState(leave).isAir(),"server consumed a removed inventory stack");
    }

    private static void clickTop(BuildSimEngine sim,BlockPos support){
        var hit=new BlockHitResult(Vec3.atCenterOf(support).add(0,.5,0),Direction.UP,support,false);
        check(sim.use(hit,InteractionHand.MAIN_HAND).consumesAction(),"probe did not send click at "+support);
    }

    private static void checkStairStand()throws Exception{
        var sim=new BuildSimEngine("environment",1,100);
        var target=new BlockPos(0,64,0);
        var wanted=Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.EAST);
        blueprint.put(target,wanted);
        for(var support:List.of(target.below(),target.east(),target.south()))blocks.put(support,Blocks.STONE.defaultBlockState());
        sim.start();sim.run.cells.nativePlacement.add(target);
        check(!sim.run.canClickFrom(target,wanted,new Vec3(4.66,68.87,.54)),"accepted a face that only gives top-half stairs");
        check(sim.run.canClickFrom(target,wanted,new Vec3(.5,68.87,.5)),"rejected a stand exposing the floor");
        check(rider.getMainHandItem().isEmpty() && rider.getYRot()==0 && rider.getXRot()==0,"planning a stand changed the player's hand or look");
    }

    private static void checkRidingLatency(int delay)throws Throwable{
        var sim=new BuildSimEngine("environment",1,100);
        sim.minDelay=sim.maxDelay=delay;
        var from=ghast.position();
        sim.run.flight.target(from.add(0,0,10));sim.run.flight.move(ghast);
        for(time=0;time<delay;time++){physics();check(ghast.position().equals(from),"riding input applied before delivery");}
        physics();check(ghast.getZ()>from.z,"forward input missing on delivery tick");
        double speed=ghast.getDeltaMovement().z;
        rider.setYRot(90);rider.setXRot(30);
        rider.connection.send(new ServerboundMovePlayerPacket.Rot(90,30,false,false));sim.run.flight.release();
        long releaseAt=time+delay;
        for(time++;time<releaseAt;time++){
            physics();
            check(serverYaw==0 && serverPitch==0 && ghast.getDeltaMovement().z>speed,"release/look overtook movement");
            speed=ghast.getDeltaMovement().z;
        }
        physics();
        check(serverYaw==90 && serverPitch==30 && ghast.getDeltaMovement().z<speed,"delivered release/look did not affect motion");
    }
}
