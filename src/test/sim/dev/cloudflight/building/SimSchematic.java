package dev.cloudflight.building;

import fi.dy.masa.litematica.schematic.container.LitematicaBitArray;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

final class SimSchematic {
    record Region(BlockPos first,BlockPos last){}
    record Layout(Map<BlockPos,BlockState> cells,List<Region> regions){}
    private static int axis(CompoundTag vector,String name){return vector.getInt(name).orElseThrow();}
    private static <T extends Comparable<T>> BlockState property(BlockState state,Property<T> key,String value){
        return state.setValue(key,key.getValue(value).orElseThrow(()->new IllegalArgumentException("unknown "+key+"="+value)));
    }
    static Layout load(Path path)throws IOException{
        var root=NbtIo.readCompressed(path,NbtAccounter.create(128L<<20));var regions=root.getCompound("Regions").orElseThrow();
        var source=new LinkedHashMap<BlockPos,BlockState>();var boxes=new ArrayList<Region>();long visited=0;
        for(var name:new TreeSet<>(regions.keySet())){
            var region=regions.getCompound(name).orElseThrow();var pos=region.getCompound("Position").orElseThrow();var size=region.getCompound("Size").orElseThrow();
            int dx=axis(size,"x"),dy=axis(size,"y"),dz=axis(size,"z");
            int width=Math.absExact(dx),height=Math.absExact(dy),depth=Math.absExact(dz);
            long volume=Math.multiplyExact(Math.multiplyExact((long)width,depth),height);visited=Math.addExact(visited,volume);
            if(volume==0 || visited>8_000_000)throw new IOException("empty region or schematic exceeds 8 million cells: "+name);
            var min=new BlockPos(Math.addExact(axis(pos,"x"),Math.min(0,dx+1)),Math.addExact(axis(pos,"y"),Math.min(0,dy+1)),Math.addExact(axis(pos,"z"),Math.min(0,dz+1)));
            Math.addExact(min.getX(),width-1);Math.addExact(min.getY(),height-1);Math.addExact(min.getZ(),depth-1);
            var palette=new ArrayList<BlockState>();for(var value:region.getList("BlockStatePalette").orElseThrow()){
                var tag=value.asCompound().orElseThrow();var id=Identifier.parse(tag.getString("Name").orElseThrow());
                if(!BuiltInRegistries.BLOCK.containsKey(id))throw new IOException("unknown block "+id);
                var block=BuiltInRegistries.BLOCK.getValue(id);var state=block.defaultBlockState();var props=tag.getCompoundOrEmpty("Properties");
                for(var key:props.keySet())state=property(state,Objects.requireNonNull(block.getStateDefinition().getProperty(key),key),props.getString(key).orElseThrow());
                palette.add(state);
            }
            int bits=Math.max(2,32-Integer.numberOfLeadingZeros(palette.size()-1));var words=region.getLongArray("BlockStates").orElseThrow();
            if(palette.isEmpty() || words.length!=Math.ceilDiv(volume*bits,64))throw new IOException("invalid packed region "+name);
            var indices=new LitematicaBitArray(bits,volume,words);
            BlockPos first=null,last=null;
            for(int index=0;index<volume;index++){
                var state=palette.get(indices.getAt(index));if(state.isAir())continue;
                var cell=min.offset(index%width,index/width/depth,index/width%depth);var old=source.putIfAbsent(cell,state);
                first=first==null?cell:BlockPos.min(first,cell);last=last==null?cell:BlockPos.max(last,cell);
                if(old!=null && state!=old)throw new IOException("conflicting regions at "+cell);
                if(source.size()>500_000)throw new IOException("simulation limit: 500,000 non-air targets");
            }
            if(first!=null)boxes.add(new Region(first,last));
        }
        if(source.isEmpty())throw new IOException("no non-air targets in "+path);
        return new Layout(source,boxes);
    }
}
