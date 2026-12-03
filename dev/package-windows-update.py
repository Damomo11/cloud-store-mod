"""Package the built mod, sources, reversible installer and idle-only UI checks for the user's PCL instance."""
from pathlib import Path
import hashlib
import json
import shutil
import subprocess
import zipfile

root=Path(__file__).resolve().parents[1]
version=json.loads((root/'src/main/resources/fabric.mod.json').read_text())['version']
jar=root/f'dist/muyu-hub-{version}+mc26.3.jar'
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
stage=root/f'build/windows-update/{version}'
if stage.exists(): shutil.rmtree(stage)
checks=stage/'checks/build'
checks.mkdir(parents=True)
shutil.copy2(jar,stage/jar.name)
shutil.copy2(root/'build/ui-check.jar',checks/'ui-check.jar')
source=(root/'dev/MuyuCheckAgent.java').read_text().replace('MuyuCheckAgent','MuyuWindowsCheckAgent')
source=source.replace('/Users/kaijimima1234/Minecraft/flight-console',f'D:/Other/EXE/muyu-update/{version}/checks')
source=source.replace('/Users/kaijimima1234/Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft','D:/Other/EXE/.minecraft/versions/26.3-Fabric 0.20.1')
source=source.replace('Files.setPosixFilePermissions(transfer,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));','if(transfer.getFileSystem().supportedFileAttributeViews().contains("posix"))Files.setPosixFilePermissions(transfer,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));')
(stage/'checks/MuyuWindowsCheckAgent.java').write_text(source)
attach='''import com.sun.tools.attach.VirtualMachine;
public class AttachCheck {
    public static void main(String[] args)throws Exception{
        VirtualMachine vm=VirtualMachine.attach(args[0]);
        try{vm.loadAgent(args[1],args[2]);}finally{vm.detach();}
    }
}
'''
(stage/'checks/AttachCheck.java').write_text(attach)
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
classes=checks/'classes';classes.mkdir()
subprocess.run([str(java/'javac'),'--release','25','-encoding','UTF-8','-d',str(classes),str(stage/'checks/MuyuWindowsCheckAgent.java'),str(stage/'checks/AttachCheck.java')],check=True)
with zipfile.ZipFile(checks/'windows-check-agent.jar','w') as archive:
    archive.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\nAgent-Class: MuyuWindowsCheckAgent\n\n')
    for path in classes.glob('MuyuWindowsCheckAgent*.class'): archive.write(path,path.name)
shutil.copytree(root/'src',stage/'source/src')
shutil.copytree(root/'dev',stage/'source/dev')
for name in ('README.md','build.py','test.py','installer.py','test-installer.py'):shutil.copy2(root/name,stage/'source'/name)
installer=r'''$ErrorActionPreference='Stop'
$instance='D:\Other\EXE\.minecraft\versions\26.3-Fabric 0.20.1'
$sourceJar=Join-Path $PSScriptRoot '__JAR__'
$expected='__HASH__'
if ((Get-FileHash -LiteralPath $sourceJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {throw 'Update JAR hash mismatch'}
if (@(Get-Process java,javaw -ErrorAction SilentlyContinue).Count -gt 0) {throw 'Close Minecraft before installing. No files were changed.'}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$mods=Join-Path $instance 'mods'
if (!(Test-Path -LiteralPath $mods -PathType Container)) {throw 'Expected PCL mods directory is missing'}
$old=@(Get-ChildItem -LiteralPath $mods -Filter '*.jar' -File | Where-Object {
    $archive=$null;$reader=$null
    try {
        $archive=[IO.Compression.ZipFile]::OpenRead($_.FullName)
        $entry=$archive.GetEntry('fabric.mod.json')
        if ($entry) {$reader=New-Object IO.StreamReader($entry.Open()); ($reader.ReadToEnd() | ConvertFrom-Json).id -eq 'flight_console'}
    } finally {if ($reader) {$reader.Dispose()};if ($archive) {$archive.Dispose()}}
})
$backup=Join-Path $instance ('_mod-backups\muyu-'+(Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
New-Item -ItemType Directory -Path $backup -Force | Out-Null
$temp=Join-Path $mods '__JAR__.pending'
$destination=Join-Path $mods '__JAR__'
$moved=@()
try {
    Copy-Item -LiteralPath $sourceJar -Destination $temp
    if ((Get-FileHash -LiteralPath $temp -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {throw 'Staged JAR hash mismatch'}
    foreach ($previous in $old) {Move-Item -LiteralPath $previous.FullName -Destination $backup;$moved+=($previous.Name)}
    Move-Item -LiteralPath $temp -Destination $destination
} catch {
    foreach ($name in $moved) {Move-Item -LiteralPath (Join-Path $backup $name) -Destination (Join-Path $mods $name)}
    if (Test-Path -LiteralPath $temp) {Remove-Item -LiteralPath $temp}
    throw
}
[pscustomobject]@{Installed=$destination;SHA256=(Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash;Backup=$backup} | ConvertTo-Json -Compress
'''.replace('__JAR__',jar.name).replace('__HASH__',digest)
(stage/'Install.ps1').write_text(installer,encoding='utf-8-sig')
(stage/'README-Windows.txt').write_text(f'''Muyu Hub {version} / Minecraft 26.3 / Fabric 0.20.1

1. Quit Minecraft normally, then run Install.ps1 in PowerShell.
   It verifies SHA256, backs up previous flight_console JARs outside mods,
   installs the update, and keeps all instance settings and coordinates.
2. Start the existing 26.3 profile from PCL. V -> 数值设置.
   起飞 / 巡航: independently select 固定间隔 or 自适应, target 10-100 tick.
   Defaults: fixed takeoff 10, fixed cruise 26. Release-to-release also
   includes renewal and acknowledgement delay. Adaptive adds a learned margin.
3. Top-right observations remain for 10s after their last occurrence.
   Logs include phase, selected intervals, RTT, FPS and client update gaps.
   Adaptive estimates timing; it is not a server charged-item acknowledgement.
4. checks contains finite developer checks for this exact PCL instance.
   snapshot/verify do not move the player. stop requires an idle grounded
   player. ui-test changes only local UI data temporarily and restores it.
   None of the checks start a flight; never force-stop a flying player.
5. source contains source and tests for Windows Codex. Python build scripts
   currently default to macOS paths; use Java 25 and Windows classpath paths
   if rebuilding here. No account files or Mac instance configs are included.

JAR SHA256: {digest}
''',encoding='utf-8-sig')
package=root/f'dist/muyu-hub-{version}-windows-update.zip'
with zipfile.ZipFile(package,'w',zipfile.ZIP_DEFLATED) as archive:
    for path in sorted(stage.rglob('*')):
        if path.is_file():archive.write(path,path.relative_to(stage.parent))
print(json.dumps({'package':str(package),'bytes':package.stat().st_size,'sha256':hashlib.sha256(package.read_bytes()).hexdigest(),'jar_sha256':digest},ensure_ascii=False))
