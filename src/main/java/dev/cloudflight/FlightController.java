package dev.cloudflight;

import net.minecraft.client.Minecraft;
import java.util.function.Consumer;
import java.lang.reflect.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Tested native flight state machine, hosted by the normal Fabric client tick. */
public final class FlightController {
    private Object mc, player, level, connection, gameMode, options, inventory, mainHand;
    private Object useKey, jumpKey;
    private int originalSlot, lastTick=-1, restoreSlotAt=-1, releaseTick=-1, jumpOffAt=-1, nextJumpAt;
    private int releases, confirmedBoosts;
    private int tridentStart, elytraStart, tridentMax, elytraMax;
    private double startX,startY,startZ,landX,landY,landZ,originalYaw,originalPitch;
    private double previousVX,previousVY,previousVZ,peakSpeed,previousX,previousY,previousZ;
    private double startHealth, lastCommandYaw;
    private long started, phaseStarted, testStarted, lastBoostAt, groundedAt;
    private volatile boolean running;
    private boolean releasedLaunch, startedGliding, pendingImpulse, oldPauseOnLostFocus;
    private String phase="preflight", stopReason;
    private Path tracePath;
    private long liftOffAt,lastSampleAt;
    private double cruiseY,furthestDistance;
    private int corrections;
    private Object oldInactivityLimit,oldFramerateLimit;
    private LandingGuide.Plan landingPlan;
    private double approachYaw;
    private int landingReplans,goArounds;
    private double goAroundX,goAroundY,goAroundZ;
    private boolean goAroundBraking;
    private boolean ownGroundInputs;
    private long stableGroundAt;
    private double LEG_DISTANCE;
    private int CHARGE_TICKS=10;
    private final int REQUEST_RETRY_TICKS=4;
    private int RELEASE_BELOW_BPS=180;
    private int useRequestTick=-1, oldUseDelay;
    private Field nativeUseDelay;
    private double launchYaw,launchPitch,approachHeight,descentDistance,brakeBase,brakeFactor;
    private String strategy,label,chargeMode="launch";
    private int fixedCharge,configuredCap;
    private int renewDelayTicks=1;
    private boolean earlyApproach=true;
    private double arrivalRadius=2;
    private boolean targetValidated,arrivalRecorded;
    private Object heightType;
    private Method heightMethod,chunkMethod;
    private Constructor<?> positionConstructor;
    private double knownAhead=160,obstacleHeight,avoidanceY,latencySeconds=.25,nearestObstacle=1e6;
    private String avoidanceReason;
    private long lastReleaseNs;
    private boolean levelBrakeReleased;
    private java.io.BufferedWriter writer;
    private final Map<String,Method> METHODS=new ConcurrentHashMap<>();
    private boolean adaptiveHeight=true;
    private FlightOptions settings=FlightOptions.DEFAULT;

    public record Outcome(String reason, double seconds, boolean arrived, FlightData.Point actualTarget) {}
    private Consumer<Outcome> completed;
    private FlightMap map = FlightMap.NONE;
    private String dimension;
    private double lastCommandPitch;
    private final AdaptiveCharge adaptiveCharge=new AdaptiveCharge();
    private Object adaptivePingMonitor;
    private long nextAdaptivePing,lastServerCorrection;
    private int adaptivePings,serverCorrections,loggedServerCorrections;
    private double releaseVX,releaseVY,releaseVZ,releaseDX,releaseDY,releaseDZ;
    private FastLandingGuide.Plan fastPlan;
    private double lastHealth;
    private int initialTotems,lastTotems,totemTriggers,loggedTotemTriggers;
    private boolean fastImpactAccepted;
    private final SpeedDiagnostics diagnostics=new SpeedDiagnostics();
    private long lastStepNs;
    private boolean propulsionObserved;

    public boolean running(){return running;}
    public String phase(){return phase;}
    public String stopReason(){return stopReason;}
    public double elapsed(){return started==0?0:(System.nanoTime()-started)/1e9;}
    public FlightData.Point origin(){return new FlightData.Point(startX,startY,startZ);}
    public FlightData.Point target(){return new FlightData.Point(landX,landY,landZ);}
    public double speed(){return Math.hypot(previousVX,previousVZ)*20;}
    public double downwardSpeed(){return Math.max(0,-previousVY*20);}
    public int releases(){return releases;}
    public double cruiseHeight(){return cruiseY;}
    public boolean automaticHeight(){return adaptiveHeight;}
    public boolean targetVerified(){return targetValidated;}
    public int durabilityPercent(){return settings.durabilityPercent();}
    private boolean stagedCharging(){return "settings_bounded".equals(strategy);}
    public FlightOptions.Charge chargeSettings(){return phase.equals("launch")||phase.equals("preflight")?settings.launchCharge():settings.cruiseCharge();}
    public boolean adaptiveCharging(){return "adaptive_bounded".equals(strategy)||stagedCharging()&&chargeSettings().adaptive();}
    public java.util.List<SpeedDiagnostics.Notice> speedNotices(){return diagnostics.visible(System.nanoTime());}
    public int adaptivePings(){return adaptivePings;}
    public boolean fastMode(){return settings.fastMode();}
    public void totemTriggered(){if(running)totemTriggers++;}
    public double chargeWaitMillis(){return adaptiveCharge.requiredMillis(FlightNetwork.CLOCK,stagedCharging()?chargeSettings().ticks():20);}
    public void serverCorrection(){
        if(!running)return;
        serverCorrections++;lastServerCorrection=System.nanoTime();
        if(adaptiveCharging())adaptiveCharge.correction(lastServerCorrection);
    }
    public void tick(){
        if(!running)return;
        try {
            Minecraft client=(Minecraft)mc;
            if(client.player!=player||client.level!=level){halt("连接或维度已变化");return;}
            step();
        } catch(Throwable failure){
            org.slf4j.LoggerFactory.getLogger("flight_console").error("Flight controller stopped",failure);
            try{halt("控制异常，已交还手动操作");}catch(Exception cleanup){running=false;org.slf4j.LoggerFactory.getLogger("flight_console").error("Flight cleanup failed",cleanup);}
        }
    }
    public void stop(){if(running)try{halt("手动停止");}catch(Exception error){throw new IllegalStateException("停止控制失败",error);}}

