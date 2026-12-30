import dev.rive.storage.*;
import dev.rive.common.*;
import java.util.*;
import java.net.*;
import java.net.http.*;
import java.util.logging.*;
public class WebSmoke {
    static String call(HttpClient http,String path,String key,boolean post,int expected) throws Exception {
        return call(http,path,key,post?"{}":null,expected);
    }
    static String call(HttpClient http,String path,String key,String body,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("https://localhost:18443/"+path));
        if(key!=null) builder.header("Authorization","Bearer "+key);
        if(body!=null) builder.POST(HttpRequest.BodyPublishers.ofString(body)).header("Content-Type","application/json");
        var result=http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        System.out.println(path+" "+result.statusCode());
        if(result.statusCode()!=expected)throw new AssertionError(path+" expected "+expected);
        return result.body();
    }
    public static void main(String[] args) throws Exception {
        String jdbc=System.getenv("RIVE_JDBC_URL");
        String prefix="jdbc:sqlite:"+java.nio.file.Path.of(".work","web-smoke-").toAbsolutePath();
        if (jdbc==null || !jdbc.startsWith(prefix) || !jdbc.substring(prefix.length()).matches("[a-f0-9-]{36}\\.db"))
            throw new IllegalArgumentException("Run through tests/web-test.mjs with a disposable SQLite database");
        try (var db=new Database(new Settings("local",jdbc,"","",2),Logger.getAnonymousLogger())) {
            db.open().join();
            var access=new Access(db,List.of());
            access.seed(Map.of("default",0,"moderator",600),List.of()).join();
            if (Arrays.equals(args,new String[]{"--revoke-browser"})) {
                var id=new Profiles(db).lookup("EditorOne").join().orElseThrow().id();
                access.set(Actor.CONSOLE,"user",id.toString(),"rivecore.admin.editor",null,Map.of(),Long.MAX_VALUE).join();
                return;
            }
            if (Arrays.equals(args,new String[]{"--browser"})) {
                // Used only by the local browser runner. Capture stdout in memory and never log the links.
                for (var name:List.of("EditorOne","EditorTwo","Viewer")) {
                    var account=new Actor(UUID.randomUUID().toString(),name);
                    var id=UUID.fromString(account.id());
                    new Profiles(db).join(id,name,UUID.randomUUID(),System.currentTimeMillis()).join();
                    access.set(Actor.CONSOLE,"user",account.id(),"rivecore.admin.editor",true,Map.of(),Long.MAX_VALUE).join();
                    if (!name.equals("Viewer")) {
                        access.set(Actor.CONSOLE,"user",account.id(),"rivecore.policy.root",true,Map.of(),Long.MAX_VALUE).join();
                        access.issue(Actor.CONSOLE,id,"moderator",0,Long.MAX_VALUE,"local","browser fixture").join();
                    }
                    System.out.println("browser-"+name+"="+new Editor(db).issue(account,Set.of()).join());
                }
                return;
            }
            if (args.length!=0) throw new IllegalArgumentException("Unknown smoke test mode");
            checkApi(db,access);
        }
    }
    private static void checkApi(Database db,Access access) throws Exception {
        System.setProperty("javax.net.ssl.trustStorePassword",System.getenv("RIVE_KEYSTORE_PASSWORD"));
        try (var http=HttpClient.newHttpClient()) {
            var user=new Actor(UUID.randomUUID().toString(),"Tester");
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.admin.editor",true,Map.of(),Long.MAX_VALUE).join();
            var code=new Editor(db).issue(user,List.of()).join();
            call(http,"",null,false,200);
            call(http,"app.js",null,false,200);
            call(http,"api/me",null,false,401);
            var response=call(http,"api/redeem",code,true,200);
            String token=response.split("\"")[3];
            call(http,"api/redeem",code,true,403);
            call(http,"api/me",token,false,200);
            call(http,"api/summary",token,false,200);
            call(http,"api/data/audit",token,false,200);
            call(http,"api/data/online",token,false,200);
            call(http,"api/data/servers",token,false,200);
            call(http,"api/data/reports",token,false,200);
            call(http,"api/policy?kind=rank&owner=default",token,false,200);
            String request="""
                    {"operation":"punish.ban","target":"bb5f4590-d8e9-3b38-a12f-0947cf4bc540","value":"","duration":"2m","reason":"loopback test"}
                    """;
            call(http,"api/manage",token,request,403);
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.policy.root",true,Map.of(),Long.MAX_VALUE).join();
            // The old read-only token must not silently acquire root authority.
            call(http,"api/me",token,false,401);
            call(http,"api/manage",token,request,401);
            var editor=new Editor(db);
            token=call(http,"api/redeem",editor.issue(user,List.of()).join(),true,200).split("\"")[3];
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.punishment.ban",true,Map.of(),Long.MAX_VALUE).join();
            access.issue(Actor.CONSOLE,UUID.fromString(user.id()),"moderator",0,Long.MAX_VALUE,"local","fixture").join();
            call(http,"api/manage",token,request.replace("punish.ban","invalid"),400);
            call(http,"api/manage",token,request,200);
            if (!call(http,"api/data/punishments",token,false,200).contains("bb5f4590-d8e9-3b38-a12f-0947cf4bc540"))
                throw new AssertionError("Missing ban");
            String second=request.replace("bb5f4590-d8e9-3b38-a12f-0947cf4bc540","dc9b6354-99fb-32f8-9d1c-f70bbea9ccfb");
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.punishment.ban",false,Map.of(),Long.MAX_VALUE).join();
            call(http,"api/manage",token,second,403);
            call(http,"api/me",token,false,200);
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.admin.editor",null,Map.of(),Long.MAX_VALUE).join();
            call(http,"api/data/audit",token,false,401);
            call(http,"api/manage",token,second,401);
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.admin.editor",true,Map.of(),Long.MAX_VALUE).join();
            call(http,"api/me",token,false,401);
            token=call(http,"api/redeem",editor.issue(user,List.of()).join(),true,200).split("\"")[3];
            if (call(http,"api/data/punishments",token,false,200).contains("dc9b6354-99fb-32f8-9d1c-f70bbea9ccfb"))
                throw new AssertionError("Revoked action was committed");
            call(http,"api/logout",token,true,200);
            call(http,"api/me",token,false,401);
        }
    }
}
