package dev.cloudflight.building;

import com.google.gson.JsonObject;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** A single, per-project mapping from original block items to their effective building states. */
public final class BuildMaterialRules {
    public static final String OMIT="minecraft:air";
    private final Map<Item,Block> targets=new IdentityHashMap<>();
    private final Map<BlockState,BlockState> states=new IdentityHashMap<>();
    private final JsonObject rules;

    BuildMaterialRules(JsonObject rules){
        this.rules=rules.deepCopy();
        if(rules.size()>1024)throw new IllegalArgumentException("材料调整项过多");
        for(var e:rules.entrySet()){
            var source=blockItem(e.getKey());
            String id=e.getValue().getAsString();
            if(source==null)throw new IllegalArgumentException("找不到原方块物品 "+e.getKey());
            if(OMIT.equals(id)){targets.put(source,Blocks.AIR);continue;}
            var target=blockItem(id);
            if(!compatible(source,target)||rules.has(id))throw new IllegalArgumentException("材料调整不兼容，请还原后重选 · "+e.getKey()+" → "+id);
            targets.put(source,target.getBlock());
        }
    }
    JsonObject snapshot(){return rules.deepCopy();}
    boolean empty(){return targets.isEmpty();}
    public static BlockItem blockItem(String id){
        var key=Identifier.tryParse(id);
        if(key==null || !key.toString().equals(id) || !BuiltInRegistries.ITEM.containsKey(key))return null;
        return BuiltInRegistries.ITEM.getValue(key) instanceof BlockItem block?block:null;
    }
    public static boolean compatible(BlockItem from,BlockItem to){
        if(from==null||to==null||from==to||to instanceof GameMasterBlockItem)return false;
        var a=from.getBlock();var b=to.getBlock();
        // A wall variant and a standing variant share an item but require different placement faces.
        if(from instanceof StandingAndWallBlockItem || to instanceof StandingAndWallBlockItem)return false;
        if((a instanceof EntityBlock || b instanceof EntityBlock) && a.getClass()!=b.getClass())return false;
        return a.defaultBlockState().getProperties().equals(b.defaultBlockState().getProperties());
    }
    public static JsonObject change(JsonObject before,String source,String target){
        var result=before.deepCopy();
        if(target==null)result.remove(source);
        else{
            if(source.equals(target)||before.has(target))throw new IllegalArgumentException("请选择其他未被调整的材料");
            // The table groups by effective item. Change every contributing source in one pass.
            for(var e:before.entrySet())if(e.getValue().getAsString().equals(source))result.addProperty(e.getKey(),target);
            result.addProperty(source,target);
        }
        new BuildMaterialRules(result);
        return result;
    }
    BlockState apply(BlockState state){
        if(empty() || state==null || state.isAir())return state;
        var target=targets.get(state.getBlock().asItem());
        if(target==null)return state;
        if(target==Blocks.AIR)return Blocks.AIR.defaultBlockState();
        return states.computeIfAbsent(state,target::withPropertiesOf);
    }
}
