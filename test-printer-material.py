from pathlib import Path
import os,subprocess
root=Path(__file__).resolve().parent
target=os.environ.get('HUB_MC_TARGET','26.3')
compiled=root/('build' if target=='26.3' else 'build/26.1.2')
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip()
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
out=root/'build/test-printer-material'/target
out.mkdir(parents=True,exist_ok=True)
sources=[root/'src/main/java/dev/cloudflight/mixin/NativePrinterMaterialMixin.java',root/'src/main/java/dev/cloudflight/building/GhastWorkMaterials.java',*sorted((root/'src/test/printer-material').rglob('*.java'))]
subprocess.run([str(java/'javac'),'-proc:none','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.PrinterMaterialTest'],check=True)
