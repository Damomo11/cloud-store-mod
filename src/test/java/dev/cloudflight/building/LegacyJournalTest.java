package dev.cloudflight.building;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Real pre-upgrade fixtures. The test harness already requires Python 3. */
public final class LegacyJournalTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void fixture(Path dir)throws Exception {
        String script="""
            import json, pathlib, sqlite3, shutil, sys
            d = pathlib.Path(sys.argv[1])
            tmp = d / 'source.sqlite'
            c = sqlite3.connect(tmp)
            c.execute('pragma page_size=1024')
            c.execute('pragma journal_mode=wal')
            c.execute('pragma wal_autocheckpoint=0')
            c.execute('create table events(sequence integer primary key, at text, type text, data text)')
            c.execute('create table inventory(slot integer primary key, data text)')
            c.execute('create table checkpoint(id integer primary key, data text)')
            c.execute('create table deferred(x integer,y integer,z integer,revision integer,wanted text,reason text,state text,primary key(x,y,z,revision))')
            for i,line in enumerate((d/'events.jsonl').read_text().splitlines(),1):
                row=json.loads(line)
                c.execute('insert into events values(?,?,?,?)',(i,row['at'],row['type'],line))
            c.execute('insert into checkpoint values(1,?)',(json.dumps({'supply': '原订单'*8000},ensure_ascii=False),))
            c.execute('insert into inventory values(0,?)',(json.dumps(dict(slot=0,count=26)),))
            c.executemany('insert into deferred values(?,?,?,?,?,?,?)',[
                (-10,60,1,1,'stone','A','waiting'),(9,60,8,1,'stone','B','waiting'),
                (-10,60,1,2,None,None,None),(9,60,8,2,'stone','C','retrying')])
            c.commit()
            shutil.copyfile(tmp,d/'index.sqlite')
            shutil.copyfile(str(tmp)+'-wal',d/'index.sqlite-wal')
            c.close()
            c = sqlite3.connect(d/'map-progress.sqlite')
            c.execute('create table map_state(id integer primary key,identity text,cursor integer)')
            c.execute('create table map_pages(page integer primary key,confirmed blob,retained blob)')
            c.execute('insert into map_state values(1,?,12)',('map',))
            c.executemany('insert into map_pages values(?,?,?)',[(0,bytes([17]),b''),(1,b'',bytes([2]))])
            c.commit()
            c.close()
            """;
        check(new ProcessBuilder("python3","-c",script,dir.toString()).inheritIO().start().waitFor()==0,"legacy fixture");
    }
    public static void checkRecovery(Path dir)throws Exception{
        var proof=GhastBuildJournal.evidence(dir);
        check(proof.state().get("supply").getAsString().equals("原订单".repeat(8000))
            && proof.inventory().get(0).getAsJsonObject().get("count").getAsInt()==26,"legacy overflow or slot zero");
        var rows=new ArrayList<GhastDeferredWork.Entry>();
        var header=new JsonObject();header.addProperty("ledgerRevision",1);header.addProperty("count",2);
        GhastBuildJournal.visitLedger(dir,header,rows::add);
        check(rows.size()==2&&rows.getFirst().pos().getX()==-10,"legacy negative coordinates or uncommitted revision");
        rows.clear();header.addProperty("ledgerRevision",2);header.addProperty("count",1);
        GhastBuildJournal.visitLedger(dir,header,rows::add);
        check(rows.size()==1&&rows.getFirst().reason().equals("C"),"legacy changed rows and tombstones");
        var path=dir.resolve(MapArtProgress.FILE);var old=dir.resolve("map-progress.sqlite");
        byte[] original=Files.readAllBytes(old);
        var progress=new MapArtProgress(path,"map",10000);
        check(progress.cursor==12&&progress.known(0)&&progress.known(4)&&progress.skipped(8193)&&!Files.exists(path),"legacy map load");
        var report=BuildProjectHistory.export(dir.resolve("map.zip"),new JsonObject(),List.of(),dir.resolve("unused"));
        try(var zip=new ZipFile(report.toFile())){check(zip.getEntry("map-progress.json")!=null,"legacy map export missing");}
        progress.observe(8193,true);progress.cursor=15;progress.save();
        var restored=new MapArtProgress(path,"map",10000);
        check(restored.cursor==15&&restored.confirmed()==3&&restored.retained()==0&&Arrays.equals(original,Files.readAllBytes(old)),"map migration");
        check(!Files.exists(dir.resolve("index.sqlite-shm")),"legacy database modified");
        var wal=dir.resolve("index.sqlite-wal");byte[] bytes=Files.readAllBytes(wal);
        Files.write(wal,new byte[18],StandardOpenOption.APPEND);
        check(GhastBuildJournal.evidence(dir)!=null,"partial last WAL frame changed committed data");
        bytes[100]^=1;Files.write(wal,bytes);
        try{GhastBuildJournal.evidence(dir);throw new AssertionError("damaged WAL accepted");}catch(IOException expected){}
        finally{bytes[100]^=1;Files.write(wal,bytes);}
    }
}
