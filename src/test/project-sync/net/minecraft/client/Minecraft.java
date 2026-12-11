package net.minecraft.client;
/** Main-thread handoff only; no game is started. */
public final class Minecraft {
    private static final Minecraft INSTANCE=new Minecraft();
    private final java.util.Queue<Runnable> queue=new java.util.concurrent.ConcurrentLinkedQueue<>();
    public static Minecraft getInstance(){return INSTANCE;}
    public void execute(Runnable work){queue.add(work);}
    public void drain(){Runnable work;while((work=queue.poll())!=null)work.run();}
}
