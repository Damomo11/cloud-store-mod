package dev.cloudflight.building;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.*;

/** Ordinary riding input with predictive stopping. No position or velocity packets are fabricated. */
public final class GhastFlight {
    static final double ARRIVAL_RADIUS=.2, CRUISE_SPEED=.34, COAST_TICKS=1/(1-.91);
    static final int SETTLE_TICKS=5;
    private static final double STOP_RESPONSE_TICKS=COAST_TICKS+2;
    private static final double OPEN_BRAKE_RANGE=4.5;
    private static final double STEP=.7, BODY_MARGIN=.06, RIDER_MARGIN=.04;
    private final Minecraft mc=Minecraft.getInstance();
    private int stable, age, landingCoast;
    private Vec3 goal;
    private Vec3 activeWaypoint;
    private Vec3 routeStart,passStart;
    private Vec3 course;
    private Boolean openCourse;
    private float cruiseYaw;
    private boolean speedCoast;
    private final Deque<Vec3> routeSteps=new ArrayDeque<>();
    private Vec3 last;
    private double bestRemaining=Double.POSITIVE_INFINITY;
    private int still;
    private double clearanceY=Double.NaN;
    private Input lastCommand;
    private boolean fixedCamera;
    private boolean wideRoute;
    private boolean pathLoaded=true;
    private boolean transit;
    private AABB pathBlockage;
    private boolean mountBlockage;
    public boolean pathLoaded(){return pathLoaded;}
    public void fixedCamera(boolean value){fixedCamera=value;}
    public void release() {
        activeWaypoint=null;
        command(Input.EMPTY,true);
    }
    public void coast(){activeWaypoint=null;command(Input.EMPTY,false);}
    private void command(Input input,boolean force) {
        if(mc.player==null)return;
        boolean changed=force || !input.equals(lastCommand) || !input.equals(mc.player.input.keyPresses) || mc.player.isShiftKeyDown()!=input.shift();
        mc.options.keyUp.setDown(input.forward());mc.options.keyDown.setDown(input.backward());
        mc.options.keyLeft.setDown(input.left());mc.options.keyRight.setDown(input.right());
        mc.options.keyJump.setDown(input.jump());mc.options.keyShift.setDown(input.shift());
        mc.player.input.keyPresses=input;mc.player.setShiftKeyDown(input.shift());
        if(changed)mc.player.connection.send(new ServerboundPlayerInputPacket(input));
        lastCommand=input;
    }
    private void input(boolean forward,boolean shift) {
        command(new Input(forward,false,false,false,false,shift,false),false);
    }
    private void waypoint(Vec3 point){
        activeWaypoint=goal=point;routeStart=passStart=course=null;openCourse=null;speedCoast=false;
        wideRoute=transit=false;age=stable=still=landingCoast=0;last=null;bestRemaining=Double.POSITIVE_INFINITY;clearanceY=Double.NaN;
    }
    public void target(Vec3 point) { release();routeSteps.clear();waypoint(point); }
    void transitTarget(HappyGhast mount,Vec3 point){target(point);routeStart=mount.position();transit=true;}
    public void continueTo(Vec3 point){routeSteps.clear();waypoint(point);}
    public void followPass(Vec3 from,Vec3 to){continueTo(to);passStart=from;}
    public void route(List<Vec3> points){
        if(points.isEmpty())throw new IllegalArgumentException("补修路线为空");
        if(mc.player==null || !(mc.player.getVehicle() instanceof HappyGhast mount))throw new IllegalStateException("路线移动需要乐魂驾驶位");
        continueTo(points.getFirst());routeSteps.addAll(points.subList(1,points.size()));
        routeStart=mount.position();
        checkRoute(mount);
    }
    private void checkRoute(HappyGhast mount){
        wideRoute=clearPath(mount,mount.position(),goal,.75)
            && (routeSteps.isEmpty() || clearPath(mount,goal,routeSteps.getFirst(),.75));
    }
    private boolean nextWaypoint(){
        if(routeSteps.isEmpty())return false;
        var previous=goal;boolean following=routeStart!=null;
        waypoint(routeSteps.removeFirst());if(following){
            routeStart=previous;
            if(mc.player.getVehicle() instanceof HappyGhast mount)checkRoute(mount);
        }return true;
    }
    /** Printing and delivery can dismount the rider onto the higher back of the ghast. */
    public static AABB riderSpace(AABB rider,AABB mount){
        double half=Math.max(rider.getXsize(),rider.getZsize())*.5,height=Math.max(1.8,rider.getYsize());
        var center=mount.getCenter();
        var standing=new AABB(rider.minX,rider.minY,rider.minZ,rider.maxX,rider.minY+height,rider.maxZ);
        return standing.minmax(new AABB(center.x-half,mount.maxY,center.z-half,center.x+half,mount.maxY+height,center.z+half));
    }
    public AABB riderSpace(HappyGhast mount){return riderSpace(mc.player.getBoundingBox(),mount.getBoundingBox());}
    public boolean clearPath(HappyGhast mount,Vec3 from,Vec3 to){
        return clearPath(mount,from,to,.25);
    }
    boolean clearLanding(HappyGhast mount,Vec3 point){return sweep(mount,point,point,.5);}
    /** Clearance around the corner and the first few blocks of its outgoing leg, including the rider. */
    double turnRoom(HappyGhast mount,Vec3 bend,Vec3 onward,double limit){
        if(limit<=0)return 0;
        var out=onward.subtract(bend);var end=bend.add(out.scale(Math.min(1,LayerSweep.TURN_ZONE/Math.max(.01,out.length()))));
        if(sweep(mount,bend,end,limit))return limit;
        for(double margin:new double[]{2,.75,.25})if(margin<limit && sweep(mount,bend,end,margin))return margin;
        return 0;
    }
    private boolean clearPath(HappyGhast mount,Vec3 from,Vec3 to,double margin){
        return sweep(mount,from,to,from.distanceToSqr(to)<1e-12?0:margin);
    }
    /** Leave a tight but physically clear start, then regain normal route clearance at the entry cell. */
    boolean clearEntry(HappyGhast mount,Vec3 to){
        var from=mount.position();var delta=to.subtract(from);
        var probe=from.add(delta.normalize().scale(Math.min(STEP,delta.length())));
        if(!sweep(mount,from,to,0) || !sweep(mount,probe,probe,BODY_MARGIN,RIDER_MARGIN) || !sweep(mount,to,to,.25))return false;
        if(!fixedCamera || delta.horizontalDistance()<=.1)return true;
        // A rider can command eight headings. At a wall the ideal line can clear while the actual first keys steer into it.
        var steer=routeSteering(from,from,to,mount.getDeltaMovement());
        var keys=steeringInput(steer,mount.getYRot(),false,false,false);
        var heading=ridingHeading(keys,mount.getYRot()).normalize();
        if(heading.lengthSqr()==0)heading=mount.getDeltaMovement().multiply(1,0,1).normalize();
        var step=from.add(heading.scale(Math.min(STEP,delta.horizontalDistance())));
        return sweep(mount,from,step,0) && sweep(mount,step,step,BODY_MARGIN,RIDER_MARGIN);
    }
    private static Vec3 ridingHeading(Input keys,float yaw){
        int forward=(keys.forward()?1:0)-(keys.backward()?1:0);
        double x=((keys.left()?1:0)-(keys.right()?1:0))*(forward==0?1:Math.sqrt(.5));
        double z=forward<0?-.5:forward,angle=Math.toRadians(yaw);
        return new Vec3(x*Math.cos(angle)-z*Math.sin(angle),0,z*Math.cos(angle)+x*Math.sin(angle));
    }
    private boolean sweep(HappyGhast mount,Vec3 from,Vec3 to,double margin){
        return sweep(mount,from,to,margin,margin);
    }
    private boolean sweep(HappyGhast mount,Vec3 from,Vec3 to,double bodyMargin,double riderMargin){
        return sweep(mount,from,to,bodyMargin,riderMargin,true);
    }
    boolean transitChunksLoaded(HappyGhast mount,Vec3 to){return sweep(mount,mount.position(),to,.25,.25,false);}
    boolean transitClearance(HappyGhast mount,Vec3 at){return sweep(mount,at,at,.25);}
    boolean clearTransitLift(HappyGhast mount,Vec3 to){
        return sweep(mount,mount.position(),to,0) && transitClearance(mount,to);
    }
    BlockPos pathObstacle(HappyGhast mount){
        if(pathBlockage==null)return BlockPos.containing(mount.position());
        for(var shape:mc.level.getBlockCollisions(mountBlockage?mount:mc.player,pathBlockage)){
            var box=shape.bounds();var center=box.getCenter();return BlockPos.containing(center.x,box.minY,center.z);
        }
        return BlockPos.containing(pathBlockage.getCenter());
    }
    private boolean sweep(HappyGhast mount,Vec3 from,Vec3 to,double bodyMargin,double riderMargin,boolean collision){
        pathBlockage=null;
        var delta=to.subtract(from);var shift=from.subtract(mount.position());
        var body=mount.getBoundingBox().move(shift).inflate(bodyMargin,0,bodyMargin);
        var rider=riderSpace(mount).move(shift).inflate(riderMargin,0,riderMargin);
        int steps=Math.max(1,(int)Math.ceil(Math.max(Math.abs(delta.x),Math.abs(delta.z)) / 1.5));
        var step=delta.scale(1.0/steps);
        for(int i=0;i<steps;i++){
            var offset=step.scale(i);var b=body.move(offset).expandTowards(step);var r=rider.move(offset).expandTowards(step);
            var area=b.minmax(r);
            pathLoaded=mc.level.hasChunksAt(net.minecraft.core.BlockPos.containing(area.minX,area.minY,area.minZ),net.minecraft.core.BlockPos.containing(area.maxX,area.maxY,area.maxZ));
            if(!pathLoaded)return false;
            if(collision){
                if(!mc.level.noCollision(mount,b)){pathBlockage=b;mountBlockage=true;return false;}
                if(!mc.level.noCollision(mc.player,r)){pathBlockage=r;mountBlockage=false;return false;}
            }
        }
        return true;
    }
    List<Vec3> remainingWaypoints(){return List.copyOf(routeSteps);}
    Iterable<Vec3> queuedWaypoints(){return Collections.unmodifiableCollection(routeSteps);}
    boolean movingBetweenStops(){return !routeSteps.isEmpty();}
    Vec3 corner(HappyGhast ghast,Vec3 to){
        var from=ghast.position();
        for(var bend:List.of(new Vec3(from.x,to.y,to.z),new Vec3(to.x,to.y,from.z))){
            if(from.distanceToSqr(bend)<.04||to.distanceToSqr(bend)<.04)continue;
            if(clearPath(ghast,from,bend)&&clearPath(ghast,bend,to))return bend;
        }
        return null;
    }
    public boolean move(HappyGhast mount) {
        return move(mount,false,Double.POSITIVE_INFINITY,true);
    }
    public boolean glide(HappyGhast mount,double speedLimit){return glide(mount,speedLimit,false);}
    public boolean glide(HappyGhast mount,double speedLimit,boolean stopAtGoal){return glide(mount,speedLimit,stopAtGoal,false);}
    boolean glide(HappyGhast mount,double speedLimit,boolean stopAtGoal,boolean empty){return move(mount,!stopAtGoal,speedLimit,empty);}
    /** Native placement parks at a planned covering stand, rather than at the first visible block. */
    public static boolean workAtGoal(Vec3 goal,Vec3 eyeOffset,List<Vec3> stationaryWork,double reach){
        if(goal==null || reach<=0)return false;
        var eye=goal.add(eyeOffset);
        return stationaryWork.stream().anyMatch(p->eye.distanceToSqr(p)<reach*reach);
    }
    public static boolean printHeight(double actual,double planned){return actual>=planned-ARRIVAL_RADIUS;}
    public static Vec3 heightTarget(Vec3 position,double height){
        return Math.abs(position.y-height)>ARRIVAL_RADIUS?new Vec3(position.x,height,position.z):null;
    }
    public static boolean passed(Vec3 from,Vec3 to,Vec3 point,double radius) {
        Vec3 step=to.subtract(from);double length=step.lengthSqr();
        double t=length<1e-12?0:Math.clamp(point.subtract(from).dot(step)/length,0,1);
        return point.distanceToSqr(from.add(step.scale(t)))<=radius*radius;
    }
    public static Vec3 steering(Vec3 delta,Vec3 velocity,boolean through) {
        // Inside a stop, release input while inertia settles; arrival still checks the coasting endpoint.
        if(!through && delta.length()<ARRIVAL_RADIUS && velocity.length()*10<ARRIVAL_RADIUS)return Vec3.ZERO;
        if(through) {
            var direction=delta.normalize();var lateral=velocity.subtract(direction.scale(velocity.dot(direction)));
            return delta.subtract(lateral.scale(10));
        }
        var steer=delta.subtract(velocity.scale(10));
        return delta.dot(velocity)>0 && steer.dot(delta)<0?Vec3.ZERO:steer;
    }
    public static boolean settled(Vec3 delta,Vec3 velocity){
        return delta.length()<ARRIVAL_RADIUS
            && delta.subtract(velocity.scale(10)).length()<ARRIVAL_RADIUS;
    }
    public static Vec3 routeSteering(Vec3 pos,Vec3 from,Vec3 to,Vec3 velocity){
        return routeSteering(pos,from,to,velocity,false);
    }
    public static Vec3 routeSteering(Vec3 pos,Vec3 from,Vec3 to,Vec3 velocity,boolean wide){
        return routeSteering(pos,from,to,velocity,wide,false);
    }
    public static Vec3 routeSteering(Vec3 pos,Vec3 from,Vec3 to,Vec3 velocity,boolean wide,boolean through){
        var delta=to.subtract(pos);if(delta.length()<ARRIVAL_RADIUS && velocity.length()*10<ARRIVAL_RADIUS)return Vec3.ZERO;
        var line=to.subtract(from).multiply(1,0,1);double length=line.length();
        if(length<1e-6 || through && Math.abs(to.y-from.y)>.2)return steering(delta,velocity,through);
        var direction=line.scale(1/length);var offset=pos.subtract(from).multiply(1,0,1);
        double along=Math.clamp(offset.dot(direction),0,length),remaining=length-along,alongSpeed=velocity.dot(direction);
        boolean braking=!through && remaining<=Math.max(CRUISE_SPEED,alongSpeed)*STOP_RESPONSE_TICKS;
        var damping=braking?velocity:velocity.subtract(direction.scale(alongSpeed));
        if(delta.lengthSqr()<.25){
            var coastError=delta.subtract(damping.scale(10));
            if(!through && delta.dot(velocity)>0 && coastError.lengthSqr()<ARRIVAL_RADIUS*ARRIVAL_RADIUS)return Vec3.ZERO;
            return coastError;
        }
        var across=pos.subtract(from.add(direction.scale(along))).multiply(1,0,1);
        // Faster tracking needs the wider swept clearance, including rider headroom.
        double ahead=braking?remaining-Math.max(0,alongSpeed)*(STOP_RESPONSE_TICKS-10):Math.min(wide && !through?4:2,remaining);
        var aim=direction.scale(ahead).subtract(across.scale(wide && braking?1:4));
        return new Vec3(aim.x,delta.y,aim.z).subtract(damping.scale(10));
    }
    private boolean stalled(double remaining){
        if(remaining<=bestRemaining-ARRIVAL_RADIUS){bestRemaining=remaining;still=0;}
        return ++still>120;
    }
    Vec3 cameraMotion(Vec3 velocity){
        return course!=null && goal!=null && Double.isNaN(clearanceY)?course.scale(velocity.horizontalDistance()):velocity;
    }
    private boolean openFlight(HappyGhast mount,Vec3 delta,Vec3 velocity,double speedLimit){
        if(course==null || Math.abs(delta.y)>.15 || speedLimit<CRUISE_SPEED)return false;
        double ahead=delta.dot(course);
        if(openCourse==null){
            if(ahead<9)return false;
            // A turning passenger sweeps more space than the original straight-line probe.
            openCourse=sweep(mount,mount.position(),goal,1.25,1.85);
            // Sideways travel has full speed too. Prefer it to swinging the seat through a U-turn.
            cruiseYaw=(float)Math.toDegrees(Math.atan2(-course.x,course.z));
            float angle=Mth.wrapDegrees(cruiseYaw-mount.getYRot());
            if(Math.abs(angle)>60)cruiseYaw-=Math.copySign(90f,angle);
        }
        return openCourse && ahead>Math.max(OPEN_BRAKE_RANGE+1,velocity.dot(course)*STOP_RESPONSE_TICKS+1);
    }
    private boolean brakingOnCourse(Vec3 delta){
        return Boolean.TRUE.equals(openCourse) && delta.lengthSqr()<OPEN_BRAKE_RANGE*OPEN_BRAKE_RANGE;
    }
    private Vec3 cruiseSteering(Vec3 delta,Vec3 velocity) {
        var across=delta.multiply(1,0,1).subtract(course.scale(delta.dot(course)));
        var drift=velocity.multiply(1,0,1).subtract(course.scale(velocity.dot(course)));
        var correction=across.scale(2).subtract(drift.scale(12));
        return course.scale(2).add(correction.lengthSqr()<.01?Vec3.ZERO:correction);
    }
    private Input holdHeading(Input keys,float heading,Vec3 steer){
        if(lastCommand==null || lastCommand.jump()!=keys.jump() || lastCommand.shift() || keys.equals(lastCommand))return keys;
        // Only switch between adjacent headings for a meaningful improvement in alignment.
        var aim=steer.normalize();
        double previous=ridingHeading(lastCommand,heading).normalize().dot(aim);
        double next=ridingHeading(keys,heading).normalize().dot(aim);
        return previous>0 && next-previous<.04?lastCommand:keys;
    }
    private boolean move(HappyGhast mount,boolean passGoal,double speedLimit,boolean empty) {
        if(goal==null)return true;
        Vec3 pos=mount.position(), velocity=mount.getDeltaMovement();
        boolean through;
        // Advance straight intermediate waypoints in this tick. Keep checked, narrow
        // changes of direction and the requested final parking point under landing control.
        while(true){
            through=passGoal;
            var next=routeSteps.peekFirst();
            if(routeStart!=null && next!=null){
                var in=goal.subtract(routeStart);var out=next.subtract(goal);
                var a=new LayerRoute.Point(routeStart.x,routeStart.z);var b=new LayerRoute.Point(goal.x,goal.z);
                double angle=LayerSweep.turn(a,b,new LayerRoute.Point(next.x,next.z));
                through=Math.abs(in.y)<.2 && Math.abs(out.y)<.2 && (wideRoute || angle<1e-6 || passGoal && angle<=Math.PI/9);
                double distance=pos.distanceTo(goal);
                if(through && angle>1e-6 && distance>.2 && distance<=LayerSweep.TURN_ZONE){
                    double room=turnRoom(mount,goal,next,LayerSweep.TURN_ZONE);
                    speedLimit=Math.min(speedLimit,LayerSweep.turnSpeed(angle,distance,velocity.horizontalDistance(),room));
                }
            }
            if(!through || !(goal.distanceToSqr(pos)<=ARRIVAL_RADIUS*ARRIVAL_RADIUS || last!=null && passed(last,pos,goal,ARRIVAL_RADIUS)))break;
            var before=last;
            if(!nextWaypoint()){goal=null;return true;}
            last=before;
            if(routeSteps.isEmpty()){through=passGoal;break;} // Let the printer evaluate the final stand before accepting arrival.
        }
        age++;
        Vec3 destination=goal;
        if(!Double.isNaN(clearanceY)) {
            if(pos.y<clearanceY-.4)destination=new Vec3(pos.x,clearanceY,pos.z);
            else if(Math.hypot(goal.x-pos.x,goal.z-pos.z)>.4)destination=new Vec3(goal.x,clearanceY,goal.z);
            else clearanceY=Double.NaN;
        }
        activeWaypoint=destination;
        Vec3 delta=destination.subtract(pos);
        double remaining=Double.isNaN(clearanceY)?delta.length():Math.abs(pos.y-clearanceY)
            +Math.hypot(goal.x-pos.x,goal.z-pos.z)+Math.abs(clearanceY-goal.y);
        boolean stalled=stalled(remaining);
        last=pos;
        if(!through && settled(goal.subtract(pos),velocity)) {
            coast();
            if(++stable>=SETTLE_TICKS){if(nextWaypoint())return false;goal=null;return true;}return false;
        }
        stable=0;
        if(age>1200 || stalled)throw new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"乐魂飞行工位停滞，目标 "+goal);
        var lineStart=routeStart!=null?routeStart:passStart;
        if(age==1 && delta.horizontalDistance()>1){
            var leg=goal.subtract(lineStart==null?pos:lineStart).multiply(1,0,1);
            if(leg.lengthSqr()>1)course=leg.normalize();
        }
        boolean travel=fixedCamera && (empty || transit) && Double.isNaN(clearanceY);
        if(!travel)openCourse=null;
        boolean cruise=travel && openFlight(mount,delta,velocity,speedLimit);
        Vec3 steer;
        if(cruise)steer=cruiseSteering(delta,velocity);
        else if(!through && brakingOnCourse(delta) && delta.lengthSqr()>=.25){
            // Let a correction reach the mount before correcting its coasting endpoint again.
            var endpoint=delta.subtract(velocity.scale(COAST_TICKS));
            steer=endpoint.length()<ARRIVAL_RADIUS?Vec3.ZERO:endpoint;
        }else if(lineStart!=null && Double.isNaN(clearanceY))steer=routeSteering(pos,lineStart,goal,velocity,wideRoute,through);
        else steer=steering(delta,velocity,through);
        if(steer.length()<.1){coast();return false;}
        float yaw=(float)Math.toDegrees(Math.atan2(-steer.x,steer.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(steer.y,Math.max(.005,steer.horizontalDistance())));
        Vec3 direction=steer.normalize();
        var step=direction.scale(Math.min(STEP,delta.length()));
        // Braking must not probe past the requested landing plane into its supporting floor.
        step=new Vec3(step.x,Math.clamp(step.y,Math.min(0,delta.y),Math.max(0,delta.y)),step.z);
        AABB next=mount.getBoundingBox().move(step).inflate(BODY_MARGIN,0,BODY_MARGIN);
        var rider=riderSpace(mount);var riderNext=rider.move(step).inflate(RIDER_MARGIN,0,RIDER_MARGIN);
        var chunkArea=transit?next.minmax(riderNext):next;
        if(!mc.level.hasChunksAt(BlockPos.containing(chunkArea.minX,chunkArea.minY,chunkArea.minZ),BlockPos.containing(chunkArea.maxX,chunkArea.maxY,chunkArea.maxZ))){
            release();
            if(transit)throw new GhastRecovery.Transient(GhastRecovery.Cause.CHUNK_UNLOADED,"分区转场前方区块尚未加载");
            return false;
        }
        // A short straight lift may start flush against a wall. Recheck the entire physical
        // column and a padded landing on each upward step, never relax lateral clearance.
        boolean blocked=!mc.level.noCollision(mount,next) || !mc.level.noCollision(mc.player,riderNext);
        if(blocked && transit && step.y>0 && step.horizontalDistance()<1e-6 && delta.y<=1.5
                && delta.horizontalDistance()<1e-6 && clearTransitLift(mount,goal))blocked=false;
        if(blocked) {
            if(routeStart!=null && velocity.lengthSqr()>1e-6){
                // The steering vector can point back at a wall while braking away from it.
                var coastEnd=pos.add(velocity.scale(COAST_TICKS));
                if((steer.dot(velocity)<0 || coastEnd.distanceToSqr(goal)<pos.distanceToSqr(goal))
                        && sweep(mount,pos,coastEnd,BODY_MARGIN,RIDER_MARGIN)){
                    coast();return false;
                }
            }
            release();
            // Clear a blocked horizontal passage by moving above the nearby roof, then re-approach.
            if(routeStart==null && Math.abs(delta.x)+Math.abs(delta.z)>.8 && age<1000) {
                var up=mount.getBoundingBox().move(0,.8,0).inflate(.06,0,.06);
                var riderUp=rider.move(0,.8,0).inflate(.04,0,.04);
                if(mc.level.noCollision(mount,up) && mc.level.noCollision(mc.player,riderUp)
                        && mc.level.noCollision(mount,mount.getBoundingBox().expandTowards(0,.8,0))
                        && mc.level.noCollision(mc.player,rider.expandTowards(0,.8,0))){
                    passStart=null;clearanceY=Math.max(pos.y+1,Double.isNaN(clearanceY)?pos.y+1:clearanceY+.5);
                    bestRemaining=Double.POSITIVE_INFINITY;
                    activeWaypoint=new Vec3(pos.x,clearanceY,pos.z);
                    GhastBuilder.record("flight_detour",Map.of("goal",goal.toString(),"clearanceY",clearanceY,"position",pos.toString()));
                    return false;
                }
            }
            GhastBuilder.record("flight_collision_stop",Map.of("goal",goal.toString(),"position",pos.toString(),
                "nextMountFree",mc.level.noCollision(mount,next),"nextPlayerFree",mc.level.noCollision(mc.player,riderNext),
                "mountBox",next.toString(),"playerBox",riderNext.toString(),"velocity",velocity.toString(),
                "mountBlockCollision",mc.level.getBlockCollisions(mount,next).iterator().hasNext(),
                "playerBlockCollision",mc.level.getBlockCollisions(mc.player,riderNext).iterator().hasNext(),
                "nearbyEntities",mc.level.getEntities(mount,next).toString()));
            throw new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"乐魂前方通道被方块遮挡");
        }
        if(fixedCamera) {
            float heading=mount.getYRot();
            if(cruise){
                // The mount follows 8% of the yaw difference each tick. Drive in the mount's
                // frame while the player turns, independently of the observation camera.
                float riderYaw=mc.player.getYRot();
                mc.player.setYRot(riderYaw+Math.clamp(Mth.wrapDegrees(cruiseYaw-riderYaw),-9f,9f));
                heading+=.08f*Mth.wrapDegrees(mc.player.getYRot()-heading);
            }
            boolean slow=speedLimit<=0 || velocity.horizontalDistance()>speedLimit*(cruise && speedCoast?.94:1);
            speedCoast=cruise && slow;
            var control=fixedInput(steer,delta,velocity,heading,slow,!through);
            mc.player.setXRot(control.pitch());
            command(cruise && !slow?holdHeading(control.keys(),heading,steer):control.keys(),false);
            return false;
        }
        if(steer.horizontalDistance()>.05)mc.player.setYRot(BuildCamera.approachYaw(mc.player.getYRot(),yaw,.05f));
        mc.player.setXRot(BuildCamera.approachPitch(mc.player.getXRot(),Math.clamp(pitch,-89,89),.05f));
        float rotation=net.minecraft.util.Mth.wrapDegrees(yaw-mount.getYRot());
        boolean aligned=Math.abs(rotation)<35 || Math.abs(pitch)>80;
        boolean forward=aligned && Math.abs(pitch-mc.player.getXRot())<18 && speedLimit>0 && velocity.horizontalDistance()<=speedLimit;
        command(landingInput(new Input(forward,false,false,false,false,false,false),!through && delta.lengthSqr()<.25),false);
        return false;
    }
    public static boolean descentReady(Vec3 delta,Vec3 velocity) {
        return delta.horizontalDistance()<.3 && velocity.horizontalDistance()<.08
            && delta.subtract(velocity.scale(10)).horizontalDistance()<ARRIVAL_RADIUS;
    }
    record RidingInput(float pitch,Input keys){}
    RidingInput fixedInput(Vec3 steer,Vec3 delta,Vec3 velocity,float yaw,boolean slow,boolean stopping) {
        double vertical=delta.y-velocity.y*10;
        // Near a stop two small axis errors can still lie outside the spherical arrival tolerance.
        double verticalTolerance=stopping && Math.abs(velocity.y)<.003 && delta.horizontalDistance()<ARRIVAL_RADIUS
            && !settled(delta,velocity)?.12:.15;
        boolean aimDown=delta.y<-verticalTolerance && descentReady(delta,velocity);
        boolean down=aimDown && vertical<-verticalTolerance,jump=vertical>verticalTolerance;
        float pitch=aimDown?90:0;
        // Once the mount will coast inside the column, looking down and moving forward is the vertical control.
        // A simultaneous strafe can throw it out of the column before the descent reaches riding physics.
        boolean nearColumn=stopping && delta.horizontalDistance()<.5 && delta.y<-verticalTolerance;
        if(nearColumn && !aimDown)steer=steering(delta.multiply(1,0,1),velocity.multiply(1,0,1),false);
        var keys=steeringInput(aimDown?Vec3.ZERO:steer,yaw,jump,down,slow);
        boolean parking=stopping && (delta.lengthSqr()<.25 || brakingOnCourse(delta)) || nearColumn && (!aimDown || delta.y>=-1.5);
        return new RidingInput(pitch,landingInput(keys,parking));
    }
    /** Let a short correction reach riding physics before issuing another near a full-stop waypoint. */
    private Input landingInput(Input requested,boolean landing) {
        if(!landing){landingCoast=0;return requested;}
        if(landingCoast>0){landingCoast--;return Input.EMPTY;}
        // On a fast approach a second pulse before the first one arrives can reverse the correction.
        if(!requested.equals(Input.EMPTY))landingCoast=Boolean.TRUE.equals(openCourse)?5:3;
        return requested;
    }
    public static Input steeringInput(Vec3 steer,float yaw,boolean jump,boolean down,boolean slow) {
        boolean forward=false,backward=false,left=false,right=false;
        // Horizontal/vertical no-input regions must fit inside the20cm arrival sphere.
        if(!slow && steer.horizontalDistance()>.1) {
            double angle=Math.toRadians(yaw);
            double x=steer.x*Math.cos(angle)+steer.z*Math.sin(angle);
            double z=steer.z*Math.cos(angle)-steer.x*Math.sin(angle);
            double best=-Double.MAX_VALUE;int bx=0,bz=0;
            for(int sx=-1;sx<=1;sx++)for(int sz=-1;sz<=1;sz++) {
                if(sx==0 && sz==0)continue;
                double ax=sx*(sz==0?1:Math.sqrt(.5)),az=sz<0?-.5:sz;
                double length=Math.hypot(ax,az),score=(x*ax+z*az)/length;
                if(score>best){best=score;bx=sx;bz=sz;}
            }
            left=bx>0;right=bx<0;forward=bz>0;backward=bz<0;
        }
        if(down){forward=true;backward=false;}
        return new Input(forward,backward,left,right,jump,false,false);
    }
    public void dismount() {
        input(false,true);
    }
    /** A one-block back leaves only 0.2 blocks on each side of a centered player.
     * Hold still and sneak only after the bound mount and ground contact were verified. */
    boolean steadyOnBack(HappyGhast ghast) {
        var box=ghast.getBoundingBox();
        var feet=mc.player.getBoundingBox();
        boolean narrow=box.getXsize()<feet.getXsize()*2 || box.getZsize()<feet.getZsize()*2;
        if(!narrow || mc.player.isPassenger())return false;
        activeWaypoint=null;
        input(false,true);
        return true;
    }
    public void mount(HappyGhast ghast) {
        release();
        var hand=mc.player.getOffhandItem().isEmpty()?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND;
        mc.gameMode.interact(mc.player,ghast,new EntityHitResult(ghast),hand);
    }
    public Vec3 goal() { return goal; }
    Vec3 activeWaypoint(){return goal==null?null:activeWaypoint;}
}
