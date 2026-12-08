package dev.cloudflight.building;

import com.google.gson.*;
import fi.dy.masa.litematica.util.PositionUtils;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/** Route, projection and receipts use one local coordinate system for the lifetime of a project. */
final class MapArtWork {
    private static String cachedKey="";
    private static CompletableFuture<MapArtPath> cached;
    private final BuildProjectData.Project project;
    private CompletableFuture<MapArtPath> loading;
    private MapArtPath path;
    MapArtProgress progress;
    private BlockPos origin,dx,dz;
    private BlockState[] states;
    private final BitSet predicted=new BitSet();
    MapArtWork(BuildProjectData.Project project){
        this.project=project;
    }
    private void load(){
        var file=Path.of(project.placement().get("schematic").getAsString());
        String key=project.sourceSha256()+"|"+file;
        synchronized(MapArtWork.class){
            if(!key.equals(cachedKey)||cached==null||cached.isCompletedExceptionally()){
                cachedKey=key;cached=CompletableFuture.supplyAsync(()->{
                    try{return new MapArtPath(MapArtSource.read(file,project.sourceSha256()));}catch(Exception e){throw new CompletionException(e);}
                });
            }
            loading=cached;
        }
    }
    private static BlockPos pos(JsonArray a){if(a.size()!=3)throw new IllegalArgumentException("工程原点无效");return new BlockPos(a.get(0).getAsInt(),a.get(1).getAsInt(),a.get(2).getAsInt());}
    private static BlockPos transform(BlockPos p,Mirror mirror,Rotation rotation){return PositionUtils.getTransformedBlockPos(p,mirror,rotation);}
    boolean prepare(Level level){
        if(path!=null)return true;if(loading==null)load();if(!loading.isDone())return false;
        try{
            bind(loading.join(),level.getMinY(),level.getHeight(),p->level.getWorldBorder().isWithinBounds(p),BuildProjects.projectRoot(project).resolve("map-progress.sqlite"));
            int cursor=progress.cursor;
            for(var c=path.next(Math.max(0,cursor-128));c!=null && c.rank()<=cursor+128;c=path.next(c.rank()+1)){
                var p=position(c.x(),c.y(),c.z());if(level.hasChunkAt(p)){echo(p,level.getBlockState(p));echo(p.above(),level.getBlockState(p.above()));}
            }
            return true;
        }catch(Exception e){var cause=e instanceof CompletionException&&e.getCause()!=null?e.getCause():e;throw new IllegalStateException("地图画读取失败 · "+cause.getMessage(),cause);}
    }
    void bind(MapArtPath geometry,int minY,int height,java.util.function.Predicate<BlockPos> inside,Path progressFile)throws Exception{
        var m=geometry.source;var json=project.placement();
        var base=pos(json.getAsJsonArray("origin"));var rotation=Rotation.valueOf(json.get("rotation").getAsString());var mirror=Mirror.valueOf(json.get("mirror").getAsString());
        var sub=new BlockPos(m.regionX,m.regionY,m.regionZ);var sr=Rotation.NONE;var sm=Mirror.NONE;
        if(json.has("placements")){
            var row=json.getAsJsonArray("placements").asList().stream().map(JsonElement::getAsJsonObject).filter(e->e.get("name").getAsString().equals(m.region)).findFirst().orElseThrow(()->new IllegalArgumentException("绑定子区域与地图画源文件不一致")).getAsJsonObject("placement");
            if(!row.get("enabled").getAsBoolean())throw new IllegalArgumentException("地图画子区域未启用");
            sub=pos(row.getAsJsonArray("pos"));sr=Rotation.valueOf(row.get("rotation").getAsString());sm=Mirror.valueOf(row.get("mirror").getAsString());
        }
        dx=transform(transform(new BlockPos(1,0,0),mirror,rotation),sm,sr);
        dz=transform(transform(new BlockPos(0,0,1),mirror,rotation),sm,sr);
        var offset=new BlockPos(m.offsetX-m.regionX,m.offsetY-m.regionY,m.offsetZ-m.regionZ);
        origin=base.offset(transform(sub,mirror,rotation)).offset(transform(transform(offset,mirror,rotation),sm,sr));
        int low=origin.getY()+m.minY(),high=origin.getY()+m.maxY(),maxExclusive=minY+height;
        if(low<minY||high>=maxExclusive)throw new IllegalArgumentException("地图画需要 Y"+low+" 至 "+high+"（"+(high-low+1)+" 格），当前维度允许 Y"+minY+" 至 "+(maxExclusive-1)+"，下界超出 "+Math.max(0,minY-low)+" 格，上界超出 "+Math.max(0,high-maxExclusive+1)+" 格");
        for(int x:new int[]{0,m.width-1})for(int z:new int[]{0,m.length-1})if(!inside.test(position(x,0,z)))throw new IllegalArgumentException("地图画超出当前世界边界");
        var stateMirror=sm;
        if(sm!=Mirror.NONE && (rotation==Rotation.CLOCKWISE_90 || rotation==Rotation.COUNTERCLOCKWISE_90))stateMirror=sm==Mirror.FRONT_BACK?Mirror.LEFT_RIGHT:Mirror.FRONT_BACK;
        states=new BlockState[m.palette.size()];
        for(int i=0;i<states.length;i++){
            var entry=m.palette.get(i);var id=Identifier.parse(entry.name());
            var block=BuiltInRegistries.BLOCK.getOptional(id).orElseThrow(()->new IllegalArgumentException("客户端缺少地图画方块 "+id));
            var state=block.defaultBlockState();
            for(var prop:entry.properties().entrySet())state=property(state,prop.getKey(),prop.getValue());
            states[i]=state.mirror(mirror).mirror(stateMirror).rotate(rotation.getRotated(sr));
        }
        progress=new MapArtProgress(progressFile,project.scope()+"|"+project.dimension()+"|"+project.sourceSha256()+"|"+project.fingerprint(),geometry.end());
        path=geometry;
    }
    private static BlockState property(BlockState state,String name,String value){
        var prop=state.getBlock().getStateDefinition().getProperty(name);
        if(prop==null)throw new IllegalArgumentException("未知地图画方块属性 "+name);
        return withValue(state,prop,value);
    }
    private static <T extends Comparable<T>> BlockState withValue(BlockState state,Property<T> prop,String value){
        return state.setValue(prop,prop.getValue(value).orElseThrow(()->new IllegalArgumentException("未知属性值 "+prop.getName()+"="+value)));
    }
    private BlockPos position(int x,int y,int z){return origin.offset(dx.getX()*x+dz.getX()*z,y,dx.getZ()*x+dz.getZ()*z);}
    int bit(BlockPos p){
        var d=p.subtract(origin);int x=d.getX()*dx.getX()+d.getZ()*dx.getZ(),z=d.getX()*dz.getX()+d.getZ()*dz.getZ();
        var m=path.source;if(x<0||x>=m.width||z<0||z>=m.length||m.color(x,z)==0)return -1;
        int half=d.getY()-m.bottom(x,z);return half<0||half>1?-1:2*(x*m.length+z)+half;
    }
    long total(){return path==null?0:2L*path.source.pairs();}
    long remaining(){return total()-progress.confirmed();}
    String location(){var c=path.next(progress.cursor);return c==null?"条带完成":"条带 X"+c.x()+" · Z"+c.z();}
    boolean finished(){return path.next(progress.cursor)==null;}
    void attempted(BlockPos p){int bit=bit(p);if(bit>=0)predicted.set(bit);}
    void echo(BlockPos p,BlockState actual){
        if(path==null)return;int bit=bit(p);if(bit<0)return;
        int col=bit/2,x=col/path.source.length,z=col%path.source.length;
        var wanted=(bit&1)==0?states[path.source.color(x,z)]:Blocks.GLASS.defaultBlockState();
        boolean match=wanted.equals(actual),rollback=progress.known(bit)&&!match;
        progress.observe(bit,match);predicted.clear(bit);
        if(rollback)progress.cursor=Math.min(progress.cursor,x*path.source.length);
    }
    void chunk(Level level,int cx,int cz){
        for(int x=cx*16;x<cx*16+16;x++)for(int z=cz*16;z<cz*16+16;z++){
            int wx=x-origin.getX(),wz=z-origin.getZ(),lx=wx*dx.getX()+wz*dx.getZ(),lz=wx*dz.getX()+wz*dz.getZ();
            var m=path.source;if(lx<0||lx>=m.width||lz<0||lz>=m.length||m.color(lx,lz)==0)continue;
            var p=position(lx,m.bottom(lx,lz),lz);echo(p,level.getBlockState(p));echo(p.above(),level.getBlockState(p.above()));
        }
    }
    void retain(BlockPos p){int bit=bit(p);if(bit>=0)progress.retain(bit);}
    static net.minecraft.world.phys.Vec3 center(Collection<BlockPos> positions){
        long x=0,z=0;int high=Integer.MIN_VALUE;
        for(var p:positions){x+=p.getX();z+=p.getZ();high=Math.max(high,p.getY());}
        return new net.minecraft.world.phys.Vec3(.5+(double)x/positions.size(),high+1.25,.5+(double)z/positions.size());
    }
    private boolean pending(int bit){return !progress.known(bit)&&!progress.skipped(bit);}
    /** Advance only past pairs for which both independent outcomes have been recorded. */
    void advance(){
        for(int i=0;i<4096;i++){
            var c=path.next(progress.cursor);if(c==null){progress.cursor=path.end();return;}
            int bit=c.index(path.source.length)*2;progress.cursor=c.rank();
            if(pending(bit)||pending(bit+1))return;
            progress.cursor++;
        }
    }
    Map<BlockPos,BlockState> window(Level level,int limit,boolean segment,double reach,double eyes,boolean inspect){
        var result=new LinkedHashMap<BlockPos,BlockState>();int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;BlockPos start=null,previous=null;
        for(var c:path.window(progress.cursor,limit)){
            var p=position(c.x(),c.y(),c.z());int bit=c.index(path.source.length)*2;
            if(segment && !result.isEmpty()){
                double dy=Math.max(hi,c.y()+1)+1.3+eyes-(Math.min(lo,c.y())+.5);
                double span=Math.hypot(p.getX()-start.getX(),p.getZ()-start.getZ())*.5+.75;
                if(p.distManhattan(previous)>2 || dy*dy+span*span>=reach*reach || !level.hasChunkAt(p))break;
            }
            boolean added=false;
            for(int half=0;half<=1;half++){
                var at=half==0?p:p.above();var wanted=half==0?states[c.color()]:Blocks.GLASS.defaultBlockState();
                if(inspect && level.hasChunkAt(at) && !predicted.get(bit+half) && !progress.skipped(bit+half))progress.observe(bit+half,level.getBlockState(at).equals(wanted));
                if(pending(bit+half)){result.put(at,wanted);added=true;}
            }
            if(added){if(start==null)start=p;previous=p;lo=Math.min(lo,c.y());hi=Math.max(hi,c.y()+1);}
        }
        return result;
    }
}
