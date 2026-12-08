package dev.cloudflight;

import dev.cloudflight.building.*;
import java.lang.invoke.MethodHandles;
import java.util.*;
import me.aleksilassila.litematica.printer.enums.BlockMatchResult;
import me.aleksilassila.litematica.printer.guide.*;
import me.aleksilassila.litematica.printer.printer.SchematicBlockContext;
import me.aleksilassila.litematica.printer.printer.action.Action;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.*;
import org.objectweb.asm.*;

/** Real vanilla placement and, under Fabric, transformed EMT guides; no client or window. */
public final class GhastPlacementTest {
    private static final Map<BlockPos,BlockState> cells=new HashMap<>();
    private static boolean chunksLoaded=true;
    public static boolean loadedAt(BlockPos pos){return chunksLoaded;}
    private static final BlockPos target=new BlockPos(-78903,222,-37798);
    public static BlockState stateAt(BlockPos pos){return cells.getOrDefault(pos,Blocks.AIR.defaultBlockState());}
    public static FluidState fluidAt(BlockPos pos){return stateAt(pos).getFluidState();}
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static sun.misc.Unsafe memory()throws Exception{
        var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);return (sun.misc.Unsafe)f.get(null);
    }
    private static void field(Object owner,Class<?> type,String name,Object value)throws Exception{
        var f=type.getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }
    private static ClientLevel world()throws Exception{
        // Skip ClientLevel construction and provide only the block/fluid reads used by vanilla placement.
        // Generated overrides avoid depending on a version-specific ClientLevel constructor signature.
        var writer=new ClassWriter(0);String owner="dev/cloudflight/GhastPlacementTestWorld";
        writer.visit(Opcodes.V21,Opcodes.ACC_PUBLIC|Opcodes.ACC_SUPER,owner,null,"net/minecraft/client/multiplayer/ClientLevel",null);
        for(var entry:Map.of("getBlockState",new String[]{"stateAt","net/minecraft/world/level/block/state/BlockState"},
                "getFluidState",new String[]{"fluidAt","net/minecraft/world/level/material/FluidState"}).entrySet()){
            String signature="(Lnet/minecraft/core/BlockPos;)L"+entry.getValue()[1]+";";
            var method=writer.visitMethod(Opcodes.ACC_PUBLIC,entry.getKey(),signature,null,null);
            method.visitCode();method.visitVarInsn(Opcodes.ALOAD,1);
            method.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastPlacementTest",entry.getValue()[0],signature,false);
            method.visitInsn(Opcodes.ARETURN);method.visitMaxs(1,2);method.visitEnd();
        }
        var loaded=writer.visitMethod(Opcodes.ACC_PUBLIC,"hasChunkAt","(Lnet/minecraft/core/BlockPos;)Z",null,null);
        loaded.visitCode();loaded.visitVarInsn(Opcodes.ALOAD,1);loaded.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastPlacementTest","loadedAt","(Lnet/minecraft/core/BlockPos;)Z",false);loaded.visitInsn(Opcodes.IRETURN);loaded.visitMaxs(1,2);loaded.visitEnd();
        writer.visitEnd();return (ClientLevel)memory().allocateInstance(MethodHandles.lookup().defineClass(writer.toByteArray()));
    }
    private static final class Placement extends BlockPlaceContext {
        Placement(ClientLevel world,LocalPlayer player,Direction support){
            super(world,player,InteractionHand.MAIN_HAND,ItemStack.EMPTY,new BlockHitResult(
                Vec3.atCenterOf(target).add(support.getStepX()*.5,support.getStepY()*.5,support.getStepZ()*.5),
                support.getOpposite(),target.relative(support),false));
        }
    }
    private static Action action(ClientLevel world,BlockState wanted)throws Exception{
        var ctx=(SchematicBlockContext)memory().allocateInstance(SchematicBlockContext.class);
        for(var entry:Map.of("blockPos",(Object)target,"level",world,"currentState",Blocks.AIR.defaultBlockState(),"requiredState",wanted).entrySet())
            field(ctx,SchematicBlockContext.class,entry.getKey(),entry.getValue());
        var block=wanted.getBlock();String guide=block instanceof LadderBlock?"LadderGuide":block instanceof WallTorchBlock?"TorchGuide"
            :block instanceof AmethystClusterBlock?"AmethystGuide":block instanceof LanternBlock?"LanternGuide"
            :block instanceof WallBannerBlock?"BannerGuide":block instanceof WallSkullBlock?"SkullGuide"
            :block instanceof WallSignBlock?"SignGuide":block instanceof TripWireHookBlock?"TripWireHookGuide":null;
        var type=guide==null?DefaultGuide.class:Class.forName("me.aleksilassila.litematica.printer.guide.guides."+guide).asSubclass(Guide.class);
        return type.getConstructor(SchematicBlockContext.class).newInstance(ctx).buildAction(BlockMatchResult.MISSING).action();
    }
    private static List<BlockState> orientations(Block block){
        var states=new ArrayList<BlockState>();var base=block.defaultBlockState();
        if(block instanceof FaceAttachedHorizontalDirectionalBlock){
            for(var face:AttachFace.values())for(var facing:Direction.Plane.HORIZONTAL)
                states.add(base.setValue(BlockStateProperties.ATTACH_FACE,face).setValue(BlockStateProperties.HORIZONTAL_FACING,facing));
        }else if(base.hasProperty(BlockStateProperties.HORIZONTAL_FACING)){
            for(var facing:Direction.Plane.HORIZONTAL)states.add(base.setValue(BlockStateProperties.HORIZONTAL_FACING,facing));
        }else if(base.hasProperty(BlockStateProperties.FACING)){
            for(var facing:Direction.values())states.add(base.setValue(BlockStateProperties.FACING,facing));
        }else if(block instanceof LanternBlock){
            for(boolean hanging:new boolean[]{false,true})states.add(base.setValue(BlockStateProperties.HANGING,hanging));
        }
        return states;
    }
    private static String profile(Action action){
        return action==null?"none":action.requiresSupport()+":"+action.getSides()+":"+action.getPlayerLook()+":"+action.getNeedWaitModifyLook();
    }
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        // This fixture contains only air/stone, neither has unstable-support tags.
        // Fabric defers binding built-in tags until resources load, which this headless fixture does not do.
        var bind=Holder.Reference.class.getDeclaredMethod("bindTags",Collection.class);bind.setAccessible(true);
        for(var block:List.of(Blocks.AIR,Blocks.STONE))bind.invoke(block.builtInRegistryHolder(),Set.of());
        boolean transformed=Arrays.asList(args).contains("printer");
        var world=world();var player=(LocalPlayer)memory().allocateInstance(LocalPlayer.class);
        Object run=null,previous=null;boolean wasRunning=false;java.lang.reflect.Field instance=null,running=null;
        if(transformed){
            var constructor=GhastBuilder.class.getDeclaredConstructor();constructor.setAccessible(true);run=constructor.newInstance();
            field(run,GhastBuilder.class,"continuous",true);
            instance=GhastBuilder.class.getDeclaredField("instance");instance.setAccessible(true);previous=instance.get(null);instance.set(null,run);
            running=GhastBuilder.class.getDeclaredField("running");running.setAccessible(true);wasRunning=running.getBoolean(null);running.setBoolean(null,true);
        }
        int cases=0;
        try{
            for(var block:BuiltInRegistries.BLOCK){
                if(GhastPlacement.support(block.defaultBlockState())==null)continue;
                for(var wanted:orientations(block))for(boolean crowded:new boolean[]{false,true})for(var facing:Direction.Plane.HORIZONTAL){
                    var side=GhastPlacement.support(wanted);cells.clear();
                    check(GhastPlacement.supportAt(world,target,wanted)==null,"missing support was treated as a real click surface");
                    if(transformed){
                        var unsupported=action(world,wanted);
                        running.setBoolean(null,false);var manual=action(world,wanted);running.setBoolean(null,true);
                        check(profile(unsupported).equals(profile(manual)),"support-free protocol placement path changed: "+wanted);
                        if(!wanted.canSurvive(world,target))check(unsupported==null,"missing support bypassed the upstream survival guard: "+wanted);
                    }
                    if(crowded)for(var neighbor:Direction.values())cells.put(target.relative(neighbor),Blocks.STONE.defaultBlockState());
                    cells.put(target.relative(side),Blocks.STONE.defaultBlockState());
                    check(GhastPlacement.supportAt(world,target,wanted)==side,"real support was not selected: "+wanted);
                    boolean faceOnly=GhastPlacement.faceOnly(wanted);
                    player.setYRot(facing.toYRot());player.setXRot(0);
                    if(transformed){
                        var action=action(world,wanted);check(action!=null,"supported guide returned no action: "+wanted);
                        check(action.requiresSupport()&&action.getSides().keySet().equals(Set.of(side)),"guide missed the real supporting neighbor: "+wanted);
                        check(action.getValidSide(world,target)==side,"action ignored the selected support: "+wanted);
                        check((action.getPlayerLook()==null)==faceOnly,"guide camera requirement differs from vanilla: "+wanted);
                        check(action.getNeedWaitModifyLook()==!faceOnly,"guide waited without a camera requirement: "+wanted);
                        if(action.getPlayerLook()!=null){player.setYRot(action.getPlayerLook().yaw());player.setXRot(action.getPlayerLook().pitch());}
                    }else if(!faceOnly)player.setYRot(wanted.getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot());
                    var ctx=new Placement(world,player,side);
                    check(ctx.getClickedPos().equals(target),"support click placed in the supporting cell");
                    check(ctx.getNearestLookingDirections()[0]==side,"real support face did not win over neighboring blocks/player yaw");
                    var actual=block.getStateForPlacement(ctx);
                    check(actual!=null&&GhastProjectionPlan.matches(wanted,actual),"native placement mismatch wanted="+wanted+" actual="+actual+" crowded="+crowded+" yaw="+facing);
                    check(GhastPlacement.stationary(wanted,Blocks.AIR.defaultBlockState(),true)==!faceOnly,"native encoding fallback was confused with a stationary requirement");
                    check(GhastPlacement.stationary(wanted,Blocks.STONE.defaultBlockState(),true),"wrong solid block bypassed stationary repair");
                    check(!GhastPlacement.rebuild(wanted,wanted)&&!GhastPlacement.rebuild(wanted,Blocks.AIR.defaultBlockState()),"ordinary placement requested a rebuild");
                    if(wanted.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
                        check(GhastPlacement.rebuild(wanted,wanted.cycle(BlockStateProperties.HORIZONTAL_FACING)),"wrong attachment orientation was left to a state toggle");
                    if(wanted.hasProperty(BlockStateProperties.POWERED))
                        check(!GhastPlacement.rebuild(wanted,wanted.cycle(BlockStateProperties.POWERED)),"redstone power changes requested a rebuild");
                    cases++;
                }
            }
            check(cases>1000,"attachment coverage unexpectedly shrank: "+cases);
            for(var block:BuiltInRegistries.BLOCK)if(block instanceof WallSkullBlock){
                cells.clear();check(block.defaultBlockState().canSurvive(world,target),"floating skull fixture changed");
                check(GhastPlacement.supportAt(world,target,block.defaultBlockState())==null,"floating wall skull was forced into physical support clicks");
            }
            for(var ordinary:List.of(Blocks.OAK_STAIRS,Blocks.CHEST,Blocks.PISTON,Blocks.REPEATER,Blocks.OAK_TRAPDOOR,Blocks.OAK_SIGN)){
                var state=ordinary.defaultBlockState();check(!GhastPlacement.faceOnly(state),"directional block lost its normal rotation: "+state);
                check(GhastPlacement.stationary(state,Blocks.AIR.defaultBlockState(),true),"directional native fallback lost its stop: "+state);
            }
            if(transformed){
                var air=me.aleksilassila.litematica.printer.config.Configs.Print.PLACE_IN_AIR;
                boolean previousAir=air.getBooleanValue();
                try{
                    air.setBooleanValue(true);cells.clear();cells.put(target.above(),Blocks.STONE.defaultBlockState());
                    var fast=action(world,Blocks.STONE.defaultBlockState());
                    check(fast!=null&&!fast.requiresSupport()&&fast.getValidSide(world,target)!=null,"real EMT range placement was incorrectly treated as a mouse ray action");
                    check(GhastPlacement.rangeOnly(true,false,Blocks.AIR.defaultBlockState()),"ordinary fast placement gained an invented visibility restriction");
                    check(!GhastPlacement.rangeOnly(false,false,Blocks.AIR.defaultBlockState())&&!GhastPlacement.rangeOnly(true,true,Blocks.AIR.defaultBlockState())
                        &&!GhastPlacement.rangeOnly(true,false,Blocks.STONE.defaultBlockState()),"native or existing-block repair lost its interaction validation");
                }finally{air.setBooleanValue(previousAir);}
                running.setBoolean(null,false);
                var button=Blocks.OAK_BUTTON.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,AttachFace.WALL);
                cells.clear();cells.put(target.relative(GhastPlacement.support(button)),Blocks.STONE.defaultBlockState());
                check(action(world,button).getPlayerLook()!=null,"manual upstream printer behavior was changed outside auto-building");
            }
        }finally{if(transformed){running.setBoolean(null,wasRunning);instance.set(null,previous);}}
        System.out.println("Passed "+cases+" real vanilla attachment placements"+(transformed?" with transformed EMT guides":"")+": all installed variants/facings, crowded supports, arbitrary yaw, floor/ceiling alignment and repair guards");
    }
}