    public void prepare(Minecraft client,FlightData.Point target,FlightMap map)throws Exception{
        prepare(client,target,map,true,FlightOptions.DEFAULT);
    }
    public void prepare(Minecraft client,FlightData.Point target,FlightMap map,boolean automaticHeight,FlightOptions settings)throws Exception{
        if(running)throw new IllegalStateException("已有飞行任务");
        this.mc=client;this.map=Objects.requireNonNull(map);
        this.adaptiveHeight=automaticHeight;this.settings=Objects.requireNonNull(settings);
        player=client.player;level=client.level;connection=client.getConnection();gameMode=client.gameMode;options=client.options;
        if(player==null||level==null||connection==null)throw new IllegalStateException("请先进入世界");
        dimension=client.level.dimension().identifier().toString();
        if(!Set.of("minecraft:the_nether","minecraft:the_end","minecraft:overworld").contains(dimension))throw new IllegalStateException("当前飞行方案适用于主世界、地狱上层和末地");
        if(!(boolean)q(player,"onGround")||d(q(player,"getY"))<minimumLandingY())throw new IllegalStateException("请在平坦平台上起飞；地狱要求 Y≥256");
        if((boolean)q(player,"isUsingItem"))throw new IllegalStateException("请先松开物品使用键");
        if(!(boolean)q(q(player,"getOffhandItem"),"isEmpty"))throw new IllegalStateException("请清空副手，避免食物干扰蓄力");
        startX=d(q(player,"getX"));startY=d(q(player,"getY"));startZ=d(q(player,"getZ"));
        landX=target.x();landY=automaticHeight?startY:target.y();landZ=target.z();
        LEG_DISTANCE=Math.hypot(landX-startX,landZ-startZ);
        if(LEG_DISTANCE<400||LEG_DISTANCE>20000)throw new IllegalArgumentException("本版支持 400–20000 格的单程航线");
        if(!automaticHeight&&(landY<minimumLandingY()||landY>d(q(level,"getMaxY"))+1))throw new IllegalArgumentException("目标 Y 应为有效落地后的脚部高度");
        approachHeight=16;descentDistance=1500;brakeBase=30;brakeFactor=10;
        double clearance=LEG_DISTANCE>=descentDistance*2?48:16;
        cruiseY=Math.max(d(q(level,"getMaxY"))+clearance,Math.max(startY,landY)+16);
        launchPitch=-20;launchYaw=yaw(landX-startX,landZ-startZ);
        strategy="settings_bounded";fixedCharge=settings.cruiseCharge().ticks();configuredCap=0;label="flight-console";
        CHARGE_TICKS=settings.launchCharge().ticks();RELEASE_BELOW_BPS=0;chargeMode="launch_"+settings.launchCharge().mode().name().toLowerCase(Locale.ROOT);
        Field pingField=connection.getClass().getDeclaredField("pingDebugMonitor");pingField.setAccessible(true);adaptivePingMonitor=pingField.get(connection);
        inventory=q(player,"getInventory");originalSlot=-1;
        if(fastMode()){
            initialTotems=lastTotems=countTotems();
            if(initialTotems<1)throw new IllegalStateException("快速模式需要背包中至少一个不死图腾（本服背包自动保命）");
            arrivalRadius=.35;
        }
        for(int slot=0;slot<9;slot++)if(q(q(inventory,"getItem",slot),"getItem").toString().contains("minecraft:trident")){originalSlot=slot;break;}
        if(originalSlot<0)throw new IllegalStateException("请在快捷栏放置激流三叉戟");
        mainHand=ClientAccess.type("net.minecraft.world.InteractionHand").getField("MAIN_HAND").get(null);
        Object t=trident(),e=elytra();
        if(!isGlider(e))throw new IllegalStateException("请先穿戴可滑翔的鞘翅或融合胸甲");
        tridentStart=(int)q(t,"getDamageValue");elytraStart=(int)q(e,"getDamageValue");tridentMax=(int)q(t,"getMaxDamage");elytraMax=(int)q(e,"getMaxDamage");
        if(tridentMax-tridentStart<=FlightEstimate.requiredRemaining(tridentMax,LEG_DISTANCE,settings)||elytraMax-elytraStart<=FlightEstimate.requiredRemaining(elytraMax,LEG_DISTANCE,settings))
            throw new IllegalStateException("耐久不足以保留 "+settings.durabilityPercent()+"% 下限和本航程消耗余量，请先修复装备");
        startHealth=lastHealth=d(q(player,"getHealth"));if(startHealth<18)throw new IllegalStateException("生命值不足，请先恢复到至少 9 颗心");
        heightType=ClientAccess.type("net.minecraft.world.level.levelgen.Heightmap$Types").getField("MOTION_BLOCKING").get(null);
        heightMethod=level.getClass().getMethod("getHeight",heightType.getClass(),int.class,int.class);
        chunkMethod=level.getClass().getMethod("hasChunkAt",ClientAccess.type("net.minecraft.core.BlockPos"));
        positionConstructor=ClientAccess.type("net.minecraft.core.BlockPos").getConstructor(int.class,int.class,int.class);
        if(!validDeparturePlatform(startX,startY,startZ))throw new IllegalStateException("起点需要平坦的 3×3 平台，且上方三格无遮挡");
        refreshDestination();
        originalYaw=d(q(player,"getYRot"));originalPitch=d(q(player,"getXRot"));lastCommandPitch=originalPitch;
        previousX=startX;previousY=startY;previousZ=startZ;
        useKey=ClientAccess.field(options,"keyUse");jumpKey=ClientAccess.field(options,"keyJump");
        for(String key:List.of("keyUse","keyJump","keyUp","keyDown","keyLeft","keyRight","keyShift","keySprint"))
            if((boolean)q(ClientAccess.field(options,key),"isDown"))throw new IllegalStateException("请先松开移动和物品使用按键");
        nativeUseDelay=mc.getClass().getDeclaredField("rightClickDelay");nativeUseDelay.setAccessible(true);oldUseDelay=nativeUseDelay.getInt(mc);
        oldPauseOnLostFocus=(boolean)ClientAccess.field(options,"pauseOnLostFocus");
        oldInactivityLimit=q(q(options,"inactivityFpsLimit"),"get");oldFramerateLimit=q(q(options,"framerateLimit"),"get");
        lastTick=(int)ClientAccess.field(player,"tickCount");
    }
    public void start(Minecraft client,FlightData.Point target,Path logs,FlightMap map,Consumer<Outcome> completed)throws Exception{
        start(client,target,logs,map,true,FlightOptions.DEFAULT,completed);
    }
    public void start(Minecraft client,FlightData.Point target,Path logs,FlightMap map,boolean automaticHeight,FlightOptions settings,Consumer<Outcome> completed)throws Exception{
        prepare(client,target,map,automaticHeight,settings);
        this.completed=completed;
        Files.createDirectories(logs);tracePath=logs.resolve(Instant.now().toString().replace(':','-')+"-"+UUID.randomUUID().toString().substring(0,8)+".jsonl");
        writer=Files.newBufferedWriter(tracePath);started=System.nanoTime();phaseStarted=started;
        var header=new LinkedHashMap<String,Object>();
        header.put("origin",List.of(startX,startY,startZ));header.put("target",List.of(landX,landY,landZ));header.put("cruise_y",cruiseY);header.put("dimension",dimension);header.put("strategy",strategy);header.put("charge_ticks",settings.cruiseCharge().ticks());header.put("launch_charge",settings.launchCharge());header.put("cruise_charge",settings.cruiseCharge());header.put("trident_start_damage",tridentStart);header.put("elytra_start_damage",elytraStart);header.put("automatic_height",adaptiveHeight);header.put("target_verified",targetValidated);header.put("durability_floor_percent",settings.durabilityPercent());
        emit("start",header);
        emit("flight_mode",Map.of("fast_mode",fastMode(),"inventory_totems",initialTotems,"arrival_radius",arrivalRadius));
        running=true;
        try{
            options.getClass().getField("pauseOnLostFocus").setBoolean(options,false);
            q(q(options,"inactivityFpsLimit"),"set",ClientAccess.type("net.minecraft.client.InactivityFpsLimit").getField("MINIMIZED").get(null));
            q(q(options,"framerateLimit"),"set",Math.max(60,((Number)oldFramerateLimit).intValue()));
            select(originalSlot);setPhase("launch");q(player,"setYRot",(float)launchYaw);q(player,"setXRot",(float)launchPitch);lastCommandYaw=launchYaw;lastCommandPitch=launchPitch;beginUse();
        }catch(Exception failure){halt("起飞初始化失败");throw failure;}
    }
    private void step()throws Exception{
        if(!running)return;
        if(ClientAccess.field(mc,"player")!=player||ClientAccess.field(mc,"level")!=level||q(mc,"getConnection")!=connection){halt("world or connection changed");return;}
        int tick=(int)ClientAccess.field(player,"tickCount");if(tick==lastTick)return;lastTick=tick;
        long now=System.nanoTime();double elapsed=(now-started)/1e9;
        if(now>=nextAdaptivePing){q(adaptivePingMonitor,"tick");adaptivePings++;nextAdaptivePing=now+1_000_000_000L;}
        double stepGap=lastStepNs==0?0:(now-lastStepNs)/1e6;lastStepNs=now;
        double x=d(q(player,"getX")),y=d(q(player,"getY")),z=d(q(player,"getZ"));Object velocity=q(player,"getDeltaMovement");
        double vx=d(ClientAccess.field(velocity,"x")),vy=d(ClientAccess.field(velocity,"y")),vz=d(ClientAccess.field(velocity,"z"));double speed=Math.hypot(vx,vz);
        boolean ground=(boolean)q(player,"onGround"),gliding=(boolean)q(player,"isFallFlying"),using=(boolean)q(player,"isUsingItem");
        String activeItem=q(q(player,"getUseItem"),"getItem").toString();
        String activeHand=q(player,"getUsedItemHand").toString();
        int useTicks=(int)q(player,"getTicksUsingItem"),td=(int)q(trident(),"getDamageValue"),ed=(int)q(elytra(),"getDamageValue");
        using=cancelPendingUse(using);if(!using)useTicks=0;
        if(adaptiveCharging()){adaptiveCharge.using(using,now);adaptiveCharge.settle(now,FlightNetwork.CLOCK);}
        if(!q(trident(),"getItem").toString().contains("minecraft:trident")||!isGlider(elytra())||(int)q(elytra(),"getMaxDamage")!=elytraMax){halt("飞行装备已变化，已交还手动操作");return;}
        double health=d(q(player,"getHealth")),outboundDistance=z-startZ,homeDistance=Math.hypot(x-startX,z-startZ);
        peakSpeed=Math.max(peakSpeed,speed*20);furthestDistance=Math.max(furthestDistance,outboundDistance);
        var sample=new LinkedHashMap<String,Object>();sample.put("tick",tick);sample.put("elapsed_ms",(now-started)/1000000);sample.put("x",x);sample.put("y",y);sample.put("z",z);sample.put("vx",vx);sample.put("vy",vy);sample.put("vz",vz);sample.put("yaw",q(player,"getYRot"));sample.put("pitch",q(player,"getXRot"));sample.put("on_ground",ground);sample.put("gliding",gliding);sample.put("spin",q(player,"isAutoSpinAttack"));sample.put("using",using);sample.put("use_ticks",useTicks);sample.put("health",health);sample.put("trident_damage",td);sample.put("elytra_damage",ed);sample.put("distance_from_start",homeDistance);sample.put("distance_to_target",Math.hypot(landX-x,landZ-z));sample.put("charge_ticks_set",CHARGE_TICKS);sample.put("release_below_bps_set",RELEASE_BELOW_BPS);sample.put("charge_mode",chargeMode);sample.put("outbound_distance",outboundDistance);sample.put("active_item",activeItem);sample.put("active_hand",activeHand);sample.put("selected_slot",q(inventory,"getSelectedSlot"));sample.put("rtt_ms",FlightNetwork.CLOCK.rttMillis());sample.put("client_fps",((Minecraft)mc).getFps());sample.put("client_tick_gap_ms",stepGap);sample.put("observed_tps",FlightNetwork.CLOCK.ticksPerSecond());sample.put("clock_fresh",FlightNetwork.CLOCK.fresh(now));sample.put("adaptive_charge",adaptiveCharging());sample.put("charge_required_ms",adaptiveCharging()?chargeWaitMillis():CHARGE_TICKS*50d);sample.put("charge_held_ms",adaptiveCharging()?adaptiveCharge.heldMillis(now):useTicks*50d);if(tick%4==0)emit("sample",sample);
        if(using&&(!activeItem.contains("minecraft:trident")||!activeHand.equals("MAIN_HAND"))){halt("Unexpected active use item: "+activeItem+" in "+activeHand);return;}
        // Opening a screen releases key mappings; retain the confirmed trident hold while our own UI is open.
        if(using&&restoreSlotAt<0&&releaseTick<0)q(useKey,"setDown",true);
        // Keep the ordinary held-use input, but prevent a second native use request while awaiting server acknowledgement.
        if((boolean)q(useKey,"isDown"))nativeUseDelay.setInt(mc,2);
        double dv=Math.sqrt(Math.pow(vx-previousVX,2)+Math.pow(vy-previousVY,2)+Math.pow(vz-previousVZ,2));
        if(pendingImpulse&&dv>1.5){confirmedBoosts++;pendingImpulse=false;lastBoostAt=now;double delay=(now-lastReleaseNs)/1e9;latencySeconds=Math.max(.25,Math.min(.5,Math.max(delay+.05,latencySeconds*.98)));emit("impulse_observed",Map.of("delta_magnitude",dv,"count",confirmedBoosts,"release_to_feedback_ms",delay*1000));}
        if(lastReleaseNs>0&&(vx-releaseVX)*releaseDX+(vy-releaseVY)*releaseDY+(vz-releaseVZ)*releaseDZ>1.5){propulsionObserved=true;if(adaptiveCharging())adaptiveCharge.feedback(now);}
        boolean serverCorrected=serverCorrections!=loggedServerCorrections;
        if(serverCorrected){loggedServerCorrections=serverCorrections;emit("server_position_packet",Map.of("count",serverCorrections,"received_ns",lastServerCorrection,"position",List.of(x,y,z)));}
        if(adaptiveCharging()&&tick%20==0)emit("adaptive_charge",Map.of("server_tps",FlightNetwork.CLOCK.ticksPerSecond(),"clock_measured",FlightNetwork.CLOCK.measured(),"clock_fresh",FlightNetwork.CLOCK.fresh(now),"clock_age_ms",FlightNetwork.CLOCK.ageMillis(now),"rtt_ms",FlightNetwork.CLOCK.rttMillis(),"required_ms",chargeWaitMillis(),"held_ms",adaptiveCharge.heldMillis(now),"padding_ticks",adaptiveCharge.paddingTicks(),"feedback",adaptiveCharge.adjustment()));
        double dxMoved=x-previousX,dzMoved=z-previousZ,move=Math.hypot(dxMoved,dzMoved);
        double dtTicks=lastSampleAt==0?1:Math.max(1,(now-lastSampleAt)/5e7);
        boolean positionCorrected=move>Math.max(40,Math.hypot(previousVX,previousVZ)*dtTicks*2+8)||((dxMoved*previousVX+dzMoved*previousVZ)<-12&&move>6);
        if(positionCorrected){
            corrections++;emit("position_correction",Map.of("dx",dxMoved,"dz",dzMoved,"count",corrections));
        }
        previousX=x;previousY=y;previousZ=z;lastSampleAt=now;
        previousVX=vx;previousVY=vy;previousVZ=vz;
        updateSpeedDiagnostics(now,stepGap,speed*20,vy*20,using,useTicks,serverCorrected);
        Object screen=q(ClientAccess.field(mc,"gui"),"screen");
        if(screen!=null&&!(screen instanceof dev.cloudflight.ui.shell.HubShellScreen)){halt("打开其他界面，已交还手动操作");return;}
        if((positionCorrected||serverCorrected)&&screen instanceof dev.cloudflight.ui.shell.HubShellScreen&&!((Minecraft)mc).mouseHandler.isMouseGrabbed()){
            lastCommandYaw=d(q(player,"getYRot"));lastCommandPitch=d(q(player,"getXRot"));
            emit("server_view_corrected",Map.of("yaw",lastCommandYaw,"pitch",lastCommandPitch));
        }
        if(fastMode()){
            int totems=countTotems();
            if(totems!=lastTotems||totemTriggers!=loggedTotemTriggers){emit("totem_inventory",Map.of("before",lastTotems,"remaining",totems,"initial",initialTotems,"activation_packets",totemTriggers));lastTotems=totems;loggedTotemTriggers=totemTriggers;}
            if(totems<1&&!phase.equals("fast_drop")&&!phase.equals("fast_settle")&&!fastImpactAccepted){halt("快速模式的背包图腾已不可用，已停止推进");return;}
        }
        if(health<lastHealth){
            boolean contact=ground||fastMode()&&recentSupportedContact(now,x,y,z);
            boolean expected=expectedFastImpact(fastMode(),phase,targetValidated,fastImpactAccepted,contact,y-landY,Math.hypot(landX-x,landZ-z));
            if(!expected){halt("生命值下降，已交还手动操作");return;}
            fastImpactAccepted=true;emit("fast_impact",Map.of("health_before",lastHealth,"health_after",health,"distance",Math.hypot(landX-x,landZ-z),"inventory_totems",lastTotems,"totem_activation_packets",totemTriggers));
        }
        lastHealth=health;
        for(String key:List.of("keyUp","keyDown","keyLeft","keyRight","keyShift","keySprint"))if((boolean)q(ClientAccess.field(options,key),"isDown")&&!ownGroundInputs){halt("检测到移动输入，已交还手动操作");return;}
        if(Math.abs(wrap(d(q(player,"getYRot"))-lastCommandYaw))>30||Math.abs(d(q(player,"getXRot"))-lastCommandPitch)>20){halt("检测到视角输入，已交还手动操作");return;}
        if((int)q(inventory,"getSelectedSlot")!=originalSlot&&restoreSlotAt<0){halt("快捷栏已切换，已交还手动操作");return;}
        if(tridentMax-td<=settings.minimumRemaining(tridentMax)||elytraMax-ed<=settings.minimumRemaining(elytraMax)){halt("装备已到 "+settings.durabilityPercent()+"% 耐久下限，已停止推进");return;}
        if(!Double.isFinite(speed)||elapsed>600){halt("飞行超时或速度异常，已交还手动操作");return;}
        if(jumpOffAt>=0&&tick>=jumpOffAt){q(jumpKey,"setDown",false);jumpOffAt=-1;}
        if(restoreSlotAt>=0&&tick>=restoreSlotAt){select(originalSlot);restoreSlotAt=-1;}
        double remaining=Math.hypot(landX-x,landZ-z);
        if((phase.equals("cruise")||phase.startsWith("safety_")||phase.equals("avoidance_level"))&&tick%4==0){
            inspectAhead(x,y,z,vx,vz,speed);
            boolean blocked=obstacleBlocksFlight(obstacleHeight,y,vy,startY,(now-testStarted)/1e9);
            if(phase.equals("cruise")&&(blocked||knownAhead<stopDistance(speed*20))){
                avoidanceReason=blocked?"obstacle":"unknown chunks";
                avoidanceY=Math.max(cruiseY,obstacleHeight+10);cancelUse(tick);
                emit("avoidance_detected",Map.of("reason",avoidanceReason,"known_ahead",knownAhead,"speed_bps",speed*20,"stop_distance",stopDistance(speed*20),"obstacle_height",obstacleHeight,"obstacle_distance",nearestObstacle,"target_y",avoidanceY,"remaining",remaining,"position",List.of(x,y,z)));
                setPhase("safety_brake");
            }
        }
        if((phase.equals("cruise")||phase.startsWith("safety_"))&&(!targetValidated||remaining<350)&&tick%4==0){
            try{
                boolean previousValidation=targetValidated;double previousHeight=landY;
                if(refreshDestination()&&(!previousValidation||previousHeight!=landY))emit("target_verified",Map.of("x",landX,"y",landY,"z",landZ,"remaining",remaining,"automatic_height",adaptiveHeight));
            }catch(IllegalStateException invalid){halt(invalid.getMessage());return;}
        }
        if(tick%5==0){
            String text=String.format(Locale.ROOT,"自动飞行 · %s  |  %.0f 格 · %.0f 格/秒  |  V 控制台 / F8 接管",FlightClient.phaseLabel(phase),Math.hypot(landX-x,landZ-z),speed*20);
            Object component=ClientAccess.type("net.minecraft.network.chat.Component").getMethod("literal",String.class).invoke(null,text);
            q(ClientAccess.field(ClientAccess.field(mc,"gui"),"hud"),"setOverlayMessage",component,false);
        }
        if(phase.equals("launch")){
            look(launchYaw,launchPitch);
            if(!releasedLaunch&&!using)beginUse();
            if(!releasedLaunch&&chargeReady(useTicks,using,CHARGE_TICKS)){release(tick,useTicks);releasedLaunch=true;}
            if(releasedLaunch&&!ground&&liftOffAt==0){liftOffAt=now;emit("lift_off",Map.of("elapsed_seconds",elapsed));}
            if(releasedLaunch&&!ground&&!gliding&&jumpOffAt<0&&tick>=nextJumpAt){q(jumpKey,"setDown",true);jumpOffAt=tick+1;nextJumpAt=tick+3;}
            if(gliding){testStarted=now;releaseTick=-1;adaptiveCharge.cancel();setPhase("cruise");configureCharge(now,remaining);beginUse();}
            else if((now-phaseStarted)/1e9>(adaptiveCharging()?Math.min(120,Math.max(10,chargeWaitMillis()/1000+10)):10)){halt("起飞超时：未能确认激流和鞘翅展开");return;}
        }else if(phase.equals("go_around")){
            double waypointDistance=Math.hypot(goAroundX-x,goAroundZ-z);
            if(!goAroundBraking&&waypointDistance<Math.max(20,speed*10+15)){cancelUse(tick);goAroundBraking=true;}
            if(goAroundBraking){
                lookSmooth(yaw(-vx,-vz),0,180,12);
                if(speed<.6){approachYaw=yaw(landX-x,landZ-z);setPhase("approach_align");}
            }else{
                look(yaw(goAroundX-x,goAroundZ-z),-Math.toDegrees(clamp((goAroundY-y)*.025-vy*.5,-.35,.35)));
                CHARGE_TICKS=10;RELEASE_BELOW_BPS=80;cycle(tick,useTicks,using,10);
            }
            if((now-phaseStarted)/1e9>15){cancelUse(tick);halt("复飞超时，已交还手动操作");return;}
        }else if(phase.equals("safety_brake")){
            lookSmooth(yaw(-vx,-vz),0,180,12);
            if(speed<.6&&(now-phaseStarted)/1e9>.5){
                emit("avoidance_braked",Map.of("x",x,"y",y,"z",z,"speed_bps",speed*20,"reason",avoidanceReason));
                if(avoidanceReason.equals("obstacle")){cruiseY=avoidanceY;CHARGE_TICKS=10;RELEASE_BELOW_BPS=0;setPhase("safety_climb");}
                else if(knownAhead>=60)setPhase("cruise");
            }
        }else if(phase.equals("safety_climb")){
            if(y>=cruiseY-2){
                levelBrakeReleased=false;emit("avoidance_cleared",Map.of("x",x,"y",y,"z",z,"cruise_y",cruiseY));setPhase("avoidance_level");
            }else{lookSmooth(yaw(landX-x,landZ-z),-75,180,12);cycle(tick,useTicks,using,10);}
        }else if(phase.equals("avoidance_level")){
            if(!levelBrakeReleased&&vy>.8){
                double downPitch=Math.toDegrees(Math.asin(clamp((vy-.3)/3,0,1)));
                lookSmooth(yaw(-vx,-vz),downPitch,180,30);
                if(chargeReady(useTicks,using,10)&&Math.abs(d(q(player,"getXRot"))-downPitch)<5){
                    release(tick,useTicks);levelBrakeReleased=true;emit("vertical_brake",Map.of("vy_before",vy,"pitch",downPitch,"y",y));
                }else if(!using)beginUse();
            }else{
                if(!levelBrakeReleased){cancelUse(tick);levelBrakeReleased=true;}
                double pitch=-Math.toDegrees(clamp((cruiseY-y)*.025-vy*.5,-.35,.35));
                lookSmooth(yaw(landX-x,landZ-z),pitch,180,12);
            }
            if(levelBrakeReleased&&((Math.abs(vy)<.7&&(now-phaseStarted)/1e9>.3)||(now-phaseStarted)/1e9>3)){
                cancelUse(tick);emit("avoidance_leveled",Map.of("x",x,"y",y,"z",z,"vy",vy));setPhase("cruise");
            }
        }else if(phase.equals("fast_drop")||phase.equals("fast_settle")){
            fastLandingStep(tick,now,x,y,z,vx,vy,vz,speed,ground);return;
        }else if(phase.equals("cruise")||phase.equals("approach_brake")||phase.equals("approach_align")||phase.equals("land")){
            double dx=landX-x,dz=landZ-z,distance=Math.hypot(dx,dz);
            if(groundedAt!=0&&Math.abs(y-landY)<.2){
                settleGround(x,z,vx,vz,speed);lookSmooth(approachYaw,8,3,3);
                if(ground&&distance<arrivalRadius&&speed<.03&&validDeparturePlatform(x,y,z)){
                    if(stableGroundAt==0){stableGroundAt=now;emit("stable_position",Map.of("distance",distance,"elapsed_seconds",elapsed));}
                    if((now-stableGroundAt)/1e9>=.5&&!arrivalRecorded){arrivalRecorded=true;emit("arrival_confirmed",Map.of("distance",distance,"stable_for_seconds",(now-stableGroundAt)/1e9,"elapsed_seconds",elapsed));}
                    if((now-stableGroundAt)/1e9>=2)halt("landed");
                }else stableGroundAt=0;
                return;
            }
            if(ground){
                if(distance<3&&Math.abs(y-landY)<.2){cancelUse(tick);if(groundedAt==0){groundedAt=now;ownGroundInputs=true;emit("touchdown",Map.of("elapsed_seconds",elapsed,"flight_seconds",(now-started)/1e9,"distance",distance));}settleGround(x,z,vx,vz,speed);return;}
                halt("已落地，但未到达指定位置");return;
            }
            if(phase.equals("cruise")&&fastMode()&&targetValidated&&distance<=FastLandingGuide.leadDistance(y-landY,vy,speed,d(q(player,"getXRot")))){
                var plan=FastLandingGuide.choose(x,y,z,vx,vy,vz,d(q(player,"getYRot")),d(q(player,"getXRot")),landX,landY,landZ);
                if(plan!=null&&fastPathClear(x,y,z,vx,vy,vz,plan)){
                    cancelUse(tick);fastPlan=plan;emitFastPlan("fast_landing_plan",plan);setPhase("fast_drop");
                    fastLandingStep(tick,now,x,y,z,vx,vy,vz,speed,ground);return;
                }
            }
            if(phase.equals("cruise")&&distance<Math.max(45,speed*brakeFactor+brakeBase)){
                if(fastMode()&&targetValidated)emit("fast_landing_declined",Map.of("reason","No precise clear direct descent; using normal landing","remaining",distance));
                if(!targetValidated){cancelUse(tick);avoidanceReason="unknown chunks";setPhase("safety_brake");}
                else{cancelUse(tick);setPhase("approach_brake");}
            }
            if(phase.equals("approach_brake")){
                lookSmooth(yaw(-vx,-vz),0,180,12);
                if(speed<.6&&(now-phaseStarted)/1e9>.5){approachYaw=yaw(dx,dz);setPhase("approach_align");}
            }else if(phase.equals("approach_align")){
                approachYaw=yaw(dx,dz);lookSmooth(approachYaw,0,180,12);
                if(Math.abs(wrap(d(q(player,"getYRot"))-approachYaw))<.3&&(now-phaseStarted)/1e9>.7){
                    try{landingPlan=LandingGuide.choose(x,y,z,vx,vy,vz,d(q(player,"getYRot")),d(q(player,"getXRot")),landX,landY,landZ);}catch(IllegalStateException noPlan){
                        startGoAround(x,y,z,"No feasible landing plan");return;
                    }
                    if(landingPlan.error()>.6||landingPlan.fallDistance()>2.8){startGoAround(x,y,z,"Landing prediction outside safe target");return;}
                    approachYaw=landingPlan.yaw();emit("landing_plan",Map.of("yaw",landingPlan.yaw(),"pitch",landingPlan.pitch(),"predicted_error",landingPlan.error(),"fall_distance",landingPlan.fallDistance(),"ticks",landingPlan.ticks()));setPhase("land");
                }
            }else if(phase.equals("land")){
                if(y<landY+1){ownGroundInputs=true;q(ClientAccess.field(options,"keyShift"),"setDown",true);}
                if(tick%20==0&&y>landY+4){
                    LandingGuide.Plan prediction=LandingGuide.predict(x,y,z,vx,vy,vz,d(q(player,"getYRot")),d(q(player,"getXRot")),landingPlan.yaw(),landingPlan.pitch(),landX,landY,landZ);
                    if(prediction.error()>.55||prediction.fallDistance()>2.9){
                        try{landingPlan=LandingGuide.choose(x,y,z,vx,vy,vz,d(q(player,"getYRot")),d(q(player,"getXRot")),landX,landY,landZ);}catch(IllegalStateException noPlan){
                        startGoAround(x,y,z,"No feasible landing plan");return;
                    }approachYaw=landingPlan.yaw();landingReplans++;
                        emit("landing_plan_adjusted",Map.of("yaw",landingPlan.yaw(),"pitch",landingPlan.pitch(),"predicted_error",landingPlan.error(),"count",landingReplans));
                    }
                }
                lookSmooth(landingPlan.yaw(),landingPlan.pitch(),3,3);
            }else if(phase.equals("cruise")){
                configureCharge(now,distance);
                double targetY=targetHeight(distance);targetY=Math.max(targetY,obstacleHeight+10);
                double pitch=clamp((targetY-y)*.025-vy*.5,-.35,.5);look(yaw(dx,dz),-Math.toDegrees(pitch));
                cycle(tick,useTicks,using,CHARGE_TICKS);
            }
        }
        if(!gliding&&!ground&&groundedAt==0&&!phase.equals("launch")&&jumpOffAt<0&&tick>=nextJumpAt){q(jumpKey,"setDown",true);jumpOffAt=tick+1;nextJumpAt=tick+3;}
    }

