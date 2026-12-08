package dev.cloudflight.building;

import java.util.*;

/** Each lane visits a verified contact, its short outer tail, then the rest of the lane exactly once. */
final class MapArtPath {
    final MapArtSource source;
    private final int[] first,last,entry,direction;
    record Cell(int rank,int x,int z,int y,int color) {int index(int length){return x*length+z;}}
    MapArtPath(MapArtSource source){
        this.source=source;int width=source.width;
        first=new int[width];last=new int[width];entry=new int[width];direction=new int[width];
        int previous=-1;
        for(int x=0;x<width;x++){
            int low=0,high=source.length-1;
            while(low<=high && source.color(x,low)==0)low++;
            while(high>=low && source.color(x,high)==0)high--;
            first[x]=low;last[x]=high;if(low>high)continue;
            boolean forward=previous<0 || direction[previous]<0;
            int contact=contact(previous,x,forward);
            if(contact<0 && previous>=0){
                int other=contact(previous,x,!forward);
                if(other>=0){forward=!forward;contact=other;}
            }
            direction[x]=forward?1:-1;entry[x]=contact<0?(forward?low:high):contact;previous=x;
        }
    }
    private int contact(int previous,int x,boolean forward){
        if(previous!=x-1 || previous<0)return -1;
        int edge=forward?first[x]:last[x],step=forward?1:-1;
        for(int i=0;i<32;i++){
            int z=edge+i*step;if(z<first[x]||z>last[x])break;
            if(source.color(x,z)!=0 && source.color(previous,z)!=0 && Math.abs(source.bottom(previous,z)-source.bottom(x,z))<=1)return z;
        }
        return -1;
    }
    int end(){return source.width*source.length;}
    Cell next(int rank){
        while(rank<end()){
            int x=rank/source.length,i=rank%source.length;
            if(i>last[x]-first[x]){rank=(x+1)*source.length;continue;}
            int step=direction[x],edge=step>0?first[x]:last[x],tail=Math.abs(entry[x]-edge);
            int z=i<=tail?entry[x]-i*step:edge+i*step;
            int color=source.color(x,z);
            if(color!=0)return new Cell(rank,x,z,source.bottom(x,z),color);
            rank++;
        }
        return null;
    }
    List<Cell> window(int from,int limit){
        var cells=new ArrayList<Cell>();
        for(Cell c=next(from);c!=null && cells.size()<limit;c=next(c.rank+1)){
            if(!cells.isEmpty() && c.x!=cells.getFirst().x)break;
            cells.add(c);
        }
        return cells;
    }
}
