package dev.cloudflight.building;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** A single height-map region. Only the XZ footprint is resident, including while unpacking billions of cells. */
public final class MapArtSource {
    public record State(String name, Map<String,String> properties) {}
    private record Dimensions(int x,int y,int z) {}
    public final int width,height,length,offsetX,offsetY,offsetZ;
    public final List<State> palette;
    public final String region,sha256;
    public final int regionX,regionY,regionZ;
    private final int[] columns;
    private int pairs,minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
    private MapArtSource(Header h,String sha)throws IOException {
        if(h.size==null || h.position==null || h.palette.isEmpty() || !h.palette.getFirst().name.equals("minecraft:air"))
            throw new IOException("地图画缺少区域尺寸、位置或以空气开头的调色板");
        width=Math.toIntExact(Math.abs((long)h.size.x));height=Math.toIntExact(Math.abs((long)h.size.y));length=Math.toIntExact(Math.abs((long)h.size.z));
        long area=(long)width*length;
        if(area<1 || area>32_000_000 || height<2 || height>4096 || h.palette.size()>4096)throw new IOException("地图画尺寸或调色板超出可用范围");
        regionX=h.position.x;regionY=h.position.y;regionZ=h.position.z;
        offsetX=offset(h.position.x,h.size.x);offsetY=offset(h.position.y,h.size.y);offsetZ=offset(h.position.z,h.size.z);
        palette=List.copyOf(h.palette);region=h.region;sha256=sha;columns=new int[(int)area];
    }
    private static int offset(int pos,int size){return Math.addExact(pos,Math.min(0,size+1));}
    public int pairs(){return pairs;}
    public int minY(){return minY;}
    public int maxY(){return maxY;}
    public int color(int x,int z){return columns[x*length+z]&4095;}
    public int bottom(int x,int z){return (columns[x*length+z]>>>12)-1;}
    public static MapArtSource read(Path file,String expectedSha)throws Exception {
        var header=new Header();
        String sha=parse(file,header,null);
        if(!sha.equals(expectedSha))throw new IOException("地图画源文件 SHA-256 不匹配");
        var map=new MapArtSource(header,sha);
        if(!sha.equals(parse(file,new Header(),map)))throw new IOException("读取期间地图画源文件发生变化");
        for(int value:map.columns)if(value>0)throw new IOException("地图画有色块缺少正上方的透明玻璃");
        for(int i=0;i<map.columns.length;i++){
            int value=map.columns[i]&Integer.MAX_VALUE;map.columns[i]=value;
            if(value!=0 && i%map.length!=0 && map.columns[i-1]!=0 && Math.abs((value>>>12)-(map.columns[i-1]>>>12))>1)
                throw new IOException("地图画沿局部 Z 相邻色块高度差超过一格");
        }
        if(map.pairs==0)throw new IOException("地图画没有色块与透明玻璃对");
        return map;
    }
    private void unpack(DataInputStream in,int words)throws IOException {
        int bits=Math.max(2,32-Integer.numberOfLeadingZeros(palette.size()-1));
        long volume=(long)width*length*height,expected=(volume*bits+63)/64;
        if(words!=expected)throw new IOException("地图画位数组长度与真实区域尺寸不符");
        int glass=-1;
        for(int i=1;i<palette.size();i++)if(palette.get(i).name.equals("minecraft:glass") && palette.get(i).properties.isEmpty())glass=i;
        if(glass<0)throw new IOException("地图画调色板缺少透明玻璃");
        byte[] bytes=new byte[bits*8*4096];long[] group=new long[bits+1];
        long first=0;
        while(words>0){
            int n=Math.min(words,bytes.length/8);in.readFully(bytes,0,n*8);
            var data=java.nio.ByteBuffer.wrap(bytes,0,n*8).asLongBuffer();
            while(data.hasRemaining()){
                int used=Math.min(bits,data.remaining());long live=0;
                for(int w=0;w<used;w++){group[w]=data.get();live|=group[w];}
                if(used<bits)Arrays.fill(group,used,bits,0L);
                if(live!=0)for(int i=0;i<64 && first+i<volume;i++){
                    int bit=i*bits,w=bit/64,s=bit%64;
                    long combined=group[w]>>>s;
                    if(s+bits>64)combined|=group[w+1]<<(64-s);
                    int id=(int)(combined&((1L<<bits)-1));
                    if(id==0)continue;
                    if(id>=palette.size())throw new IOException("地图画含无效调色板编号");
                    long index=first+i;int x=(int)(index%width),z=(int)(index/width%length),y=(int)(index/((long)width*length));
                    int col=x*length+z,previous=columns[col];
                    if(id==glass && previous>0 && (previous>>>12)==y){
                        columns[col]=previous|Integer.MIN_VALUE;pairs++;minY=Math.min(minY,y-1);maxY=Math.max(maxY,y);
                    }else if(id!=glass && previous==0){columns[col]=((y+1)<<12)|id;}
                    else throw new IOException("地图画每列需要一块色块及其正上方的透明玻璃，异常坐标 "+x+", "+y+", "+z);
                }
                first+=64;
            }
            words-=n;
        }
    }
    private static final class Header {
        String region;Dimensions size,position;List<State> palette=new ArrayList<>();boolean states;
    }
    @FunctionalInterface private interface Field {void read(String name,int type)throws IOException;}
    private static void fields(DataInputStream in,Field field)throws IOException{
        for(int count=0;;count++){int type=in.readUnsignedByte();if(type==0)return;if(count>=65536)throw new IOException("NBT 字段过多");field.read(in.readUTF(),type);}
    }
    private static int count(DataInputStream in)throws IOException{
        int n=in.readInt();if(n<0)throw new IOException("NBT 数量无效");return n;
    }
    private static Dimensions dimensions(DataInputStream in)throws IOException{
        var a=new HashMap<String,Integer>();fields(in,(key,type)->{if(type==3)a.put(key,in.readInt());else skip(in,type,0);});
        if(!a.keySet().containsAll(List.of("x","y","z")))throw new IOException("地图画三轴坐标不完整");
        return new Dimensions(a.get("x"),a.get("y"),a.get("z"));
    }
    private static State state(DataInputStream in)throws IOException{
        String[] name={null};var props=new LinkedHashMap<String,String>();
        fields(in,(k,t)->{if(k.equals("Name")&&t==8)name[0]=in.readUTF();
            else if(k.equals("Properties")&&t==10)fields(in,(p,s)->{if(s!=8)throw new IOException("方块属性无效");props.put(p,in.readUTF());});
            else skip(in,t,0);});
        if(name[0]==null)throw new IOException("调色板缺少方块名称");
        return new State(name[0],Map.copyOf(props));
    }
    private static String parse(Path path,Header h,MapArtSource map)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        try(var raw=new DigestInputStream(Files.newInputStream(path),digest);
            var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw,131072),131072))){
            if(in.readUnsignedByte()!=10)throw new IOException("地图画源文件不是 Litematic");in.readUTF();
            fields(in,(name,type)->{
                if(!name.equals("Regions")||type!=10){skip(in,type,0);return;}
                fields(in,(region,t)->{
                    if(t!=10 || h.region!=null)throw new IOException("立体地图画需要单个高度场区域");h.region=region;
                    fields(in,(k,v)->{
                        if(k.equals("BlockStates")&&v==12){
                            if(h.states)throw new IOException("重复的方块数据");h.states=true;int n=count(in);
                            if(map==null)in.skipNBytes((long)n*8);else map.unpack(in,n);
                        }else if(k.equals("BlockStatePalette")&&v==9){
                            int elem=in.readUnsignedByte(),n=count(in);if(elem!=10||n>4096)throw new IOException("调色板无效");
                            for(int i=0;i<n;i++)h.palette.add(state(in));
                        }else if(k.equals("Size")&&v==10)h.size=dimensions(in);
                        else if(k.equals("Position")&&v==10)h.position=dimensions(in);
                        else if((k.equals("TileEntities")||k.equals("Entities"))&&v==9){in.readUnsignedByte();if(count(in)!=0)throw new IOException("地图画含施工器不能还原的实体数据");}
                        else skip(in,v,0);
                    });
                });
            });
            if(!h.states || in.read()!=-1)throw new IOException("地图画数据不完整或有多余内容");
            raw.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static void skip(DataInputStream in,int t,int depth)throws IOException{
        if(depth>64)throw new IOException("NBT 嵌套过深");
        switch(t){
            case 1->in.skipNBytes(1);case 2->in.skipNBytes(2);case 3,5->in.skipNBytes(4);case 4,6->in.skipNBytes(8);
            case 7,11,12->in.skipNBytes((long)count(in)*(t==7?1:t==11?4:8));case 8->in.readUTF();
            case 9->{int child=in.readUnsignedByte(),n=count(in);if(n>1_000_000)throw new IOException("NBT 列表过长");for(int i=0;i<n;i++)skip(in,child,depth+1);}
            case 10->fields(in,(k,v)->skip(in,v,depth+1));default->throw new IOException("NBT 类型无效");
        }
    }
}
