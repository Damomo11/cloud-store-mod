package net.fabricmc.loader.api;
import java.nio.file.Path;import java.util.*;
/** Offline metadata fixture; never touches a real Fabric game. */
public class FabricLoader {
 public static String version="0.8.9";public static Path origin;
 public static FabricLoader getInstance(){return new FabricLoader();}
 public Optional<Container> getModContainer(String id){return Optional.of(new Container());}
 public static class Container {public Metadata getMetadata(){return new Metadata();}public Origin getOrigin(){return new Origin();}}
 public static class Metadata {public Version getVersion(){try{return Version.parse(version);}catch(Exception e){throw new AssertionError(e);}}}
 public static class Origin {public List<Path> getPaths(){return List.of(origin);}}
}
