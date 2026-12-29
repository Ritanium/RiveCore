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
        System.setProperty("javax.net.ssl.trustStorePassword",System.getenv("RIVE_KEYSTORE_PASSWORD"));
        try (var http=HttpClient.newHttpClient();var db=new Database(new Settings("local",System.getenv("RIVE_JDBC_URL"),"","",2),Logger.getAnonymousLogger())) {
            db.open().join();
            var access=new Access(db,List.of());
            access.seed(Map.of("default",0,"moderator",600),List.of()).join();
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
            access.set(Actor.CONSOLE,"user",user.id(),"rivecore.punishment.ban",true,Map.of(),Long.MAX_VALUE).join();
            access.issue(Actor.CONSOLE,UUID.fromString(user.id()),"moderator",0,Long.MAX_VALUE,"local","fixture").join();
            call(http,"api/manage",token,request.replace("punish.ban","invalid"),400);
            call(http,"api/manage",token,request,200);
            if (!call(http,"api/data/punishments",token,false,200).contains("bb5f4590-d8e9-3b38-a12f-0947cf4bc540"))
                throw new AssertionError("Missing ban");
            call(http,"api/logout",token,true,200);
            call(http,"api/me",token,false,401);
        }
    }
}
