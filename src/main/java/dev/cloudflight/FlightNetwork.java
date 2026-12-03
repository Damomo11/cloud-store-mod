package dev.cloudflight;

/** Receives observations only; packets and authoritative movement are never altered. */
public final class FlightNetwork {
    public static final ServerFlightClock CLOCK=new ServerFlightClock();
    private FlightNetwork() {}
    public static void correction(){
        FlightClient app=FlightClient.instance();
        if(app!=null&&app.flying())app.controller().serverCorrection();
    }
    public static void totem(){
        FlightClient app=FlightClient.instance();
        if(app!=null&&app.flying())app.controller().totemTriggered();
    }
}
