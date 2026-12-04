package dev.cloudflight;

import dev.cloudflight.building.GhastPrinter;
import java.util.*;
import me.aleksilassila.litematica.printer.config.Configs;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

/** Inject a settings-restore failure after the old work switch has been restored to true. */
public final class GhastPrinterStopTest {
    private static void field(Object owner,String name,Object value)throws Exception{
        var f=GhastPrinter.class.getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        Class.forName("me.aleksilassila.litematica.printer.config.Configs");
        var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);
        var printer=(GhastPrinter)((sun.misc.Unsafe)f.get(null)).allocateInstance(GhastPrinter.class);
        if(Arrays.stream(GhastPrinter.class.getDeclaredFields()).anyMatch(value->value.getName().equals("gate")))field(printer,"gate",Map.of());
        field(printer,"booleans",Map.of(Configs.Core.WORK_SWITCH,true));
        field(printer,"options",new LinkedHashMap<>(){
            @Override public void forEach(java.util.function.BiConsumer action){throw new IllegalStateException("injected restore failure");}
        });
        field(printer,"integers",Map.of());Configs.Core.WORK_SWITCH.setBooleanValue(true);
        try{printer.close();throw new AssertionError("restore failure was swallowed");}
        catch(IllegalStateException expected){if(!expected.getMessage().equals("injected restore failure"))throw expected;}
        if(Configs.Core.WORK_SWITCH.getBooleanValue())throw new AssertionError("printer stayed active after settings restore failed");
        printer.close();
        if(Configs.Core.WORK_SWITCH.getBooleanValue())throw new AssertionError("repeated stop restarted printer");
        System.out.println("Passed injected restore failure: original exception preserved, printer disabled, repeated stop safe");
    }
}
