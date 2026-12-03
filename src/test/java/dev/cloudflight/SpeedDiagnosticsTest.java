package dev.cloudflight;

public final class SpeedDiagnosticsTest {
    private static int checks;
    private static void check(boolean okay,String reason){checks++;if(!okay)throw new AssertionError(reason);}
    public static void main(String[] args){
        var notes=new SpeedDiagnostics();long second=1_000_000_000L;
        check(notes.note("correction","服务端位置校正",0),"New correction is logged once");
        notes.note("chunks","前方区块未加载",second);
        check(notes.visible(9*second).size()==2,"Different causes remain visible together after nine seconds");
        check(!notes.note("chunks","前方区块未加载",9*second),"Repeated cause refreshes without duplicate log spam");
        check(notes.visible(10*second).size()==1&&notes.visible(10*second).getFirst().code().equals("chunks"),"Original correction expires after ten seconds; refreshed cause remains");
        check(notes.visible(18*second).size()==1&&notes.visible(19*second).isEmpty(),"Retention starts at the last observation, not the first");
        check(notes.note("chunks","前方区块未加载",20*second),"A later recurrence gets a new log event");
        check(SpeedDiagnostics.slow("cruise",4,9,150),"Single-digit horizontal cruise is detected");
        check(SpeedDiagnostics.slow("cruise",4,40,160),"A large sudden cruise drop is detected");
        for(String phase:new String[]{"launch","fast_drop","fast_settle","land","approach_brake"})
            check(!SpeedDiagnostics.slow(phase,20,5,160),"Normal low horizontal speed is not called abnormal during "+phase);
        check(!SpeedDiagnostics.slow("cruise",1,9,160),"Initial acceleration receives a grace period");
        check(!SpeedDiagnostics.slow("cruise",4,140,160),"Stable cruise does not create an alert");
        System.out.println("Passed "+checks+" slowdown classification and sticky diagnostics checks");
    }
}
