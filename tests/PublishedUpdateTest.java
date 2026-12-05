package dev.cloudflight;
import java.net.*;import java.net.http.*;import java.security.*;import java.util.*;
/** Download a published update using the same transport as the game, with normal system trust. */
public final class PublishedUpdateTest {
 public static void main(String[] args)throws Exception {
  var http=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
  byte[] bytes=HubUpdateTransport.fetch(http,URI.create(args[0]),Integer.parseInt(args[1]));
  String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  if(!hash.equals(args[2]))throw new AssertionError("Published update bytes differ from validated build");
  System.out.println("PUBLISHED_UPDATE_TRANSPORT_OK bytes="+bytes.length+" sha256="+hash);
 }
}
