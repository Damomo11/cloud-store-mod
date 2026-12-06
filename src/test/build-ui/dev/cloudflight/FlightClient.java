package dev.cloudflight;
public final class FlightClient {public static FlightClient instance(){return new FlightClient();}public static String message(Throwable e){return e.getMessage();}public Records records(){return new Records();}public HubWarehouse warehouse(){return new HubWarehouse();}public static final class Records{public String status(){return "fixture";}}}
