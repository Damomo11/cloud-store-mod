package dev.cloudflight.building;

import java.nio.file.Path;
import java.util.*;

public class EllieSourceTest {
    public static void main(String[] args)throws Exception{
        var map=MapArtSource.read(Path.of(args[0]),"ba4e64fe753e68f82dc9bb2348ac87b4d5afbcf0e293d5cafd95f192165a70fb");
        if(map.pairs()!=9439235 || map.minY()!=0 || map.maxY()!=480 || map.bottom(3260,797)!=157 || map.bottom(3261,797)!=257)throw new AssertionError("whole source");
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        var row=java.nio.ByteBuffer.allocate(map.width*3).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int z=0;z<map.length;z++){row.clear();for(int x=0;x<map.width;x++){row.putShort((short)map.bottom(x,z));row.put((byte)map.color(x,z));}digest.update(row.array());}
        if(!HexFormat.of().formatHex(digest.digest()).equals("714a3c60d1a846da4682e33a837da0064b1aa0eb3193f4842e8b65fadf2786a1"))throw new AssertionError("all positions must match the independently decoded heightfield");
        var path=new MapArtPath(map);var seen=new BitSet(path.end());int visits=0;long distance=0;var prev=path.next(0);
        for(var c=prev;c!=null;c=path.next(c.rank()+1)){
            int col=c.index(map.length);if(seen.get(col)||c.color()==0)throw new AssertionError("duplicate/empty lane cell");
            distance+=Math.abs(c.x()-prev.x())+Math.abs(c.z()-prev.z())+Math.abs(c.y()-prev.y());seen.set(col);visits++;prev=c;
        }
        if(visits!=9439235)throw new AssertionError("incomplete traversal");
        System.out.println("Unique visited columns "+visits+", horizontal plus vertical distance "+distance);
        var materials=new HashSet<String>();int[] steps=new int[3];
        for(int z=1024;z<1280;z++){
            materials.add(map.palette.get(map.color(2048,z)).name());
            if(z>1024)steps[map.bottom(2048,z)-map.bottom(2048,z-1)+1]++;
        }
        if(materials.size()!=8 || !Arrays.equals(steps,new int[]{27,150,78}))throw new AssertionError("256-column slope");
        materials.clear();int pairs=0;
        for(int x=2048;x<=2051;x++)for(int z=1024;z<1152;z++){materials.add(map.palette.get(map.color(x,z)).name());pairs++;}
        if(pairs!=512||materials.size()!=10)throw new AssertionError("four-lane palette");
        for(int x=3260;x<=3261;x++)for(int z=781;z<=812;z++)if(map.color(x,z)==0)throw new AssertionError("cliff window lost its tail");
        System.out.println("Verified "+map.pairs()+" color/glass pairs, heights 0–480, 100-block cliff and 256-column sample");
    }
}
