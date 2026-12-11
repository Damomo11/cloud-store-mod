import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.impl.launch.knot.Knot;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class PrinterBackendLink {
    static ClassNode node(byte[] bytes){var result=new ClassNode();new ClassReader(bytes).accept(result,0);return result;}
    static Object value(AnnotationNode annotation,String key){
        int index=annotation.values==null?-1:annotation.values.indexOf(key);return index<0?List.of():annotation.values.get(index+1);
    }
    static void audit(ClassLoader loader,Path root,boolean emt)throws Exception{
        int callbacks=0,mixins=0;
        var independent=Set.of("NativePrinterBlockItemAccessor","NativePrinterPacketsMixin","NativePrinterUsePacketMixin","NativePrinterBatchRenderMixin");
        var list=JsonParser.parseString(Files.readString(root.resolve("muyu-flight.mixins.json"))).getAsJsonObject().getAsJsonArray("client");
        for(var element:list){
            var name=element.getAsString();if(!name.startsWith("NativePrinter") && !name.equals("GhastMiningGuardMixin"))continue;
            if(!emt && !independent.contains(name))continue;
            var source=node(Files.readAllBytes(root.resolve("dev/cloudflight/mixin/"+name+".class")));
            var mixin=source.invisibleAnnotations.stream().filter(annotation->annotation.desc.endsWith("/Mixin;")).findFirst().orElseThrow();
            var owners=new ArrayList<String>();
            for(var type:(List<?>)value(mixin,"value"))owners.add(((Type)type).getClassName());
            for(var target:(List<?>)value(mixin,"targets"))owners.add((String)target);
            var hooks=new HashSet<String>();
            for(var owner:owners){
                Class.forName(owner,false,loader).getDeclaredMethods();
                var target=node(Files.readAllBytes(Path.of(".mixin.out/class",owner.replace('.','/')+".class")));
                for(var handler:source.methods){
                    if(handler.visibleAnnotations==null)continue;
                    for(var annotation:handler.visibleAnnotations){
                        if(annotation.desc.endsWith("/Invoker;")){
                            if(!target.interfaces.contains(source.name) || target.methods.stream().noneMatch(method->method.name.equals(handler.name) && method.desc.equals(handler.desc)))throw new AssertionError(name+" missing invoker");
                            hooks.add(handler.name);continue;
                        }
                        if(!(value(annotation,"method") instanceof List<?> selectors) || selectors.isEmpty())continue;
                        boolean calls=false;
                        for(var method:target.methods)if(selectors.contains(method.name) || selectors.contains(method.name+method.desc)){
                            for(var instruction:method.instructions)if(instruction instanceof MethodInsnNode call && call.owner.equals(target.name)
                                    && call.name.endsWith("$"+handler.name) && call.desc.equals(handler.desc))calls=true;
                        }
                        if(calls)hooks.add(handler.name);
                        else if(!Integer.valueOf(0).equals(value(annotation,"require")))throw new AssertionError(owner+" does not call "+name+"."+handler.name+handler.desc);
                    }
                }
            }
            for(var method:source.methods)if(method.visibleAnnotations!=null && method.visibleAnnotations.stream().anyMatch(annotation->
                    annotation.desc.endsWith("/Invoker;") || annotation.values!=null && annotation.values.contains("method")) && !hooks.contains(method.name))throw new AssertionError("Dead hook: "+name+"."+method.name);
            if(hooks.isEmpty())throw new AssertionError("No audited hooks: "+name);
            mixins++;callbacks+=hooks.size();System.out.println(name+" "+hooks);
        }
        System.out.println("MIXIN_CALLS_OK mixins="+mixins+" handlers="+callbacks);
    }
    static void guides(ClassLoader loader)throws Exception{
        var base="me.aleksilassila.litematica.printer.guide.";var names=new TreeSet<String>();names.add(base+"DefaultGuide");
        for(var root:FabricLoader.getInstance().getModContainer("litematica-printer").orElseThrow().getRootPaths()){
            try(var files=Files.list(root.resolve(base.replace('.','/')+"guides"))){
                for(var path:files.toList()){
                    var file=path.getFileName().toString();if(file.endsWith("Guide.class") && !file.contains("$"))names.add(base+"guides."+file.substring(0,file.length()-6));
                }
            }
        }
        if(names.size()!=52)throw new AssertionError("Unexpected EMT guide set: "+names);
        for(var name:names){var type=Class.forName(name,false,loader);type.getDeclaredMethods();type.getDeclaredConstructors();type.getDeclaredFields();}
        System.out.println("GUIDES_LINK_OK count="+names.size());
    }
    public static void main(String[] args)throws Exception{
        var loader=new Knot(EnvType.CLIENT).init(args);var fabric=FabricLoader.getInstance();
        boolean emt=fabric.isModLoaded("litematica-printer");var root=fabric.getModContainer("flight_console_runtime").orElseThrow().getRootPaths().getFirst();
        audit(loader,root,emt);
        if(emt)guides(loader);
        Class.forName("dev.cloudflight.building."+(emt?"EmtBackendTest":"NativeBackendTest"),true,loader).getMethod("main",String[].class).invoke(null,(Object)new String[0]);
        System.out.println("BACKEND_OK emt="+emt+"; no Minecraft client started");System.exit(0);
    }
}