    static boolean expectedFastImpact(boolean fast,String phase,boolean verified,boolean accepted,boolean contact,double heightError,double distance){
        return fast&&(phase.equals("fast_drop")||phase.equals("fast_settle"))&&verified&&!accepted&&contact&&Math.abs(heightError)<.3&&distance<.8;
    }
    static boolean recentContactSupported(double ageSeconds,double heightError,boolean support){
        return ageSeconds>=0&&ageSeconds<=1.5&&Math.abs(heightError)<.05&&support;
    }
    private boolean recentSupportedContact(long now,double x,double y,double z)throws Exception{
        if(groundedAt==0||now-groundedAt>1_500_000_000L||Math.abs(y-landY)>=.05)return false;
        return recentContactSupported((now-groundedAt)/1e9,y-landY,validDeparturePlatform(x,landY,z));
    }
    private int countTotems()throws Exception{
        int count=0;
        for(int slot=0;slot<(int)q(inventory,"getContainerSize");slot++){
            Object stack=q(inventory,"getItem",slot);
            if(q(stack,"getItem").toString().equals("minecraft:totem_of_undying"))count+=(int)q(stack,"getCount");
        }
        return count;
    }
    private void emitFastPlan(String kind,FastLandingGuide.Plan plan)throws Exception{
        emit(kind,Map.of("pitch",plan.pitch(),"predicted_error",plan.error(),"predicted_stopping_error",plan.stoppingError(),"predicted_impact_horizontal_bps",plan.impactSpeed()*20,"fall_distance",plan.fallDistance(),"ticks",plan.ticks()));
    }
    private boolean fastPathClear(double x,double y,double z,double vx,double vy,double vz,FastLandingGuide.Plan plan)throws Exception{
        double[] v={vx,vy,vz};double yaw=d(q(player,"getYRot")),pitch=d(q(player,"getXRot"));
        var heights=new HashMap<Long,Double>();
        for(int tick=0;tick<plan.ticks();tick++){
            yaw+=wrap(FastLandingGuide.yaw(x,z,v[0],v[2],landX,landZ)-yaw);pitch+=clamp(plan.pitch()-pitch,-30,30);
            GlidePhysics.step(v,yaw,pitch);int steps=Math.max(1,(int)Math.ceil(Math.sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2])*2));
            for(int i=1;i<=steps;i++)for(int sideX:new int[]{-1,1})for(int sideZ:new int[]{-1,1}){
                double part=i/(double)steps,py=Math.max(landY,y+v[1]*part);
                int bx=(int)Math.floor(x+v[0]*part+sideX*.3),bz=(int)Math.floor(z+v[2]*part+sideZ*.3);long key=((long)bx<<32)^(bz&0xffffffffL);
                Double top=heights.get(key);
                if(top==null){var surface=liveSurface(bx,bz,py);if(surface.isEmpty())return false;top=surface.getAsDouble();heights.put(key,top);}
                if(top>py+.01)return false;
            }
            x+=v[0];y+=v[1];z+=v[2];
        }
        return true;
    }
    private void fastLandingStep(int tick,long now,double x,double y,double z,double vx,double vy,double vz,double speed,boolean ground)throws Exception{
        double distance=Math.hypot(landX-x,landZ-z);
        if(ground||recentSupportedContact(now,x,y,z)){
            if(Math.abs(y-landY)>.2||distance>.8){halt("快速落地未命中指定坐标");return;}
            if(groundedAt==0){cancelUse(tick);groundedAt=now;ownGroundInputs=true;setPhase("fast_settle");emit("touchdown",Map.of("elapsed_seconds",elapsed(),"flight_seconds",elapsed(),"distance",distance,"fast_mode",true));}
            settleGround(x,z,vx,vz,speed);
            if(ground&&distance<=arrivalRadius&&speed<.03&&validDeparturePlatform(x,y,z)){
                if(stableGroundAt==0){stableGroundAt=now;emit("stable_position",Map.of("distance",distance,"elapsed_seconds",elapsed()));}
                if(now-stableGroundAt>=500_000_000L&&!arrivalRecorded){arrivalRecorded=true;emit("arrival_confirmed",Map.of("distance",distance,"stable_for_seconds",(now-stableGroundAt)/1e9,"elapsed_seconds",elapsed()));}
                if(now-stableGroundAt>=2_000_000_000L)halt("landed");
            }else stableGroundAt=0;
            return;
        }
        if(groundedAt!=0){halt("快速落地后离开支撑面，已交还操作");return;}
        if(lastTotems<1&&y>landY+3){startGoAround(x,y,z,"Fast-mode totem no longer available");return;}
        if(tick%4==0&&y>landY+4){
            FastLandingGuide.Plan adjusted=FastLandingGuide.choose(x,y,z,vx,vy,vz,d(q(player,"getYRot")),d(q(player,"getXRot")),landX,landY,landZ);
            if(adjusted!=null){
                if(!fastPathClear(x,y,z,vx,vy,vz,adjusted)){startGoAround(x,y,z,"Fast descent corridor changed or unloaded");return;}
                fastPlan=adjusted;emitFastPlan("fast_landing_plan_adjusted",adjusted);
            }
        }
        if(y<landY+2){ownGroundInputs=true;q(ClientAccess.field(options,"keyShift"),"setDown",true);}
        lookSmooth(FastLandingGuide.yaw(x,z,vx,vz,landX,landZ),fastPlan.pitch(),180,30);
        if(!((boolean)q(player,"isFallFlying"))&&jumpOffAt<0&&tick>=nextJumpAt){q(jumpKey,"setDown",true);jumpOffAt=tick+1;nextJumpAt=tick+3;}
    }

    private void startGoAround(double x,double y,double z,String reason)throws Exception{
        cancelUse(lastTick);goArounds++;
        if(goArounds>2){halt("落地重试达到上限，已交还手动操作");return;}
        double dx=x-landX,dz=z-landZ,distance=Math.hypot(dx,dz);if(distance<1){dx=0;dz=1;distance=1;}
        double standoff=Math.max(200,Math.min(500,(y-landY)*1.5));
        goAroundX=landX+dx/distance*standoff;goAroundZ=landZ+dz/distance*standoff;
        goAroundY=Math.max(y,Math.max(d(q(level,"getMaxY"))+16,landY+32));goAroundBraking=false;
        emit("landing_recovery",Map.of("reason",reason,"attempt",goArounds,"waypoint",List.of(goAroundX,goAroundY,goAroundZ),"height_above_target",y-landY));setPhase("go_around");
    }
    private double stopDistance(double bps){return bps*(.25+latencySeconds*.5)+12;}
    static boolean obstacleBlocksFlight(double top,double y,double vy,double departureY,double sinceGliding){
        // During initial lift, the verified starting floor is already below the player's feet.
        // Preserve checks for raised blocks, entities, descending flight and unknown chunks.
        boolean clearingDepartureFloor=sinceGliding>=0&&sinceGliding<2&&top<=departureY+.01&&y>=top&&vy>.1;
        return top+4>y&&!clearingDepartureFloor;
    }
    private double minimumLandingY()throws Exception{return dimension.equals("minecraft:the_nether")?256:d(q(level,"getMinY"))+1;}
    private double targetHeight(double distance)throws Exception{
        if(fastMode())return cruiseY;
        if(distance>=descentDistance)return cruiseY;
        if(!adaptiveHeight||targetValidated)return landY+approachHeight;
        return earlyApproach?Math.max(landY+approachHeight,d(q(level,"getMaxY"))+1+approachHeight):cruiseY;
    }
    private boolean loadedAt(double x,double z)throws Exception{return(boolean)chunkMethod.invoke(level,positionConstructor.newInstance((int)Math.floor(x),(int)Math.floor(startY),(int)Math.floor(z)));}
    static boolean knownSurface(double height,double y,double maximumY,boolean readyEndVoid){
        return height>0||y>maximumY+4||readyEndVoid;
    }
    private java.util.OptionalDouble liveSurface(int x,int z,double flightY)throws Exception{
        if(!loadedAt(x,z))return java.util.OptionalDouble.empty();
        if(level instanceof net.minecraft.client.multiplayer.ClientLevel current){
            return FlightTerrain.surfaceY(current,x,z);
        }
        double height=(int)heightMethod.invoke(level,heightType,x,z);
        return height>d(q(level,"getMinY"))||knownSurface(height,flightY,d(q(level,"getMaxY")),false)?java.util.OptionalDouble.of(height):java.util.OptionalDouble.empty();
    }
    private boolean refreshDestination()throws Exception{
        targetValidated=false;
        double surface=Double.NEGATIVE_INFINITY;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            int x=(int)Math.floor(landX)+dx,z=(int)Math.floor(landZ)+dz;
            var height=liveSurface(x,z,landY);
            if(height.isEmpty()||height.getAsDouble()<=d(q(level,"getMinY")))return false;
            surface=Math.max(surface,height.getAsDouble());
        }
        double candidate=adaptiveHeight?surface:landY;
        if(candidate<minimumLandingY()||candidate>d(q(level,"getMaxY"))+1||!validPlatform(landX,candidate,landZ))
            throw new IllegalStateException(adaptiveHeight?"目标附近没有可用的平坦 3×3 落地区域":"目标落点被阻挡或缺少支撑，请核对手动 Y（"+landY+"）");
        landY=candidate;targetValidated=true;cruiseY=Math.max(cruiseY,landY+16);
        return true;
    }
    private boolean validPlatform(double x,double y,double z)throws Exception{
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            Object p=positionConstructor.newInstance((int)Math.floor(x)+dx,(int)y-1,(int)Math.floor(z)+dz);
            if(!(boolean)q(q(level,"getBlockState",p),"isCollisionShapeFullBlock",level,p))return false;
            for(int dy=0;dy<=2;dy++)if(!(boolean)q(q(level,"getBlockState",positionConstructor.newInstance((int)Math.floor(x)+dx,(int)y+dy,(int)Math.floor(z)+dz)),"isAir"))return false;
        }
        return true;
    }
    private boolean validDeparturePlatform(double x,double y,double z)throws Exception{
        double margin=1.5-d(q(player,"getBbWidth"))/2;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            double cx=Math.floor(x)+dx+.5,cz=Math.floor(z)+dz+.5;
            if(Math.abs(x-cx)<=margin&&Math.abs(z-cz)<=margin&&validPlatform(cx,y,cz))return true;
        }
        return false;
    }
    private void configureCharge(long now,double distance)throws Exception{
        String mode=strategy;
        boolean fixed=strategy.equals("fixed")||strategy.equals("fixed_bounded");
        int ticks=adaptiveCharging()?20:fixed?fixedCharge:10,cap=fixed||adaptiveCharging()?0:configuredCap;
        if(stagedCharging()){mode="cruise_"+settings.cruiseCharge().mode().name().toLowerCase(Locale.ROOT);ticks=settings.cruiseCharge().ticks();cap=0;}
        if(strategy.equals("hybrid")||strategy.equals("bounded")){
            if((now-testStarted)/1e9<6){mode="accelerate";ticks=10;cap=configuredCap;}
            else if(distance<1500){mode="terminal";ticks=10;cap=configuredCap;}
            else{mode="cruise_fixed";ticks=fixedCharge;cap=0;}
        }
        if(!mode.equals(chargeMode)||ticks!=CHARGE_TICKS||cap!=RELEASE_BELOW_BPS){
            chargeMode=mode;CHARGE_TICKS=ticks;RELEASE_BELOW_BPS=cap;
            emit("charge_mode",Map.of("value",mode,"charge_ticks",ticks,"release_below_bps",cap,"remaining",distance));
        }
    }
    private void inspectAhead(double x,double y,double z,double vx,double vz,double speed)throws Exception{
        double dx=landX-x,dz=landZ-z,length=Math.hypot(dx,dz);if(length<1)return;
        double nx=dx/length,nz=dz/length;knownAhead=0;obstacleHeight=d(q(level,"getMinY"))-16;nearestObstacle=1e6;
        var upper=("bounded".equals(strategy)||"fixed_bounded".equals(strategy)||"capped_bounded".equals(strategy)||stagedCharging()||adaptiveCharging())?FlightBounds.upperSurface(y,previousVY,d(q(player,"getXRot")),d(q(level,"getMaxY")),length,descentDistance):java.util.OptionalDouble.empty();
        int boundedColumns=0;
        int horizon=(int)Math.ceil(Math.min(320,Math.max(160,stopDistance((speed+3)*20)+60)));
        for(int distance=4;distance<=horizon;distance++){
            double px=x+nx*distance,pz=z+nz*distance;
            boolean loaded=true;
            for(int side=-1;side<=1;side++){
                int bx=(int)Math.floor(px-nz*side),bz=(int)Math.floor(pz+nx*side);
                double height=Double.NaN;
                var live=liveSurface(bx,bz,y);if(live.isPresent())height=live.getAsDouble();
                if(!Double.isFinite(height)){
                    java.util.OptionalDouble cached=map.surfaceY(dimension,bx,bz);
                    if(cached.isPresent()&&Double.isFinite(cached.getAsDouble())&&cached.getAsDouble()>=d(q(level,"getMinY"))&&cached.getAsDouble()<=d(q(level,"getMaxY"))+1)height=cached.getAsDouble();
                }
                if(!Double.isFinite(height)&&upper.isPresent()){height=upper.getAsDouble();boundedColumns++;}
                if(!Double.isFinite(height)){loaded=false;break;}
                if(distance>=8){obstacleHeight=Math.max(obstacleHeight,height);if(height+4>y)nearestObstacle=Math.min(nearestObstacle,distance);}
            }
            if(!loaded)break;knownAhead=distance;
        }
        for(Object entity:(Iterable<?>)q(level,"entitiesForRendering")){
            if(entity==player)continue;
            double ex=d(q(entity,"getX"))-x,ez=d(q(entity,"getZ"))-z,forward=ex*nx+ez*nz,side=Math.abs(ex*nz-ez*nx);
            if(forward<4||forward>knownAhead||side>4)continue;
            Object bounds=q(entity,"getBoundingBox");double low=d(ClientAccess.field(bounds,"minY")),high=d(ClientAccess.field(bounds,"maxY"));
            if(high>y-2&&low<y+3){obstacleHeight=Math.max(obstacleHeight,high+2);nearestObstacle=Math.min(nearestObstacle,forward);}
        }
        emit("sensing",Map.of("known_ahead",knownAhead,"obstacle_height",obstacleHeight,"speed_bps",speed*20,"stopping_distance",stopDistance(speed*20),"feedback_latency_bound_ms",latencySeconds*1000,"bounded_columns",boundedColumns));
    }

    private void settleGround(double x,double z,double vx,double vz,double speed)throws Exception{
        ownGroundInputs=true;q(ClientAccess.field(options,"keyShift"),"setDown",true);
        double dx=landX-x,dz=landZ-z;
        if(speed>.15){dx=-vx;dz=-vz;}
        else if(Math.hypot(dx,dz)<arrivalRadius&&validDeparturePlatform(x,d(q(player,"getY")),z)){dx=0;dz=0;}
        double angle=Math.toRadians(d(q(player,"getYRot")));
        double forward=-Math.sin(angle)*dx+Math.cos(angle)*dz,left=Math.cos(angle)*dx+Math.sin(angle)*dz;
        q(ClientAccess.field(options,"keyUp"),"setDown",forward>.07);
        q(ClientAccess.field(options,"keyDown"),"setDown",forward<-.07);
        q(ClientAccess.field(options,"keyLeft"),"setDown",left>.07);
        q(ClientAccess.field(options,"keyRight"),"setDown",left<-.07);
    }
    private void cycle(int tick,int useTicks,boolean using,int charge)throws Exception{
        if(phase.equals("avoidance_level"))return;
        if(stagedCharging()){charge=chargeSettings().ticks();CHARGE_TICKS=charge;}
        if(releaseTick>=0){if(tick>=releaseTick+renewDelayTicks){releaseTick=-1;beginUse();}return;}
        double speed=Math.hypot(previousVX,previousVZ)*20;
        if(chargeReady(useTicks,using,charge)&&(RELEASE_BELOW_BPS<=0||speed<=RELEASE_BELOW_BPS)&&stopDistance(speed+60)<=knownAhead)release(tick,useTicks);
        else if(!using)beginUse();
    }
    private boolean chargeReady(int ticks,boolean using,int threshold){
        if(stagedCharging())threshold=chargeSettings().ticks();
        if(!adaptiveCharging())return using&&ticks>=threshold;
        long now=System.nanoTime();adaptiveCharge.using(using,now);
        return using&&adaptiveCharge.ready(ticks,now,FlightNetwork.CLOCK,stagedCharging()?chargeSettings().ticks():20);
    }
    private void speedNotice(String code,String text,long now)throws Exception{
        if(diagnostics.note(code,text,now))emit("speed_diagnostic",Map.of("code",code,"reason",text,"phase",phase,"horizontal_bps",speed(),"vertical_bps",previousVY*20,"rtt_ms",FlightNetwork.CLOCK.rttMillis(),"observed_tps",FlightNetwork.CLOCK.ticksPerSecond()));
    }
    private void updateSpeedDiagnostics(long now,double gap,double speed,double vertical,boolean using,int useTicks,boolean corrected)throws Exception{
        var clock=FlightNetwork.CLOCK;
        boolean slow=SpeedDiagnostics.slow(phase,(now-phaseStarted)/1e9,speed,peakSpeed);
        if(gap>=300)speedNotice("client_stall",String.format(Locale.ROOT,"客户端两次控制更新相隔 %.0f ms",gap),now);
        if(corrected)speedNotice("server_correction","收到服务端位置校正；可能改变速度",now);
        if(phase.equals("safety_brake")||phase.equals("safety_climb")||phase.equals("avoidance_level"))
            speedNotice("avoidance","obstacle".equals(avoidanceReason)?"前方有障碍：正在制动或越障":"前方区块未加载：暂停推进并制动",now);
        if(!slow)return;
        boolean explained=corrected||gap>=300;
        int fps=((Minecraft)mc).getFps();
        if(fps>0&&fps<20){speedNotice("low_fps","客户端帧率偏低："+fps+" FPS",now);explained=true;}
        if(!clock.measured()||!clock.fresh(now)||clock.ticksPerSecond()<16){
            speedNotice("clock",!clock.measured()?"尚未测得服务端时间推进":!clock.fresh(now)?"服务端时间包过期；也可能是客户端卡顿":String.format(Locale.ROOT,"观测时间推进 %.1f TPS（含收包抖动）",clock.ticksPerSecond()),now);explained=true;
        }
        if(clock.rttMillis()>250){speedNotice("rtt",String.format(Locale.ROOT,"游戏 RTT %.0f ms（也含客户端处理等待）",clock.rttMillis()),now);explained=true;}
        if(vertical>20){speedNotice("climbing","正在爬升：部分速度转为向上运动",now);explained=true;}
        if(knownAhead<stopDistance(speed+60)){speedNotice("boost_visibility","前方已知区块不足以安全加速：暂缓释放",now);explained=true;}
        else if(RELEASE_BELOW_BPS>0&&speed>RELEASE_BELOW_BPS){speedNotice("speed_cap","达到当前阶段速度门限：暂缓释放",now);explained=true;}
        else if(using&&(adaptiveCharging()&&adaptiveCharge.heldMillis(now)<chargeWaitMillis()||!adaptiveCharging()&&useTicks<CHARGE_TICKS)){
            speedNotice("charging",adaptiveCharging()?String.format(Locale.ROOT,"自适应蓄力：已等 %.0f / 估计 %.0f ms",adaptiveCharge.heldMillis(now),chargeWaitMillis()):"固定蓄力："+useTicks+" / "+CHARGE_TICKS+" tick",now);explained=true;
        }else if(!using&&useRequestTick>=0){speedNotice("use_ack","已请求使用三叉戟，尚未进入蓄力状态",now);explained=true;}
        if(lastReleaseNs>0&&!propulsionObserved&&(now-lastReleaseNs)/1e6>Math.max(800,clock.rttMillis()*2+200)){
            speedNotice("no_propulsion","释放后暂未观察到沿朝向的明显推进",now);explained=true;
        }
        if(!explained)speedNotice("unknown","巡航水平速度偏低，原因未确认；已记日志",now);
    }
    private void beginUse()throws Exception{
        if(restoreSlotAt>=0||(boolean)q(player,"isUsingItem"))return;
        if(useRequestTick>=0&&lastTick-useRequestTick<REQUEST_RETRY_TICKS)return;
        if(!(boolean)q(q(player,"getOffhandItem"),"isEmpty"))throw new IllegalStateException("Offhand item changed");
        q(useKey,"setDown",true);nativeUseDelay.setInt(mc,2);q(gameMode,"useItem",player,mainHand);useRequestTick=lastTick;
        emit("charge_request",Map.of("tick",lastTick,"hand","MAIN_HAND"));
    }
    private void release(int tick,int useTicks)throws Exception{
        {
            releaseVX=previousVX;releaseVY=previousVY;releaseVZ=previousVZ;
            double yaw=Math.toRadians(d(q(player,"getYRot"))),pitch=Math.toRadians(d(q(player,"getXRot")));
            releaseDX=-Math.sin(yaw)*Math.cos(pitch);releaseDY=-Math.sin(pitch);releaseDZ=Math.cos(yaw)*Math.cos(pitch);
            propulsionObserved=false;
            if(adaptiveCharging())adaptiveCharge.released(System.nanoTime());
        }
        q(useKey,"setDown",false);q(gameMode,"releaseUsingItem",player);useRequestTick=-1;releaseTick=tick;releases++;pendingImpulse=true;lastReleaseNs=System.nanoTime();
        emit("release",Map.of("tick",tick,"charge_ticks",useTicks,"release_count",releases,"mode",chargeMode,"known_ahead",knownAhead));
        if(renewDelayTicks==0&&phase.equals("cruise")){releaseTick=-1;beginUse();}
    }
    private void cancelUse(int tick)throws Exception{
        adaptiveCharge.cancel();
        if((boolean)q(player,"isUsingItem")||(boolean)q(useKey,"isDown")){select((originalSlot+1)%9);q(player,"stopUsingItem");restoreSlotAt=tick+2;}
        q(useKey,"setDown",false);releaseTick=-1;useRequestTick=-1;
    }
    private boolean cancelPendingUse(boolean using)throws Exception{
        if(using&&restoreSlotAt>=0){q(player,"stopUsingItem");return false;}
        return using;
    }
    private void select(int slot)throws Exception{
        q(inventory,"setSelectedSlot",slot);
        Object packet=ClientAccess.type("net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket").getConstructor(int.class).newInstance(slot);q(connection,"send",packet);
    }
    private void halt(String reason)throws Exception{
        if(!running)return;
        running=false;stopReason=reason;
        Exception cleanup=null;
        try{
            if(((Minecraft)mc).player==player){cancelUse(lastTick);select(originalSlot);}
        }catch(Exception error){cleanup=error;}
        try{
            q(useKey,"setDown",false);q(jumpKey,"setDown",false);
            if(ownGroundInputs)for(String key:List.of("keyShift","keyUp","keyDown","keyLeft","keyRight"))q(ClientAccess.field(options,key),"setDown",false);
            q(q(options,"inactivityFpsLimit"),"set",oldInactivityLimit);q(q(options,"framerateLimit"),"set",oldFramerateLimit);
            options.getClass().getField("pauseOnLostFocus").setBoolean(options,oldPauseOnLostFocus);nativeUseDelay.setInt(mc,oldUseDelay);
        }catch(Exception error){if(cleanup==null)cleanup=error;else cleanup.addSuppressed(error);}
        try{emit("end",Map.of("reason",reason,"elapsed_seconds",elapsed(),"releases",releases,"observed_impulses",confirmedBoosts,"target",List.of(landX,landY,landZ),"single_leg",true));}
        finally{
            try{if(writer!=null)writer.close();}
            finally{if(completed!=null)completed.accept(new Outcome(reason,elapsed(),reason.equals("landed"),targetValidated?target():null));}
        }
        if(cleanup!=null)throw cleanup;
    }
    private void setPhase(String value)throws Exception{
        phase=value;phaseStarted=System.nanoTime();
        if(stagedCharging())CHARGE_TICKS=chargeSettings().ticks();
        emit("phase",Map.of("value",value));
    }
    private void look(double yaw,double pitch)throws Exception{
        if(lastTick<0){q(player,"setYRot",(float)yaw);q(player,"setXRot",(float)pitch);lastCommandYaw=yaw;lastCommandPitch=pitch;}
        else lookSmooth(yaw,pitch,30,3);
    }
    private void lookSmooth(double yaw,double pitch,double yawRate,double pitchRate)throws Exception{
        double currentYaw=d(q(player,"getYRot")),currentPitch=d(q(player,"getXRot"));
        double nextYaw=currentYaw+clamp(wrap(yaw-currentYaw),-yawRate,yawRate);
        double nextPitch=currentPitch+clamp(pitch-currentPitch,-pitchRate,pitchRate);
        q(player,"setYRot",(float)nextYaw);q(player,"setXRot",(float)nextPitch);lastCommandYaw=nextYaw;lastCommandPitch=nextPitch;
    }
    private Object trident()throws Exception{return q(inventory,"getItem",originalSlot);}
    static boolean isGlider(Object item){
        return item instanceof net.minecraft.world.item.ItemStack stack&&stack.isDamageableItem()
            &&net.minecraft.world.entity.LivingEntity.canGlideUsing(stack,net.minecraft.world.entity.EquipmentSlot.CHEST);
    }
    private Object elytra()throws Exception{return q(player,"getItemBySlot",ClientAccess.type("net.minecraft.world.entity.EquipmentSlot").getField("CHEST").get(null));}
    private double yaw(double dx,double dz){return Math.toDegrees(Math.atan2(-dx,dz));}
    private double wrap(double value){return((value+180)%360+360)%360-180;}
    private double d(Object n){return((Number)n).doubleValue();}
    private double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
    private void emit(String kind,Map<String,?> values)throws Exception{
        var row=new LinkedHashMap<String,Object>();row.put("kind",kind);row.put("utc",Instant.now().toString());row.put("elapsed_seconds",(System.nanoTime()-started)/1e9);row.put("phase",phase);row.putAll(values);writer.write(ClientAccess.json(row));writer.newLine();writer.flush();
    }
    private Object q(Object target,String name,Object...args)throws Exception{
        String key=target.getClass().getName()+"#"+name+Arrays.toString(Arrays.stream(args).map(a->a==null?"null":a.getClass().getName()).toArray());
        Method found=METHODS.get(key);
        if(found==null)for(Method method:target.getClass().getMethods()){
            if(!method.getName().equals(name)||method.getParameterCount()!=args.length)continue;
            Class<?>[] parameters=method.getParameterTypes();boolean matches=true;
            for(int i=0;i<args.length;i++){Class<?> p=parameters[i];if(p.isPrimitive())p=p==boolean.class?Boolean.class:p==int.class?Integer.class:p==float.class?Float.class:p==double.class?Double.class:p==long.class?Long.class:p;if(args[i]!=null&&!p.isInstance(args[i]))matches=false;}
            if(matches){found=method;found.setAccessible(true);METHODS.put(key,found);break;}
        }
        if(found==null)throw new NoSuchMethodException(target.getClass().getName()+"."+name);
        return found.invoke(target,args);
    }
}
