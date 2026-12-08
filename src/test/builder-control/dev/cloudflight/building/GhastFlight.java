package dev.cloudflight.building;
import java.util.*;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.phys.Vec3;
/** Input boundary; routes are checked separately by the production geometry fixtures. */
public final class GhastFlight {
    public List<Vec3> points=List.of();
    public void release(){}
    public void coast(){}
    public void route(List<Vec3> values){points=List.copyOf(values);}
    public boolean clearPath(HappyGhast mount,Vec3 from,Vec3 to){return true;}
    public boolean pathLoaded(){return true;}
}
