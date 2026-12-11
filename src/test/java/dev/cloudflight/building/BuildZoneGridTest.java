package dev.cloudflight.building;

import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;

public final class BuildZoneGridTest {
    private static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
    public static void main(String[] args){
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var box=BuildZoneGrid.box(new BlockPos(-64,10,64),new BlockPos(-1,14,127));
        check(!new BuildZoneGrid(List.of(box),chunk->true).zoned(),"fully loaded single aligned zone should use the fast path");
        check(new BuildZoneGrid(List.of(box),chunk->chunk.x()!=-2).zoned(),"unloaded source chunk must be visited");
        var adjacent=BuildZoneGrid.box(new BlockPos(0,10,64),new BlockPos(0,14,64));
        check(new BuildZoneGrid(List.of(box,adjacent),chunk->true).zoned(),"the seam crosses zones even if the scene is loaded");
        var owners=new HashMap<ZoneId,Integer>();var cursor=new BlockPos.MutableBlockPos();
        for(int blockZ=-128;blockZ<128;blockZ++)for(int blockX=-128;blockX<128;blockX++){
            var pos=cursor.set(blockX,91,blockZ);var zone=ZoneId.of(pos);
            check(zone.contains(pos) && !new ZoneId(zone.zx()+1,zone.zz()).contains(pos) && !new ZoneId(zone.zx()-1,zone.zz()).contains(pos)
                && !new ZoneId(zone.zx(),zone.zz()+1).contains(pos) && !new ZoneId(zone.zx(),zone.zz()-1).contains(pos),"exclusive ownership: "+pos);
            owners.merge(zone,1,Integer::sum);
        }
        check(owners.size()==16 && owners.values().stream().allMatch(count->count==4096),"zone volume");
        var context=BuildZoneGrid.contextChunks(new ZoneId(-1,1));
        check(Set.copyOf(context).size()==36 && context.stream().allMatch(chunk->chunk.x()>=-5&&chunk.x()<=0&&chunk.z()>=3&&chunk.z()<=8),"chunk halo");
        var candidates=List.of(new ZoneId(-1,-1),new ZoneId(0,-1),new ZoneId(1,-1),new ZoneId(1,0),new ZoneId(0,0),new ZoneId(-1,0),
            new ZoneId(-1,1),new ZoneId(0,1),new ZoneId(1,1));
        check(BuildZoneGrid.orderForLayer(new ZoneId(-3,-3),candidates).equals(candidates),"snake from the near end");
        check(BuildZoneGrid.orderForLayer(new ZoneId(2,2),candidates).equals(candidates.reversed()),"snake from the opposite end");
        BuildZoneGrid.requireDisjoint(List.of(box),List.of(new BuildZoneGrid.NamedBounds("相邻半幅",adjacent)));
        try{
            BuildZoneGrid.requireDisjoint(List.of(box),List.of(new BuildZoneGrid.NamedBounds("原始整图",box)));
            throw new AssertionError("overlap passed");
        }catch(IllegalStateException expected){check(expected.getMessage().contains("重叠投影《原始整图》"),"missing overlap name");}
        System.out.println("BuildZoneGridTest PASS");
    }
}
