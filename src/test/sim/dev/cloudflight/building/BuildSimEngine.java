package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import dev.cloudflight.HubWarehouse;
import fi.dy.masa.litematica.selection.Box;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.*;
import static dev.cloudflight.building.SimClient.*;

public final class BuildSimEngine {
    public static BuildSimEngine active;
    GhastBuilder run;
    final GhastBuildJournal journal=new GhastBuildJournal();
    final String scenario;
    final Random random;
    final int limit,seed;
    int miningStarts,miningContinues;
    BlockPos miningPos;
    float miningProgress;
    int lastSwitchTick=-1,lastSentSlot;
    record MiningUse(boolean start,int tick,int switchTick,ItemStack clientHand,ItemStack serverHand){}
    final List<MiningUse> miningToolsUsed=new ArrayList<>();
    final Map<BlockPos,BlockState> server=new HashMap<>();
    record Placement(int tick,BlockPos pos,Item item){}
    final List<Placement> zonePlacements=new ArrayList<>();
    final SimInventory inventory;
    int quotes;
    public boolean buildStore;
    Consumer<JsonObject> preview=reply->{};
    final Set<BlockPos> inFlight=new HashSet<>();
    private record Withdrawal(String target,JsonArray lines,JsonObject status){}
    final Map<String,Withdrawal> orders=new LinkedHashMap<>();
    final List<JsonObject> statusReads=new ArrayList<>();
    int withdrawPosts,debited;
    final NavigableMap<Long,List<Runnable>> events=new TreeMap<>();
    private long lastPacketAt;
    GhastBuildMachine machine;
    int minDelay,maxDelay,delivered,attempts,drops,lostEchoes,rollbacks,nativeClicks,toggles,chunkReloads,obstacles,postsBeforeFault=-1;
    double loss;
    boolean drifted,stockLost,dismounted;
    boolean v3Supported=true,interceptScreens;
    final Set<BlockPos> silentV3Cells=new HashSet<>(),dropNextPlacement=new HashSet<>();
    int silentRejects,openedScreens;
    int sequence,vetoes;
    boolean vetoUse;
    BlockHitResult lastUse;
    int mining,buckets,candles,walls;
    final Map<BlockPos,BlockState> wall=new HashMap<>();
    final String original="00000000-0000-4000-8000-000000000001";
    long injected=-1,elapsed,activeTicks,firstTenThousand;

