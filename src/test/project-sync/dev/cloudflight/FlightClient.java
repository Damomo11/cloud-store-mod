package dev.cloudflight;
public final class FlightClient {
    final HubWarehouse warehouse=new HubWarehouse();final HubConstruction construction=new HubConstruction();
    public HubWarehouse warehouse(){return warehouse;}public HubConstruction construction(){return construction;}
    public String serverScope(){return dev.cloudflight.building.BuildProjects.scope().split("/")[0];}
    public static String message(Throwable error){return error.getMessage();}
}
