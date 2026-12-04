import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import com.google.gson.*;
import dev.cloudflight.building.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;

/** Unadded client-only dummy; never damages, mounts, moves or attacks a real entity. */
public final class GhastMountHealthRegression {
    private static void field(Object run,String name,Object value)throws Exception {
        var f=GhastBuilder.class.getDeclaredField(name);f.setAccessible(true);f.set(run,value);
    }
    private static void expect(Method guard,Object run,boolean stop)throws Exception {
        try{guard.invoke(run);if(stop)throw new AssertionError("Unsafe mount did not stop");}
        catch(InvocationTargetException e){if(!stop || !(e.getCause() instanceof IllegalStateException))throw e;}
    }
    public static void run(Path out)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("Run while construction is inactive");
        var mc=Minecraft.getInstance();var real=(HappyGhast)mc.player.getVehicle();
        float before=real.getHealth();var position=real.position();
        var dummy=new HappyGhast((EntityType<? extends HappyGhast>)real.getType(),mc.level);
        float full=dummy.getMaxHealth();dummy.setHealth(full);
        var fixture=new GhastBuilder();var journal=new GhastBuildJournal(out.resolve("health-guard-fixtures"));
        field(fixture,"observedMount",dummy);field(fixture,"mountHealth",full);field(fixture,"journal",journal);
        var guard=GhastBuilder.class.getDeclaredMethod("checkMountHealth");guard.setAccessible(true);
        expect(guard,fixture,false);
        dummy.setHealth(full-1);expect(guard,fixture,true);
        field(fixture,"mountHealth",full-2);expect(guard,fixture,false);
        field(fixture,"mountWasHurt",true);expect(guard,fixture,true);
        field(fixture,"mountWasHurt",false);dummy.setHealth(0);expect(guard,fixture,true);
        journal.flush();
        if(real.getHealth()!=before || !real.position().equals(position) || mc.player.getVehicle()!=real || GhastBuilder.active())
            throw new AssertionError("Standalone test affected live construction or mount");
        Files.writeString(out.resolve("mount-health-regression.json"),new GsonBuilder().setPrettyPrinting().create().toJson(Map.of(
            "at",java.time.Instant.now().toString(),"result","passed","dummyNeverAddedToWorld",true,"checks",5,
            "realMountHealthBefore",before,"realMountHealthAfter",real.getHealth(),"realMountMovement",0,"realAttacksSent",0,
            "ordersSubmitted",0,"fixtureJournal",journal.directory().toString())));
    }
}
