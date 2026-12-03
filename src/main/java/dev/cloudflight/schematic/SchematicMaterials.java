package dev.cloudflight.schematic;

import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

/** Optional local Litematica access. No schematic file is sent to the warehouse. */
public final class SchematicMaterials {
    private SchematicMaterials() {}
    public static Path directory() {
        if (FabricLoader.getInstance().isModLoaded("litematica")) try {
            Object value = type("data.DataManager").getMethod("getSchematicsBaseDirectory").invoke(null);
            return value instanceof Path p ? p : ((java.io.File)value).toPath();
        } catch (ReflectiveOperationException error) { throw new IllegalStateException("无法读取投影目录", error); }
        return FabricLoader.getInstance().getGameDir().resolve("schematics");
    }
    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName("fi.dy.masa.litematica."+name, true, SchematicMaterials.class.getClassLoader());
    }
    private static Object fileArgument(Class<?> kind, Path path) { return kind==java.io.File.class ? path.toFile() : path; }
    public static Map<String,Long> read(Path path, boolean onlyMissing) throws Exception {
        if (!FabricLoader.getInstance().isModLoaded("litematica")) throw new IllegalStateException("本地材料解析需要启用 Litematica，无需安装打印器");
        if (!Files.isRegularFile(path) || !Files.isReadable(path) || Files.size(path)>5_000_000) throw new IllegalArgumentException("请选择小于 5 MB 的可读原理图文件");
        String name=path.getFileName().toString().toLowerCase(Locale.ROOT);
        Object schematic=null;
        if(name.endsWith(".litematic")) {
            for(Method method:type("schematic.LitematicaSchematic").getMethods())
                if(method.getName().equals("createFromFile") && method.getParameterCount()==2) {
                    schematic=method.invoke(null,fileArgument(method.getParameterTypes()[0],path.getParent()),path.getFileName().toString());break;
                }
        } else {
            String methodName=name.endsWith(".schem")?"convertSpongeSchematicToLitematicaSchematic":name.endsWith(".schematic")?"convertSchematicaSchematicToLitematicaSchematic":name.endsWith(".nbt")?"convertStructureToLitematicaSchematic":"";
            for(Method method:type("util.WorldUtils").getMethods())if(method.getName().equals(methodName) && method.getParameterCount()==(name.endsWith(".schematic")?4:2)) {
                Object folder=fileArgument(method.getParameterTypes()[0],path.getParent());
                schematic=name.endsWith(".schematic")?method.invoke(null,folder,path.getFileName().toString(),false,null):method.invoke(null,folder,path.getFileName().toString());break;
            }
        }
        if(schematic==null)throw new IllegalArgumentException("Litematica 无法读取此原理图，或当前版本不支持该格式");
        Object list=type("materials.MaterialListSchematic").getConstructor(schematic.getClass(),boolean.class).newInstance(schematic,true);
        var required=new LinkedHashMap<String,Long>();
        for(Object entry:(Iterable<?>)list.getClass().getMethod("getMaterialsAll").invoke(list)) {
            ItemStack stack=(ItemStack)entry.getClass().getMethod("getStack").invoke(entry);
            long amount=((Number)entry.getClass().getMethod("getCountTotal").invoke(entry)).longValue();
            if(!stack.isEmpty() && amount>0)required.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),amount,Math::addExact);
        }
        if(onlyMissing) {
            var mc=Minecraft.getInstance();if(mc.player==null)throw new IllegalStateException("请先进入游戏");
            var have=new HashMap<String,Long>();var inventory=mc.player.getInventory();
            for(int i=0;i<inventory.getContainerSize();i++) {
                ItemStack stack=inventory.getItem(i);count(have,stack);
                var container=stack.get(DataComponents.CONTAINER);
                if(container!=null)container.nonEmptyItemCopyStream().forEach(inner->count(have,inner));
            }
            required.replaceAll((id,amount)->Math.max(0,amount-have.getOrDefault(id,0L)));
            required.values().removeIf(n->n==0);
        }
        return required;
    }
    private static void count(Map<String,Long> target,ItemStack stack) {
        if(!stack.isEmpty())target.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),(long)stack.getCount(),Math::addExact);
    }
}
