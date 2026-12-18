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
    jars=deps.prepare(ROOT,PRISM,game)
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


def packed(files):
    buffer=io.BytesIO()
    with zipfile.ZipFile(buffer,'w') as jar:
        for name,data in sorted(files.items()):
            jar.writestr(zipfile.ZipInfo(name),data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
    return buffer.getvalue()


def package(modules,source,version,source_sha):
    resources=source/'src/main/resources'
    metadata=json.loads((resources/'fabric.mod.json').read_text())
    outer={p.relative_to(resources).as_posix():p.read_bytes() for p in (resources/'assets').rglob('*') if p.is_file()}
    fabric='fabric.mod.json'
    child={'modmenu':{'parent':'flight_console','badges':['library']}}
    entries={};index={}
    # Keep Java levels and naming schemes separate. Only byte-identical classes
    # shared by every target in a family are eligible. Mixins stay with their config.
    for family,prefix in enumerate(('1.','26.'),1):
        games=[g for g in TARGETS if g.startswith(prefix)]
        originals={}
        for game in games:
            with zipfile.ZipFile(modules[game]) as original:
                if len(set(original.namelist()))!=len(original.namelist()):raise ValueError('Duplicate module entry: '+game)
                files={entry.filename:original.read(entry) for entry in original.infolist() if not entry.is_dir()}
                if any(name.endswith('.jar') for name in files):raise ValueError('Unexpected nested library: '+game)
                originals[game]={name:data for name,data in files.items() if outer.get(name)!=data}
        common={name:data for name,data in originals[games[0]].items()
                if name.endswith('.class') and '/mixin/' not in name and all(files.get(name)==data for files in originals.values())}
        if not common:raise ValueError('No shared classes for '+prefix)
        common_version=version+'.'+str(family)
        common_meta={'schemaVersion':1,'id':'flight_console_common','version':common_version,
                     'name':'TSL Hub common','environment':'client','custom':child,
                     'depends':{**metadata['depends'],'minecraft':games,'java':'>=21' if family==1 else '>=25'}}
        common_name=f'META-INF/jars/tsl-hub-common-{family}.jar'
        entries[common_name]=packed({fabric:json.dumps(common_meta).encode(),**common})
        digest=hashlib.sha256(entries[common_name]).hexdigest()
        print(f'{len(common)} identical classes shared by {len(games)} targets ({prefix}x)',flush=True)
        for game,original in originals.items():
            runtime={name:data for name,data in original.items() if name not in common}
            if set(runtime)&set(common) or {**runtime,**common}!=original:raise ValueError('Lossy class split: '+game)
            meta=json.loads(runtime[fabric])
            meta.update(id='flight_console_runtime',version=version+'.'+str(TARGETS.index(game)+1),name='TSL Hub runtime '+game,custom=child)
            meta['depends']['flight_console_common']='='+common_version
            runtime[fabric]=json.dumps(meta).encode()
            name=f'META-INF/jars/tsl-hub-runtime-{game}.jar'
            entries[name]=packed(runtime)
            index[game]={'file':name,'sha256':hashlib.sha256(entries[name]).hexdigest(),'common':common_name,'commonSha256':digest}
    index={game:index[game] for game in TARGETS}
    metadata.pop('entrypoints',None);metadata.pop('mixins',None)
    metadata['depends'].update({'minecraft':TARGETS,'java':'>=21','flight_console_runtime':'*'})
    metadata['jars']=[{'file':name} for name in entries]
    outer[fabric]=json.dumps(metadata,ensure_ascii=False,indent=2).encode()
    outer['assets/flight_console/runtime-index.json']=json.dumps(index,indent=2).encode()
    dist=ROOT/'dist'/f'TSLHub-{version}-MC1.21.x-26.3-Universal.jar';dist.parent.mkdir(exist_ok=True)
    dist.write_bytes(packed({**outer,**entries}))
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
