package dev.cloudflight;

import java.io.*;
import java.lang.reflect.*;

/** Regression test for held charging and delayed server acknowledgement; no game connection. */
public final class FlightChargeTest {
    private static Class<?> controller;
    private static Object instance;
    private static int threshold,retryTicks;
    public static final class Key {
        boolean down;
        public void setDown(boolean value){down=value;}
        public boolean isDown(){return down;}
    }
    public static final class Stack {public boolean isEmpty(){return true;}}
    public static final class Player {
        boolean using;
        float pitch;
        public float getXRot(){return pitch;}
        public float getYRot(){return 0;}
        public float getBbWidth(){return .6f;}
        public boolean isUsingItem(){return using;}
        public void stopUsingItem(){using=false;}
        public Stack getOffhandItem(){return new Stack();}
    }
    public static final class Client {private int rightClickDelay;}
    public static final class GameMode {
        int requests,releases;
        public void useItem(Player player,Object hand){requests++;}
        public void releaseUsingItem(Player player){releases++;player.using=false;}
    }
    private static void set(String name,Object value)throws Exception{
        Field f=controller.getDeclaredField(name);f.setAccessible(true);f.set(instance,value);
    }
    private static void cycle(int tick,int charge,boolean using)throws Exception{
        set("lastTick",tick);
        Method m=controller.getDeclaredMethod("cycle",int.class,int.class,boolean.class,int.class);
        m.setAccessible(true);m.invoke(instance,tick,charge,using,threshold);
    }
    private static void check(boolean okay,String message){if(!okay)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        controller=Class.forName(args.length==0?"dev.cloudflight.FlightController":args[0]);
        Field chargeField=controller.getDeclaredField("CHARGE_TICKS");chargeField.setAccessible(true);
        if(!Modifier.isStatic(chargeField.getModifiers())){Constructor<?> constructor=controller.getDeclaredConstructor();constructor.setAccessible(true);instance=constructor.newInstance();}
        threshold=chargeField.getInt(instance);
        try{Field retryField=controller.getDeclaredField("REQUEST_RETRY_TICKS");retryField.setAccessible(true);retryTicks=retryField.getInt(instance);}catch(NoSuchFieldException ignored){retryTicks=20;}
        Player player=new Player();Key key=new Key();Client client=new Client();GameMode game=new GameMode();
        Field delay=Client.class.getDeclaredField("rightClickDelay");delay.setAccessible(true);
        set("mc",client);set("player",player);set("gameMode",game);set("mainHand",new Object());set("useKey",key);
        set("nativeUseDelay",delay);set("writer",new BufferedWriter(new StringWriter()));set("started",System.nanoTime());
        cycle(100,0,false);
        for(int tick=101;tick<100+retryTicks;tick++)cycle(tick,0,false);
        check(game.requests==1&&key.down,"Pending acknowledgement must preserve one held request");
        int acknowledgedTick=100+retryTicks;
        cycle(acknowledgedTick,0,false);
        check(game.requests==2,"Missing acknowledgement should retry only at the configured interval");
        player.using=true;
        for(int charge=1;charge<threshold;charge++)cycle(acknowledgedTick+charge,charge,true);
        check(game.releases==0&&game.requests==2&&key.down,"Charging must not release or restart early");
        int releaseTick=acknowledgedTick+threshold;
        try{
            Field visibility=controller.getDeclaredField("knownAhead");visibility.setAccessible(true);visibility.setDouble(instance,0);
            cycle(releaseTick,threshold,true);check(game.releases==0&&key.down,"Unknown corridor must prevent a new boost");
            visibility.setDouble(instance,200);releaseTick++;
        }catch(NoSuchFieldException ignored){}
        try{
            Field cap=controller.getDeclaredField("RELEASE_BELOW_BPS");cap.setAccessible(true);
            if(!Modifier.isFinal(cap.getModifiers()))cap.setInt(instance,180);
            int limit=cap.getInt(instance);
            if(limit>0){
                set("previousVX",(limit+60)/20d);cycle(releaseTick,threshold,true);
                check(game.releases==0&&key.down,"Maintain the charged hold while above the release-speed threshold");
                set("previousVX",(limit-20)/20d);releaseTick++;
            }
        }catch(NoSuchFieldException ignored){}
        cycle(releaseTick,threshold,true);
        check(game.releases==1&&!key.down,"Release exactly after the configured charge");
        cycle(releaseTick,0,false);
        check(game.requests==2,"No new charge in the release tick");
        cycle(releaseTick+1,0,false);
        check(game.requests==3&&key.down,"Begin the next held charge on the following tick");
        for(int tick=releaseTick+2;tick<releaseTick+1+retryTicks;tick++)cycle(tick,0,false);
        check(game.requests==3,"No duplicate requests while waiting for the next acknowledgement");
        player.using=true;cycle(releaseTick+1+retryTicks,1,true);
        check(game.requests==3&&game.releases==1,"Acknowledged charge must continue without restarting");
        set("renewDelayTicks",0);set("phase","cruise");
        int immediateTick=releaseTick+10+threshold;
        cycle(immediateTick,threshold,true);
        check(game.releases==2&&game.requests==4&&key.down,"Zero-gap profile sends the next held request after releasing in the same tick");
        cycle(immediateTick+1,0,false);
        check(game.requests==4,"Zero-gap profile still deduplicates delayed acknowledgements");
        System.out.println("Passed "+controller.getName()+" ("+threshold+" charge ticks): held charge, acknowledgement deduplication, timeout retry, threshold release and one-tick renewal");
    }
}
