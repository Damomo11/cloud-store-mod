package dev.cloudflight.building;

import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.io.*;
import java.nio.file.Path;
import java.util.Map;
import net.minecraft.core.BlockPos;
import dev.cloudflight.building.GhastDeferredWork.Entry;

/** A full first revision, then only changed positions. Null entries delete a position. */
final class DeferredLedger implements AutoCloseable {
    private final JournalBlocks store;

    DeferredLedger(Path dir)throws IOException {store=new JournalBlocks(dir,JournalBlocks.DEFERRED,true);}
    @Override public void close()throws IOException {store.close();}

    void append(long revision,Map<BlockPos,Entry> changes)throws IOException {
        if(store.size()+1!=revision)throw new IOException("施工遗留版本不连续");
        store.append(revision,changes.size(),out->{
            for(var change:changes.entrySet()){
                out.writeLong(pack(change.getKey()));
                var row=change.getValue();
                out.writeBoolean(row!=null);
                if(row!=null){out.writeUTF(row.wanted());out.writeUTF(row.reason());out.writeUTF(row.state());}
            }
        });
    }

    private static long pack(BlockPos pos)throws IOException{
        long id=pos.asLong();
        if(!BlockPos.of(id).equals(pos))throw new IOException("施工遗留坐标越界");
        return id;
    }

    @FunctionalInterface private interface Change {void visit(long rev,long key,Entry row)throws Exception;}
    private static void read(JournalBlocks input,long from,long through,Change change)throws Exception{
        if(through>input.size())throw new IOException("施工遗留索引版本不完整");
        for(long n=from;n<=through;n++){
            var block=input.block(n-1);
            if(block.key()!=n)throw new IOException("施工遗留索引顺序有误");
            input.read(block,in->{
                for(int i=0;i<block.count();i++){
                    long key=in.readLong();
                    var row=in.readBoolean()?new Entry(BlockPos.of(key),in.readUTF(),in.readUTF(),in.readUTF()):null;
                    change.visit(block.key(),key,row);
                }
            });
        }
    }

    private static void legacy(LegacyJournal db,long from,long through,Change change)throws Exception{
        long[] last={0};
        db.scan("deferred",-1,(index,row)->{
            long rev=(Long)row[3];
            if(rev<last[0]||rev>last[0]+1)throw new IOException("旧施工遗留版本不连续");
            if(rev>through)return false;
            last[0]=rev;
            if(rev>=from){
                var pos=new BlockPos(Math.toIntExact((Long)row[0]),Math.toIntExact((Long)row[1]),Math.toIntExact((Long)row[2]));
                change.visit(rev,pack(pos),row[6]==null?null:new Entry(pos,(String)row[4],(String)row[5],(String)row[6]));
            }
            return true;
        });
        if(last[0]!=through)throw new IOException("旧施工遗留版本不完整");
    }

    static void visit(Path dir,JsonObject header,GhastBuildJournal.LedgerVisitor visitor)throws Exception {
        long through=header.get("ledgerRevision").getAsLong();
        if(through<1)throw new IOException("施工遗留版本无效");
        int[] count={0};
        // Only index positions modified after the base, never build a second copy of the whole ledger.
        var latest=new Long2LongOpenHashMap();
        Change index=(rev,key,row)->latest.put(key,rev);
        Change resolved=(rev,key,row)->{
            if(row!=null&&latest.getOrDefault(key,1L)==rev){visitor.accept(row);count[0]++;}
        };
        if(header.has("ledgerFormat")){
            if(header.get("ledgerFormat").getAsInt()!=1)throw new IOException("未知施工遗留格式");
            try(var input=new JournalBlocks(dir,JournalBlocks.DEFERRED,false)){
                if(through>1)read(input,2,through,index);
                read(input,1,through,resolved);
            }
        }else{
            try(var db=new LegacyJournal(dir.resolve("index.sqlite"))){
                if(through>1)legacy(db,2,through,index);
                legacy(db,1,through,resolved);
            }
        }
        if(count[0]!=header.get("count").getAsInt())throw new IOException("施工遗留索引数量不一致");
    }
}
