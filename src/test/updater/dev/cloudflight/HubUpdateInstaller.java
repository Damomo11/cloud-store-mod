package dev.cloudflight;
import java.nio.file.Path;import java.io.*;
/** Counts launches without starting any real installer. */
public class HubUpdateInstaller {
 public static int launches;
 static Process launch(Path plan){launches++;return new Process(){
  public OutputStream getOutputStream(){return OutputStream.nullOutputStream();}public InputStream getInputStream(){return InputStream.nullInputStream();}public InputStream getErrorStream(){return InputStream.nullInputStream();}
  public int waitFor(){return 0;}public int exitValue(){throw new IllegalThreadStateException();}public void destroy(){}public boolean isAlive(){return true;}
 };}
}
