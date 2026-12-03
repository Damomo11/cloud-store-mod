from pathlib import Path
import subprocess
import zipfile

root=Path(__file__).resolve().parents[1]
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
classes=root/'build/check-classes'
classes.mkdir(parents=True,exist_ok=True)
cp=str(root/'build/classes')+':'+(root/'build/classpath.txt').read_text()
subprocess.run([str(java/'javac'),'--release','25','-encoding','UTF-8','-cp',cp,'-d',str(classes),str(root/'dev/MuyuCheckAgent.java'),str(root/'dev/UiCheck.java')],check=True)
with zipfile.ZipFile(root/'build/muyu-check-agent.jar','w') as z:
    z.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\nAgent-Class: MuyuCheckAgent\n\n')
    for path in classes.glob('MuyuCheckAgent*.class'):z.write(path,path.name)
with zipfile.ZipFile(root/'build/ui-check.jar','w') as z:
    for path in (classes/'dev/cloudflight/check').rglob('*.class'):z.write(path,path.relative_to(classes))
print('Built developer-only UI checks and attach agent')
