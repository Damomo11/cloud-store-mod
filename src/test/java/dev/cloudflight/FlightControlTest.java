package dev.cloudflight;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.OptionalDouble;

public final class FlightControlTest {
    public record Pos(int x, int y, int z) {}
    public static final class Level {
        boolean loaded;
        int height;
        int minimumY;
        int missingX = Integer.MIN_VALUE;
        int raisedX = Integer.MIN_VALUE;
        boolean limitedPlatform;
        public Block getBlockState(Pos position) { return new Block(position.y(), limitedPlatform&&(Math.abs(position.x())>1||Math.abs(position.z())>1)?0:position.x() == raisedX ? height + 1 : height); }
        public boolean hasChunkAt(Pos position) { return loaded && position.x() != missingX; }
        public int getHeight(String type, int x, int z) { return x == raisedX ? height + 1 : height; }
        public int getMaxY() { return 383; }
        public int getMinY() { return minimumY; }
        public Iterable<Object> entitiesForRendering() { return List.of(); }
    }
    public record Block(int y, int surface) {
        public boolean isCollisionShapeFullBlock(Level level, Pos position) { return y == surface - 1; }
        public boolean isAir() { return y >= surface; }
    }
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target, value);
    }
    private static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(target);
    }
    private static Method method(String name, Class<?>... parameters) throws Exception {
        Method method = FlightController.class.getDeclaredMethod(name, parameters);method.setAccessible(true);return method;
    }
    private static FlightController controller() throws Exception {
        FlightController controller = new FlightController();
        set(controller, "writer", new BufferedWriter(new StringWriter()));
        set(controller, "started", System.nanoTime());
        return controller;
    }
    public static void main(String[] args) throws Exception {
        FlightController flight = controller();
        set(flight, "strategy", "hybrid");set(flight, "fixedCharge", 24);set(flight, "configuredCap", 180);set(flight, "testStarted", 1_000_000_000L);
        Method mode = method("configureCharge", long.class, double.class);
        mode.invoke(flight, 5_000_000_000L, 4000d);
        check((int)get(flight, "CHARGE_TICKS") == 10 && (int)get(flight, "RELEASE_BELOW_BPS") == 180, "Startup charging mode");
        mode.invoke(flight, 8_000_000_000L, 3000d);
        check((int)get(flight, "CHARGE_TICKS") == 24 && (int)get(flight, "RELEASE_BELOW_BPS") == 0, "Cruise charging mode");
        mode.invoke(flight, 9_000_000_000L, 1000d);
        check((int)get(flight, "CHARGE_TICKS") == 10 && (int)get(flight, "RELEASE_BELOW_BPS") == 180, "Terminal charging mode");
        set(flight,"strategy","fixed_bounded");set(flight,"fixedCharge",12);
        mode.invoke(flight,9_000_000_000L,500d);
        check((int)get(flight,"CHARGE_TICKS")==12&&(int)get(flight,"RELEASE_BELOW_BPS")==0,"Fixed bounded profile compares the selected charge across the complete route");
        set(flight,"strategy","capped_bounded");set(flight,"configuredCap",160);
        mode.invoke(flight,9_000_000_000L,5000d);
        check((int)get(flight,"CHARGE_TICKS")==10&&(int)get(flight,"RELEASE_BELOW_BPS")==160,"Capped bounded profile retains the speed threshold");
        set(flight,"configuredCap",180);
        set(flight,"strategy","hybrid");

        FlightChargeTest.Player player = new FlightChargeTest.Player();player.using = true;
        FlightChargeTest.Key key = new FlightChargeTest.Key();key.down = true;
        FlightChargeTest.GameMode game = new FlightChargeTest.GameMode();
        FlightChargeTest.Client client = new FlightChargeTest.Client();
        Field delay = client.getClass().getDeclaredField("rightClickDelay");delay.setAccessible(true);
        set(flight, "player", player);set(flight, "useKey", key);set(flight, "gameMode", game);set(flight, "mc", client);set(flight, "mainHand", new Object());set(flight, "nativeUseDelay", delay);
        set(flight, "phase", "avoidance_level");
        method("cycle", int.class, int.class, boolean.class, int.class).invoke(flight, 100, 30, true, 10);
        check(game.releases == 0, "No repeated upward boost while leveling");
        set(flight, "phase", "cruise");
        method("cycle", int.class, int.class, boolean.class, int.class).invoke(flight, 101, 30, true, 10);
        check(game.releases == 1, "Normal cycle resumes after leveling");
        player.using=true;set(flight,"restoreSlotAt",120);
        check(!(boolean)method("cancelPendingUse",boolean.class).invoke(flight,true)&&!player.using,"Late native use during an owned cancellation is stopped before active-item validation");
        set(flight,"restoreSlotAt",-1);player.using=true;
        check((boolean)method("cancelPendingUse",boolean.class).invoke(flight,true)&&player.using,"Ordinary active item use still passes through validation when no cancellation is pending");
        player.using=false;

        Level level = new Level();
        set(flight, "level", level);set(flight, "dimension", "minecraft:the_nether");
        set(flight, "heightType", "motion");set(flight, "heightMethod", Level.class.getMethod("getHeight", String.class, int.class, int.class));
        set(flight, "chunkMethod", Level.class.getMethod("hasChunkAt", Pos.class));set(flight, "positionConstructor", Pos.class.getConstructor(int.class, int.class, int.class));
        level.height=384;level.limitedPlatform=true;
        Method departure=method("validDeparturePlatform",double.class,double.class,double.class);
        check((boolean)departure.invoke(flight,-.002d,384d,.05d),"Recorded landing just across X=0 can restart on the same complete 3x3 platform");
        check(!(boolean)departure.invoke(flight,-.9d,384d,.5d),"A body extending past the platform edge is not accepted");
        level.raisedX=0;
        check(!(boolean)departure.invoke(flight,.5d,384d,.5d),"An uneven departure platform is still rejected");
        level.raisedX=Integer.MIN_VALUE;level.limitedPlatform=false;level.height=0;
        set(flight,"cruiseY",431d);set(flight,"landY",384d);set(flight,"descentDistance",600d);set(flight,"approachHeight",10d);set(flight,"adaptiveHeight",true);set(flight,"targetValidated",false);set(flight,"earlyApproach",true);
        Method height=method("targetHeight",double.class);
        check((double)height.invoke(flight,601d)==431,"Early approach does not alter the cruise leg");
        check((double)height.invoke(flight,500d)==394,"Unknown high destination starts approach above the build ceiling");
        set(flight,"landY",256d);
        check((double)height.invoke(flight,500d)==394,"A low provisional destination cannot pull an unverified approach into structures");
        set(flight,"targetValidated",true);
        check((double)height.invoke(flight,500d)==266,"A verified low destination uses its actual approach altitude");
        set(flight,"targetValidated",false);set(flight,"earlyApproach",false);
        check((double)height.invoke(flight,500d)==431,"The original approach remains selectable for comparison");
        set(flight,"adaptiveHeight",false);
        check((double)height.invoke(flight,500d)==266,"Explicit destination height remains authoritative");
        set(flight, "landX", 1000d);set(flight, "landZ", 0d);
        Method inspect = method("inspectAhead", double.class, double.class, double.class, double.class, double.class, double.class);
        set(flight, "map", FlightMap.NONE);
        inspect.invoke(flight, 0d, 281d, 0d, 10d, 0d, 10d);
        check((double)get(flight, "knownAhead") == 0, "Unloaded chunks are unknown");
        level.loaded = true;level.height = 0;
        inspect.invoke(flight, 0d, 281d, 0d, 10d, 0d, 10d);
        check((double)get(flight, "knownAhead") == 0, "Loaded flag with zero height is not known air at low altitude");
        check(FlightController.knownSurface(0,270,383,true), "A fully received and primed End void column is traversable below world ceiling");
        check(!FlightController.knownSurface(0,270,383,false), "Unready End columns and Nether zero heights remain unknown");
        check(FlightController.knownSurface(256,270,383,false), "Positive terrain height remains valid without an empty-column exception");
        level.loaded = false;
        set(flight, "map", (FlightMap)(dimension, x, z) -> OptionalDouble.of(300));
        inspect.invoke(flight, 0d, 281d, 0d, 10d, 0d, 10d);
        check((double)get(flight, "knownAhead") >= 160 && (double)get(flight, "obstacleHeight") == 300, "Cached map exposes a forward obstacle before chunks load");
        level.loaded = true;level.height = 256;
        inspect.invoke(flight, 0d, 281d, 0d, 10d, 0d, 10d);
        check((double)get(flight, "obstacleHeight") == 256, "Current loaded terrain overrides stale map values");
        level.loaded = false;
        set(flight, "map", (FlightMap)(dimension, x, z) -> OptionalDouble.of(Double.NaN));
        inspect.invoke(flight, 0d, 281d, 0d, 10d, 0d, 10d);
        check((double)get(flight, "knownAhead") == 0, "Invalid map values remain unknown");

        set(flight,"strategy","bounded");set(flight,"descentDistance",1500d);set(flight,"landX",5000d);set(flight,"map",FlightMap.NONE);set(flight,"previousVY",0d);
        inspect.invoke(flight,0d,431d,0d,10d,0d,10d);
        check((double)get(flight,"knownAhead")>=160&&(double)get(flight,"obstacleHeight")==384,"A valid terrain ceiling is accepted by the actual sensing path");
        inspect.invoke(flight,0d,399d,0d,10d,0d,10d);
        check((double)get(flight,"knownAhead")==0,"Insufficient recovery clearance retains unknown-chunk braking");
        set(flight,"previousVY",-2d);player.pitch=20;
        inspect.invoke(flight,0d,431d,0d,10d,0d,10d);
        check((double)get(flight,"knownAhead")==0,"A downward trajectory cannot use the terrain ceiling");
        set(flight,"previousVY",0d);player.pitch=0;set(flight,"landX",1000d);
        inspect.invoke(flight,0d,431d,0d,10d,0d,10d);
        check((double)get(flight,"knownAhead")==0,"The terminal corridor still requires real data");

        check(!FlightController.obstacleBlocksFlight(256,259.627464521934,1.187047133150422,256,.067562167), "Recorded lift-off floor must not trigger an obstacle climb");
        check(FlightController.obstacleBlocksFlight(270,259.627,1.187,256,.0676), "A raised structure still blocks lift-off");
        check(FlightController.obstacleBlocksFlight(256,259.627,-.4,256,.0676), "Descending near the floor still needs avoidance");
        check(FlightController.obstacleBlocksFlight(256,259.627,1.187,256,3), "Floor exception only applies during initial lift");
        check(FlightController.obstacleBlocksFlight(256,255.9,1.187,256,.0676), "Never ignore terrain at or above the player's feet");
        check(java.util.Arrays.stream(FlightController.class.getDeclaredMethods()).noneMatch(m -> m.getName().equals("returnHome") || m.getName().equals("redirectHome")), "Single-leg controller has no return route");

        Method refresh = method("refreshDestination");
        set(flight,"adaptiveHeight",true);set(flight,"landY",270d);set(flight,"targetValidated",false);
        level.loaded=false;level.height=256;
        check(!(boolean)refresh.invoke(flight) && !(boolean)get(flight,"targetValidated") && (double)get(flight,"landY")==270,"Unloaded destination must wait instead of assuming bedrock height");
        set(flight,"strategy","hybrid");
        level.loaded=true;level.height=0;
        check(!(boolean)refresh.invoke(flight),"Zero height is not an automatic landing solution");
        level.height=256;
        check((boolean)refresh.invoke(flight) && (double)get(flight,"landY")==256,"Auto height corrects the recorded old Y=270 to the actual Y=256 surface");
        level.height=270;
        check((boolean)refresh.invoke(flight) && (double)get(flight,"landY")==270,"Auto height adapts to an elevated platform");
        level.missingX=1000;
        check(!(boolean)refresh.invoke(flight)&&!(boolean)get(flight,"targetValidated"),"All nine landing columns must be loaded; stale validation cannot survive missing data");
        level.missingX=Integer.MIN_VALUE;level.raisedX=1000;
        try { refresh.invoke(flight);throw new AssertionError("Uneven landing footprint accepted"); }
        catch(java.lang.reflect.InvocationTargetException expected){check(expected.getCause() instanceof IllegalStateException,"Uneven landing footprint is rejected");}
        level.raisedX=Integer.MIN_VALUE;level.height=256;
        set(flight,"adaptiveHeight",false);set(flight,"landY",270d);
        try { refresh.invoke(flight);throw new AssertionError("Manual height silently changed"); }
        catch(java.lang.reflect.InvocationTargetException expected){check(expected.getCause() instanceof IllegalStateException && (double)get(flight,"landY")==270,"Manual height is honored and unsupported manual Y is rejected");}
        set(flight,"landY",256d);
        check((boolean)refresh.invoke(flight) && (double)get(flight,"landX")==1000 && (double)get(flight,"landZ")==0,"Landing mode never changes the requested X/Z");

        set(flight,"dimension","minecraft:the_end");set(flight,"adaptiveHeight",true);level.height=58;
        check((boolean)refresh.invoke(flight)&&(double)get(flight,"landY")==58,"End landing supports a real platform below Nether roof height");
        level.height=0;check(!(boolean)refresh.invoke(flight)&&!(boolean)get(flight,"targetValidated"),"End void is never accepted as a landing surface");
        level.loaded=false;level.height=58;check(!(boolean)refresh.invoke(flight),"Unloaded End island cannot become a landing solution");
        set(flight,"dimension","minecraft:overworld");level.loaded=true;level.minimumY=-64;level.height=-20;
        check((boolean)refresh.invoke(flight)&&(double)get(flight,"landY")==-20,"Overworld landing supports a real exposed platform below zero");
        level.height=0;
        check((boolean)refresh.invoke(flight)&&(double)get(flight,"landY")==0,"Y=0 is a valid Overworld landing height");
        level.height=-64;
        check(!(boolean)refresh.invoke(flight),"An empty column at the dimension minimum is not a landing surface");
        level.minimumY=0;
        set(flight,"dimension","minecraft:the_nether");level.loaded=true;level.height=256;

        LandingGuide.Plan tooClose = LandingGuide.choose(0,143,80,0,-.18,-.6,180,0,0,0,0);
        check(tooClose.error() > .6, "A high, close approach must be rejected and extended before landing");
        set(flight,"landX",1000d);set(flight,"landY",256d);set(flight,"landZ",0d);
        method("startGoAround",double.class,double.class,double.class,String.class).invoke(flight,1000d,399d,80d,"late height resolution");
        check((double)get(flight,"goAroundZ")>=200 && (double)get(flight,"goAroundY")>=399 && get(flight,"phase").equals("go_around"), "Late automatic height resolution extends the approach above buildable terrain");
        check((double)get(flight,"landX")==1000 && (double)get(flight,"landY")==256 && (double)get(flight,"landZ")==0, "Extending an approach never changes the destination");
        for (double[] state : new double[][] {{0,40,180,0,-.18,-.6}, {.4,50,200,.04,-.18,-.5}, {0,143,180,0,-.18,-.6}, {0,143,214.5,0,-.18,-.6}, {0,169,253.5,0,-.18,-.6}}) {
            LandingGuide.Plan plan = LandingGuide.choose(state[0],state[1],state[2],state[3],state[4],state[5],180,0,0,0,0);
            check(plan.error() < .6 && plan.fallDistance() < 2.9, "Landing prediction remains within tested safety limits: " + java.util.Arrays.toString(state) + " -> " + plan);
        }
        System.out.println("Passed " + checks + " charge-mode, map readiness, departure floor, single-leg and landing checks");
    }
}
