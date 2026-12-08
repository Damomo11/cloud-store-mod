package net.minecraft.client;
public final class Minecraft {
    public Object connection=new Object();public Player player=new Player();public World level=new World();
    public Object getConnection(){return connection;}
    public static final class Player {public net.minecraft.world.phys.AABB getBoundingBox(){return new net.minecraft.world.phys.AABB(0,0,0,1,2,1);}}
    public static final class World {
        public <T> java.util.List<T> getEntitiesOfClass(Class<T> type,net.minecraft.world.phys.AABB bounds,java.util.function.Predicate<T> filter){return java.util.List.of();}
    }
}
