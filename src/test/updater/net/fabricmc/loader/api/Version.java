package net.fabricmc.loader.api;
/** Stable and beta lifecycle fixtures. Fabric's signed package cannot mix with unsigned stubs. */
public record Version(String value) implements Comparable<Version> {
 public static Version parse(String text){if(!text.matches("\\d+(\\.\\d+)*(-beta\\.[1-9]\\d*)?"))throw new IllegalArgumentException(text);return new Version(text);}
 public String getFriendlyString(){return value;}
 public int compareTo(Version other){
  String[] left=value.split("-beta\\."),right=other.value.split("-beta\\.");
  String[] a=left[0].split("\\."),b=right[0].split("\\.");
  for(int i=0;i<Math.max(a.length,b.length);i++){
   int n=Integer.compare(i<a.length?Integer.parseInt(a[i]):0,i<b.length?Integer.parseInt(b[i]):0);
   if(n!=0)return n;
  }
  if(left.length!=right.length)return Integer.compare(right.length,left.length);
  return left.length==1?0:Integer.compare(Integer.parseInt(left[1]),Integer.parseInt(right[1]));
 }
}
