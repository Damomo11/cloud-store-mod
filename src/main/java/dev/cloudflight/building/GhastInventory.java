package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** Server-window transfers, one click at a time. The source box remains a player inventory item. */
public final class GhastInventory {
    private final Minecraft mc=Minecraft.getInstance();
    private int box=-1, age, lastCount, wait, packFrom=-1, targetLoose, menuId=-1,openRetries,restoreAttempts;
    private Item wanted;
    private ItemStack source=ItemStack.EMPTY;
    private String phase="";
    private long beforeAck;
    private int packKeep, insideAtOpen;
    private long packStarted;
    private GhastPackBatch packBatch;
    private static final Map<Integer,Long> acknowledgements=new HashMap<>();
    public static void acknowledge(int window,int state) {
        acknowledgements.merge(window,1L,Long::sum);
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
            if(box(s) || ItemStack.isSameItemSameComponents(s,s.getItem().getDefaultInstance()))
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
    public boolean active() { return box>=0; }
    public String step(){return phase;}
    public String status(){return switch(phase) {
        case "prepareOpen" -> "核对源盒与背包空位";
        case "open" -> "等待潜影盒打开";
        case "restoreOpen" -> "确认源盒归位，准备重新开盒";
        case "take" -> "从盒内移出建材";
        case "takeWait" -> "等待取料数量确认";
        case "put" -> "将后续材料装入盒内";
        case "putWait" -> "等待装盒数量确认";
        case "packConfirm","takeConfirm" -> "关盒后核对背包与盒内数量";
        default -> "核对随身材料";
    };}
    public boolean unpack(Item item) {
        return unpack(item,256);
    }
    public boolean unpack(Item item,int amount) {
        if(active())return true;
        if(counts(false).getOrDefault(item,0L)>0)return false;
        for(int i=0;i<36;i++) {
            var s=mc.player.getInventory().getItem(i);var contents=s.get(DataComponents.CONTAINER);
            if(box(s) && contents!=null && contents.nonEmptyItemCopyStream().anyMatch(x->ItemStack.isSameItemSameComponents(x,item.getDefaultInstance()))) {
                if(emptySlots()<1)throw new IllegalStateException("未能给盒内建材腾出一个背包空位");
                if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty())
                    throw new IllegalStateException("开盒前背包窗口或光标有未完成操作");
                box=i;wanted=item;source=s.copy();age=0;wait=8;phase="prepareOpen";lastCount=0;openRetries=restoreAttempts=0;
                packFrom=-1;
                menuId=-1;
                long available=contents.nonEmptyItemCopyStream().filter(x->ItemStack.isSameItemSameComponents(x,item.getDefaultInstance())).mapToLong(ItemStack::getCount).sum();
                targetLoose=(int)Math.min(available,Math.min(amount,Math.max(item.getDefaultInstance().getMaxStackSize(),
                    (emptySlots()-2)*item.getDefaultInstance().getMaxStackSize())));
                GhastBuilder.record("box_open_planned",Map.of("inventorySlot",i,"item",item.toString(),"targetLoose",targetLoose));
                return true;
            }
        }
        return false;
    }
    public void tick() {
        if(!active())return;
        age++;
        if(wait>0){wait--;return;}
        if(phase.equals("packConfirm") || phase.equals("takeConfirm")) {
            var slots=new ArrayList<ItemStack>();for(int i=0;i<36;i++)slots.add(mc.player.getInventory().getItem(i));
            int confirmedBox=sourceBoxSlot(source,box,slots);
            var actual=confirmedBox<0?ItemStack.EMPTY:slots.get(confirmedBox);
            var contents=actual.get(DataComponents.CONTAINER);
            long actualInside=contents==null?0:contents.nonEmptyItemCopyStream()
                .filter(s->ItemStack.isSameItemSameComponents(s,wanted.getDefaultInstance())).mapToLong(ItemStack::getCount).sum();
            long loose=counts(false).getOrDefault(wanted,0L);
            boolean packing=phase.equals("packConfirm");
            long moved=packing?lastCount-loose:loose-lastCount;
            boolean emptyCursor=mc.player.containerMenu.getCarried().isEmpty();
            boolean balanced=packing ? packBatch.matchesTransfer(loose,actualInside-insideAtOpen,emptyCursor)
                : emptyCursor && transferBalanced(false,lastCount,loose,insideAtOpen,actualInside,targetLoose);
            if(balanced && mc.player.containerMenu==mc.player.inventoryMenu && sameSourceBox(source,actual)) {
                if(confirmedBox!=box){GhastBuilder.record("box_source_relocated",Map.of("from",box,"to",confirmedBox,"item",wanted.toString()));box=confirmedBox;}
                GhastBuilder.record(packing?"box_packed":"box_transfer_confirmed",Map.of(
                    "item",wanted.toString(),"moved",moved,"boxSlot",box,"sourceBefore",insideAtOpen,"sourceAfter",actualInside,"looseAfter",loose));
                if(packing)GhastBuilder.record("box_pack_batch_v1",Map.of("item",BuiltInRegistries.ITEM.getKey(wanted).toString(),"amount",moved,"count",packBatch.stacks(),"elapsedMs",Math.max(0,System.currentTimeMillis()-packStarted)));
                box=-1;wanted=null;packFrom=-1;source=ItemStack.EMPTY;return;
            }
            if(age>160) {
                GhastBuilder.record("box_reconciliation_failed",Map.of("phase",phase,"item",wanted.toString(),"boxSlot",box,
                    "looseBefore",lastCount,"looseAfter",loose,"sourceBefore",insideAtOpen,"sourceAfter",actualInside,"moved",moved));
                throw new IllegalStateException("关盒后源盒与背包数量尚未对账");
            }
            return;
        }
        if(mc.player.containerMenu instanceof ShulkerBoxMenu menu) {
            if(phase.equals("open") || phase.equals("prepareOpen") || phase.equals("restoreOpen")) {
                if(menu.getStateId()==0 || !matchesSource(menu)) {
                    if(age>160)throw new IllegalStateException("潜影盒窗口内容与源盒记录不符，保留窗口供核对");
                    wait=2;return;
                }
                menuId=menu.containerId;phase=packFrom<0?"take":"put";
                insideAtOpen=insideCount(menu);
                if(packFrom<0) {
                    // The printer may have exhausted a predicted stack before
                    // the server restores its real remainder. Opening the
                    // confirmed menu drains those earlier inventory updates.
                    lastCount=Math.toIntExact(counts(false).getOrDefault(wanted,0L));
                    GhastBuilder.record("box_take_baseline",Map.of("item",wanted.toString(),"looseBefore",lastCount,
                        "targetLoose",targetLoose,"window",menu.containerId,"state",menu.getStateId()));
                }else{lastCount=Math.toIntExact(counts(false).getOrDefault(wanted,0L));packBatch=new GhastPackBatch(lastCount,packKeep);}
                GhastBuilder.record("box_opened",Map.of("sourceSlot",box,"window",menu.containerId,"retry",openRetries));wait=3;return;
            }
            if(menu.containerId!=menuId)throw new IllegalStateException("潜影盒窗口被其他窗口替换");
            int before=Math.toIntExact(counts(false).getOrDefault(wanted,0L));
            long ack=acknowledgements.getOrDefault(menu.containerId,0L);
            // TSL's inventory shulker sends packing acknowledgements to player window 0,
            // while the visible box has its own window id. Both are authoritative updates.
            if(menu.containerId!=mc.player.inventoryMenu.containerId)ack+=acknowledgements.getOrDefault(mc.player.inventoryMenu.containerId,0L);
            if(phase.equals("putWait")) {
                int inside=insideCount(menu);
                var progress=packBatch.observe(before,inside-insideAtOpen,ack,menu.getCarried().isEmpty(),age);
                if(progress==GhastPackBatch.Progress.WAIT) {
                    if(age>160)throw new IllegalStateException("装盒后背包、盒内数量或光标尚未对齐");
                    return;
                }
                if(progress==GhastPackBatch.Progress.NEXT_STACK) {
                    for(int i=27;i<menu.slots.size();i++){
                        var slot=menu.getSlot(i);var stack=slot.getItem();
                        if(slot.container!=mc.player.getInventory()||!ItemStack.isSameItemSameComponents(stack,wanted.getDefaultInstance())
                                ||!packBatch.transferable(before,stack.getCount())||packDestination(menu,stack)<0)continue;
                        packFrom=slot.getContainerSlot();phase="put";age=0;wait=0;return;
                    }
                }
                GhastBuilder.record("box_pack_close",Map.of("window",menuId,"reason",progress.name(),"loose",before,"inside",inside));
                mc.player.closeContainer();MinecraftCompat.setScreen(mc,null);phase="packConfirm";age=0;wait=3;return;
            }
            if(packFrom>=0) {
                int from=-1,to=-1;
                for(int i=27;i<menu.slots.size();i++)if(menu.getSlot(i).container==mc.player.getInventory()
                        && menu.getSlot(i).getContainerSlot()==packFrom)from=i;
                if(from<0 || !ItemStack.isSameItemSameComponents(menu.getSlot(from).getItem(),wanted.getDefaultInstance()))throw new IllegalStateException("装盒来源栏位发生变化");
                var stack=menu.getSlot(from).getItem();to=packDestination(menu,stack);
                if(to<0)throw new IllegalStateException("目标潜影盒没有足够空间");
                packBatch.submitted(before,stack.getCount(),ack);
                mc.gameMode.handleContainerInput(menu.containerId,from,0,ContainerInput.PICKUP,mc.player);
                mc.gameMode.handleContainerInput(menu.containerId,to,0,ContainerInput.PICKUP,mc.player);
                if(!menu.getCarried().isEmpty())mc.gameMode.handleContainerInput(menu.containerId,from,0,ContainerInput.PICKUP,mc.player);
                phase="putWait";age=0;wait=2;return;
            }
            if((before>=targetLoose || before>0 && menu.slots.subList(0,27).stream().noneMatch(s->s.getItem().is(wanted))) && menu.getCarried().isEmpty()) {
                mc.player.closeContainer();MinecraftCompat.setScreen(mc,null);phase="takeConfirm";age=0;wait=3;return;
            }
            if(phase.equals("takeWait") && before<=beforeAck) {
                if(age>160)throw new IllegalStateException("开盒取料等待服务器槽位更新超时");
                return;
            }
            for(int i=0;i<27;i++)if(ItemStack.isSameItemSameComponents(menu.getSlot(i).getItem(),wanted.getDefaultInstance())) {
                beforeAck=before;
                mc.gameMode.handleContainerInput(menu.containerId,i,0,ContainerInput.QUICK_MOVE,mc.player);
                GhastBuilder.record("box_take_requested",Map.of("innerSlot",i,"count",menu.getSlot(i).getItem().getCount(),"item",wanted.toString()));
                phase="takeWait";wait=4;return;
            }
        }
        if(phase.equals("restoreOpen")) {
            var cursor=mc.player.containerMenu.getCarried();
            if(mc.player.containerMenu==mc.player.inventoryMenu && cursor.isEmpty()
                    && ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(box),source)) {
                phase="prepareOpen";wait=8;age=0;return;
            }
            if(mc.player.containerMenu==mc.player.inventoryMenu && ItemStack.isSameItemSameComponents(cursor,source)
                    && mc.player.getInventory().getItem(box).isEmpty() && restoreAttempts<3) {
                mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),0,ContainerInput.PICKUP,mc.player);
                restoreAttempts++;wait=8;age=0;return;
            }
            throw new IllegalStateException("开盒重试前未能确认源盒归位，停止操作");
        }
        if(phase.equals("prepareOpen")) {requestOpen();return;}
        if(age>160) {
            if(!phase.equals("open") || mc.player.containerMenu!=mc.player.inventoryMenu)
                throw new IllegalStateException("潜影盒取料状态未确认，保留源盒栏位 "+box);
            var cursor=mc.player.containerMenu.getCarried();
            boolean onCursor=ItemStack.isSameItemSameComponents(cursor,source) && mc.player.getInventory().getItem(box).isEmpty();
            boolean inSlot=cursor.isEmpty() && ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(box),source);
            if(!onCursor && !inSlot)throw new IllegalStateException("开盒超时且源盒位置不明，停止自动重试");
            if(onCursor){mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),0,ContainerInput.PICKUP,mc.player);restoreAttempts=1;}
            if(openRetries>=2)throw new IllegalStateException("潜影盒开窗已重试两次，源盒保留在原栏位 "+box);
            openRetries++;phase="restoreOpen";age=0;wait=8;
            GhastBuilder.record("box_open_retry",Map.of("boxSlot",box,"retry",openRetries,"restoredCursor",onCursor));
        }
    }
    private boolean matchesSource(ShulkerBoxMenu menu) {
        var expected=net.minecraft.core.NonNullList.withSize(27,ItemStack.EMPTY);
        var contents=source.get(DataComponents.CONTAINER);
        if(contents!=null)contents.copyInto(expected);
        for(int i=0;i<27;i++) {
            var actual=menu.getSlot(i).getItem();var before=expected.get(i);
            if(actual.getCount()!=before.getCount() || !ItemStack.isSameItemSameComponents(actual,before))return false;
        }
        return true;
    }
    private int insideCount(ShulkerBoxMenu menu) {
        int count=0;
        for(int i=0;i<27;i++){
            var stack=menu.getSlot(i).getItem();
            if(ItemStack.isSameItemSameComponents(stack,wanted.getDefaultInstance()))count+=stack.getCount();
        }
        return count;
    }
    private void requestOpen() {
        if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty()
                || !ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(box),source))
            throw new IllegalStateException("开盒前源盒或光标发生变化，停止操作");
        mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),1,ContainerInput.PICKUP,mc.player);
        phase="open";age=0;wait=4;
        GhastBuilder.record("box_open_requested",Map.of("inventorySlot",box,"item",wanted.toString(),"retry",openRetries));
    }
    private static int packDestination(ShulkerBoxMenu menu,ItemStack stack){
        for(int i=0;i<27;i++){
            var inner=menu.getSlot(i).getItem();
            if(ItemStack.isSameItemSameComponents(inner,stack)&&inner.getMaxStackSize()-inner.getCount()>=stack.getCount())return i;
        }
        for(int i=0;i<27;i++)if(menu.getSlot(i).getItem().isEmpty())return i;
        return -1;
    }
    public void cancel() {
        if(active() && mc.player!=null && mc.player.containerMenu==mc.player.inventoryMenu
                && mc.player.getInventory().getItem(box).isEmpty()) {
            var cursor=mc.player.containerMenu.getCarried();
            if(cursor.getCount()==source.getCount() && ItemStack.isSameItemSameComponents(cursor,source)) {
                mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId,inventorySlot(box),0,ContainerInput.PICKUP,mc.player);
                GhastBuilder.record("box_cursor_returned_on_pause",Map.of("boxSlot",box,"source",source.toString()));
            }
        }
        if(active() && mc.player!=null && mc.player.containerMenu instanceof ShulkerBoxMenu
                && mc.player.containerMenu.containerId==menuId){mc.player.closeContainer();MinecraftCompat.setScreen(mc,null);}
        box=-1;wanted=null;packFrom=-1;
    }
    public static int inventorySlot(int index) { return index<9?36+index:index; }
    public static boolean transferBalanced(boolean packing,long looseBefore,long looseAfter,long insideBefore,long insideAfter,long targetLoose) {
        long moved=packing?looseBefore-looseAfter:looseAfter-looseBefore;
        boolean progressed=moved>0 || !packing && moved==0 && looseAfter>=targetLoose;
        return progressed && (packing?insideAfter-insideBefore:insideBefore-insideAfter)==moved;
    }
    public boolean pack(Item item,int keep) {return pack(item,keep,Set.of(item));}
    public boolean pack(Item item,int keep,Set<Item> materials) {
        if(active())return true;
        if(box(new ItemStack(item)))return false;
        long held=counts(false).getOrDefault(item,0L);
        int from=-1;
        for(int i=0;i<36;i++) {
            var stack=mc.player.getInventory().getItem(i);
            if(ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()) && held-stack.getCount()>=keep){from=i;break;}
        }
        if(from<0)return false;
        for(int i=0;i<36;i++) {
            var stack=mc.player.getInventory().getItem(i);
            if(!storageBox(stack,materials))continue;
            var contents=stack.get(DataComponents.CONTAINER);
            if(contents!=null && contents.nonEmptyItemCopyStream().count()>=27) {
                var loose=mc.player.getInventory().getItem(from);
                if(contents.nonEmptyItemCopyStream().noneMatch(inner->ItemStack.isSameItemSameComponents(inner,loose)
                        && inner.getMaxStackSize()-inner.getCount()>=loose.getCount()))continue;
            }
            if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty())
                throw new IllegalStateException("装盒前需要先完成当前容器操作");
            box=i;packFrom=from;wanted=item;source=stack.copy();age=0;wait=8;phase="prepareOpen";lastCount=0;menuId=-1;openRetries=restoreAttempts=0;
            packKeep=keep;packBatch=null;packStarted=System.currentTimeMillis();
            GhastBuilder.record("box_pack_requested",Map.of("sourceSlot",from,"boxSlot",i,"item",item.toString()));
            return true;
        }
        return false;
    }
}
