package dev.cloudflight;
public final class FlightClient {
    private static final FlightClient app=new FlightClient();public final HubWarehouse cloud=new HubWarehouse();
    public static FlightClient instance(){return app;}public HubWarehouse warehouse(){return cloud;}
    public String dimension(){return "minecraft:overworld";}public static String message(Throwable error){return error.getMessage();}
}
