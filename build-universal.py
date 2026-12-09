#!/usr/bin/env python3
"""Build one Fabric distribution; nested modules are selected by exact Minecraft version."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile
from compat_source import prepare

ROOT=Path(__file__).resolve().parent
WORK=ROOT/'build/universal'
CONFIG=json.loads((ROOT/'build-targets/universal.json').read_text())
TARGETS=list(CONFIG['targets'])
CHANNEL='https://101.42.109.219/tsl-hub/universal/latest.json'
PRISM=Path.home()/'Library/Application Support/PrismLauncher'
JAVA=PRISM/'java/java-runtime-epsilon/bin'


def fingerprint():
    digest=hashlib.sha256()
    paths=sorted(p for p in (ROOT/'src').rglob('*') if p.is_file())
    paths += [ROOT/'compat_source.py',ROOT/'compat_symbols.py',ROOT/'build-universal.py',ROOT/'build-dependencies.py',ROOT/'build.py',*sorted((ROOT/'build-targets').glob('*.json'))]
    for path in paths:digest.update(path.relative_to(ROOT).as_posix().encode()+b'\0'+path.read_bytes()+b'\0')
    return digest.hexdigest()


def gradle():
    candidates=sorted((Path.home()/'.gradle/wrapper/dists/gradle-9.5.1-bin').glob('*/gradle-9.5.1/bin/gradle'))
    if not candidates:raise FileNotFoundError('Install Gradle 9.5.1 before building legacy Minecraft modules')
    return str(candidates[0])


def run_gradle(work,*tasks):
    env={**os.environ,'JAVA_HOME':str((JAVA/'java').resolve().parent.parent)}
    with (work/('gradle-'+tasks[0]+'.log')).open('w') as output:
        result=subprocess.run([gradle(),'--no-daemon','-Dorg.gradle.jvmargs=-Xmx768m','--console=plain',*tasks],cwd=work,env=env,stdout=output,stderr=subprocess.STDOUT)
    if result.returncode:raise RuntimeError('Gradle failed: '+str(work/('gradle-'+tasks[0]+'.log')))


def legacy(game,source,version,source_sha):
    work=WORK/'legacy-probe'/game;work.mkdir(parents=True,exist_ok=True)
    (work/'settings.gradle').write_text("pluginManagement { repositories { maven { url = 'https://maven.fabricmc.net/' }; gradlePluginPortal() } }\nrootProject.name='tsl-hub-runtime-"+game+"'\n")
    (work/'build.gradle').write_text("""plugins { id 'net.fabricmc.fabric-loom-remap' version '1.17.14' }
