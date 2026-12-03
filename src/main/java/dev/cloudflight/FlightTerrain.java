package dev.cloudflight;

import java.util.OptionalDouble;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Conservative column tops from complete received block data; absent chunks stay unknown. */
public final class FlightTerrain {
    private FlightTerrain() {}
    public static OptionalDouble surfaceY(ClientLevel level,int x,int z){
        var chunk=level.getChunkSource().getChunk(x>>4,z>>4,ChunkStatus.FULL,false);
        if(chunk==null||chunk instanceof EmptyLevelChunk)return OptionalDouble.empty();
        var sections=chunk.getSections();
        for(int section=sections.length-1;section>=0;section--){
            var blocks=sections[section];if(blocks.hasOnlyAir())continue;
            for(int y=15;y>=0;y--)if(!blocks.getBlockState(x&15,y,z&15).isAir())
                return OptionalDouble.of(chunk.getMinY()+section*16+y+1);
        }
        return OptionalDouble.of(chunk.getMinY());
    }
}
