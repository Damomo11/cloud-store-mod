package dev.cloudflight;
public final class HubWarehouse {
    record RecordsSession(String player,String scope,String endpoint,String cookie){}
    public boolean logged=true;
    RecordsSession recordsSession(){return logged?new RecordsSession("Fixture",dev.cloudflight.building.BuildProjects.scope(),"fixture","fixture-session"):null;}
}
