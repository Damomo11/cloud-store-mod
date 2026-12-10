package dev.cloudflight;

public final class FlightClient {
    private static final FlightClient client=new FlightClient();
    private final HubWarehouse warehouse=new HubWarehouse();
    public static FlightClient instance(){return client;}
    public HubWarehouse warehouse(){return warehouse;}
    public void notifyUser(String message){}
    public static String message(Throwable failure){
        if(failure instanceof Error || failure instanceof NullPointerException)failure.printStackTrace();
        return String.valueOf(failure.getMessage());
    }
}
