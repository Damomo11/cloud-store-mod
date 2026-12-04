package dev.cloudflight;
/** Offline transport fixture: no Minecraft connection and no network client. */
public final class FlightClient {
    private static final FlightClient app=new FlightClient();public final HubWarehouse cloud=new HubWarehouse();
    public static FlightClient instance(){return app;}public HubWarehouse warehouse(){return cloud;}
    public static String message(Throwable e){return e.getMessage();}
}
