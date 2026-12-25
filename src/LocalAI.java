package vidbuild;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.function.Consumer;

/** The only inference endpoint is IPv4 loopback. Never replace or stop someone else's server. */
final class LocalAI {
    static final String MODEL="gemma3:4b";
    private static Process owned;
    private static int port=11434;
    static synchronized int prepare(boolean allow,Consumer<String> note)throws Exception{
        Tools.video(allow,note);
        note.accept("Checking Ollama");
        if(!running(port)){
            port=11434;
            if(!running(port)){
                Path cmd=Tools.locate(Tools.HOME,Tools.AI,"ollama");
                if(cmd==null){
                    if(!allow)throw new IOException("Ollama is missing. Use /vidbuild setup.");
                    cmd=Tools.install(Tools.HOME,Tools.AI,note).resolve("ollama.exe");
                }
                note.accept("Starting local Ollama");
                start(cmd);
            }
        }
        ensureModel(port,allow,note);
        note.accept("AI ready");
        return port;
    }
    static int start(Path exe)throws Exception{
        if(owned!=null&&owned.isAlive())throw new IOException("Local AI is still starting. Retry setup in a moment.");
        try(var socket=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=socket.getLocalPort();}
        var b=new ProcessBuilder(exe.toString(),"serve").directory(exe.getParent().toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        var env=b.environment();
        env.put("OLLAMA_HOST","127.0.0.1:"+port);
        env.put("OLLAMA_NO_CLOUD","1");
        env.put("OLLAMA_NOPRUNE","true");
        env.put("OLLAMA_KEEP_ALIVE","0");
        env.remove("OLLAMA_ORIGINS");
        Process child=b.start();
        owned=child;
        Runtime.getRuntime().addShutdownHook(new Thread(()->{if(child.isAlive())child.destroy();},"VidBuild stop local server"));
        try{
            for(int i=0;i<120&&child.isAlive();i++){
                Thread.sleep(250);
                if(running(port)&&child.isAlive())return port;
            }
            throw new IOException("Ollama failed to start. Try opening Ollama and run /vidbuild setup.");
        }catch(Exception e){child.destroy();throw e;}
    }
    static HttpURLConnection open(int target,String endpoint,int timeout)throws IOException{
        var c=(HttpURLConnection)URI.create("http://127.0.0.1:"+target+"/api/"+endpoint).toURL().openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(2000);c.setReadTimeout(timeout);
        c.setRequestProperty("Content-Type","application/json");
        return c;
    }
    static JsonObject read(HttpURLConnection c)throws IOException{
        try(var in=c.getInputStream()){
            var bytes=in.readNBytes(4_000_000);
            if(bytes.length==4_000_000)throw new IOException("Unexpected Ollama response");
            return JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    static boolean running(int target)throws IOException{
        var c=open(target,"version",4000);
        try{return c.getResponseCode()==200&&read(c).has("version");}
        catch(ConnectException|SocketTimeoutException|RuntimeException ignored){return false;}
        finally{c.disconnect();}
    }
    static void requestModel(HttpURLConnection c)throws IOException{
        c.setDoOutput(true);
        try(var out=c.getOutputStream()){
            out.write(("{\"model\":\""+MODEL+"\",\"stream\":true}").getBytes(StandardCharsets.UTF_8));
        }
    }
    static boolean ready(int target)throws IOException{
        var c=open(target,"show",20000);
        try{
            requestModel(c);
            if(c.getResponseCode()==404)return false;
            if(c.getResponseCode()!=200)throw new IOException("Ollama could not inspect Gemma 3. Update Ollama and retry.");
            var info=read(c);
            if(!info.has("capabilities")||!info.getAsJsonArray("capabilities").contains(new JsonPrimitive("vision")))
                throw new IOException("Gemma 3 vision support is unavailable. Update Ollama and retry.");
            return true;
        }finally{c.disconnect();}
    }
    static void ensureModel(int target,boolean allow,Consumer<String> note)throws IOException{
        note.accept("Checking Gemma 3 4B");
        if(ready(target))return;
        if(!allow)throw new IOException("Gemma 3 4B is missing. Use /vidbuild setup.");
        note.accept("Downloading Gemma 3 4B");
        var c=open(target,"pull",180000);
        boolean success=false;
        try{
            requestModel(c);
            if(c.getResponseCode()!=200)throw new IOException("Model download failed. Check your connection and available disk space.");
            try(var in=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))){
                int last=-1;
                for(String line;(line=in.readLine())!=null;){
                    if(line.isBlank())continue;
                    var value=JsonParser.parseString(line).getAsJsonObject();
                    if(value.has("error"))throw new IOException("Gemma download interrupted. Check disk space and internet, then retry.");
                    if(value.has("total")&&value.has("completed")){
                        long total=value.get("total").getAsLong();
                        if(total>100000000){
                            int pct=(int)Math.clamp(100.*value.get("completed").getAsLong()/total,0,100);
                            if(last!=pct)note.accept("Downloading Gemma 3 4B  "+pct+"%");
                            last=pct;
                        }
                    }
                    if(value.has("status")&&value.get("status").getAsString().equals("success")){success=true;break;}
                }
            }
        }finally{c.disconnect();}
        if(!success||!ready(target))throw new IOException("Gemma 3 verification failed. Retry setup.");
    }
}
