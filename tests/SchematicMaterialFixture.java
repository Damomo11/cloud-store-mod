import java.nio.file.*;import java.lang.reflect.*;
import net.fabricmc.api.EnvType;import net.fabricmc.loader.impl.launch.knot.Knot;
/** A synthetic singleton supplies a null player to Litematica's material counter; no client constructor runs. */
public final class SchematicMaterialFixture {
 public static void main(String[] args)throws Exception {
  Path file=Path.of(args[0]);ClassLoader loader=new Knot(EnvType.CLIENT).init(java.util.Arrays.copyOfRange(args,1,args.length));
  Class.forName("net.minecraft.SharedConstants",true,loader).getMethod("tryDetectVersion").invoke(null);
  Class.forName("net.minecraft.server.Bootstrap",true,loader).getMethod("bootStrap").invoke(null);
  Class<?> mc=Class.forName("net.minecraft.client.Minecraft",true,loader);
  Class<?> unsafeType=Class.forName("sun.misc.Unsafe");Field f=unsafeType.getDeclaredField("theUnsafe");f.setAccessible(true);Object unsafe=f.get(null);
  Object singleton=unsafeType.getMethod("allocateInstance",Class.class).invoke(unsafe,mc);
  Field instance=java.util.Arrays.stream(mc.getDeclaredFields()).filter(field->Modifier.isStatic(field.getModifiers())&&field.getType()==mc).findFirst().orElseThrow();instance.setAccessible(true);instance.set(null,singleton);
  Field gameDir=mc.getDeclaredField("gameDirectory");gameDir.setAccessible(true);gameDir.set(singleton,gameDir.getType()==Path.class?file.getParent():file.getParent().toFile());
  Class<?> registries=Class.forName("net.minecraft.core.registries.BuiltInRegistries",true,loader);
  Class<?> vanilla=Class.forName("net.minecraft.data.registries.VanillaRegistries",true,loader);
  Object lookup;
  try{lookup=vanilla.getMethod("createLookup").invoke(null);}catch(NoSuchMethodException newer){Object world=vanilla.getMethod("createWorldLookup").invoke(null);Method reload=java.util.Arrays.stream(vanilla.getMethods()).filter(m->m.getName().equals("createReloadableLookup")).findFirst().orElseThrow();lookup=reload.invoke(null,world);}
  Object initializers=registries.getField("DATA_COMPONENT_INITIALIZERS").get(null);
  Method build=java.util.Arrays.stream(initializers.getClass().getMethods()).filter(m->m.getName().equals("build")).findFirst().orElseThrow();
  for(Object pending:(Iterable<?>)build.invoke(initializers,lookup)){Method apply=pending.getClass().getMethod("apply");apply.setAccessible(true);apply.invoke(pending);}
  Object rootRegistry=registries.getField("REGISTRY").get(null);
  Class<?> registryAccess=Class.forName("net.minecraft.core.RegistryAccess",true,loader);
  Method from=java.util.Arrays.stream(registryAccess.getMethods()).filter(m->m.getName().equals("fromRegistryOfRegistries")).findFirst().orElseThrow();
  Object registry=from.invoke(null,rootRegistry);Object frozen=registryAccess.getMethod("freeze").invoke(registry);
  Class<?> worldHandler=Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler",true,loader);
  Object handler=worldHandler.getField("INSTANCE").get(null);
  for(Method method:worldHandler.getMethods())if(method.getName().equals("setDynamicRegistryManager"))method.invoke(handler,frozen);
  Class<?> schematic=Class.forName("fi.dy.masa.litematica.schematic.LitematicaSchematic",true,loader);
  Method raw=schematic.getDeclaredMethod("readDataFromFile",Path.class);raw.setAccessible(true);Object data=raw.invoke(null,file);
  Constructor<?> constructor=schematic.getDeclaredConstructor(Path.class);constructor.setAccessible(true);Object model=constructor.newInstance(file);
  Method decode=schematic.getDeclaredMethod("readFromData",data.getClass());decode.setAccessible(true);decode.invoke(model,data);
  Class<?> materials=Class.forName("dev.cloudflight.schematic.SchematicMaterials",true,loader);
  Object result=materials.getMethod("read",Path.class,boolean.class).invoke(null,file,false);
  if(!result.equals(java.util.Map.of("minecraft:stone",1L)))throw new AssertionError("Wrong local material count: "+result);
  if(net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("litematica-printer"))throw new AssertionError("Fixture must prove import without a printer");
  System.out.println("SCHEMATIC_LOCAL_PARSE_OK "+result+"; no Minecraft constructor or window started");System.exit(0);
 }
}
