package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import java.util.*;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.client.Minecraft;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** Bounded portable-box batches; closed source-item readback commits every transfer together. */
public final class GhastInventory {
    private final Minecraft mc=Minecraft.getInstance();
    private int box=-1,age,wait,menuId=-1,openRetries,restoreAttempts,emptyTarget;
    private Item wanted;
    private ItemStack source=ItemStack.EMPTY;
    private String phase="";
    private boolean packing;
    private long batchStarted;
    private Map<Item,Integer> limits=Map.of();
    private GhastPackBatch<Item> batch;
    private List<ItemStack> initialContents=List.of(),expectedContents=List.of();
    private Merge merge;
    public static void acknowledge(int window,int state) {
        GhastBuilder.record("server_container",Map.of("window",window,"state",state));
    }

    public static boolean box(ItemStack stack) {
        return stack.getItem() instanceof BlockItem i && i.getBlock() instanceof ShulkerBoxBlock;
    }
    public static Map<Item,Long> counts(boolean includeBoxes) {
        Map<Item,Long> counts=new LinkedHashMap<>();
        var player=Minecraft.getInstance().player;
        if(player==null)return counts;
        for(int i=0;i<36;i++) {
            var s=player.getInventory().getItem(i);
            if(s.isEmpty())continue;
            if(includeBoxes && box(s) || ItemStack.isSameItemSameComponents(s,s.getItem().getDefaultInstance()))
                counts.merge(s.getItem(),(long)s.getCount(),Long::sum);
            if(includeBoxes && box(s)) {
                var contents=s.get(DataComponents.CONTAINER);
                if(contents!=null)for(var item:contents.nonEmptyItems())
                    if(ItemStack.isSameItemSameComponents(item.create(),item.item().value().getDefaultInstance()))
                        counts.merge(item.item().value(),(long)item.count(),Long::sum);
            }
        }
        return counts;
    }
    public static int emptySlots() {
        int count=0;var p=Minecraft.getInstance().player;
        for(int i=0;i<36;i++)if(p.getInventory().getItem(i).isEmpty())count++;
        return count;
    }
    boolean mergeOneStack(){
        if(!mc.isSameThread())throw new IllegalStateException("整理背包必须在客户端主线程执行");
        var player=mc.player;
        if(merging())return true;
        if(active() || player==null || mc.getConnection()==null || mc.gameMode==null || MinecraftCompat.screen(mc)!=null || player.containerMenu!=player.inventoryMenu
                || !player.inventoryMenu.getCarried().isEmpty())throw new IllegalStateException("整理背包前窗口或光标未就绪，请手动核对");
        var inventory=player.getInventory();
        for(int to=0;to<36;to++){
            var target=inventory.getItem(to);
            if(!target.isStackable() || target.getCount()>=target.getMaxStackSize())continue;
            for(int from=to+1;from<36;from++){
                var source=inventory.getItem(from);
                if(source.isEmpty() || source.getCount()>=source.getMaxStackSize() || !ItemStack.isSameItemSameComponents(source,target))continue;
                merge=new Merge(from,to);merge.sendPickup(from);
                return true;
            }
        }
        return false;
    }
    boolean merging(){return merge!=null;}
    void mergeReceipt(Object packet){if(merging())merge.receipt(packet);}
    void tickMerge(){
        if(!mc.isSameThread())throw new IllegalStateException("背包对账必须在客户端主线程执行");
        if(merge.advance())merge=null;
    }
    private final class Merge {
        final long epoch=GhastPacketTrace.epoch();
        final net.minecraft.client.multiplayer.ClientPacketListener connection=mc.getConnection();
        final net.minecraft.world.inventory.InventoryMenu menu=mc.player.inventoryMenu;
        final int from,to;
        final ItemStack[] expected=new ItemStack[36];
        ItemStack cursor=ItemStack.EMPTY,previousCursor,previousSlot;
        int slot,state,clicks,wait;
        boolean slotSeen,cursorSeen;
        String conflict;
        Merge(int from,int to){
            this.from=from;this.to=to;
            for(int index=0;index<36;index++)expected[index]=mc.player.getInventory().getItem(index).copy();
        }
        void sendPickup(int index){
            slot=index;state=menu.getStateId();clicks++;wait=0;slotSeen=cursorSeen=false;
            previousSlot=expected[index];previousCursor=cursor;
            if(cursor.isEmpty()){cursor=previousSlot;expected[index]=ItemStack.EMPTY;}
            else{
                int amount=Math.min(cursor.getCount(),cursor.getMaxStackSize()-previousSlot.getCount());
                expected[index]=cursor.copyWithCount(previousSlot.getCount()+amount);cursor=cursor.copyWithCount(cursor.getCount()-amount);
            }
            connection.send(new ServerboundContainerClickPacket(menu.containerId,state,(short)inventorySlot(slot),(byte)0,ContainerInput.PICKUP,
                Int2ObjectMaps.emptyMap(),HashedStack.create(previousCursor,connection.decoratedHashOpsGenenerator())));
        }
        void receipt(Object packet){
            if(packet instanceof ClientboundContainerSetSlotPacket update && update.getContainerId()==menu.containerId
                && update.getStateId()==((state+1)&32767) && update.getSlot()==inventorySlot(slot) && ItemStack.matches(expected[slot],update.getItem()))slotSeen=true;
            else if(packet instanceof ClientboundSetCursorItemPacket update && ItemStack.matches(cursor,update.contents()))cursorSeen=true;
            else conflict=packet instanceof ClientboundContainerSetContentPacket?"服务端全量刷新":"服务端槽位或光标与预期不符";
        }
        boolean advance(){
            if(epoch!=GhastPacketTrace.epoch() || connection!=mc.getConnection() || mc.player==null || mc.player.inventoryMenu!=menu || mc.player.containerMenu!=menu || MinecraftCompat.screen(mc)!=null)conflict="连接或窗口变化";
            if(conflict==null){
                for(int index=0;index<36;index++){
                    var actual=mc.player.getInventory().getItem(index);
                    if(!ItemStack.matches(expected[index],actual) && !(index==slot && !slotSeen && ItemStack.matches(previousSlot,actual)))conflict="背包物品变化";
                }
                if(!ItemStack.matches(cursor,menu.getCarried()) && (cursorSeen || !ItemStack.matches(previousCursor,menu.getCarried())))conflict="光标物品变化";
                if(menu.getStateId()!=(slotSeen?((state+1)&32767):state))conflict="窗口状态变化";
                if(++wait>80)conflict="未收到槽位与光标回执";
            }
            if(conflict!=null)throw new IllegalStateException("整理背包已中止："+conflict+"，请手动核对背包和光标");
            if(!slotSeen || !cursorSeen)return false;
            if(clicks==1)sendPickup(to);
            else if(cursor.isEmpty())return true;
            else if(clicks==2)sendPickup(from);
            else throw new IllegalStateException("整理背包剩余物品未归位，请手动核对");
            return false;
        }
    }
    /** Only ordinary loose stacks can receive the plain warehouse rows used by the builder. */
    public static int mergeRoom(Item item) {
        int room=0;var player=Minecraft.getInstance().player;if(player==null)return 0;
        for(int i=0;i<36;i++) {
            var stack=player.getInventory().getItem(i);
            if(!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()))
                room+=Math.max(0,stack.getMaxStackSize()-stack.getCount());
        }
        return room;
    }
    public static int workingSlots(Set<Item> materials){
        int slots=0;var p=Minecraft.getInstance().player;
        for(int i=0;i<36;i++){
            var s=p.getInventory().getItem(i);
            if(s.isEmpty() || !box(s) && materials.contains(s.getItem()) && ItemStack.isSameItemSameComponents(s,s.getItem().getDefaultInstance()))slots++;
        }
        return slots;
    }
    /** Existing plain project material and boxes containing only project material can be reused on resume. */
    public static int constructionSlots(Set<Item> materials,boolean firstStart){
        int slots=0;var player=Minecraft.getInstance().player;if(player==null)return 0;
        for(int i=0;i<36;i++){
            if(constructionSlot(player.getInventory().getItem(i),materials,firstStart))slots++;
        }
        return slots;
    }
    public static boolean constructionSlot(ItemStack stack,Set<Item> materials,boolean firstStart){
        if(stack.isEmpty())return true;if(firstStart)return false;
        if(!box(stack))return materials.contains(stack.getItem())&&ItemStack.isSameItemSameComponents(stack,stack.getItem().getDefaultInstance());
        var contents=stack.get(DataComponents.CONTAINER);
        if(contents!=null)for(var inner:contents.nonEmptyItems())if(!materials.contains(inner.item().value())||!ItemStack.isSameItemSameComponents(inner.create(),inner.item().value().getDefaultInstance()))return false;
        return true;
    }
    private static boolean storageBox(ItemStack stack,Set<Item> materials){
        if(stack.getCount()!=1 || !box(stack) || materials.contains(stack.getItem()) || !constructionSlot(stack,materials,false))return false;
        var outer=stack.copy();
        var expected=stack.getItem().getDefaultInstance().copy();
        outer.remove(DataComponents.CONTAINER);
        expected.remove(DataComponents.CONTAINER);
        if(outer.has(DataComponents.CUSTOM_DATA)) {
            if(!hasPortableIdOnly(outer))return false;
            outer.remove(DataComponents.CUSTOM_DATA);
        }
        return ItemStack.isSameItemSameComponents(outer,expected);
    }
    private static boolean hasPortableIdOnly(ItemStack stack) {
        var custom=stack.get(DataComponents.CUSTOM_DATA);
        if(custom==null)return false;
        var tag=custom.copyTag();
        var id=tag.get("AxShulkers-UUID");
        return tag.size()==1 && id!=null && com.mojang.serialization.Codec.STRING.parse(net.minecraft.nbt.NbtOps.INSTANCE,id)
            .result().filter(s->s.matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")).isPresent();
    }
    static boolean sameSourceBox(ItemStack source,ItemStack actual) {
        if(actual.isEmpty() || actual.getCount()!=source.getCount() || !actual.is(source.getItem()))return false;
        var before=source.copy();
        var after=actual.copy();
        before.remove(DataComponents.CONTAINER);
        after.remove(DataComponents.CONTAINER);
        // The server can assign a new box its first identity when opened.
        if(!before.has(DataComponents.CUSTOM_DATA) && hasPortableIdOnly(after))after.remove(DataComponents.CUSTOM_DATA);
        return ItemStack.isSameItemSameComponents(before,after);
    }
    static int sourceBoxSlot(ItemStack source,int original,List<ItemStack> slots) {
        if(sameSourceBox(source,slots.get(original)))return original;
        // TSL can return a hotbar box to a free backpack slot on close. Follow
        // only one box with the already-known identity, after its old slot clears.
        if(!slots.get(original).isEmpty() || !hasPortableIdOnly(source))return -1;
        int found=-1;
        for(int i=0;i<slots.size();i++)if(sameSourceBox(source,slots.get(i))){
            if(found>=0)return -1;
            found=i;
        }
        return found;
    }
    public static int storageSlots(Set<Item> materials){
        int free=0;var player=Minecraft.getInstance().player;if(player==null)return 0;
        for(int i=0;i<36;i++){
            var stack=player.getInventory().getItem(i);if(!storageBox(stack,materials))continue;
            var contents=stack.get(DataComponents.CONTAINER);
            free+=27-(contents==null?0:(int)contents.nonEmptyItemCopyStream().count());
        }
        return free;
    }
    public static List<Map<String,Object>> snapshot() {
        List<Map<String,Object>> rows=new ArrayList<>();var p=Minecraft.getInstance().player;
        if(p==null)return rows;
        for(int i=0;i<36;i++) {
            var s=p.getInventory().getItem(i);if(s.isEmpty())continue;
            var row=new LinkedHashMap<String,Object>();row.put("slot",i);row.put("id",BuiltInRegistries.ITEM.getKey(s.getItem()).toString());row.put("count",s.getCount());
            var outer=s.copy();outer.remove(DataComponents.CONTAINER);row.put("components",outer.getComponentsPatch().toString());
            var container=s.get(DataComponents.CONTAINER);
            if(box(s) && container!=null) {
                var slots=net.minecraft.core.NonNullList.withSize(27,ItemStack.EMPTY);container.copyInto(slots);
                var contents=new ArrayList<Map<String,Object>>();
                for(int inner=0;inner<slots.size();inner++) {
                    var q=slots.get(inner);
                    if(!q.isEmpty())contents.add(Map.of("slot",inner,"id",BuiltInRegistries.ITEM.getKey(q.getItem()).toString(),
                        "count",q.getCount(),"components",q.getComponentsPatch().toString()));
                }
                row.put("contents",contents);
            }
            rows.add(row);
        }
        var cursor=p.containerMenu.getCarried();
        if(!cursor.isEmpty())rows.add(Map.of("slot",-1,"id",BuiltInRegistries.ITEM.getKey(cursor.getItem()).toString(),
            "count",cursor.getCount(),"components",cursor.getComponentsPatch().toString(),"window",p.containerMenu.containerId));
        return rows;
    }
    public boolean active(){return box>=0;}
    public String step(){return phase;}
    public String status(){return switch(phase){
        case "prepareOpen" -> "核对源盒与背包空位";
        case "open" -> "等待潜影盒打开";
        case "restoreOpen" -> "确认源盒归位，准备重新开盒";
        case "take","takeWait" -> "连续取出本段路线用料";
        case "put","putWait" -> "连续整理多组建材";
        case "packConfirm","takeConfirm" -> "关盒后核对整批背包与盒内数量";
        default -> "核对随身材料";
    };}
    private static Map<Item,Long> looseCounts(){
        var result=new LinkedHashMap<>(counts(false));result.keySet().removeIf(i->box(i.getDefaultInstance()));return result;
    }
    private static List<ItemStack> contents(ItemStack source){
        var slots=net.minecraft.core.NonNullList.withSize(27,ItemStack.EMPTY);var data=source.get(DataComponents.CONTAINER);
        if(data!=null)data.copyInto(slots);return slots.stream().map(ItemStack::copy).toList();
    }
    private static List<ItemStack> contents(ShulkerBoxMenu menu){
        var result=new ArrayList<ItemStack>();for(int i=0;i<27;i++)result.add(menu.getSlot(i).getItem().copy());return result;
    }
    public static boolean sameContents(List<ItemStack> expected,List<ItemStack> actual){
        if(expected.size()!=actual.size())return false;
        for(int i=0;i<expected.size();i++)if(expected.get(i).getCount()!=actual.get(i).getCount()
                || !ItemStack.isSameItemSameComponents(expected.get(i),actual.get(i)))return false;
        return true;
    }
    private static long inside(List<ItemStack> slots,Item item){
        return slots.stream().filter(s->ItemStack.isSameItemSameComponents(s,item.getDefaultInstance())).mapToLong(ItemStack::getCount).sum();
    }
    private void begin(int slot,Item item,boolean pack,Map<Item,Integer> amounts,int empty){
        box=slot;wanted=item;packing=pack;limits=Collections.unmodifiableMap(new LinkedHashMap<>(amounts));emptyTarget=empty;
        source=mc.player.getInventory().getItem(slot).copy();age=0;wait=8;phase="prepareOpen";menuId=-1;openRetries=restoreAttempts=0;
        batch=null;batchStarted=System.currentTimeMillis();initialContents=expectedContents=List.of();
        GhastBuilder.record(pack?"box_pack_requested":"box_open_planned",Map.of("boxSlot",slot,"item",item.toString(),"itemTypes",amounts.size()));
    }
    private void requireClosed(){
        if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty())
            throw new IllegalStateException("开盒前背包窗口或光标有未完成操作");
    }
    public boolean unpack(Item item){return unpack(item,256);}
    public boolean unpack(Item item,int amount){
        if(active())return true;if(counts(false).getOrDefault(item,0L)>0)return false;
        return unpack(Map.of(item,Math.min(amount,Math.max(item.getDefaultInstance().getMaxStackSize(),(emptySlots()-2)*item.getDefaultInstance().getMaxStackSize()))));
    }
    /** One box can provide several different materials for the next route segment. */
    public boolean unpack(Map<Item,Integer> targets){
        if(active())return true;requireClosed();var loose=looseCounts();int best=-1,score=0;Item first=null;
        for(var entry:targets.entrySet()){
            if(entry.getValue()<1)throw new IllegalArgumentException("取料目标数量无效");
            if(first==null && loose.getOrDefault(entry.getKey(),0L)<entry.getValue())first=entry.getKey();
        }
        for(int i=0;i<36;i++){
            var s=mc.player.getInventory().getItem(i);if(!box(s))continue;int candidate=0;var inner=contents(s);
            for(var entry:targets.entrySet())if(loose.getOrDefault(entry.getKey(),0L)<entry.getValue()
                    && (emptySlots()>0 || mergeRoom(entry.getKey())>0) && inside(inner,entry.getKey())>0)
                candidate+=entry.getKey()==first?1000:1;
            if(candidate>score){best=i;score=candidate;}
        }
        if(best<0)return false;
        begin(best,first,false,targets,0);return true;
    }
    public void tick(){
        if(!active())return;age++;if(wait>0){wait--;return;}
        if(phase.equals("packConfirm") || phase.equals("takeConfirm")){
            var slots=new ArrayList<ItemStack>();for(int i=0;i<36;i++)slots.add(mc.player.getInventory().getItem(i));
            int actualSlot=sourceBoxSlot(source,box,slots);var actual=actualSlot<0?ItemStack.EMPTY:slots.get(actualSlot);
            if(mc.player.containerMenu==mc.player.inventoryMenu && sameSourceBox(source,actual)
                    && batch.matches(looseCounts(),mc.player.containerMenu.getCarried().isEmpty()) && sameContents(expectedContents,contents(actual))){
                if(actualSlot!=box)GhastBuilder.record("box_source_relocated",Map.of("from",box,"to",actualSlot,"item",wanted.toString()));
                for(var e:batch.changes().entrySet())if(e.getValue()!=0){
                    Item item=e.getKey();long moved=Math.abs(e.getValue());
                    GhastBuilder.record(packing?"box_packed":"box_transfer_confirmed",Map.of("item",item.toString(),"moved",moved,"boxSlot",actualSlot,
                        "sourceBefore",inside(initialContents,item),"sourceAfter",inside(expectedContents,item),"looseAfter",batch.expected(item)));
                    if(packing)GhastBuilder.record("box_pack_batch_v1",Map.of("item",BuiltInRegistries.ITEM.getKey(item).toString(),"amount",moved,"count",batch.stacks(item),"elapsedMs",Math.max(0,System.currentTimeMillis()-batchStarted)));
                }
                GhastBuilder.record("box_transfer_batch_v2",Map.of("packing",packing,"count",batch.stacks(),"itemTypes",batch.changes().size(),"elapsedMs",Math.max(0,System.currentTimeMillis()-batchStarted),"boxSlot",actualSlot));
                clear();return;
            }
            if(age>160){GhastBuilder.record("box_reconciliation_failed",Map.of("phase",phase,"boxSlot",box,"transfers",batch.stacks()));throw new IllegalStateException("关盒后整批背包、源盒内容或光标尚未对账");}
            return;
        }
        if(mc.player.containerMenu instanceof ShulkerBoxMenu menu){
            if(phase.equals("open") || phase.equals("prepareOpen") || phase.equals("restoreOpen")){
                if(menu.getStateId()==0 || !sameContents(contents(source),contents(menu))){if(age>160)throw new IllegalStateException("潜影盒窗口内容与源盒记录不符，保留窗口供核对");wait=2;return;}
                menuId=menu.containerId;initialContents=contents(menu);expectedContents=new ArrayList<>(initialContents);batch=new GhastPackBatch<>(looseCounts());
                phase=packing?"put":"take";GhastBuilder.record("box_opened",Map.of("sourceSlot",box,"window",menuId,"retry",openRetries));age=0;wait=2;return;
            }
            if(menu.containerId!=menuId)throw new IllegalStateException("潜影盒窗口被其他窗口替换");
            // Vanilla may accept correctly predicted clicks without a reply. Predictions only sequence this
            // bounded batch; neither printing nor a new warehouse order resumes before closed-box readback.
            if(!batch.matches(looseCounts(),menu.getCarried().isEmpty()) || !sameContents(expectedContents,contents(menu))){
                if(age>160)throw new IllegalStateException("批量搬运的窗口、背包或光标与预期不符");return;
            }
            int free=emptySlots()-(mc.player.getInventory().getItem(box).isEmpty()?1:0);
            if(batch.stacks()>=64 || packing && emptyTarget>0 && batch.stacks()>0 && free>=emptyTarget
                    || !(packing?putNext(menu):takeNext(menu))){
                GhastBuilder.record("box_pack_close",Map.of("window",menuId,"reason","BATCH_READY","packing",packing,"count",batch.stacks()));
                mc.player.closeContainer();MinecraftCompat.setScreen(mc,null);phase=packing?"packConfirm":"takeConfirm";age=0;wait=3;
            }
            return;
        }
        if(phase.equals("restoreOpen")){
            var cursor=mc.player.containerMenu.getCarried();
            if(mc.player.containerMenu==mc.player.inventoryMenu && cursor.isEmpty() && ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(box),source)){
                phase="prepareOpen";wait=8;age=0;return;
            }
            if(mc.player.containerMenu==mc.player.inventoryMenu && ItemStack.isSameItemSameComponents(cursor,source)
                    && mc.player.getInventory().getItem(box).isEmpty() && restoreAttempts<3){
                mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),0,ContainerInput.PICKUP,mc.player);restoreAttempts++;wait=8;age=0;return;
            }
            throw new IllegalStateException("开盒重试前未能确认源盒归位，停止操作");
        }
        if(phase.equals("prepareOpen")){requestOpen();return;}
        if(age>160){
            if(!phase.equals("open") || mc.player.containerMenu!=mc.player.inventoryMenu)throw new IllegalStateException("潜影盒窗口或批量操作状态未确认，保留源盒栏位 "+box);
            var cursor=mc.player.containerMenu.getCarried();boolean onCursor=ItemStack.isSameItemSameComponents(cursor,source) && mc.player.getInventory().getItem(box).isEmpty();
            boolean inSlot=cursor.isEmpty() && ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(box),source);
            if(!onCursor && !inSlot)throw new IllegalStateException("开盒超时且源盒位置不明，停止自动重试");
            if(onCursor){mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),0,ContainerInput.PICKUP,mc.player);restoreAttempts=1;}
            if(openRetries>=2)throw new IllegalStateException("潜影盒开窗已重试两次，源盒保留在原栏位 "+box);
            openRetries++;phase="restoreOpen";age=0;wait=8;GhastBuilder.record("box_open_retry",Map.of("boxSlot",box,"retry",openRetries,"restoredCursor",onCursor));
        }
    }
    private boolean putNext(ShulkerBoxMenu menu){
        for(var entry:limits.entrySet())for(int from=27;from<menu.slots.size();from++){
            var slot=menu.getSlot(from);var stack=slot.getItem();Item item=entry.getKey();
            if(slot.container!=mc.player.getInventory() || !ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance())
                    || stack.isEmpty() || batch.expected(item)-stack.getCount()<entry.getValue())continue;
            int to=packDestination(expectedContents,stack);if(to<0)continue;
            var next=expectedContents.get(to).isEmpty()?stack.copy():expectedContents.get(to).copy();
            if(!expectedContents.get(to).isEmpty())next.setCount(next.getCount()+stack.getCount());
            expectedContents.set(to,next);batch.submitted(item,stack.getCount());wanted=item;
            transfer(menu,from,to,item);phase="putWait";return true;
        }
        return false;
    }
    private boolean takeNext(ShulkerBoxMenu menu){
        for(var entry:limits.entrySet()){
            Item item=entry.getKey();if(batch.expected(item)>=entry.getValue())continue;
            for(int from=0;from<27;from++){
                var stack=menu.getSlot(from).getItem();if(stack.isEmpty() || !ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()))continue;
                int to=takeDestination(menu,stack);if(to<0)continue;
                var destination=menu.getSlot(to).getItem();int moved=Math.min(stack.getCount(),stack.getMaxStackSize()-(destination.isEmpty()?0:destination.getCount()));
                var next=stack.copy();next.shrink(moved);expectedContents.set(from,next);batch.submitted(item,-moved);wanted=item;
                transfer(menu,from,to,item);phase="takeWait";return true;
            }
        }
        return false;
    }
    private void transfer(ShulkerBoxMenu menu,int from,int to,Item item){
        mc.gameMode.handleContainerInput(menu.containerId,from,0,ContainerInput.PICKUP,mc.player);
        mc.gameMode.handleContainerInput(menu.containerId,to,0,ContainerInput.PICKUP,mc.player);
        if(!menu.getCarried().isEmpty()){
            if(!ItemStack.isSameItemSameComponents(menu.getCarried(),item.getDefaultInstance()))throw new IllegalStateException("搬运后光标物品异常，保留窗口供手动核对");
            mc.gameMode.handleContainerInput(menu.containerId,from,0,ContainerInput.PICKUP,mc.player);
        }
        GhastBuilder.record("box_batch_click",Map.of("window",menuId,"packing",packing,"item",BuiltInRegistries.ITEM.getKey(item).toString(),"count",batch.stacks()));
        age=0;wait=2;
    }
    private int takeDestination(ShulkerBoxMenu menu,ItemStack stack){
        for(int i=27;i<menu.slots.size();i++){
            var slot=menu.getSlot(i);var other=slot.getItem();
            if(slot.container==mc.player.getInventory() && slot.getContainerSlot()!=box && ItemStack.isSameItemSameComponents(other,stack)
                    && other.getCount()<other.getMaxStackSize())return i;
        }
        for(int i=27;i<menu.slots.size();i++)if(menu.getSlot(i).container==mc.player.getInventory()
                && menu.getSlot(i).getContainerSlot()!=box && menu.getSlot(i).getItem().isEmpty())return i;
        return -1;
    }
    private void requestOpen(){
        if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty()
                || !ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(box),source))throw new IllegalStateException("开盒前源盒或光标发生变化，停止操作");
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),1,ContainerInput.PICKUP,mc.player);
        phase="open";age=0;wait=4;GhastBuilder.record("box_open_requested",Map.of("inventorySlot",box,"item",wanted.toString(),"retry",openRetries));
    }
    private static int packDestination(List<ItemStack> contents,ItemStack stack){
        for(int i=0;i<contents.size();i++)if(ItemStack.isSameItemSameComponents(contents.get(i),stack)
                && contents.get(i).getMaxStackSize()-contents.get(i).getCount()>=stack.getCount())return i;
        for(int i=0;i<contents.size();i++)if(contents.get(i).isEmpty())return i;return -1;
    }
    private void clear(){box=-1;wanted=null;source=ItemStack.EMPTY;batch=null;limits=Map.of();initialContents=expectedContents=List.of();}
    public void cancel(){
        merge=null;
        if(active() && mc.player!=null && mc.player.containerMenu==mc.player.inventoryMenu && mc.player.getInventory().getItem(box).isEmpty()){
            var cursor=mc.player.containerMenu.getCarried();
            if(cursor.getCount()==source.getCount() && ItemStack.isSameItemSameComponents(cursor,source)){
                mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),0,ContainerInput.PICKUP,mc.player);GhastBuilder.record("box_cursor_returned_on_pause",Map.of("boxSlot",box,"source",source.toString()));
            }
        }
        if(active() && mc.player!=null && mc.player.containerMenu instanceof ShulkerBoxMenu && mc.player.containerMenu.containerId==menuId){
            if(mc.player.containerMenu.getCarried().isEmpty()){mc.player.closeContainer();MinecraftCompat.setScreen(mc,null);}
            else GhastBuilder.record("box_cursor_preserved_on_pause",Map.of("boxSlot",box,"window",menuId));
        }
        clear();
    }
    public static int inventorySlot(int index){return index<9?36+index:index;}
    public static boolean transferBalanced(boolean packing,long looseBefore,long looseAfter,long insideBefore,long insideAfter,long targetLoose){
        long moved=packing?looseBefore-looseAfter:looseAfter-looseBefore;
        return (moved>0 || !packing && moved==0 && looseAfter>=targetLoose) && (packing?insideAfter-insideBefore:insideBefore-insideAfter)==moved;
    }
    public boolean pack(Item item,int keep){return pack(item,keep,Set.of(item));}
    public boolean pack(Item item,int keep,Set<Item> materials){return pack(Map.of(item,keep),materials,0);}
    public boolean pack(Map<Item,Integer> keeps,Set<Item> materials,int targetEmptySlots){
        if(active())return true;requireClosed();var loose=looseCounts();
        var eligible=new LinkedHashMap<Item,Integer>();
        for(var e:keeps.entrySet()){
            if(e.getValue()<0)throw new IllegalArgumentException("工作用料保留量无效");
            if(materials.contains(e.getKey()) && !box(e.getKey().getDefaultInstance()))eligible.put(e.getKey(),e.getValue());
        }
        for(var entry:eligible.entrySet()){
            Item item=entry.getKey();if(entry.getValue()<0)throw new IllegalArgumentException("工作用料保留量无效");
            if(!materials.contains(item) || box(item.getDefaultInstance()))continue;
            for(int from=0;from<36;from++){
                var stack=mc.player.getInventory().getItem(from);
                if(stack.isEmpty() || !ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()) || loose.getOrDefault(item,0L)-stack.getCount()<entry.getValue())continue;
                for(int i=0;i<36;i++){
                    var outer=mc.player.getInventory().getItem(i);
                    if(!storageBox(outer,materials) || packDestination(contents(outer),stack)<0)continue;
                    begin(i,item,true,eligible,targetEmptySlots);return true;
                }
            }
        }
        return false;
    }
}
