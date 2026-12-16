package dev.cloudflight.building;

import net.minecraft.world.phys.AABB;

public final class GhastEquipmentTest {
    private static AABB player(double x,double y,double z){return new AABB(x-.3,y,z-.3,x+.3,y+1.8,z+.3);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        var mount=new AABB(45560.388508704404,138.47599241225848,82753.45248429476,
            45561.78850868056,139.87599238841662,82754.85248427092);
        var observed=player(45561.08959597626,139.87599238841662,82754.8530227983);
        check(GhastEquipment.onTop(observed,true,mount),"actual grounded delivery position must retain back contact");
        check(!GhastEquipment.onTop(observed,false,mount),"an airborne player must not count as supported");
        double x=(mount.minX+mount.maxX)*.5,z=(mount.minZ+mount.maxZ)*.5,y=mount.maxY;
        check(GhastEquipment.onTop(player(x,y,z),true,mount),"centered back contact");
        check(!GhastEquipment.onTop(player(x,y+.081,z),true,mount),"standing on another height");
        check(!GhastEquipment.onTop(player(x,y-.081,z),true,mount),"below the back surface");
        check(GhastEquipment.onTop(player(mount.maxX+.01,y,z),true,mount),"small edge synchronization error");
        check(!GhastEquipment.onTop(player(mount.maxX+.03,y,z),true,mount),"insufficient support at the east edge");
        check(!GhastEquipment.onTop(player(mount.minX-.03,y,z),true,mount),"insufficient support at the west edge");
        check(!GhastEquipment.onTop(player(x,y,mount.maxZ+.03),true,mount),"insufficient support at the south edge");
        check(!GhastEquipment.onTop(player(x,y,mount.minZ-.03),true,mount),"insufficient support at the north edge");
        check(!GhastEquipment.onTop(player(x+3,y,z+3),true,mount),"nearby ground must not count as back contact");
        System.out.println("Passed grounded ghast-back contact regression and unsupported-position rejection");
    }
}
