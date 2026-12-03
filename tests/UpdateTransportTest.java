package dev.cloudflight;
import java.net.*;import java.net.http.*;import java.time.*;
public final class UpdateTransportTest {
 private static int count;
 private static void check(boolean ok,String message){count++;if(!ok)throw new AssertionError(message);}
 public static void main(String[] args)throws Exception {
  var github=URI.create("https://github.com/Damomo11/cloud-store-mod/releases/download/tslhub-updates/latest.json");
  check(HubUpdateTransport.redirect(github,"https://release-assets.githubusercontent.com/github-production-release-asset/test?signature=fixture").getHost().equals("release-assets.githubusercontent.com"),"Official CDN redirect accepted");
  check(HubUpdateTransport.redirect(github,"/Damomo11/cloud-store-mod/releases/download/test/file.jar").getHost().equals("github.com"),"Relative GitHub redirect accepted");
  for(String url:new String[]{"http://release-assets.githubusercontent.com/a","https://github.com.attacker.example/a","https://release-assets.githubusercontent.com:8443/a","https://user@github.com/a","https://github.com/a#fragment","https://example.com/a"}) {
   try{HubUpdateTransport.redirect(github,url);throw new AssertionError("Unsafe redirect accepted");}catch(java.io.IOException expected){count++;}
  }
  try{HubUpdateTransport.redirect(URI.create("https://example.com/a"),github.toString());throw new AssertionError("Unrelated source may redirect");}catch(java.io.IOException expected){count++;}
  var http=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(3)).build();
  String base=args[0];
  check(new String(HubUpdateTransport.fetch(http,URI.create(base+"/ok"),4)).equals("test"),"HTTPS body downloaded exactly");
  for(String path:new String[]{"/large","/error","/redirect"})try{HubUpdateTransport.fetch(http,URI.create(base+path),4);throw new AssertionError("Invalid response accepted");}catch(java.io.IOException expected){count++;}
  long start=System.nanoTime();
  try{HubUpdateTransport.fetch(http,URI.create(base+"/slow"),4,Duration.ofMillis(250));throw new AssertionError("Slow body accepted");}catch(HttpTimeoutException expected){count++;}
  check(System.nanoTime()-start<Duration.ofSeconds(3).toNanos(),"Body deadline is bounded");
  if(args.length>1) {
   byte[] manifest=HubUpdateTransport.fetch(http,URI.create(args[1]),64000);
   check(new String(manifest,java.nio.charset.StandardCharsets.UTF_8).contains("flight_console"),"Real GitHub manifest follows verified redirects");
  }
  System.out.println("Passed "+count+" HTTPS update, CDN redirect, response limit and body deadline checks");
 }
}
