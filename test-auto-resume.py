from pathlib import Path
from test_targets import compiled_target
import os,subprocess
root=Path(__file__).resolve().parent;target=os.environ.get('HUB_MC_TARGET','26.3')
compiled=compiled_target(target)
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip()
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
out=root/'build/test-auto-resume'/target;out.mkdir(parents=True,exist_ok=True)
sources=[*sorted((root/'src/test/auto-resume').rglob('*.java')),*[root/'src/main/java/dev/cloudflight/building'/name for name in ['BuildAutoResume.java','BuildResumeWait.java','BuildProjectData.java','BuildCheckCache.java']]]
subprocess.run([str(java/'javac'),'-proc:none','--release','25','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.AutoResumeTest'],check=True)
