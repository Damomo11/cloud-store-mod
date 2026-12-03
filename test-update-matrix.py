#!/usr/bin/env python3
"""Exercise real update package validation against universal and incompatible metadata."""
from pathlib import Path
import subprocess,json
root=Path(__file__).resolve().parent
work=root/'build/universal/update-matrix-test';work.mkdir(parents=True,exist_ok=True)
(work/'UpdateMatrixTest.java').write_text(r'''
package dev.cloudflight;
import java.nio.file.*;import java.lang.reflect.*;import com.google.gson.*;import java.util.zip.*;
public final class UpdateMatrixTest {
 public static void main(String[] args)throws Exception {
  var validate=HubUpdater.class.getDeclaredMethod("validateJar",Path.class,String.class);validate.setAccessible(true);
  int checks=0;
  for(String versions:new String[]{"\\\""+BuildTarget.MINECRAFT+"\\\"","[\\\"1.21\\\",\\\"26.1.2\\\",\\\"26.3\\\"]","[\\\"9.99\\\"]","\\\"*\\\"","null","123"}) {
   versions=versions.replace("\\\"","\"");
   var value=JsonParser.parseString(versions);boolean expected=checks<2;
   if(HubUpdater.supportsMinecraft(value)!=expected)throw new AssertionError("Wrong manifest compatibility: "+versions);
   Path path=Files.createTempFile("update-matrix-",".jar");
   try(var zip=new ZipOutputStream(Files.newOutputStream(path))){zip.putNextEntry(new ZipEntry("fabric.mod.json"));zip.write(("{\"id\":\"flight_console\",\"version\":\"0.10.0\",\"depends\":{\"minecraft\":"+versions+"}}").getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}
   try{validate.invoke(null,path,"0.10.0");if(!expected)throw new AssertionError("Incompatible jar accepted");}
   catch(InvocationTargetException e){if(expected||!(e.getCause() instanceof java.io.IOException))throw e;}
   Files.delete(path);checks++;
  }
  validate.invoke(null,Path.of(args[0]),args[1]);
  System.out.println("Passed universal jar, explicit version membership and wrong-game rejection checks: "+(checks+1));
 }
}
''')
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
for game in ['26.1.2','26.3']:
 base=root/'build/universal/native'/game
 cp=str(base/'classes')+':'+(base/'classpath.txt').read_text()
 out=work/game;out.mkdir(exist_ok=True)
 sources=[root/'src/main/java/dev/cloudflight/HubUpdater.java',work/'UpdateMatrixTest.java',*sorted((root/'src/test/updater').rglob('*.java')),root/'src/test/login/dev/cloudflight/FlightClient.java']
 subprocess.run([str(java/'javac'),'--release','25','-encoding','UTF-8','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
 subprocess.run([str(java/'java'),'-cp',str(out)+':'+cp,'dev.cloudflight.UpdateMatrixTest',json.loads((root/'build/universal/build-receipt.json').read_text())['jar'],json.loads((root/'build/universal/build-receipt.json').read_text())['version']],check=True)
