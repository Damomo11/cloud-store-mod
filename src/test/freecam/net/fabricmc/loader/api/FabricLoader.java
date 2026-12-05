package net.fabricmc.loader.api;import java.util.*;
public class FabricLoader {private static final FabricLoader INSTANCE=new FabricLoader();public final Set<String> mods=new HashSet<>();public static FabricLoader getInstance(){return INSTANCE;}public boolean isModLoaded(String id){return mods.contains(id);}}
