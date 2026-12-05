package fi.dy.masa.litematica.schematic.placement;
public final class SchematicPlacement {
 public String getName(){return "测试投影";}public boolean isEnabled(){return true;}public net.minecraft.core.BlockPos getOrigin(){return new net.minecraft.core.BlockPos(0,64,0);}public java.nio.file.Path getSchematicFile(){return java.nio.file.Path.of("test.litematic");}
}
