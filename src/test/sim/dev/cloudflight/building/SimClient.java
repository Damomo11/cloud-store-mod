package dev.cloudflight.building;

import com.google.common.collect.ImmutableMap;
import fi.dy.masa.litematica.schematic.placement.*;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.WorldSchematic;
import java.lang.invoke.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.*;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.player.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.RandomSource;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.*;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.objectweb.asm.*;
import org.objectweb.asm.Type;

public final class SimClient {
    static final double MEASURED_FLYING_SPEED=Math.sqrt(.03348227/(3.9*5/3));
    static Minecraft mc;
    static LocalPlayer rider;
    static HappyGhast ghast;
    public static WorldSchematic projection;
    public static SchematicPlacementManager manager;
    static SchematicPlacement placement;
    static SchematicPlacement fixturePlacement;
    static Set<net.minecraft.world.level.ChunkPos> projectionWindow;
    static int viewRadius;
    static final Map<BlockPos,BlockState> blocks=new HashMap<>(),blueprint=new LinkedHashMap<>();
    static final Map<BlockPos,BlockEntity> blockEntities=new HashMap<>();
    static final List<ItemFrame> frames=new ArrayList<>();
    static final Set<Long> unloaded=new HashSet<>();
    static List<Box> bounds;
    static long time;
    static boolean shift;
    static boolean readingServer;
    static float serverYaw,serverPitch;
    private static float sentYaw,sentPitch;
    private static Input serverInput=Input.EMPTY;
    static int inputPackets,collisions;
    static Consumer<Packet<?>> packetProbe;
    static float health;
    private static WorldBorder border;
    private static LevelLightEngine daylight;
    private static RegistryAccess registries;
    private static ClientLevel.ClientLevelData levelData;
    private static sun.misc.Unsafe memory;
    private static MethodHandle ridden;
    private static EntityDimensions mountSize;
    private static Object screenOwner;
    private static net.minecraft.client.gui.screens.Screen containerScreen;
    private static final Map<String,Field> fields=new HashMap<>();

