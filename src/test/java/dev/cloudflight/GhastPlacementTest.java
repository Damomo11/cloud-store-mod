package dev.cloudflight;

import dev.cloudflight.building.*;
import java.lang.invoke.MethodHandles;
import java.util.*;
import me.aleksilassila.litematica.printer.enums.BlockMatchResult;
import me.aleksilassila.litematica.printer.guide.*;
import me.aleksilassila.litematica.printer.printer.SchematicBlockContext;
import me.aleksilassila.litematica.printer.printer.action.Action;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.*;
import org.objectweb.asm.*;

/** Real vanilla placement and, under Fabric, transformed EMT guides; no client or window. */
public final class GhastPlacementTest {
    private static final Map<BlockPos,BlockState> cells=new HashMap<>();
    private static boolean chunksLoaded=true;
    public static boolean loadedAt(BlockPos pos){return chunksLoaded;}
    private static BlockHitResult clickedSurface;
    public static net.minecraft.world.InteractionResult surfaceClick(LocalPlayer player,InteractionHand hand,BlockHitResult hit){
        check(hand==InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty(),"surface interaction used a held building item");
        clickedSurface=hit;return net.minecraft.world.InteractionResult.SUCCESS;
    }
    private static final BlockPos target=new BlockPos(-78903,222,-37798);
    public static BlockState stateAt(BlockPos pos){return cells.getOrDefault(pos,Blocks.AIR.defaultBlockState());}
    public static FluidState fluidAt(BlockPos pos){return stateAt(pos).getFluidState();}
    public static net.minecraft.world.attribute.EnvironmentAttributeSystem environmentAttributes(){return net.minecraft.world.attribute.EnvironmentAttributeSystem.builder().build();}
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static sun.misc.Unsafe memory()throws Exception{
        var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);return (sun.misc.Unsafe)f.get(null);
    }
    private static void field(Object owner,Class<?> type,String name,Object value)throws Exception{
        var f=type.getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }
    private static final class TestChunkCache extends ClientChunkCache {
        private TestChunkCache(ClientLevel level){super(level,0);}
        @Override public boolean hasChunk(int x,int z){return chunksLoaded;}
    }
    private static ClientLevel world()throws Exception{
        // Use the same simulated availability for placement and the construction chunk cache.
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
        var blockEntity=writer.visitMethod(Opcodes.ACC_PUBLIC,"getBlockEntity","(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;",null,null);
        blockEntity.visitCode();blockEntity.visitInsn(Opcodes.ACONST_NULL);blockEntity.visitInsn(Opcodes.ARETURN);blockEntity.visitMaxs(1,2);blockEntity.visitEnd();
        var entities=writer.visitMethod(Opcodes.ACC_PUBLIC,"getEntitiesOfClass","(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",null,null);
        entities.visitCode();entities.visitMethodInsn(Opcodes.INVOKESTATIC,"java/util/Collections","emptyList","()Ljava/util/List;",false);entities.visitInsn(Opcodes.ARETURN);entities.visitMaxs(1,4);entities.visitEnd();
        var loaded=writer.visitMethod(Opcodes.ACC_PUBLIC,"hasChunkAt","(Lnet/minecraft/core/BlockPos;)Z",null,null);
        loaded.visitCode();loaded.visitVarInsn(Opcodes.ALOAD,1);loaded.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastPlacementTest","loadedAt","(Lnet/minecraft/core/BlockPos;)Z",false);loaded.visitInsn(Opcodes.IRETURN);loaded.visitMaxs(1,2);loaded.visitEnd();
        var clear=writer.visitMethod(Opcodes.ACC_PUBLIC,"isUnobstructed","(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Z",null,null);
        clear.visitCode();clear.visitInsn(Opcodes.ICONST_1);clear.visitInsn(Opcodes.IRETURN);clear.visitMaxs(1,4);clear.visitEnd();
        var environment=writer.visitMethod(Opcodes.ACC_PUBLIC,"environmentAttributes","()Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;",null,null);
        environment.visitCode();environment.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastPlacementTest","environmentAttributes","()Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;",false);environment.visitInsn(Opcodes.ARETURN);environment.visitMaxs(1,1);environment.visitEnd();
        writer.visitEnd();var level=(ClientLevel)memory().allocateInstance(MethodHandles.lookup().defineClass(writer.toByteArray()));
        field(level,ClientLevel.class,"chunkSource",memory().allocateInstance(TestChunkCache.class));
        return level;
    }
    private static final class Placement extends BlockPlaceContext {
        Placement(ClientLevel world,LocalPlayer player,Direction support){this(world,player,support,Vec3.ZERO);}
        Placement(ClientLevel world,LocalPlayer player,Direction support,Vec3 offset){
            super(world,player,InteractionHand.MAIN_HAND,ItemStack.EMPTY,new BlockHitResult(
                Vec3.atCenterOf(target).add(support.getStepX()*.5,support.getStepY()*.5,support.getStepZ()*.5).add(offset),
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
            :block instanceof DoorBlock?"DoorGuide":block instanceof WallSignBlock?"SignGuide":block instanceof TripWireHookBlock?"TripWireHookGuide":null;
        var type=guide==null?DefaultGuide.class:Class.forName("me.aleksilassila.litematica.printer.guide.guides."+guide).asSubclass(Guide.class);
        return type.getConstructor(SchematicBlockContext.class).newInstance(ctx).buildAction(BlockMatchResult.MISSING).action();
    }
    private static void preparePlayer(ClientLevel world,LocalPlayer player)throws Exception{
        var mc=(net.minecraft.client.Minecraft)memory().allocateInstance(net.minecraft.client.Minecraft.class);
        field(mc,net.minecraft.client.Minecraft.class,"gameDirectory",new java.io.File(System.getProperty("user.dir")));
        field(null,net.minecraft.client.Minecraft.class,"instance",mc);mc.level=world;mc.player=player;
        var createEquipment=net.minecraft.world.entity.player.Player.class.getDeclaredMethod("createEquipment");createEquipment.setAccessible(true);
        var equipment=(net.minecraft.world.entity.EntityEquipment)createEquipment.invoke(player);
        field(player,net.minecraft.world.entity.LivingEntity.class,"equipment",equipment);
        field(player,net.minecraft.world.entity.player.Player.class,"inventory",new net.minecraft.world.entity.player.Inventory(player,equipment));
        field(player,net.minecraft.world.entity.Entity.class,"position",Vec3.atCenterOf(target).add(0,2,0));
        field(player,net.minecraft.world.entity.Entity.class,"level",world);
        field(player,net.minecraft.world.entity.LivingEntity.class,"attributes",new net.minecraft.world.entity.ai.attributes.AttributeMap(net.minecraft.world.entity.player.Player.createAttributes().build()));
        player.input=new net.minecraft.client.player.ClientInput();
        player.setYRot(73);player.setXRot(13);
    }
    private static void nativePreview(ClientLevel world,LocalPlayer player)throws Exception{
        var wanted=Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS,Direction.Axis.X);
        cells.clear();cells.put(target.below(),Blocks.STONE.defaultBlockState());cells.put(target.east(),Blocks.STONE.defaultBlockState());
        var good=GhastNativePlacement.select(player,target,wanted,new Action().setSides(Direction.DOWN,Direction.EAST));
        check(good!=null && good.getSides().keySet().equals(Set.of(Direction.EAST)) && good.requiresSupport(),"real BlockItem trial chose a face that places the wrong log axis");
        check(GhastNativePlacement.select(player,target,wanted,new Action().setSides(Direction.DOWN))==null,"native preview repeated an impossible support click");
        check(player.getYRot()==73 && player.getXRot()==13,"placement trials moved the live camera");
        var aim=Class.forName("dev.cloudflight.building.GhastWaterlogging").getDeclaredMethod("click",LocalPlayer.class,Vec3.class,BlockPos.class,BlockState.class,net.minecraft.world.item.Item.class);
        aim.setAccessible(true);
        for(boolean fill:new boolean[]{false,true}){
            var slab=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,!fill);
            cells.clear();cells.put(target,slab);
            var bucket=fill?net.minecraft.world.item.Items.WATER_BUCKET:net.minecraft.world.item.Items.BUCKET;
            check(aim.invoke(null,player,player.getEyePosition(),target,slab,bucket)!=null,"a real bucket ray failed to reach the slab");
            cells.put(target.above(),Blocks.STONE.defaultBlockState());
            check(aim.invoke(null,player,player.getEyePosition(),target,slab,bucket)==null,"a bucket would pour or drain through a solid obstruction");
            check(player.getYRot()==73 && player.getXRot()==13,"bucket preview moved the live camera");
        }
        var ctx=(SchematicBlockContext)memory().allocateInstance(SchematicBlockContext.class);
        field(ctx,SchematicBlockContext.class,"level",world);field(ctx,SchematicBlockContext.class,"blockPos",target);
        for(var block:List.of(Blocks.REDSTONE_LAMP,Blocks.REPEATER,Blocks.OAK_SLAB)){
            var state=block.defaultBlockState();
            var desired=block==Blocks.REPEATER?state.cycle(BlockStateProperties.DELAY):block==Blocks.OAK_SLAB?state.cycle(BlockStateProperties.WATERLOGGED):state.cycle(BlockStateProperties.LIT);
            field(ctx,SchematicBlockContext.class,"currentState",state);field(ctx,SchematicBlockContext.class,"requiredState",desired);
            var action=Guides.INSTANCE.buildAction(ctx);
            check(block==Blocks.REPEATER?action.isPresent() && action.get() instanceof me.aleksilassila.litematica.printer.printer.action.ClickAction:action.isEmpty(),"transformed print guide scheduled an inappropriate interaction for "+block);
        }
    }
    private static void cathedralSurfaces(ClientLevel world,LocalPlayer player,boolean transformed)throws Exception{
        player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE).setBaseValue(6.3);
        var center=Vec3.atCenterOf(target);var eye=center.add(-4,3,.3);
        var trap=Blocks.BIRCH_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF,Half.BOTTOM);
        cells.clear();cells.put(target,trap);
        var hit=GhastPlacement.visibleHit(world,player,eye,target,null,6.15);
        check(hit!=null && hit.getLocation().y<target.getY()+.2,"thin closed trapdoor had no real surface for a toggle");
        var mc=net.minecraft.client.Minecraft.getInstance();
        var fake=new ClassWriter(0);String mode="net/minecraft/client/multiplayer/MultiPlayerGameMode";
        fake.visit(Opcodes.V21,Opcodes.ACC_PUBLIC,"dev/cloudflight/SurfaceClickMode",null,mode,null);
        String desc="(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;";
        var click=fake.visitMethod(Opcodes.ACC_PUBLIC,"useItemOn",desc,null,null);click.visitCode();
        for(int arg=1;arg<=3;arg++)click.visitVarInsn(Opcodes.ALOAD,arg);
        click.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastPlacementTest","surfaceClick",desc,false);
        click.visitInsn(Opcodes.ARETURN);click.visitMaxs(3,4);click.visitEnd();fake.visitEnd();
        mc.gameMode=(net.minecraft.client.multiplayer.MultiPlayerGameMode)memory().allocateInstance(MethodHandles.lookup().defineClass(fake.toByteArray()));
        var use=GhastBuilder.class.getDeclaredMethod("useEmptyHand",net.minecraft.client.Minecraft.class,BlockHitResult.class);use.setAccessible(true);
        var inventory=player.getInventory();
        for(int slot=0;slot<9;slot++)inventory.setItem(slot,slot==5?ItemStack.EMPTY:Blocks.OAK_LOG.asItem().getDefaultInstance());
        inventory.setSelectedSlot(3);clickedSurface=null;
        check((boolean)use.invoke(null,mc,hit) && clickedSurface==hit && inventory.getSelectedSlot()==5,"idle printer did not use the available empty slot on the visible trapdoor");
        inventory.setItem(5,Blocks.OAK_LOG.asItem().getDefaultInstance());clickedSurface=null;
        check(!(boolean)use.invoke(null,mc,hit) && clickedSurface==null,"full hotbar sent an incorrect hand interaction");
        check(world.clip(new net.minecraft.world.level.ClipContext(eye,center,net.minecraft.world.level.ClipContext.Block.OUTLINE,
            net.minecraft.world.level.ClipContext.Fluid.NONE,player)).getType()==HitResult.Type.MISS,"fixture did not reproduce the missed centre ray");
        check(GhastPlacement.visibleHit(world,player,eye,target,null,1)==null,"toggle ignored player reach");
        cells.put(target.above(),Blocks.STONE.defaultBlockState());cells.put(target.west(),Blocks.STONE.defaultBlockState());
        check(GhastPlacement.visibleHit(world,player,eye,target,null,6.15)==null,"toggle clicked through the enclosing stone");
        var lamp=Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true);
        for(var facing:Direction.Plane.HORIZONTAL){
            cells.clear();cells.put(target.above(),Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,facing));
            cells.put(target.relative(facing),Blocks.SPRUCE_LOG.defaultBlockState());
            cells.put(target.relative(facing.getClockWise()),Blocks.STONE_BRICKS.defaultBlockState());
            cells.put(target.relative(facing.getCounterClockWise()),Blocks.STONE_BRICKS.defaultBlockState());
            var lateral=facing.getClockWise();
            hit=null;
            for(int offset=-6;offset<=6 && hit==null;offset++){
                eye=center.add(-facing.getStepX()*3.5+lateral.getStepX()*offset*.5,4.32,
                    -facing.getStepZ()*3.5+lateral.getStepZ()*offset*.5);
                field(player,net.minecraft.world.entity.Entity.class,"position",eye.subtract(0,player.getEyeHeight(),0));
                hit=GhastPlacement.lanternSideHit(player,eye,target,lamp,6.15);
            }
            check(hit!=null,"no visible vanilla hanging-lantern click at recorded work height, recess="+facing);
            var ctx=new BlockPlaceContext(player,InteractionHand.MAIN_HAND,Blocks.LANTERN.asItem().getDefaultInstance(),hit);
            check(ctx.getClickedPos().equals(target)&&Blocks.LANTERN.getStateForPlacement(ctx)==lamp,"side click placed a standing lantern or selected a neighbour");
            if(transformed){
                var action=action(world,lamp);var face=hit.getDirection();var side=face.getOpposite();
                check(action.getValidSide(world,target)==side,"installed printer used a different lantern support from the planner");
                var packetPoint=Vec3.atCenterOf(hit.getBlockPos()).add(face.getStepX()*.5,0,face.getStepZ()*.5)
                    .add(action.getSides().get(side).yRot((face.toYRot()+90f)%360f).scale(.5));
                check(packetPoint.distanceToSqr(hit.getLocation())<1e-8,"EMT support click lost the visible spot on the face");
            }
            cells.put(target.relative(facing.getOpposite()),Blocks.STONE_BRICKS.defaultBlockState());
            check(GhastPlacement.lanternSideHit(player,eye,target,lamp,6.15)==null,"sealed lantern recess was treated as visible");
            cells.remove(target.above());check(GhastPlacement.lanternSideHit(player,eye,target,lamp,6.15)==null,"lantern ignored absent upper support");
        }
        cells.clear();
        System.out.println("CATHEDRAL_SURFACES_OK thin trapdoor and four ceiling recess orientations, transformed="+transformed);
    }
    private static int doors(ClientLevel world,LocalPlayer player,boolean transformed)throws Exception{
        var hingeMethod=DoorBlock.class.getDeclaredMethod("getHinge",BlockPlaceContext.class);hingeMethod.setAccessible(true);
        int cases=0;
        for(var block:BuiltInRegistries.BLOCK)if(block instanceof DoorBlock door)
            for(var facing:Direction.Plane.HORIZONTAL)for(var hinge:DoorHingeSide.values()){
                var wanted=door.defaultBlockState().setValue(DoorBlock.FACING,facing).setValue(DoorBlock.HINGE,hinge);
                cells.clear();cells.put(target.below(),Blocks.STONE.defaultBlockState());
                var action=transformed?action(world,wanted):null;
                if(transformed){
                    check(action!=null && action.requiresSupport() && Direction.fromYRot(action.getPlayerLook().yaw())==facing,"real door guide lost support/yaw "+wanted);
                    check(action(world,wanted.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER))==null,"upper half started a second placement");
                }
                var sides=transformed?action.getSides():GhastPlacement.doorSides(wanted);
                check(sides.size()==4 && sides.containsKey(Direction.DOWN),"missing valid hinge supports "+wanted);
                for(var e:sides.entrySet()){
                    var side=e.getKey();cells.clear();cells.put(target.below(),Blocks.STONE.defaultBlockState());
                    cells.put(target.relative(side),Blocks.STONE.defaultBlockState());
                    for(boolean balanced:new boolean[]{false,true}){
                        if(balanced){cells.put(target.relative(facing.getClockWise()),Blocks.STONE.defaultBlockState());cells.put(target.relative(facing.getCounterClockWise()),Blocks.STONE.defaultBlockState());}
                        player.setYRot(facing.toYRot());
                        // ActionManager converts the guide's modifier to a half-sized world-space support-face offset.
                        var offset=e.getValue().yRot((facing.toYRot()+90f)%360f).scale(.5);
                        var ctx=new Placement(world,player,side,offset);
                        check(ctx.getClickedPos().equals(target) && hingeMethod.invoke(door,ctx)==hinge,"vanilla rejected door hit "+wanted+" clicked="+side+" balanced="+balanced);
                        cases++;
                    }
                }
                if(transformed){
                    cells.clear();cells.put(target.below(),Blocks.STONE.defaultBlockState());
                    var wrongSide=hinge==DoorHingeSide.RIGHT?facing.getCounterClockWise():facing.getClockWise();
                    cells.put(target.relative(wrongSide),Blocks.STONE.defaultBlockState());
                    check(action(world,wanted)==null,"door guide ignored a neighbor forcing the opposite hinge");
                }
            }
        cells.clear();return cases;
    }
    private static List<BlockState> orientations(Block block){
        var states=new ArrayList<BlockState>();var base=block.defaultBlockState();
        if(block instanceof BaseCoralWallFanBlock)base=base.setValue(BlockStateProperties.WATERLOGGED,false);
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
        boolean transformed=Arrays.asList(args).contains("printer");
        if(transformed){
            // Fabric normally finishes registry bootstrap in the Minecraft client constructor.
            SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
            BuiltInRegistries.bootStrap();
        }
        SimVanillaData.load();
        check(Fluids.WATER.is(FluidTags.WATER) && !Fluids.EMPTY.is(FluidTags.WATER),"incorrect vanilla water tag in placement fixture");
        var world=world();var player=(LocalPlayer)memory().allocateInstance(LocalPlayer.class);
        Object run=null,previous=null;boolean wasRunning=false;java.lang.reflect.Field instance=null,running=null;
        if(transformed){
            var constructor=GhastBuilder.class.getDeclaredConstructor();constructor.setAccessible(true);run=constructor.newInstance();
            var part=GhastBuilder.class.getDeclaredField("motion");part.setAccessible(true);var motion=part.get(run);
            field(motion,motion.getClass(),"continuous",true);
            instance=GhastBuilder.class.getDeclaredField("instance");instance.setAccessible(true);previous=instance.get(null);instance.set(null,run);
            running=GhastBuilder.class.getDeclaredField("running");running.setAccessible(true);wasRunning=running.getBoolean(null);running.setBoolean(null,true);
        }
        int cases=0;var priorClient=net.minecraft.client.Minecraft.getInstance();
        try{
            preparePlayer(world,player);
            if(transformed)nativePreview(world,player);
            System.out.println("VANILLA_DOOR_HINGES_OK "+doors(world,player,transformed));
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
            cathedralSurfaces(world,player,transformed);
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
        }finally{if(transformed){running.setBoolean(null,wasRunning);instance.set(null,previous);}field(null,net.minecraft.client.Minecraft.class,"instance",priorClient);}
        System.out.println("Passed "+cases+" real vanilla attachment placements"+(transformed?" with transformed EMT guides":"")+": all installed variants/facings, crowded supports, arbitrary yaw, floor/ceiling alignment and repair guards");
    }
}
