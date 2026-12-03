package net.fabricmc.loader.api;
/** Numeric release versions for this lifecycle fixture; Fabric's signed package cannot mix with unsigned stubs. */
public record Version(String value) implements Comparable<Version> {
 public static Version parse(String text){if(!text.matches("\\d+(\\.\\d+)*"))throw new IllegalArgumentException(text);return new Version(text);}
 public String getFriendlyString(){return value;}
 public int compareTo(Version other){var a=value.split("\\.");var b=other.value.split("\\.");for(int i=0;i<Math.max(a.length,b.length);i++){int n=Integer.compare(i<a.length?Integer.parseInt(a[i]):0,i<b.length?Integer.parseInt(b[i]):0);if(n!=0)return n;}return 0;}
}