    static Field field(Class<?> type,String name){return fields.computeIfAbsent(type.getName()+":"+name,key->{
        for(var parent=type;parent!=null;parent=parent.getSuperclass())try{var result=parent.getDeclaredField(name);result.setAccessible(true);return result;}catch(NoSuchFieldException ignored){}
        throw new AssertionError(key);
    });}
    static void set(Object target,String field,Object value){try{field(target.getClass(),field).set(target,value);}catch(IllegalAccessException e){throw new AssertionError(e);}}
    static boolean serverInputSneaking(){return serverInput.shift();}
    static void openScreen(){set(screenOwner,"screen",containerScreen);}
    static <T> T allocate(Class<T> type)throws Exception{return type.cast(memory.allocateInstance(type));}
    private static <T> T device(Class<T> type,Class<?> hooks)throws Exception{
        var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21,Opcodes.ACC_PUBLIC,"dev/cloudflight/building/Device"+hooks.getSimpleName(),null,Type.getInternalName(type),null);
        for(var method:hooks.getDeclaredMethods())if(Modifier.isPublic(method.getModifiers())){
            var actual=type.getMethod(method.getName(),method.getParameterTypes());
            if(actual.getReturnType()!=method.getReturnType() || Modifier.isFinal(actual.getModifiers()))throw new AssertionError(actual);
            var desc=Type.getMethodDescriptor(method);var code=writer.visitMethod(Opcodes.ACC_PUBLIC,method.getName(),desc,null,null);
            code.visitCode();int slot=1;for(var arg:Type.getArgumentTypes(desc)){code.visitVarInsn(arg.getOpcode(Opcodes.ILOAD),slot);slot+=arg.getSize();}
            code.visitMethodInsn(Opcodes.INVOKESTATIC,Type.getInternalName(hooks),method.getName(),desc,false);
            code.visitInsn(Type.getReturnType(desc).getOpcode(Opcodes.IRETURN));code.visitMaxs(0,0);code.visitEnd();
        }
        writer.visitEnd();return type.cast(allocate(MethodHandles.lookup().defineClass(writer.toByteArray())));
    }
    public static final class ClientChunks {
        public static boolean hasChunk(int x,int z){return World.hasChunk(x,z);}
    }
    public static final class World {
        static boolean assumeLoaded;
        private static ClientChunkCache cache;
        public static ClientChunkCache getChunkSource(){return cache;}
        private static final net.minecraft.world.scores.Scoreboard scoreboard=new net.minecraft.world.scores.Scoreboard();
        public static net.minecraft.world.scores.Scoreboard getScoreboard(){return scoreboard;}
        public static net.minecraft.world.flag.FeatureFlagSet enabledFeatures(){return net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS;}
        static final net.minecraft.world.attribute.EnvironmentAttributeSystem environment=net.minecraft.world.attribute.EnvironmentAttributeSystem.builder().build();
        public static net.minecraft.world.attribute.EnvironmentAttributeSystem environmentAttributes(){return environment;}
        public static RegistryAccess registryAccess(){return registries;}
        public static ClientLevel.ClientLevelData getLevelData(){return levelData;}
        public static Holder<net.minecraft.world.level.dimension.DimensionType> dimensionTypeRegistration(){
            return registries.lookupOrThrow(net.minecraft.core.registries.Registries.DIMENSION_TYPE)
                .getOrThrow(net.minecraft.world.level.dimension.BuiltinDimensionTypes.OVERWORLD);
        }
        public static BlockState getBlockState(BlockPos pos){
            if(readingServer)return BuildSimEngine.active.serverState(pos);
            return viewRadius>=0 && !hasChunk(pos.getX()>>4,pos.getZ()>>4)?Blocks.AIR.defaultBlockState():blocks.getOrDefault(pos,Blocks.AIR.defaultBlockState());
        }
        public static BlockEntity getBlockEntity(BlockPos pos){return blockEntities.get(pos);}
        public static FluidState getFluidState(BlockPos pos){return getBlockState(pos).getFluidState();}
        public static BlockGetter getChunkForCollisions(int x,int z){return hasChunk(x,z)?mc.level:null;}
        public static boolean hasChunk(int chunkX,int chunkZ){
            return (viewRadius<0 || Math.abs(chunkX-(rider.getBlockX()>>4))<=viewRadius && Math.abs(chunkZ-(rider.getBlockZ()>>4))<=viewRadius)
                && !unloaded.contains(GhastProjectionPlan.chunkKey(chunkX,chunkZ));
        }
        public static boolean hasChunkAt(BlockPos pos){return assumeLoaded||hasChunk(pos.getX()>>4,pos.getZ()>>4);}
        public static int getMinY(){return -64;}
        public static int getHeight(){return 384;}
        public static LevelLightEngine getLightEngine(){return daylight;}
        public static long getGameTime(){return time;}
        public static WorldBorder getWorldBorder(){return border;}
        public static List<VoxelShape> getEntityCollisions(Entity entity,AABB area){return List.of();}
        public static List<Entity> getEntities(Entity entity,AABB area,Predicate<?> filter){return List.of();}
        public static <T extends Entity> List<T> getEntitiesOfClass(Class<T> type,AABB area,Predicate<? super T> filter){
            if(type==ItemFrame.class)return frames.stream().filter(frame->area.intersects(frame.getBoundingBox())).map(type::cast).filter(filter).toList();
            return type.isInstance(ghast)&&area.intersects(ghast.getBoundingBox())&&filter.test(type.cast(ghast))?List.of(type.cast(ghast)):List.of();
        }
    }
    public static final class Source {
        public static BlockState getBlockState(BlockPos pos){
            if(projectionWindow!=null && !projectionWindow.contains(new net.minecraft.world.level.ChunkPos(pos.getX()>>4,pos.getZ()>>4)))return Blocks.AIR.defaultBlockState();
            return GhastTargetWorld.activeRules.apply(blueprint.getOrDefault(pos,Blocks.AIR.defaultBlockState()));
        }
        public static FluidState getFluidState(BlockPos pos){return getBlockState(pos).getFluidState();}
        public static int getMinY(){return mc.level.getMinY();}
        public static int getHeight(){return mc.level.getHeight();}
        public static LevelLightEngine getLightEngine(){return mc.level.getLightEngine();}
        public static int getRawBrightness(BlockPos pos,int skyDarken){return mc.level.getRawBrightness(pos,skyDarken);}
    }
    public static final class Selection {
        public static boolean isEnabled(){return true;}
        public static boolean isRenderingEnabled(){return true;}
        public static ImmutableMap<String,SubRegionPlacement> getEnabledRelativeSubRegionPlacements(){return ImmutableMap.of();}
        public static ImmutableMap<String,Box> getSubRegionBoxes(SubRegionPlacement.RequiredEnabled ignored){
            var builder=ImmutableMap.<String,Box>builder();for(int i=0;i<bounds.size();i++)builder.put("region"+i,bounds.get(i));return builder.build();
        }
    }
    public static final class Placements {
        public static SchematicPlacement getSelectedSchematicPlacement(){return placement;}
        public static List<SchematicPlacement> getAllSchematicsPlacements(){return List.of(placement);}
    }
    public static final class Client {
        public static Entity getCameraEntity(){return rider;}
        public static ClientPacketListener getConnection(){return rider.connection;}
    }
    public static final class Chat {public static void addClientSystemMessage(net.minecraft.network.chat.Component ignored){}}
    public static final class Passenger {
        public static void updateTutorialInventoryAction(ItemStack cursor,ItemStack slot,net.minecraft.world.inventory.ClickAction action){}
        public static float getHealth(){return 20;}
        public static boolean isShiftKeyDown(){return shift;}
        public static void setShiftKeyDown(boolean value){shift=value;}
    }
    public static final class Mount {
        public static Pose getPose(){return Pose.STANDING;}
        public static float getHealth(){return health;}
        public static boolean isInWall(){return !mc.level.noCollision(ghast,ghast.getBoundingBox().deflate(.01));}
        public static boolean isOnFire(){return false;}
        public static boolean isNoAi(){return false;}
        public static boolean isShiftKeyDown(){return false;}
    }
    private static void sendLook(float yaw,float pitch){
        if(yaw==sentYaw && pitch==sentPitch)return;
        sentYaw=yaw;sentPitch=pitch;
        BuildSimEngine.active.send(()->{serverYaw=yaw;serverPitch=pitch;});
    }
    public static final class Connection {
        public static net.minecraft.network.HashedPatchMap.HashGenerator decoratedHashOpsGenenerator(){return Object::hashCode;}
        public static void send(Packet<?> packet){
            if(packetProbe!=null)packetProbe.accept(packet);
            if(packet instanceof ServerboundUseItemOnPacket use){
                GhastBuilder.sentUse(use);BuildSimEngine.active.lastUse=dev.cloudflight.compat.MinecraftCompat.hit(use);GhastBuilder.record("place_packet",Map.of());
            }else if(packet instanceof ServerboundUseItemPacket)GhastBuilder.sentUse(packet);
            else if(packet instanceof net.minecraft.network.protocol.game.ServerboundContainerClickPacket click)BuildSimEngine.active.inventory.click(click);
            else if(packet instanceof ServerboundSetCarriedItemPacket carried){
                var sim=BuildSimEngine.active;sim.send(()->sim.inventory.slots.setSelectedSlot(carried.getSlot()));
            }
            else if(packet instanceof ServerboundPlayerInputPacket input){
                inputPackets++;BuildSimEngine.active.send(()->serverInput=input.input());
            }else if(packet instanceof ServerboundMovePlayerPacket move && move.hasRotation())
                sendLook(move.getYRot(sentYaw),move.getXRot(sentPitch));
        }
    }
    public static final class Interaction {
        public static void tick(){BuildSimEngine.active.syncCarriedItem();}
        public static InteractionResult interact(Player player,Entity entity,EntityHitResult hit,InteractionHand hand){
            if(entity!=ghast || player.getVehicle()!=null)throw new AssertionError("invalid mount request");
            set(rider,"vehicle",ghast);position(ghast.position());return InteractionResult.SUCCESS;
        }
        public static InteractionResult useItem(Player player,InteractionHand hand){
            BuildSimEngine.active.syncCarriedItem();
            rider.connection.send(new ServerboundUseItemPacket(hand,++BuildSimEngine.active.sequence,rider.getYRot(),rider.getXRot()));
            var stack=player.getItemInHand(hand);if(!(stack.getItem() instanceof BucketItem))throw new AssertionError("unexpected item use");
            var eye=player.getEyePosition();var hit=mc.level.clip(new net.minecraft.world.level.ClipContext(eye,eye.add(player.getLookAngle().scale(player.blockInteractionRange())),
                net.minecraft.world.level.ClipContext.Block.OUTLINE,stack.is(Items.BUCKET)?net.minecraft.world.level.ClipContext.Fluid.SOURCE_ONLY:net.minecraft.world.level.ClipContext.Fluid.NONE,player));
            var pos=hit.getBlockPos();var waterlogged=net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
            if(hit.getType()!=HitResult.Type.BLOCK || !World.getBlockState(pos).hasProperty(waterlogged))return InteractionResult.PASS;
            boolean fill=stack.is(Items.WATER_BUCKET);var sim=BuildSimEngine.active;
            int slot=player.getInventory().getSelectedSlot();
            sim.send(()->{
                var state=sim.serverState(pos);
                if(!sim.canInteract(pos) || !state.hasProperty(waterlogged) || state.getValue(waterlogged)==fill || player.getInventory().getItem(slot)!=stack)return;
                sim.buckets++;var result=fill?Items.BUCKET:Items.WATER_BUCKET;
                if(stack.getCount()==1)sim.inventory.stock(slot,new ItemStack(result));
                else{sim.inventory.slots.getItem(slot).shrink(1);stack.shrink(1);sim.add(result,1);}
                sim.echo(pos,state.setValue(waterlogged,fill));
            });return InteractionResult.SUCCESS;
        }
        public static boolean startDestroyBlock(BlockPos pos,Direction side){
            if(!GhastMiningGuard.safe(pos))throw new AssertionError("unprotected mining");
            BuildSimEngine.active.mine(pos,true);return true;
        }
        public static boolean continueDestroyBlock(BlockPos pos,Direction side){
            var sim=BuildSimEngine.active;sim.syncCarriedItem();sim.mine(pos,false);return true;
        }
        public static void stopDestroyBlock(){var sim=BuildSimEngine.active;sim.send(sim::resetMining);}
        public static void handleContainerInput(int menu,int slot,int button,net.minecraft.world.inventory.ContainerInput input,Player player){
            var window=player.inventoryMenu;
            if(player!=rider || player.containerMenu!=window || menu!=window.containerId || slot<9 || slot>=45)throw new AssertionError("invalid inventory window or slot");
            if(input==net.minecraft.world.inventory.ContainerInput.SWAP && slot<36 && button>=0 && button<9 && window.getCarried().isEmpty()){
                var sim=BuildSimEngine.active;sim.lastSwitchTick=sim.run.ticks;sim.inventory.swap(slot,button);return;
            }
            throw new AssertionError("unexpected predicted inventory action");
        }
        public static InteractionResult useItemOn(LocalPlayer player,InteractionHand hand,BlockHitResult hit){
            var sim=BuildSimEngine.active;sim.syncCarriedItem();return sim.use(hit,hand);
        }
    }
    static void boot()throws Exception{
        registries=SimVanillaData.load();
        levelData=new ClientLevel.ClientLevelData(net.minecraft.world.Difficulty.NORMAL,false,false);
        var unsafe=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");unsafe.setAccessible(true);memory=(sun.misc.Unsafe)unsafe.get(null);
        mc=device(Minecraft.class,Client.class);field(Minecraft.class,"instance").set(null,mc);set(mc,"gameThread",Thread.currentThread());
        mc.level=device(ClientLevel.class,World.class);border=new WorldBorder();
        World.cache=device(ClientChunkCache.class,ClientChunks.class);
        daylight=new LevelLightEngine(new LightChunkGetter(){
            public BlockGetter getLevel(){return mc.level;}
            public LightChunk getChunkForLighting(int chunkX,int chunkZ){return null;}
        },false,true);
        projection=device(WorldSchematic.class,Source.class);fixturePlacement=device(SchematicPlacement.class,Selection.class);manager=device(SchematicPlacementManager.class,Placements.class);
        set(projection,"mc",mc);
        for(var level:List.of(mc.level,projection))set(level,"random",RandomSource.create(0L));
        mc.player=rider=device(LocalPlayer.class,Passenger.class);ghast=device(HappyGhast.class,Mount.class);
        set(rider,"abilities",new Abilities());
        ghast.setId(1);rider.setId(2);
        rider.input=new ClientInput();set(rider,"eyeHeight",1.62f);set(rider,"level",mc.level);set(ghast,"level",mc.level);
        var gui=allocate(net.minecraft.client.gui.Gui.class);set(mc,"gui",gui);Object hud=gui;
        try{Minecraft.class.getDeclaredField("screen");screenOwner=mc;}catch(NoSuchFieldException newer){screenOwner=gui;}
        containerScreen=allocate(net.minecraft.client.gui.screens.inventory.ContainerScreen.class);
        try{var member=gui.getClass().getField("hud");hud=allocate(member.getType());set(gui,"hud",hud);}catch(NoSuchFieldException older){}
        set(hud,"chat",device(net.minecraft.client.gui.components.ChatComponent.class,Chat.class));
        set(rider,"connection",device(ClientPacketListener.class,Connection.class));set(rider.connection,"playerInfoMap",new HashMap<>());
        set(mc,"gameMode",device(MultiPlayerGameMode.class,Interaction.class));set(mc,"options",allocate(Options.class));
        for(String name:List.of("keyUp","keyDown","keyLeft","keyRight","keyJump","keyShift"))set(mc.options,name,allocate(KeyMapping.class));
        set(rider,"attributes",new AttributeMap(Player.createAttributes().build()));rider.getAttribute(Attributes.BLOCK_INTERACTION_RANGE).setBaseValue(6.5);
        set(ghast,"attributes",new AttributeMap(HappyGhast.createAttributes().build()));set(ghast,"equipment",new EntityEquipment());
        set(ghast,"uuid",new UUID(0,1));set(ghast,"type",BuiltInRegistries.ENTITY_TYPE.getValue(net.minecraft.resources.Identifier.parse("minecraft:happy_ghast")));set(rider,"type",BuiltInRegistries.ENTITY_TYPE.getValue(net.minecraft.resources.Identifier.parse("minecraft:player")));set(rider,"foodData",new FoodData());
        mountWidth(1.4f);set(rider,"dimensions",rider.getType().getDimensions());
        set(ghast,"passengers",com.google.common.collect.ImmutableList.of(rider));
        var method=HappyGhast.class.getDeclaredMethod("getRiddenInput",Player.class,Vec3.class);method.setAccessible(true);ridden=MethodHandles.lookup().unreflect(method);
        BuildTime.clock=()->1700000000000L+time*50;
    }
    static void mountWidth(float width){
        ghast.getAttribute(Attributes.SCALE).setBaseValue(width/ghast.getType().getDimensions().width());
        mountSize=ghast.getDimensions(Pose.STANDING);
        set(ghast,"dimensions",mountSize);
    }
    static void reset(Vec3 start){
        time=0;shift=false;inputPackets=collisions=0;health=20;bounds=null;unloaded.clear();blocks.clear();blueprint.clear();
        viewRadius=-1;projectionWindow=null;placement=fixturePlacement;
        packetProbe=null;
        set(screenOwner,"screen",null);
        blockEntities.clear();frames.clear();
        for(var level:List.of(mc.level,projection))level.getRandom().setSeed(0L);
        readingServer=false;serverInput=Input.EMPTY;serverYaw=serverPitch=sentYaw=sentPitch=0;
        var gear=new net.minecraft.world.entity.player.PlayerEquipment(rider);set(rider,"equipment",gear);
        set(rider,"inventory",new Inventory(rider,gear){
            @Override public void setSelectedSlot(int slot){
                if(slot!=getSelectedSlot())BuildSimEngine.active.lastSwitchTick=BuildSimEngine.active.run.ticks;
                super.setSelectedSlot(slot);
            }
        });
        rider.containerMenu=new net.minecraft.world.inventory.InventoryMenu(rider.getInventory(),true,rider);set(rider,"inventoryMenu",rider.containerMenu);
        set(rider,"vehicle",ghast);ghast.setDeltaMovement(Vec3.ZERO);rider.input.keyPresses=Input.EMPTY;
        rider.setYRot(0);rider.setXRot(0);rider.setYHeadRot(0);ghast.setYRot(0);position(start);
    }
    static SchematicPlacement realPlacement(List<Box> boxes,Map<BlockPos,BlockState> cells,BlockPos origin){
        var selection=new AreaSelection();selection.setName("Sim");selection.setExplicitOrigin(BlockPos.ZERO);
        for(var box:boxes)selection.addSubRegionBox(box,false);
        var schematic=LitematicaSchematic.createEmptySchematic(selection,"Sim");
        for(var box:boxes){
            var area=BuildZoneGrid.box(box.getPos1(),box.getPos2());var container=schematic.getSubRegionContainer(box.getName());
            cells.forEach((pos,state)->{
                if(area.contains(pos.getX(),pos.getY(),pos.getZ()))container.set(pos.getX()-(int)area.minX,pos.getY()-(int)area.minY,pos.getZ()-(int)area.minZ,state);
            });
        }
        return SchematicPlacement.createTemporary(schematic,origin);
    }
    static void position(Vec3 foot){
        boolean driving=rider.getVehicle()==ghast;
        set(ghast,"position",foot);set(ghast,"blockPosition",BlockPos.containing(foot));
        ghast.setBoundingBox(mountSize.makeBoundingBox(foot));
        var passenger=driving?ghast.getPassengerRidingPosition(rider).subtract(rider.getVehicleAttachmentPoint(ghast)):foot.add(0,ghast.getBbHeight(),0);
        set(rider,"position",passenger);set(rider,"blockPosition",BlockPos.containing(passenger));
        rider.setBoundingBox(rider.getType().getDimensions().makeBoundingBox(passenger));
    }
    static void physics()throws Throwable{
        // The real riding client sends its end-of-tick look even when the keys stay held.
        sendLook(rider.getYRot(),rider.getXRot());BuildSimEngine.active.drain();
        var keys=serverInput;
        if(rider.getVehicle()==ghast && keys.shift()){set(rider,"vehicle",null);position(ghast.position());}
        var drift=ghast.getDeltaMovement();
        ghast.setDeltaMovement(Math.abs(drift.x)<.003?0:drift.x,Math.abs(drift.y)<.003?0:drift.y,Math.abs(drift.z)<.003?0:drift.z);
        if(rider.getVehicle()==ghast){
            int forward=(keys.forward()?1:0)-(keys.backward()?1:0),side=(keys.left()?1:0)-(keys.right()?1:0);
            rider.zza=forward;rider.xxa=side*(forward==0?1:.70710677f);rider.setJumping(keys.jump());
            // HappyGhast.tickRidden follows 8% of the wrapped rider yaw error each tick.
            ghast.setYRot(ghast.getYRot()+net.minecraft.util.Mth.wrapDegrees(serverYaw-ghast.getYRot())*.08f);
            float pitch=rider.getXRot();
            Vec3 local;
            try{rider.setXRot(serverPitch);local=(Vec3)ridden.invoke(ghast,rider,Vec3.ZERO);}
            finally{rider.setXRot(pitch);}
            ghast.moveRelative((float)ghast.getAttributeValue(Attributes.FLYING_SPEED)*5/3,local);
        }
        position(ghast.position());var velocity=ghast.getDeltaMovement();if(velocity.lengthSqr()==0)return;
        var moved=Entity.collideBoundingBox(ghast,velocity,ghast.getBoundingBox(),mc.level,List.of());
        moved=Entity.collideBoundingBox(rider,moved,rider.getBoundingBox(),mc.level,List.of());
        if(!moved.equals(velocity))collisions++;
        position(ghast.position().add(moved));
        var coast=new Vec3(moved.x==velocity.x?velocity.x:0,moved.y==velocity.y?velocity.y:0,moved.z==velocity.z?velocity.z:0).scale(.91);
        ghast.setDeltaMovement(coast);
    }
}
