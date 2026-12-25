"""Offline build against the 26.4.1 Modrinth profile. Requires Python 3 and ECJ 3.44."""
import json, os, subprocess, zipfile, sys, tempfile, urllib.request, hashlib
from pathlib import Path
os.chdir(Path(__file__).resolve().parent)
root=Path(os.environ['APPDATA'])/'ModrinthApp'
meta=root/'meta'
version='26.4.1-0.20.1'
game=meta/'versions'/version/version
api=root/'profiles/Fabulously Optimized/mods/fabric-api-0.170.0-26.4.1.jar'
java=next(meta.glob('java_versions/zulu25*/bin/java.exe'))
libs=meta/'libraries'
ecj=Path('ecj.jar')
if not ecj.exists():
    urllib.request.urlretrieve('https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.44.0/ecj-3.44.0.jar',ecj)
if hashlib.sha256(ecj.read_bytes()).hexdigest() != '14c46ddc2e511c46c998da728f6a80f13a689c920f3832402f7ad150f6a6188d':
    raise ValueError("Unexpected ECJ download")
cp=[Path(str(game)+'.jar'),libs/'net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar']
for lib in json.loads(Path(str(game)+'.json').read_text(encoding='utf8'))['libraries']:
    path=lib.get('downloads',{}).get('artifact',{}).get('path')
    if path and (libs/path).is_file() and 'natives-' not in path: cp.append(libs/path)
with tempfile.TemporaryDirectory() as folder:
    tmp=Path(folder)
    with zipfile.ZipFile(api) as z:
        for name in z.namelist():
            if name.startswith('META-INF/jars/fabric-') and name.endswith('.jar'):
                jar=tmp/Path(name).name
                jar.write_bytes(z.read(name))
                cp.append(jar)
    def run(*args):
        res=subprocess.run([java,*args])
        if res.returncode: sys.exit(res.returncode)
    out=tmp/'out'
    out.mkdir()
    cp=os.pathsep.join(map(str,cp))
    run('-jar',ecj,'-25','-proc:none','-encoding','UTF-8','-cp',cp,'-d',out,*Path('src').glob('*.java'),'Test.java')
    if Path('src/VidBuild.java').exists():
        target=Path('VidBuild-1.6.0+26.4.1.jar')
        with zipfile.ZipFile(target,'w',compression=zipfile.ZIP_DEFLATED) as z:
            z.write('src/fabric.mod.json','fabric.mod.json')
            for f in out.rglob('*.class'):
                if not f.name.startswith('Test'): z.write(f,f.relative_to(out))
        print(target,target.stat().st_size)
    if len(sys.argv)>1:
        run('-ea','-cp',cp+os.pathsep+str(out),'vidbuild.Test',*sys.argv[1:])
