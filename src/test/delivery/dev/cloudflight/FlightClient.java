package dev.cloudflight;
public final class FlightClient {private static final FlightClient instance=new FlightClient();public final HubWarehouse cloud=new HubWarehouse();public static FlightClient instance(){return instance;}public HubWarehouse warehouse(){return cloud;}public static String message(Throwable e){return e.getMessage();}}
