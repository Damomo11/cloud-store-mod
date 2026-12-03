package dev.cloudflight;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;

/** Migration and controller routing checks; no server, player movement or inventory changes. */
public final class FlightSettingsTest {
    private static int checks;
    private static void check(boolean okay,String reason){checks++;if(!okay)throw new AssertionError(reason);}
    private static void set(Object object,String name,Object value)throws Exception{Field field=FlightController.class.getDeclaredField(name);field.setAccessible(true);field.set(object,value);}
    private static Object get(Object object,String name)throws Exception{Field field=FlightController.class.getDeclaredField(name);field.setAccessible(true);return field.get(object);}
    public static void main(String[] args)throws Exception{
        var file=Files.createTempDirectory("muyu-profiles").resolve("coordinates.json");
        Files.writeString(file,"{\"version\":1,\"contexts\":{},\"options\":{\"durabilityPercent\":35,\"fastMode\":true}}");
        var data=new FlightData(file);
        check(data.warning().isEmpty()&&data.options().durabilityPercent()==35&&data.options().fastMode(),"Old options migrate without losing durability or fast mode");
        check(data.options().launchCharge().ticks()==10&&data.options().cruiseCharge().ticks()==26,"Missing stage fields receive explicit defaults");
        var launch=new FlightOptions.Charge(FlightOptions.ChargeMode.FIXED,22);
        var cruise=new FlightOptions.Charge(FlightOptions.ChargeMode.ADAPTIVE,26);
        var settings=new FlightOptions(35,true,launch,cruise);data.options(settings);
        check(new FlightData(file).options().equals(settings),"Both stage modes and tick targets survive a round trip");
        for(int ticks:new int[]{0,9,101}){
            boolean rejected=false;try{new FlightOptions.Charge(FlightOptions.ChargeMode.FIXED,ticks);}catch(IllegalArgumentException expected){rejected=true;}
            check(rejected,"Out-of-range charge cannot be saved: "+ticks);
        }
        var flight=new FlightController();set(flight,"settings",settings);set(flight,"strategy","settings_bounded");set(flight,"phase","launch");
        Method ready=FlightController.class.getDeclaredMethod("chargeReady",int.class,boolean.class,int.class);ready.setAccessible(true);
        check(!flight.adaptiveCharging()&&flight.chargeSettings().equals(launch),"Takeoff independently uses its fixed profile");
        check(!(boolean)ready.invoke(flight,21,true,10)&&(boolean)ready.invoke(flight,22,true,10),"Takeoff follows the saved threshold rather than the old 10-tick threshold");
        set(flight,"phase","cruise");check(flight.adaptiveCharging()&&flight.chargeSettings().equals(cruise),"Cruise independently switches to its adaptive profile");
        check(!(boolean)ready.invoke(flight,100,true,10),"Adaptive cruise cannot release without measured server progression");
        set(flight,"settings",new FlightOptions(35,true,launch,new FlightOptions.Charge(FlightOptions.ChargeMode.FIXED,20)));
        set(flight,"writer",new BufferedWriter(new StringWriter()));
        Method configure=FlightController.class.getDeclaredMethod("configureCharge",long.class,double.class);configure.setAccessible(true);
        for(double remaining:new double[]{10000,5000,500}){
            configure.invoke(flight,2_000_000_000L,remaining);
            check((int)get(flight,"CHARGE_TICKS")==20&&(int)get(flight,"RELEASE_BELOW_BPS")==0,"Selected cruise interval stays fixed at remaining="+remaining);
        }
        check(!(boolean)ready.invoke(flight,19,true,10)&&(boolean)ready.invoke(flight,20,true,10),"Fixed cruise uses its own interval");
        set(flight,"settings",new FlightOptions(35,false,new FlightOptions.Charge(FlightOptions.ChargeMode.ADAPTIVE,20),FlightOptions.DEFAULT_CRUISE));set(flight,"phase","launch");
        check(flight.adaptiveCharging(),"Adaptive takeoff works while cruise remains fixed");set(flight,"phase","cruise");check(!flight.adaptiveCharging(),"Fixed cruise is independent of adaptive takeoff");
        var clock=new ServerFlightClock();Object world=new Object();clock.time(world,0,0);clock.time(world,20,1_000_000_000L);
        var adaptive=new AdaptiveCharge();adaptive.using(true,1_000_000_000L);
        check(adaptive.ready(20,2_400_000_000L,clock,20)&&!adaptive.ready(20,2_400_000_000L,clock,26),"Adaptive readiness also honors the chosen stage target");
        System.out.println("Passed "+checks+" stage settings, migration and release routing checks");
    }
}
