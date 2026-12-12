package dev.cloudflight.building;

import java.time.Instant;
import java.util.*;

/** Authoritative construction state. Checkpoints are evidence, never a command replay queue. */
public final class GhastBuildMachine {
    public enum State {
        IDLE, SCAN, PROJECTION, BACK, PREFLIGHT, SUPPLY, CHOOSE, ARM, FLY, CRUISE,
        STRIP, SETTLE, RECOVER_FLIGHT, CONFIRM, PRINT, UNPACK, PACKING, VERIFY, PAUSED, COMPLETE, ZONE_TRANSIT;
        public String key(){return name().toLowerCase(Locale.ROOT);}
        public static State read(String key){
            try{return valueOf(key.toUpperCase(Locale.ROOT));}
            catch(RuntimeException e){throw new IllegalStateException("未知施工状态："+key+"，请保留日志后重新检测工程",e);}
        }
    }
    private static final Map<State,Set<State>> EDGES=new EnumMap<>(State.class);
    private static final Set<State> ORIGINAL_ORDER=Set.of(State.SCAN,State.PROJECTION,State.BACK,State.SUPPLY,State.PAUSED);
    static {
        edges(State.IDLE,State.SCAN,State.BACK);
        edges(State.SCAN,State.BACK,State.COMPLETE);
        edges(State.PROJECTION,State.BACK,State.CHOOSE);
        edges(State.BACK,State.PREFLIGHT,State.SUPPLY);
        edges(State.PREFLIGHT,State.CHOOSE);
        edges(State.SUPPLY,State.PACKING,State.ARM,State.SCAN,State.CHOOSE,State.CONFIRM,State.COMPLETE);
        edges(State.CHOOSE,State.CHOOSE,State.PACKING,State.BACK,State.ARM,State.VERIFY,State.CONFIRM,State.ZONE_TRANSIT);
        edges(State.ZONE_TRANSIT,State.CHOOSE);
        edges(State.STRIP,State.BACK,State.ARM,State.COMPLETE);
        edges(State.ARM,State.STRIP,State.FLY,State.CRUISE,State.PRINT,State.CHOOSE,State.CONFIRM);
        edges(State.FLY,State.FLY,State.ARM,State.PRINT,State.RECOVER_FLIGHT,State.CHOOSE,State.CRUISE,State.CONFIRM);
        edges(State.CRUISE,State.ARM,State.BACK,State.CRUISE,State.SETTLE,State.CHOOSE,State.CONFIRM,State.PRINT,State.FLY,State.RECOVER_FLIGHT);
        edges(State.SETTLE,State.BACK,State.UNPACK,State.PACKING,State.ARM,State.PRINT,State.CRUISE,State.CHOOSE,State.CONFIRM,State.FLY);
        edges(State.RECOVER_FLIGHT,State.ARM);
        edges(State.CONFIRM,State.CHOOSE,State.ZONE_TRANSIT);
        edges(State.PRINT,State.CHOOSE,State.UNPACK,State.PACKING,State.BACK,State.ARM,State.FLY,State.CRUISE,State.PRINT,State.CONFIRM);
        edges(State.UNPACK,State.PRINT,State.CRUISE,State.CHOOSE,State.CONFIRM,State.FLY,State.PACKING);
        edges(State.PACKING,State.CHOOSE,State.SUPPLY,State.UNPACK);
        edges(State.VERIFY,State.COMPLETE,State.SCAN,State.BACK);
        edges(State.PAUSED,State.SCAN,State.BACK);
        edges(State.COMPLETE);
    }
    private static void edges(State from,State... to){EDGES.put(from,Set.of(to));}
    private State state=State.IDLE;
    private long sequence,enteredNanos=System.nanoTime();
    private String enteredAt=Instant.now().toString();
    public State state(){return state;}
    boolean holdsOriginalOrder(){return ORIGINAL_ORDER.contains(state);}
    public boolean canMove(State next,boolean pendingOrder){
        if(state==State.IDLE && next==State.BACK)return pendingOrder;
        if(state==State.FLY && (next==State.BACK || next==State.SETTLE))return !pendingOrder;
        if(next==State.PAUSED)return true; // Stopping must always release inputs, including failed startup.
        if(pendingOrder&&!ORIGINAL_ORDER.contains(next))return false;
        return EDGES.get(state).contains(next)
            || next==State.PROJECTION&&!Set.of(State.IDLE,State.PAUSED,State.COMPLETE).contains(state);
    }
    public Map<String,Object> move(State next,boolean pendingOrder,String reason,Instant at,long nanos){
        if(!canMove(next,pendingOrder))throw new IllegalStateException("施工状态转换被阻止："+state.key()+" → "+next.key()
            +(pendingOrder?"；原取货单未结清，必须先在原乐魂背顶核对":"；请保留诊断后重新检测工程"));
        var event=new LinkedHashMap<String,Object>();
        event.put("machineVersion",1);event.put("transitionSequence",++sequence);event.put("fromState",state.key());event.put("phase",next.key());
        event.put("stateElapsedMs",Math.max(0,(nanos-enteredNanos)/1_000_000));event.put("enteredAt",enteredAt);event.put("reason",reason);event.put("pendingOrder",pendingOrder);
        state=next;enteredNanos=nanos;enteredAt=at.toString();return Collections.unmodifiableMap(event);
    }
    public Map<String,Object> snapshot(){return Map.of("version",1,"state",state.key(),"sequence",sequence,"enteredAt",enteredAt);}
    public boolean prints(boolean continuous,boolean pendingOrder){return !pendingOrder&&(state==State.PRINT||continuous&&state==State.CRUISE);}
}
