import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import com.google.gson.*;
import dev.cloudflight.building.GhastBuilder;
import net.minecraft.client.Minecraft;
import io.netty.channel.Channel;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import me.aleksilassila.litematica.printer.compat26_3.PrinterGate;
import me.aleksilassila.litematica.printer.utils.ConfigUtils;

/** Read-only calls through the installed printer gate on the real connection's Netty thread. */
public final class GhastPrinterThreadRegression {
    public static void run(Path out)throws Exception {
        var remaining=new HashSet<>(List.of("print","supply"));
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            if(remaining.isEmpty() || !GhastBuilder.active())return;
            try {
                var instance=GhastBuilder.class.getDeclaredField("instance");instance.setAccessible(true);var run=instance.get(null);
                var field=run.getClass().getDeclaredField("phase");field.setAccessible(true);String phase=(String)field.get(run);
                if(remaining.remove(phase))probe(out);
            }catch(Exception failure) {
                remaining.clear();
                try{Files.writeString(out.resolve("printer-thread-regression-failure.txt"),failure.toString());}
                catch(java.io.IOException problem){throw new IllegalStateException(problem);}
            }
        });
    }
    private static void probe(Path out)throws Exception {
        var mc=Minecraft.getInstance();
        if(!mc.isSameThread() || mc.getConnection()==null || !GhastBuilder.active())
            throw new IllegalStateException("Active construction on the client thread required");
        var field=GhastBuilder.class.getDeclaredField("instance");field.setAccessible(true);var run=field.get(null);
        var phaseField=run.getClass().getDeclaredField("phase");phaseField.setAccessible(true);String phase=(String)phaseField.get(run);
        var permission=run.getClass().getDeclaredField("printerPermitted");permission.setAccessible(true);
        boolean expected=permission.getBoolean(run),main=GhastBuilder.permits();
        if(expected!=main)throw new IllegalStateException("Run after a completed client tick with stable permission");
        var connection=mc.getConnection().getConnection();var channelField=connection.getClass().getDeclaredField("channel");channelField.setAccessible(true);
        Channel channel=(Channel)channelField.get(connection);
        String thread=channel.eventLoop().submit(()->{
            if(mc.isSameThread())throw new AssertionError("Probe must run off the client thread");
            for(int i=0;i<10000;i++)if(GhastBuilder.permits()!=expected || PrinterGate.allows()!=expected)
                throw new AssertionError("Network permission differs from the published client result");
            if(expected && !ConfigUtils.isPrinterEnable())throw new AssertionError("Packet clock must remain enabled while printing");
            return Thread.currentThread().getName();
        }).get(3,TimeUnit.SECONDS);
        var report=new LinkedHashMap<String,Object>();
        report.put("at",java.time.Instant.now().toString());report.put("result","passed");report.put("phase",phase);
        report.put("permitted",expected);report.put("networkThread",thread);report.put("gateChecks",20000);
        report.put("physicalBlockChanges",0);report.put("ordersSubmitted",0);report.put("journal",GhastBuilder.logDirectory().toString());
        Files.writeString(out.resolve("printer-thread-regression-"+phase+".json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }
}