version='%s'
repositories { mavenCentral() }
dependencies {
 minecraft 'com.mojang:minecraft:%s'
 mappings loom.officialMojangMappings()
 modImplementation 'net.fabricmc:fabric-loader:0.20.1'
 modImplementation 'net.fabricmc.fabric-api:fabric-api:%s'
}
loom { clientOnlyMinecraftJar(); mixin { useLegacyMixinAp=true; defaultRefmapName='tsl-hub-legacy-refmap.json' } }
java { sourceCompatibility=JavaVersion.VERSION_21;targetCompatibility=JavaVersion.VERSION_21 }
tasks.withType(JavaCompile).configureEach { options.release=21;options.encoding='UTF-8' }
tasks.register('writeClasspath') { doLast { file('compile-classpath.txt').text=sourceSets.main.compileClasspath.asPath } }
"""%(version,game,CONFIG['targets'][game]['fabricApiVersion']))
    mapping_root=Path.home()/'.gradle/caches/fabric-loom'/game
    classpath=work/'compile-classpath.txt'
    if not classpath.exists() or not all(Path(p).exists() for p in classpath.read_text().split(os.pathsep)) or not list(mapping_root.glob('loom.mappings.*/mappings.tiny')):
        run_gradle(work,'writeClasspath')
    cp=(work/'compile-classpath.txt').read_text()
    mapping=next(mapping_root.glob('loom.mappings.*/mappings.tiny'))
    prepare(source,game,work,cp,mapping,version)
    receipt={'minecraft':game,'version':version,'sourceSha256':source_sha}
    (work/'src/main/resources/assets/flight_console/build-target.json').write_text(json.dumps(receipt))
    run_gradle(work,'remapJar')
    jars=[p for p in (work/'build/libs').glob('*.jar') if not p.name.endswith(('-dev.jar','-sources.jar')) and p.name.startswith('tsl-hub-runtime-')]
    path=work/'build/libs'/f'tsl-hub-runtime-{game}-{version}.jar'
    if path not in jars:raise RuntimeError('Missing remapped module: '+str(path))
    print(game+' remapped',flush=True)
    return game,path


def native(game,source,version,source_sha):
    spec=importlib.util.spec_from_file_location('hub_deps',ROOT/'build-dependencies.py');deps=importlib.util.module_from_spec(spec);spec.loader.exec_module(deps)
    jars=deps.prepare(ROOT,PRISM,game)+[ROOT/'build/deps/sqlite-jdbc-3.49.1.0.jar']
    cp=':'.join(map(str,jars));work=WORK/'native'/game;src=work/'src';classes=work/'classes'
    shutil.rmtree(src,ignore_errors=True);shutil.rmtree(classes,ignore_errors=True)
    shutil.copytree(source/'src/main',src)
    shutil.copytree(source/'src/versions'/('26.3' if game=='26.3' else '26.1.2')/'java',src/'java',dirs_exist_ok=True)
    if game=='26.2':shutil.copytree(source/'src/versions/26.2/java',src/'java',dirs_exist_ok=True)
    (src/'java/dev/cloudflight/BuildTarget.java').write_text('package dev.cloudflight;public final class BuildTarget{public static final String MINECRAFT="'+game+'";public static final String UPDATE_SOURCE="'+CHANNEL+'";}')
    classes.mkdir();(work/'classpath.txt').write_text(cp)
    with (work/'compile.log').open('w') as output:
        r=subprocess.run([str(JAVA/'javac'),'-proc:none','--release','25','-encoding','UTF-8','-cp',cp,'-d',str(classes),*map(str,(src/'java').rglob('*.java'))],stdout=output,stderr=subprocess.STDOUT)
    if r.returncode:raise RuntimeError('Native compilation failed: '+str(work/'compile.log'))
    shutil.copytree(src/'resources',classes,dirs_exist_ok=True)
    m=json.loads((classes/'muyu-flight.mixins.json').read_text())
    if game!='26.3':
        m['client']=[x for x in m['client'] if x not in ('LegacyProjectionSaveMixin','GhastMiningGuardMixin')]+['NativePrinterPermissionMixin','NativePrinterSelectionMixin','NativePrinterQueueMixin','NativePrinterRefillMixin','NativePrinterMiningMixin']
        for name in ('LegacyProjectionSaveMixin','GhastMiningGuardMixin'):(classes/f'dev/cloudflight/mixin/{name}.class').unlink(missing_ok=True)
    (classes/'muyu-flight.mixins.json').write_text(json.dumps(m))
    meta=json.loads((classes/'fabric.mod.json').read_text());meta['version']=version;meta['depends']['minecraft']=game;meta.pop('jars',None)
    (classes/'fabric.mod.json').write_text(json.dumps(meta))
    (classes/'assets/flight_console/build-target.json').write_text(json.dumps({'minecraft':game,'version':version,'sourceSha256':source_sha}))
    path=work/'module.jar'
    with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
        for p in sorted(classes.rglob('*')):
            if p.is_file():z.write(p,p.relative_to(classes))
    print(game+' compiled',flush=True)
    return game,path


def package(modules,source,version,source_sha):
    metadata=json.loads((source/'src/main/resources/fabric.mod.json').read_text())
    shared={}
    for p in (source/'src/main/resources/assets').rglob('*'):
        if p.is_file():shared[p.relative_to(source/'src/main/resources').as_posix()]=p.read_bytes()
    entries=[];index={}
    for i,game in enumerate(TARGETS,1):
        buffer=io.BytesIO()
        with zipfile.ZipFile(modules[game]) as original,zipfile.ZipFile(buffer,'w',zipfile.ZIP_DEFLATED) as target:
            for entry in original.infolist():
                name=entry.filename;data=original.read(entry)
                if name.startswith('META-INF/jars/') or (name in shared and data==shared[name]):continue
                if name=='fabric.mod.json':
                    meta=json.loads(data);meta['id']='flight_console_runtime';meta['version']=version+'.'+str(i);meta['name']='TSL Hub runtime '+game;meta['custom']={'modmenu':{'parent':'flight_console','badges':['library']}};data=json.dumps(meta).encode()
                target.writestr(name,data)
        name='META-INF/jars/tsl-hub-runtime-'+game+'.jar';data=buffer.getvalue();entries.append((name,data));index[game]={'file':name,'sha256':hashlib.sha256(data).hexdigest()}
    metadata.pop('entrypoints',None);metadata.pop('mixins',None)
    metadata['depends'].update({'minecraft':TARGETS,'java':'>=21','flight_console_runtime':'*'})
    sqlite=ROOT/'build/deps/sqlite-jdbc-3.49.1.0.jar'
    metadata['jars']=[{'file':name} for name,_ in entries]+[{'file':'META-INF/jars/'+sqlite.name}]
    dist=ROOT/'dist'/f'TSLHub-{version}-MC1.21.x-26.3-Universal.jar';dist.parent.mkdir(exist_ok=True)
    with zipfile.ZipFile(dist,'w',zipfile.ZIP_DEFLATED) as z:
        z.writestr('fabric.mod.json',json.dumps(metadata,ensure_ascii=False,indent=2))
        for name,data in shared.items():z.writestr(name,data)
        for name,data in entries:z.writestr(name,data)
        z.writestr('assets/flight_console/runtime-index.json',json.dumps(index,indent=2))
        z.write(sqlite,'META-INF/jars/'+sqlite.name)
    # One-time bridge for previously installed strict, single-game update validators.
    for game in ('26.1.2','26.3'):
        path=ROOT/'dist'/f'muyu-hub-{version}-compat+mc{game}.jar'
        with zipfile.ZipFile(modules[game]) as original,zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
            for entry in original.infolist():
                data=original.read(entry)
                if entry.filename=='fabric.mod.json':
                    meta=json.loads(data);meta['version']=version+'-compat';meta['jars']=[{'file':'META-INF/jars/'+sqlite.name}];data=json.dumps(meta).encode()
                z.writestr(entry.filename,data)
            z.write(sqlite,'META-INF/jars/'+sqlite.name)
    receipt={'version':version,'minecraft':TARGETS,'sourceSha256':source_sha,'jar':str(dist),'sha256':hashlib.sha256(dist.read_bytes()).hexdigest(),'bytes':dist.stat().st_size,'modules':index}
    (WORK/'build-receipt.json').write_text(json.dumps(receipt,indent=2)+'\n')
    print(json.dumps({k:v for k,v in receipt.items() if k!='modules'},ensure_ascii=False),flush=True)


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--jobs',type=int,choices=(1,2),default=2);args=parser.parse_args()
    WORK.mkdir(parents=True,exist_ok=True);source_sha=fingerprint();source=WORK/'source-snapshot'
    shutil.rmtree(source,ignore_errors=True);shutil.copytree(ROOT/'src',source/'src')
    version=json.loads((source/'src/main/resources/fabric.mod.json').read_text())['version']
    def build(game):return (legacy if game.startswith('1.') else native)(game,source,version,source_sha)
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:modules=dict(pool.map(build,TARGETS))
    if fingerprint()!=source_sha:raise RuntimeError('Sources changed during build; nothing published, rebuild required')
    package(modules,source,version,source_sha)

if __name__=='__main__':main()
