package dev.cloudflight.building;
public record GhastEquipment(java.util.UUID mount,boolean driver,boolean onBack,boolean harness,boolean chest){
    public static GhastEquipment read(Object ignored){return new GhastEquipment(java.util.UUID.fromString("00000000-0000-0000-0000-000000000002"),true,false,true,true);}
}
