import java.net.URLClassLoader;
import java.net.URL;
import java.nio.file.*;
import java.util.*;
import javax.tools.ToolProvider;
class Run {
    public static void main(String[] args) throws Exception {
        Path out=Path.of(args[0]);
        List<String> cmd=new ArrayList<>(List.of("-source","17","-target","17","-Xlint:-options","-encoding","UTF-8","-proc:none","-d",out.toString(),"../../android/phone-control-app/src/com/airsim/phonecontrol/DirectWake.java","../../android/phone-control-app/src/com/airsim/phonecontrol/DirectWakeWire.java","Smoke.java"));
        if(args.length==3) {cmd.add("Upstream.java");cmd.add(args[2]);}
        if(ToolProvider.getSystemJavaCompiler().run(null,null,null,cmd.toArray(String[]::new))!=0)
            throw new IllegalStateException("JDK 17+ required");
        try(var cl=new URLClassLoader(new URL[]{out.toUri().toURL()},ClassLoader.getPlatformClassLoader())) {
            cl.loadClass("com.airsim.phonecontrol.Smoke").getMethod("main",String[].class).invoke(null,(Object)args);
        }
    }
}
