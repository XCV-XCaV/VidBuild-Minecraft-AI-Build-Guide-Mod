import pathlib,os,sys,shutil,tempfile,subprocess,zipfile,json,uuid,math
from pathlib import Path
base=Path(__file__).resolve().parent
meta=Path(os.environ['APPDATA'])/'ModrinthApp/meta'
profile=meta.parent/'profiles/Fabulously Optimized'
java=next(meta.glob('java_versions/zulu25*/bin/java.exe'))
v='26.4.1-0.20.1'
ver=meta/'versions'/v
data=json.loads((ver/(v+'.json')).read_text())
game=Path(tempfile.mkdtemp(prefix='VidBuildTest-'))
(base/'current.txt').write_text(str(game))
print(game,flush=True)
mods=game/'mods'
mods.mkdir()
for f in (profile/'mods').glob('*.jar'):
    if 'minimal' in sys.argv and not f.name.startswith(('VidBuild','fabric-api-')): continue
    if f.name.startswith('VidBuild-'): continue
    # It limits an unfocused window to 1 fps, so screenshots would show an earlier state.
    if f.name.startswith('dynamic-fps-'): continue
    shutil.copyfile(f,mods/f.name)
new=base/'VidBuild-1.7.0+26.4.1.jar'
shutil.copyfile(new,mods/new.name)
paths=[ver/(v+'.jar')]
for item in data['libraries']:
    if not item.get('include_in_classpath',True):continue
    name=item['name'].split(':')
    if len(name)>3 and name[3].startswith('natives-') and name[3]!='natives-windows':continue
    fallback=name[0].replace('.','/')+'/'+name[1]+'/'+name[2]+'/'+'-'.join(name[1:])+'.jar'
    f=meta/'libraries'/item.get('downloads',{}).get('artifact',{}).get('path',fallback)
    if f.is_file(): paths.append(f)
    else:print('missing',f)
cp=os.pathsep.join(map(str,paths))
ecjcp=cp
with zipfile.ZipFile(next(mods.glob('fabric-api-*.jar'))) as z:
    for f in z.namelist():
        if f.startswith('META-INF/jars/fabric-') and f.endswith('.jar'):
            jf=game/Path(f).name
            jf.write_bytes(z.read(f))
            ecjcp+=os.pathsep+str(jf)
r=subprocess.run([java,'-jar',base/'ecj.jar','-25','-proc:none','-encoding','UTF-8','-cp',ecjcp,'-d',game/'out',base/'Check.java'])
if r.returncode:sys.exit(r.returncode)
with zipfile.ZipFile(mods/'testonly.jar','w') as z:
    z.writestr('fabric.mod.json',json.dumps(dict(schemaVersion=1,id='vidbuildtest',version='1.0.0',environment='client',entrypoints={'client':['vbtest.Check']})))
    for f in (game/'out').rglob('*.class'):z.write(f,f.relative_to(game/'out'))
if 'compile' in sys.argv:sys.exit()
guide=game/'config/vidbuild'
guide.mkdir(parents=True)
if 'minimal' not in sys.argv:
    for cfg in ['fabric_loader_dependencies.json','ixeris.toml']:
        shutil.copyfile(profile/'config'/cfg,game/'config'/cfg)
if 'scan' in sys.argv:shutil.copyfile(os.environ['DUOVIDEO'],guide/'input.mp4')
elif 'replay' in sys.argv:(guide/'last.json').write_bytes((Path(sys.argv[sys.argv.index('replay')+1])/'config/vidbuild/last.json').read_bytes())
else:(guide/'last.json').write_bytes((base/'detail.json').read_bytes())
distance=16
(game/'options.txt').write_text('version:6000\nrenderDistance:5\nsimulationDistance:5\nmaxFps:35\npauseOnLostFocus:false\nonboardAccessibility:false\nskipMultiplayerWarning:false\nguiScale:1\nfullscreen:false\ntutorialStep:none\n')
args=[java,'-Xmx3100m','-Xms512m','-XX:ActiveProcessorCount=4','-XX:StackShadowPages=32','--enable-native-access=ALL-UNNAMED','--add-exports','java.base/jdk.internal.misc=ALL-UNNAMED','-DFabricMcEmu= net.minecraft.client.main.Main ','-Dvidbuild.isolated=true','-Dvb.distance='+str(distance),'-cp',cp,data['mainClass'],'--username','VidBuildTest','--version','26.4.1','--gameDir',game,'--assetsDir',meta/'assets','--assetIndex',data['assetIndex']['id'],'--uuid',str(uuid.uuid4()),'--accessToken','0','--versionType','release','--width','1100','--height','700','--disableMultiplayer','--disableChat']
# Keep local command processing enabled for the test world.
args.remove('--disableChat')
if 'scan' in sys.argv:args.insert(1,'-Dvb.inbox=true')
if 'setup' in sys.argv:args.insert(1,'-Dvb.setup=true')
with open(game/'run.log','w') as log:
    result=subprocess.run(args,cwd=game,stdout=log,stderr=subprocess.STDOUT)
print('exit',result.returncode)
print((game/'run.log').read_text(errors='replace')[-1500:])
