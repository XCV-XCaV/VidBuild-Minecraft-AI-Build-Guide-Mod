package vidbuild;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.*;

/** Versioned, per-user tools. Never run an installer, alter PATH or request elevation. */
final class Tools {
    static final boolean WINDOWS=System.getProperty("os.name").startsWith("Windows");
    static final boolean PORTABLE=WINDOWS&&Set.of("amd64","x86_64").contains(System.getProperty("os.arch").toLowerCase(Locale.ROOT));
    record Bundle(String dir,String url,long bytes,long expanded,String sha,String exe){}
    static final Bundle VIDEO=new Bundle("ffmpeg-9.1",
        "https://github.com/GyanD/codexffmpeg/releases/download/9.1/ffmpeg-9.1-essentials_build.zip",
        119467219L,400000000L,"b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd","ffmpeg.exe");
    static final Bundle AI=new Bundle("ollama-0.40.26",
        "https://github.com/ollama/ollama/releases/download/v0.40.26/ollama-windows-amd64.zip",
        1812044673L,2700000000L,"29af00634c3e9122d0c48bc4973b96b5a1fd62ce359b0a25043c36c522bfc891","ollama.exe");
    static final Path HOME=Path.of(System.getProperty("user.home"),".vidbuild","tools");
    static volatile Path video,probe;
    static String command(String program){
        Path file=switch(program){case "ffmpeg"->video;case "ffprobe"->probe;default->null;};
        return file==null?program:file.toString();
    }
    static boolean works(Path exe,String flag,String expect){
        if(!Files.isRegularFile(exe)||!Files.isExecutable(exe))return false;
        try{
            Process p=new ProcessBuilder(exe.toString(),flag).redirectErrorStream(true).start();
            try(var in=p.getInputStream()){
                // A long build configuration can fill the subprocess pipe.
                var output=new ByteArrayOutputStream();
                var reader=Thread.ofVirtual().start(()->{
                    try{output.write(in.readNBytes(2048));in.transferTo(OutputStream.nullOutputStream());}
                    catch(IOException ignored){}
                });
                if(!p.waitFor(12,TimeUnit.SECONDS))return false;
                reader.join(1500);
                String banner=output.toString().toLowerCase(Locale.ROOT);
                return p.exitValue()==0&&(banner.contains(expect)||expect.equals("ollama")&&banner.contains("client version"));
            }finally{if(p.isAlive())p.destroyForcibly();}
        }catch(IOException ignored){return false;}
        catch(InterruptedException ex){Thread.currentThread().interrupt();return false;}
    }
    static Path locate(Path root,Bundle bundle,String name){
        var dirs=new LinkedHashSet<Path>();
        if(PORTABLE)dirs.add(root.resolve(bundle.dir));
        if(WINDOWS&&bundle==AI&&System.getenv("LOCALAPPDATA")!=null)
            dirs.add(Path.of(System.getenv("LOCALAPPDATA"),"Programs","Ollama"));
        // The Windows environment map can spell this "Path". The single-key
        // getter performs Windows' case-insensitive lookup.
        for(String s:Objects.toString(System.getenv("PATH"),"").split(File.pathSeparator)){
            try{
                Path d=Path.of(s.replace("\"",""));
                if(d.isAbsolute())dirs.add(d);
            }catch(InvalidPathException ignored){}
        }
        if(!WINDOWS){dirs.add(Path.of("/usr/local/bin"));dirs.add(Path.of("/opt/homebrew/bin"));}
        for(Path dir:dirs){
            Path file=dir.resolve(name+(WINDOWS?".exe":""));
            if(works(file,bundle==AI?"--version":"-version",name))return file;
        }
        return null;
    }
    static void video(boolean allow,Consumer<String> note)throws Exception{
        note.accept("Checking FFmpeg and FFprobe");
        var f=locate(HOME,VIDEO,"ffmpeg");var p=locate(HOME,VIDEO,"ffprobe");
        if(f==null||p==null){
            if(!allow)throw new IOException("Missing video tools. Use /vidbuild setup.");
            var dir=install(HOME,VIDEO,note);
            f=dir.resolve("ffmpeg.exe");p=dir.resolve("ffprobe.exe");
        }
        video=f;probe=p;
    }
    static Path install(Path root,Bundle b,Consumer<String> note)throws Exception{
        root=root.toAbsolutePath().normalize();
        if(!PORTABLE)throw new IOException("Automatic tool downloads need Windows x64. Install FFmpeg, FFprobe and Ollama on PATH.");
        Files.createDirectories(root);
        Path dest=root.resolve(b.dir);
        if(Files.exists(dest)){
            validate(dest,b);return dest;
        }
        if(Files.getFileStore(root).getUsableSpace()<b.bytes+b.expanded+400000000L)
            throw new IOException("Insufficient disk space for "+b.dir+". Free space and retry setup.");
        Path archive=Files.createTempFile(root,b.dir,".part");
        archive.toFile().deleteOnExit();
        try{
            download(archive,b,note);
            note.accept("Verifying "+b.dir);
            verify(archive,b);
            note.accept("Installing "+b.dir);
            Path tmp=Files.createTempDirectory(root,"extract-");
            try{
                unpack(archive,tmp,b);
                // On Windows an executable that just ran can hold a directory
                // open. Publish the verified tree before launching any tests.
                for(int attempt=0;;attempt++){
                    if(Files.exists(dest))break;
                    try{Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE);break;}
                    catch(FileAlreadyExistsException e){break;}
                    catch(AccessDeniedException e){
                        if(attempt>=20)throw e;
                        Thread.sleep(250);
                    }
                }
                validate(dest,b);
                return dest;
            }finally{
                if(Files.exists(tmp))try(var files=Files.walk(tmp)){
                    for(Path f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);
                }
            }
        }finally{Files.deleteIfExists(archive);}
    }
    static void validate(Path dir,Bundle b)throws IOException{
        if(b==VIDEO){
            if(works(dir.resolve("ffmpeg.exe"),"-version","ffmpeg version")&&works(dir.resolve("ffprobe.exe"),"-version","ffprobe version"))return;
        }else if(works(dir.resolve("ollama.exe"),"--version","ollama"))return;
        throw new IOException("Cannot start "+b.dir+". Check the folder under .vidbuild/tools and retry.");
    }
    static void download(Path archive,Bundle b,Consumer<String> note)throws Exception{
        URI uri=URI.create(b.url);
        note.accept("Downloading "+b.dir);
        for(int hop=0;hop<6;hop++){
            if(!"https".equals(uri.getScheme())||!Set.of("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com").contains(uri.getHost()))
                throw new IOException("Unexpected download source");
            HttpURLConnection c=(HttpURLConnection)uri.toURL().openConnection();
            c.setConnectTimeout(20000);c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","VidBuild/1.7");
            try{
                int status=c.getResponseCode();
                if(status>=300&&status<400&&c.getHeaderField("Location")!=null){
                    uri=uri.resolve(c.getHeaderField("Location"));continue;
                }
                if(status!=200)throw new IOException("Cannot download "+b.dir+" (HTTP "+status+").");
                long total=0;int last=-1;
                try(var in=c.getInputStream();var out=Files.newOutputStream(archive)){
                    byte[] buffer=new byte[131072];int n;
                    while((n=in.read(buffer))!=-1){
                        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                        total+=n;
                        if(total>b.bytes)throw new IOException("Unexpected archive length");
                        out.write(buffer,0,n);
                        int pct=(int)(total*100/b.bytes);
                        if(pct!=last){last=pct;note.accept("Downloading "+b.dir+"  "+pct+"%");}
                    }
                }
                if(total!=b.bytes)throw new IOException("Incomplete "+b.dir+" download. Retry setup.");
                return;
            }finally{c.disconnect();}
        }
        throw new IOException("Too many download redirects");
    }
    static void verify(Path archive,Bundle b)throws Exception{
        var hash=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(archive)){
            byte[] buf=new byte[131072];int n;
            while((n=in.read(buf))!=-1)hash.update(buf,0,n);
        }
        if(Files.size(archive)!=b.bytes||!HexFormat.of().formatHex(hash.digest()).equals(b.sha))
            throw new IOException("Integrity check failed for "+b.dir+". Download rejected.");
    }
    static void unpack(Path archive,Path tmp,Bundle b)throws IOException{
        tmp=tmp.toAbsolutePath().normalize();
        long left=b.expanded;
        try(var z=new ZipFile(archive.toFile())){
            if(z.size()>1024)throw new IOException("Too many files in archive");
            for(var e:Collections.list(z.entries())){
                String name=e.getName();
                if(name.startsWith("/")||name.contains("\\")||name.contains(":")||Arrays.asList(name.split("/")).contains(".."))
                    throw new IOException("Unsafe archive path");
                if(e.isDirectory())continue;
                if(b==VIDEO){
                    if(!name.endsWith("/bin/ffmpeg.exe")&&!name.endsWith("/bin/ffprobe.exe")&&!name.endsWith("/LICENSE"))continue;
                    name=name.substring(name.lastIndexOf('/')+1);
                }else if(!name.startsWith("lib/ollama/")&&!name.equals("ollama.exe"))continue;
                Path target=tmp.resolve(name).normalize();
                if(!target.startsWith(tmp))throw new IOException("Invalid archive entry");
                Files.createDirectories(target.getParent());
                try(var in=z.getInputStream(e);var out=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)){
                    byte[] data=new byte[131072];int n;
                    while((n=in.read(data))!=-1){
                        if((left-=n)<0)throw new IOException("Archive exceeds size limit");
                        out.write(data,0,n);
                    }
                }
            }
        }
    }
}