    BuildSimEngine(String scenario,int seed,int limit)throws Exception{
        active=this;this.scenario=scenario;this.limit=limit;this.seed=seed;random=new Random(seed);
        reset(new Vec3(-2,65.8,0));
        inventory=new SimInventory(this);
        newSession();
    }
    void newSession()throws Exception {
        run=new GhastBuilder();machine=run.machine;
        set(run,"journal",journal);run.printer=new GhastPrinter();run.mountId=ghast.getUUID();run.configureDriving();
        set(run,"observedMount",ghast);set(run,"mountHealth",ghast.getHealth());set(run,"connection",mc.getConnection());
        field(GhastBuilder.class,"instance").set(null,run);
        field(GhastBuilder.class,"running").set(null,true);
        set(run,"visibleBatch",field(GhastBuilder.class,"WAITING_FOR_BATCH").get(null));
    }
    void start(){
        var low=new BlockPos(blueprint.keySet().stream().mapToInt(BlockPos::getX).min().orElseThrow(),blueprint.keySet().stream().mapToInt(BlockPos::getY).min().orElseThrow(),blueprint.keySet().stream().mapToInt(BlockPos::getZ).min().orElseThrow());
        var high=new BlockPos(blueprint.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow(),blueprint.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow(),blueprint.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow());
        if(bounds==null)bounds=List.of(new Box(low,high,"sim"));server.putAll(blocks);
        if(placement==fixturePlacement && new BuildZoneGrid(bounds.stream().map(box->BuildZoneGrid.box(box.getPos1(),box.getPos2())).toList(),chunk->World.hasChunk(chunk.x(),chunk.z())).zoned())
            placement=realPlacement(bounds,blueprint,BlockPos.ZERO);
        run.plan=new GhastProjectionPlan();run.transition("scan","offline scan");
        if(scenario.equals("zero_863")||scenario.equals("partial_629")){
            set(rider,"vehicle",null);position(ghast.position());run.transition("back","recover saved pickup");
            var supply=original(scenario.equals("zero_863")?863:629);
            set(run.stock,"supply",supply);set(run,"reconciling",true);set(run.stock,"supplyPosition",ghast.position());set(run.stock,"supplyLayer",run.layer);
            run.transition("supply","original receipt");
            if(scenario.equals("partial_629")){add(Items.STONE,566);supply.confirmLegacyPartial(original);}
        }
    }
    void park(int layer){
        start();while(!run.plan.done())run.plan.tick();
        run.cells.loadTargets(run.plan.targets());run.cells.advanceLayer(layer);run.layer=layer;run.showBatch(null);
        for(var phase:List.of("back","preflight","choose","arm","print"))run.transition(phase,"parked regression fixture");
        run.printer.print();
    }
    GhastSupply original(int expected){
        var saved=GhastSupply.direct(Map.of(Items.STONE,(long)expected),false).checkpoint();var wanted=new JsonObject();wanted.addProperty("minecraft:stone",expected);
        var order=new JsonObject();order.addProperty("minecraft:stone|sim",expected);
        saved.add("order",order);saved.add("expected",wanted);saved.addProperty("submitted",true);saved.addProperty("started",BuildTime.now()-60_000);
        saved.addProperty("stage","receive");saved.addProperty("requestId",original);saved.addProperty("deliveryKind","SENT");return GhastSupply.recover(saved);
    }
    void later(int delay,Runnable action){events.computeIfAbsent(time+delay,key->new ArrayList<>()).add(action);}
    // The play connection preserves send order, including look changes surrounding a click.
    void send(Runnable action){
        lastPacketAt=Math.max(lastPacketAt,time+delay());
        events.computeIfAbsent(lastPacketAt,key->new ArrayList<>()).add(action);
    }
    void drain(){while(!events.isEmpty()&&events.firstKey()<=time)events.pollFirstEntry().getValue().forEach(Runnable::run);}
    void add(Item item,int amount){
        var inv=inventory.slots;
        for(int pass=0;pass<2;pass++)for(int slot=0;slot<36&&amount>0;slot++){
            var stack=inv.getItem(slot);if(pass==0?!ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()):!stack.isEmpty())continue;
            int take=Math.min(amount,item.getDefaultInstance().getMaxStackSize()-stack.getCount());
            if(take>0){inventory.stock(slot,new ItemStack(item,stack.getCount()+take));amount-=take;}
        }
        check(amount==0,"delivery exceeded inventory capacity");
    }
    int slot(Item item){var inv=rider.getInventory();for(int slot=0;slot<36;slot++)if(inv.getItem(slot).is(item))return slot;return -1;}
    public void request(String path,JsonObject body,Consumer<JsonObject> callback,Consumer<String> failure){
        if(path.equals("/api/action/withdraw")){
            withdrawPosts++;
            if(scenario.equals("tracked_retry") && withdrawPosts==1){
                var delayed=body.deepCopy();later(200,()->withdraw(delayed));
                later(1,()->failure.accept("withdraw response timed out"));return;
            }
        }
        try{var reply=cloudReply(path,body);later(1,()->callback.accept(reply));}
        catch(IllegalArgumentException rejected){later(1,()->failure.accept(rejected.getMessage()));}
    }
    JsonObject cloudReply(String path,JsonObject body){
        var reply=new JsonObject();reply.addProperty("ok",true);
        switch(path){
            case "/api/me" -> {}
            case "/api/action/withdraw/plan" -> {
                check(!run.stock.inventory.merging(),"quote during inventory dispute");quotes++;
                var requested=new JsonArray();var rows=new JsonArray();
                for(var value:body.getAsJsonArray("items")){
                    var item=value.getAsJsonObject();String id=item.has("item")?item.get("item").getAsString():item.get("itemKey").getAsString().split("\\|")[0];
                    var row=new JsonObject();row.addProperty("itemId",id);row.add("amount",item.get("amount"));if(item.has("itemKey"))row.add("itemKey",item.get("itemKey"));requested.add(row.deepCopy());
                    row.addProperty("requestItemId",id);row.addProperty("itemKey",id+"|"+"a".repeat(40));row.addProperty("nbtJson","null");row.addProperty("metaJson","{\"metadata\":0,\"components\":[]}");rows.add(row);
                    if(buildStore)requested.get(requested.size()-1).getAsJsonObject().add("itemKey",row.get("itemKey"));
                }
                reply.add("requests",requested);reply.add("allocated",requested.deepCopy());reply.add("allocations",rows);
                reply.add("shortages",new JsonArray());reply.add("shortage",new JsonArray());
                reply.addProperty("withdrawRequestVersion",1);preview.accept(reply);
            }
            case "/api/action/withdraw" -> {
                check(!run.stock.inventory.merging(),"order during inventory dispute");
                reply.addProperty("message",withdraw(body));
            }
            case "/api/action/withdraw/status" -> {
                String id=requestId(body);var order=orders.get(id);var status=new JsonObject();
                if(order==null){status.addProperty("requestId",id);status.addProperty("status","not_found");}
                else status=order.status().deepCopy();
                statusReads.add(status);reply.add("withdrawal",status);
            }
            default -> throw new AssertionError("unexpected cloud route "+path);
        }
        JsonElement activeTask=JsonNull.INSTANCE;
        for(var order:orders.values())if(order.status().get("status").getAsString().equals("running")){
            var task=new JsonObject();task.addProperty("targetUsername",order.target());task.addProperty("botName","SimBot");task.addProperty("type","withdraw");activeTask=task;break;
        }
        reply.add("ownActive",activeTask);if(!path.equals("/api/action/withdraw/status"))reply.add("active",activeTask);
        return reply;
    }
    private static String requestId(JsonObject body){
        if(!HubWarehouse.OWNER.equals(HubCloudApi.text(body,"ownerUuid",HubWarehouse.OWNER)))throw new IllegalArgumentException("无权访问此仓库");
        var id=body==null?null:body.get("requestId");
        if(id==null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString() || !id.getAsString().matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))throw new IllegalArgumentException("取货请求编号无效");
        return id.getAsString();
    }
    private static void orderState(JsonObject status,String state){
        status.addProperty("status",state);status.addProperty("updatedAt",java.time.Instant.ofEpochMilli(BuildTime.now()).toString());
    }
    private String withdraw(JsonObject body){
        String id=requestId(body),target=body.get("targetUsername").getAsString().strip();var lines=new JsonArray();
        for(var value:body.getAsJsonArray("items")){
            var item=value.getAsJsonObject();check(item.get("looseOnly").getAsBoolean(),"non-loose order");
            String key=item.get("itemKey").getAsString();int amount=item.get("amount").getAsInt();check(amount>0,"invalid withdrawal amount");
            var line=new JsonObject();line.addProperty("itemKey",key);line.addProperty("itemId",key.split("\\|")[0]);line.addProperty("amount",amount);lines.add(line);
        }
        var existing=orders.get(id);
        if(existing!=null){
            if(!existing.target().equalsIgnoreCase(target) || !existing.lines().equals(lines))throw new IllegalArgumentException("同一取货请求编号对应的内容不一致");
            return "已找到原取货单，继续核对原单。";
        }
        var status=new JsonObject();status.addProperty("requestId",id);status.add("receipt",new JsonObject());orderState(status,"queued");
        orders.put(id,new Withdrawal(target,lines,status));
        later(1,()->{orderState(status,"running");for(var line:lines)debited+=line.getAsJsonObject().get("amount").getAsInt();});
        later(scenario.equals("tracked_retry")?340:4,()->{
            for(var value:lines){var line=value.getAsJsonObject();int quantity=line.get("amount").getAsInt();
                add(BuiltInRegistries.ITEM.getValue(Identifier.parse(line.get("itemId").getAsString())),quantity);delivered+=quantity;}
            var receipt=new JsonObject();receipt.addProperty("outcome","delivered");receipt.add("delivered",lines);
            status.add("receipt",receipt);orderState(status,"delivered");
        });
        return "取货任务已提交";
    }
    void snapshot(int x,int z){
        if(!World.hasChunk(x,z))return;
        server.forEach((pos,state)->{if(pos.getX()>>4==x && pos.getZ()>>4==z)blocks.put(pos,state);});GhastBuilder.chunkSnapshot(x,z);
    }
    void echo(BlockPos pos,BlockState state){
        server.put(pos,state);
        if(!World.hasChunkAt(pos))return;
        if(loss>0 && random.nextDouble()<loss){lostEchoes++;later(7,()->snapshot(pos.getX()>>4,pos.getZ()>>4));return;}
        blocks.put(pos,state);GhastBuilder.blockEcho(pos,state);
    }
    int delay(){return random.nextInt(maxDelay-minDelay+1)+minDelay;}
    boolean canInteract(BlockPos pos){
        return !mc.level.isOutsideBuildHeight(pos) && rider.isWithinBlockInteractionRange(pos,1.0);
    }
    BlockState serverState(BlockPos pos){return server.getOrDefault(pos,Blocks.AIR.defaultBlockState());}
    void syncCarriedItem(){
        int slot=rider.getInventory().getSelectedSlot();
        if(slot!=lastSentSlot){lastSentSlot=slot;rider.connection.send(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(slot));}
    }
    void resetMining(){miningPos=null;miningProgress=0f;}
    void mine(BlockPos pos,boolean start){
        if(start)miningStarts++;else miningContinues++;
        int tick=run.ticks,switched=lastSwitchTick;
        var clientTool=rider.getMainHandItem();var atSend=clientTool.copy();
        send(()->{
            var held=inventory.slots.getSelectedItem();
            miningToolsUsed.add(new MiningUse(start,tick,switched,atSend,held.copy()));
            if(start)resetMining();
            var state=serverState(pos);
            if(!canInteract(pos) || state.isAir() || !start && !pos.equals(miningPos))return;
            miningPos=pos;miningProgress+=BuildToolSelector.destroyProgress(state,held);
            if(miningProgress>=1f){
                if(held.isDamageableItem()){
                    if(ItemStack.isSameItemSameComponents(clientTool,held))wear(clientTool);
                    wear(held);
                }
                mining++;resetMining();echo(pos,Blocks.AIR.defaultBlockState());
            }
        });
    }
    private static void wear(ItemStack tool){
        int damage=tool.getDamageValue()+1;
        if(damage>=tool.getMaxDamage())tool.shrink(1);else tool.setDamageValue(damage);
    }
    private boolean stillCarried(ItemStack stack){
        if(stack.isEmpty())return false;
        var inventory=rider.getInventory();
        for(int slot=0;slot<inventory.getContainerSize();slot++)if(inventory.getItem(slot)==stack)return true;
        return false;
    }
    InteractionResult use(BlockHitResult hit,InteractionHand hand){
        if(GhastBuilder.beforeUse(rider,mc.level,hand,hit)==InteractionResult.FAIL)return InteractionResult.FAIL;
        if(vetoUse){vetoes++;return InteractionResult.FAIL;}
        rider.connection.send(new net.minecraft.network.protocol.game.ServerboundUseItemOnPacket(hand,hit,++sequence));
        var held=rider.getItemInHand(hand);int heldSlot=rider.getInventory().getSelectedSlot();var clicked=hit.getBlockPos();var actual=World.getBlockState(clicked);
        if(interceptScreens && !rider.isSecondaryUseActive() && opensMenu(actual,clicked)){
            send(()->interceptScreen(clicked));return InteractionResult.SUCCESS;
        }
        Property<?> toggle=actual.hasProperty(BlockStateProperties.OPEN)?BlockStateProperties.OPEN
            :actual.getBlock() instanceof LeverBlock?BlockStateProperties.POWERED
            :actual.getBlock() instanceof RepeaterBlock?RepeaterBlock.DELAY
            :actual.getBlock() instanceof ComparatorBlock?ComparatorBlock.MODE
            :actual.getBlock() instanceof NoteBlock?NoteBlock.NOTE
            :actual.getBlock() instanceof DaylightDetectorBlock?DaylightDetectorBlock.INVERTED:null;
        if(toggle!=null && (held.isEmpty() || held.is(Items.STICK))){
            send(()->{var state=serverState(clicked);if(canInteract(clicked) && state.is(actual.getBlock())){
                if(state.getBlock() instanceof FenceGateBlock && !state.getValue(FenceGateBlock.OPEN)
                        && state.getValue(FenceGateBlock.FACING).getOpposite()==Direction.fromYRot(serverYaw))
                    state=state.setValue(FenceGateBlock.FACING,Direction.fromYRot(serverYaw));
                toggles++;echo(clicked,state.cycle(toggle));
            }});return InteractionResult.SUCCESS;
        }
        if(actual.getBlock() instanceof AbstractCandleBlock && held.is(Items.FIRE_CHARGE)){
            send(()->{var state=serverState(clicked);if(canInteract(clicked) && state.is(actual.getBlock()) && stillCarried(held)){
                candles++;inventory.slots.getItem(heldSlot).shrink(1);held.shrink(1);echo(clicked,state.setValue(AbstractCandleBlock.LIT,true));
            }});return InteractionResult.SUCCESS;
        }
        if(!(held.getItem() instanceof BlockItem block))return InteractionResult.PASS;
        var ctx=block.updatePlacementContext(new net.minecraft.world.item.context.BlockPlaceContext(rider,hand,held,hit));
        if(ctx==null || !ctx.canPlace())return InteractionResult.PASS;
        var pos=ctx.getClickedPos();
        if(!inFlight.add(pos))return InteractionResult.PASS;
        attempts++;
        send(()->{
            inFlight.remove(pos);if(dropNextPlacement.remove(pos) || random.nextDouble()<loss){drops++;return;}
            if(!canInteract(clicked) || mc.level.isOutsideBuildHeight(pos) || !stillCarried(held) || !ItemStack.isSameItemSameComponents(inventory.slots.getItem(heldSlot),held))return;
            var placed=serverPlacement(block,held,hand,hit,pos);
            if(placed==null)return;
            if(scenario.equals("zone_layer")||scenario.equals("zone_cross_supply")||scenario.equals("zone_short_batch")||scenario.equals("zone_wall_retry")||scenario.equals("zone_sparse_corner")){
                check(run.activeZone!=null && run.activeZone.contains(pos),"placed outside the active zone: "+pos);
                zonePlacements.add(new Placement((int)time,pos,held.getItem()));
            }
            if(scenario.equals("persistent_wrong_type"))placed=Blocks.COBBLESTONE.defaultBlockState();
            if(serverState(pos).getBlock() instanceof CandleBlock)candles++;
            inventory.slots.getItem(heldSlot).shrink(1);held.shrink(1);echo(pos,placed);
            if(placed.getBlock() instanceof ChestBlock && placed.getValue(ChestBlock.TYPE)!=ChestType.SINGLE){
                var direction=ChestBlock.getConnectedDirection(placed);var partner=pos.relative(direction);
                var before=serverState(partner);
                var joined=before.updateShape(mc.level,mc.level,partner,direction.getOpposite(),pos,placed,mc.level.getRandom());
                if(joined!=before)echo(partner,joined);
            }
            if(placed.getBlock() instanceof DoorBlock)echo(pos.above(),placed.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
            if(placed.getBlock() instanceof BedBlock)echo(pos.relative(placed.getValue(BedBlock.FACING)),placed.setValue(BedBlock.PART,BedPart.HEAD));
            if(storm() && rollbacks==0 && placed.is(Blocks.STONE)){rollbacks++;later(12,()->echo(pos,Blocks.AIR.defaultBlockState()));}
        });return InteractionResult.SUCCESS;
    }
    private BlockState serverPlacement(BlockItem block,ItemStack stack,InteractionHand hand,BlockHitResult hit,BlockPos pos){
        float yaw=rider.getYRot(),pitch=rider.getXRot(),head=rider.getYHeadRot();
        try{
            readingServer=true;rider.setYRot(serverYaw);rider.setXRot(serverPitch);rider.setYHeadRot(serverYaw);
            var clicked=hit.getBlockPos();var support=serverState(clicked);
            if(interceptScreen(clicked))return null;
            var wanted=blueprint.get(pos);boolean protocol=wanted!=null && BuildProtocol.isEncoded(hit,pos,wanted);
            if((!v3Supported || silentV3Cells.contains(pos)) && protocol && support.isAir()){silentRejects++;return null;}
            var ctx=block.updatePlacementContext(new net.minecraft.world.item.context.BlockPlaceContext(rider,hand,stack,hit));
            if(ctx==null || !ctx.canPlace() || !pos.equals(ctx.getClickedPos()))return null;
            var state=((dev.cloudflight.mixin.NativePrinterBlockItemAccessor)block).flightConsole$placementState(ctx);
            if(state==null)return null;
            if(!protocol || !serverState(pos).canBeReplaced()){nativeClicks++;return state;}
            state=fi.dy.masa.litematica.util.PlacementHandler.applyPlacementProtocolV3(state,
                new fi.dy.masa.litematica.util.PlacementHandler.UseContext(mc.level,pos,hit.getDirection(),hit.getLocation(),rider,hand,ctx));
            if(state!=null && !scenario.equals("litematic") && !scenario.equals("v3_golden") && !scenario.equals("zone_layer")){
                if(block.getBlock() instanceof StairBlock)state=state.cycle(StairBlock.FACING);
                if(block.getBlock() instanceof TrapDoorBlock)state=state.setValue(TrapDoorBlock.OPEN,false);
            }
            return state;
        }finally{readingServer=false;rider.setYRot(yaw);rider.setXRot(pitch);rider.setYHeadRot(head);}
    }
    private boolean interceptScreen(BlockPos clicked){
        if(!interceptScreens || serverInputSneaking() || !canInteract(clicked) || !opensMenu(serverState(clicked),clicked))return false;
        openedScreens++;SimClient.openScreen();return true;
    }
    private boolean opensMenu(BlockState state,BlockPos pos){
        var block=state.getBlock();return block instanceof AbstractChestBlock || block instanceof BarrelBlock || block instanceof HopperBlock
            || block instanceof ShulkerBoxBlock || block instanceof AbstractFurnaceBlock || block instanceof BrewingStandBlock
            || block instanceof DispenserBlock || block instanceof LecternBlock || block instanceof SignBlock || state.getMenuProvider(mc.level,pos)!=null;
    }
    boolean interactions(){return scenario.equals("tricky_blocks") || scenario.equals("executor_interactions");}
    boolean recovery(){return scenario.equals("stateless_recovery");}
    boolean storm(){return recovery() || scenario.equals("fault_storm")||scenario.equals("fuzz");}
    boolean narrowSupplyGuard;
    void tick()throws Throwable{
        time++;rider.tickCount++;drain();mc.gameMode.tick();
        if(run.phase().equals("supply") && rider.getVehicle()==null && serverInputSneaking())narrowSupplyGuard=true;
        if(machine.state()==GhastBuildMachine.State.CRUISE && injected<0){
            if(scenario.equals("wounded")){health-=1;injected=time;}
            if(scenario.equals("escaped_order")){set(run.stock,"supply",original(863));injected=time;}
        }
        if(scenario.equals("zero_863") && GhastBuilder.pendingSupply().has("fatal") && !GhastBuilder.pendingSupply().get("fatal").getAsString().isEmpty() && injected<0)injected=time;
        if(injected==time)postsBeforeFault=withdrawPosts;
        run.tick();activeTicks++;if(!GhastBuilder.active())return;
        drain();physics();
        if(storm() && !drifted && machine.state()==GhastBuildMachine.State.SUPPLY && GhastBuilder.pendingOrder()){
            double angle=scenario.equals("fuzz")?random.nextDouble()*Math.TAU:0;
            double distance=recovery()?.8:.5;position(ghast.position().add(distance*Math.cos(angle),0,distance*Math.sin(angle)));drifted=true;
        }
        if(storm() && chunkReloads==0 && machine.state()==GhastBuildMachine.State.CRUISE && !run.cells.current.isEmpty()){
            var pos=run.cells.current.keySet().iterator().next();int x=pos.getX()>>4,z=pos.getZ()>>4;long key=GhastProjectionPlan.chunkKey(x,z);
            unloaded.add(key);chunkReloads++;later(9,()->{unloaded.remove(key);snapshot(x,z);});
        }
        if(!recovery() && storm() && obstacles==0 && attempts>0 && ghast.getDeltaMovement().horizontalDistance()>.09){
            var ahead=BlockPos.containing(ghast.position().add(ghast.getDeltaMovement().normalize().scale(1.6)));obstacles++;
            var wall=ahead.above(random.nextInt(2));var old=World.getBlockState(wall);blocks.put(wall,Blocks.STONE.defaultBlockState());later(15,()->blocks.put(wall,old));
        }
        if(recovery() && machine.state()==GhastBuildMachine.State.CRUISE && attempts>=3 && !dismounted){
            set(rider,"vehicle",null);position(ghast.position());dismounted=true;
        }
        if(recovery() && dismounted){
            if(!wall.isEmpty() && machine.state()!=GhastBuildMachine.State.CRUISE){blocks.putAll(wall);wall.clear();}
            if(count("cruise_degraded_to_stationary")==0 && walls<12 && wall.isEmpty() && machine.state()==GhastBuildMachine.State.CRUISE && run.flight.goal()!=null){
                var direction=run.flight.goal().subtract(ghast.position()).multiply(1,0,1);
                if(direction.length()>2){
                    var front=BlockPos.containing(ghast.position().add(direction.normalize().scale(1.1)));
                    for(int height=0;height<4;height++)for(int offset=-2;offset<=2;offset++){
                        var pos=front.offset(Math.abs(direction.x)>Math.abs(direction.z)?0:offset,height,Math.abs(direction.x)>Math.abs(direction.z)?offset:0);
                        wall.put(pos,World.getBlockState(pos));blocks.put(pos,Blocks.STONE.defaultBlockState());
                    }
                    walls++;
                }
            }
        }
        if(scenario.equals("supply_refill") && attempts>2 && !stockLost && machine.state()==GhastBuildMachine.State.CRUISE){
            int slot=slot(Items.COBBLESTONE);if(slot>=0){inventory.stock(slot,ItemStack.EMPTY);stockLost=true;}
        }
    }
    int count(String event){return journal.events.getOrDefault(event,0);}
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    void execute()throws Throwable{
        execute(interactions()?Set.of(new BlockPos(16,65,0)):Set.of());
    }
    void execute(Set<BlockPos> expectedDeferred)throws Throwable{
        minDelay=Integer.getInteger("sim.minDelay",minDelay);maxDelay=Integer.getInteger("sim.maxDelay",maxDelay);
        loss=Double.parseDouble(System.getProperty("sim.loss",Double.toString(loss)));
        start();long started=System.nanoTime();
        while(time<limit && GhastBuilder.active()){
            tick();if(activeTicks==10_001)firstTenThousand=System.nanoTime()-started;
        }
        elapsed=System.nanoTime()-started;
        boolean red=Set.of("zero_863","wounded","escaped_order").contains(scenario);
        check(red?machine.state()==GhastBuildMachine.State.PAUSED:machine.state()==GhastBuildMachine.State.COMPLETE,"did not converge at tick "+time+" seed="+seed+" "+machine.state()+" "+run.status+" "+journal.lastFault);
        int confirmed=0;for(var entry:blueprint.entrySet()){
            var pos=entry.getKey();var actual=serverState(pos);
            if(run.plan.matchesAt(pos,entry.getValue(),actual)){confirmed++;continue;}
            if(!red){
                var reason=run.cells.deferred.entries().stream().filter(row->row.pos().equals(pos)).map(GhastDeferredWork.Entry::reason).findFirst().orElse("");
                if(!expectedDeferred.contains(pos) || reason.isBlank() || !run.cells.deferred.failed(pos))
                    throw new AssertionError("unbuilt target "+pos+" expected="+entry.getValue()+" actual="+actual+" reason="+reason);
            }
        }
        long remaining=run.cells.deferred.failures();
        if(red){
            check(time==injected && count("paused")==1 && journal.lastFault.contains("FATAL_PAUSE"),"not L3 on first tick with redline evidence: "+injected+" "+journal.lastFault);
            check(postsBeforeFault==withdrawPosts,"redline submitted a new order");
            if(!scenario.equals("wounded"))check(GhastBuilder.pendingOrder() && GhastBuilder.pendingSupply().get("requestId").getAsString().equals(original) && !orders.containsKey(original),"lost or reissued original");
            if(scenario.equals("zero_863"))check(orders.isEmpty() && run.status.contains("0/863"),"empty pickup was not verified");
        }else{
            check(confirmed+remaining==blueprint.size() && count("paused")==0,"ledger/world disagree");
            check(remaining==expectedDeferred.size(),"unexpected residual: "+run.cells.deferred.entries());
            if(interactions())check(nativeClicks>0 && count("printer_protocol_rejected")>0 && toggles>0 && run.cells.deferred.failed(new BlockPos(16,65,0)),"missing tricky branch: native="+nativeClicks+" rejected="+count("printer_protocol_rejected")+" toggles="+toggles);
            if(recovery())check(dismounted && walls>=2 && count("flight_collision_stop")>=2 && count("cruise_degraded_to_stationary")>0 && drifted && count("supply_anchor_drifted")>0 && rollbacks>0 && chunkReloads>0,"missing recovery fault: walls="+walls+" events="+journal.events);
            if(scenario.equals("executor_interactions"))check(buckets>0 && mining>=2 && candles>=2,"missing interactions: buckets="+buckets+" mining="+mining+" candles="+candles);
            if(scenario.equals("fault_storm"))check(drops>0 && lostEchoes>0 && rollbacks>0 && chunkReloads>0 && obstacles>0 && drifted && count("supply_anchor_drifted")>0,"missing storm fault");
            if(scenario.equals("supply_refill"))check(stockLost && orders.size()>1 && count("shortage_next_batch")>0,"no real shortage/refill");
            if(scenario.equals("partial_629"))check(count("partial_delivery_closed")==1 && !orders.containsKey(original)
                && Map.of("minecraft:stone",566L).equals(journal.partial.get("actual")) && Map.of("minecraft:stone",63L).equals(journal.partial.get("missing")),"partial original was not settled: "+journal.partial);
        }
        System.out.printf(Locale.ROOT,"%-16s %,6d ticks %6.1fs %8.2f ms %,8.0fx targets=%d confirmed=%d retained=%d refills=%d degraded=%d %s PASS%n",scenario.equals("fuzz")?"fuzz/"+seed:scenario,time,time/20.,elapsed/1e6,time*50e6/elapsed,blueprint.size(),confirmed,remaining,orders.size(),count("cruise_degraded_to_stationary"),machine.state());
    }
    void layout(){
        minDelay=storm()?1:0;maxDelay=storm()?4:2;loss=storm()?.15:0;
        if(scenario.equals("fuzz")){minDelay=random.nextInt(3);maxDelay=minDelay+random.nextInt(6-minDelay);loss=.03+.12*random.nextDouble();}
        var origin=new BlockPos(0,64,0);
        if(scenario.equals("throughput")){
            for(int floor=0;floor<150;floor++)blueprint.put(origin.offset(floor%2*9,floor,0),Blocks.STONE.defaultBlockState());
            return;
        }
        int length=scenario.equals("supply_refill")?45:storm()?17+random.nextInt(9):9;
        int width=scenario.equals("fuzz")?2+random.nextInt(3):3;
        for(int x=0;x<length;x++)for(int z=0;z<width;z++){
            if(scenario.equals("fuzz") && random.nextInt(5)==0)continue;
            var pos=origin.offset(x,0,z);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
            blueprint.put(pos,(x%5==0?Blocks.COBBLESTONE:Blocks.STONE).defaultBlockState());
            if(x%6==2 && z==1)blueprint.put(pos.above(),Blocks.OAK_FENCE.defaultBlockState());
        }
        if(scenario.equals("executor_interactions")){
            var fence=Blocks.OAK_FENCE.defaultBlockState();var candle=Blocks.CANDLE.defaultBlockState();
            blueprint.put(origin.south(2),fence.setValue(BlockStateProperties.WATERLOGGED,true));blocks.put(origin.south(2),fence);
            blueprint.put(origin.east().south(2),candle.setValue(CandleBlock.CANDLES,2).setValue(CandleBlock.LIT,true));blocks.put(origin.east().south(2),candle);
            var slab=Blocks.OAK_SLAB.defaultBlockState();var slabPos=origin.east(3).south(2);
            blueprint.put(slabPos,slab.setValue(SlabBlock.TYPE,SlabType.DOUBLE));blocks.put(slabPos,slab);
            blocks.put(origin.east(7).south(2),Blocks.DIRT.defaultBlockState());
        }
        if(scenario.equals("supply_refill"))add(Items.BEDROCK,31*64);
        if(interactions()||scenario.equals("fuzz")&&random.nextBoolean()){
            blueprint.put(origin,Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.EAST));
            if(interactions()){
                blueprint.put(origin.east(2),Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN,true));
                var door=Blocks.OAK_DOOR.defaultBlockState();blueprint.put(origin.east(4),door);blueprint.put(origin.east(4).above(),door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
                var bed=BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:red_bed")).defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
                blueprint.put(origin.east(6),bed);blueprint.put(origin.east(7),bed.setValue(BedBlock.PART,BedPart.HEAD));
                blueprint.put(new BlockPos(16,65,0),Blocks.OAK_BUTTON.defaultBlockState());
            }
        }
    }
    static BuildSimEngine play(String name,int seed,int limit)throws Throwable{
        var sim=new BuildSimEngine(name,seed,limit);sim.layout();sim.execute();return sim;
    }
    static void checkCollision()throws Throwable{
        var sim=new BuildSimEngine("collision",1,0);var start=new Vec3(0,66,.5);reset(start);
        blocks.put(new BlockPos(2,66,0),Blocks.STONE.defaultBlockState());
        check(!sim.run.flight.clearPath(ghast,start,start.add(3,0,0)),"wall not visible to flight");
        ghast.setDeltaMovement(2,0,0);physics();check(collisions==1 && ghast.getX()<1.31 && ghast.getDeltaMovement().x==0,"wall did not stop mount");
        reset(start);blocks.put(BlockPos.containing(rider.getX(),Math.ceil(rider.getBoundingBox().maxY),rider.getZ()),Blocks.STONE.defaultBlockState());
        check(mc.level.noCollision(ghast,ghast.getBoundingBox().expandTowards(0,1.5,0)) && !sim.run.flight.clearPath(ghast,start,start.add(0,1.5,0)),"rider-only ceiling not detected");
        ghast.setDeltaMovement(0,1.5,0);physics();check(collisions==1 && ghast.getDeltaMovement().y==0,"ceiling did not stop rider");
        System.out.println("Collision: mount wall + rider-only ceiling PASS");
    }
    static BuildSimEngine replay(Path path,int limit)throws Throwable{
        var sim=new BuildSimEngine("litematic",0,limit);var source=SimSchematic.load(path);
        var low=source.regions().stream().map(SimSchematic.Region::first).reduce(BlockPos::min).orElseThrow();
        var high=source.regions().stream().map(SimSchematic.Region::last).reduce(BlockPos::max).orElseThrow();
        long base=Math.min(64L,319L-((long)high.getY()-low.getY()));
        check(base>=-64 && (long)high.getX()-low.getX()<30_000_000 && (long)high.getZ()-low.getZ()<30_000_000,"schematic exceeds simulated world dimensions");
        java.util.function.UnaryOperator<BlockPos> move=pos->new BlockPos(pos.getX()-low.getX(),(int)(base+pos.getY()-low.getY()),pos.getZ()-low.getZ());
        bounds=source.regions().stream().map(region->new Box(move.apply(region.first()),move.apply(region.last()),"sim")).toList();position(new Vec3(-2,base+1.8,0));
        source.cells().forEach((pos,state)->{var target=move.apply(pos);blueprint.put(target,state);if(target.getY()==base)blocks.put(target.below(),Blocks.STONE.defaultBlockState());});
        sim.maxDelay=5;sim.execute();return sim;
    }
    public static void main(String[] args)throws Throwable{
        boot();checkCollision();int limit=Integer.parseInt(args[2]);
        if(args[0].equals("zone_window")){SimZoneLayerTest.checkTransforms(true);return;}
        if(args[0].equals("trier_stress")){SimTrierPalaceStressTest.run(Path.of(args[3]));return;}
        if(args.length==4){replay(Path.of(args[3]),limit);return;}
        if(args[0].equals("all") || args[0].equals("environment"))SimEnvironmentTest.run();
        if(args[0].equals("environment"))return;
        if(args[0].equals("all") || args[0].equals("mining_tools"))SimMiningToolTest.run(limit);
        if(args[0].equals("mining_tools"))return;
        if(args[0].equals("all") || args[0].equals("checkpoint_c"))SimCheckpointCTest.run(limit);
        if(args[0].equals("checkpoint_c"))return;
        if(args[0].equals("all") || args[0].equals("supply_regressions"))SimSupplyRegressionTest.run(limit);
        if(args[0].equals("supply_regressions"))return;
        if(args[0].equals("all") || args[0].equals("route_regressions"))SimRouteRegressionTest.run(limit);
        if(args[0].equals("route_regressions"))return;
        if(args[0].equals("all") || args[0].equals("layer_optimizations"))SimLayerOptimizationTest.run(limit);
        if(args[0].equals("layer_optimizations"))return;
        if(args[0].equals("all") || args[0].equals("zone_layer"))SimZoneLayerTest.run(limit);
        if(args[0].equals("zone_layer"))return;
        if(args[0].equals("all") || args[0].equals("zone_transit_supply"))SimZoneTransitSupplyTest.run(limit);
        if(args[0].equals("zone_transit_supply"))return;
        if(args[0].equals("all") || args[0].equals("zone_resume"))SimZoneResumeTest.run(limit);
        if(args[0].equals("zone_resume"))return;
        if(args[0].equals("all") || args[0].equals("zone_policy"))SimZonePolicyTest.run(limit);
        if(args[0].equals("zone_policy"))return;
        for(String name:args[0].equals("all")?List.of("normal","tricky_blocks","executor_interactions","stateless_recovery","fault_storm","supply_refill","redline_l3","fuzz"):List.of(args[0]))switch(name){
            case "redline_l3" -> {for(String red:List.of("zero_863","wounded","escaped_order"))play(red,1,limit);}
            case "supply_refill" -> {
                check(!play(name,1,limit).narrowSupplyGuard,"normal back unnecessarily held sneak");
                play("partial_629",1,limit);
                mountWidth(1f);
                try {
                    var small=play(name,1,limit);
                    check(small.narrowSupplyGuard && !shift && !rider.input.keyPresses.shift(),"narrow supply posture missing or stuck");
                    System.out.println("1x1 ghast refill, remount and complete PASS");
                } finally {mountWidth(1.4f);}
            }
            case "fuzz" -> {for(int seed=1;seed<=Integer.parseInt(args[1]);seed++)play(name,seed,limit);}
            default -> play(name,1,limit);
        }
        if(args[0].equals("all") && limit>=25_000){var bench=play("throughput",1,limit);
            check(bench.activeTicks>=10_001,"throughput fixture ended early at "+bench.activeTicks+" active ticks");
            check(bench.firstTenThousand<500_050_000L,"active throughput below 1,000x game time");
            System.out.printf(Locale.ROOT,"10,001 active ticks: %.2f ms PASS%n",bench.firstTenThousand/1e6);}
    }
}
