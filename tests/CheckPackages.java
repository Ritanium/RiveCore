import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Run with java tests/CheckPackages.java from the project root after a clean build. */
class CheckPackages {
    private static final String META="META-INF/rivecore/";
    static void check(boolean condition,String message) {
        if (!condition) throw new IllegalStateException(message);
    }
    static void require(ZipFile zip,String... paths) {
        for (String path:paths) {
            var entry=zip.getEntry(path);
            check(entry!=null && entry.getSize()>0,zip.getName()+" missing "+path);
        }
    }
    static void inspect(ZipFile zip,String... excluded) throws IOException {
        require(zip,META+"LICENSE",META+"THIRD_PARTY_NOTICES",META+"RUNTIME_COMPONENTS.txt");
        var names=new HashSet<String>();
        var entries=zip.entries();
        while (entries.hasMoreElements()) {
            var e=entries.nextElement();
            var path=e.getName();
            check(names.add(path),"Duplicate "+path);
            check(!path.startsWith("dev/rive/check/") && !path.endsWith(".db") && !path.endsWith(".p12") &&
                    !path.endsWith(".env") && !path.endsWith(".jks"),"Unexpected fixture or private file "+path);
            for (String prefix:excluded) check(!path.startsWith(prefix),"Unexpected package "+prefix);
        }
    }
    static String contents(ZipFile zip,String name) throws IOException {
        require(zip,name);
        try (var input=zip.getInputStream(zip.getEntry(name))) {
            return new String(input.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    static Path one(String directory,String glob) throws IOException {
        try (var files=Files.newDirectoryStream(Path.of(directory),glob)) {
            var list=new ArrayList<Path>();
            for (var file:files) if (!file.getFileName().toString().endsWith("-sources.jar")) list.add(file);
            check(list.size()==1,"Expected one "+glob+" after clean build");
            return list.getFirst();
        }
    }
    static String sha256(InputStream source) throws Exception {
        try (var in=source) {
            var digest=MessageDigest.getInstance("SHA-256");
            byte[] bytes=new byte[65536];
            int count;
            while ((count=in.read(bytes))!=-1) digest.update(bytes,0,count);
            return HexFormat.of().formatHex(digest.digest());
        }
    }
    static void installation(Path paper,Path velocity,Path web) throws Exception {
        Path stage=Path.of("build/installation");
        var files=new LinkedHashMap<String,Path>();
        files.put("paper/"+paper.getFileName(),paper);
        files.put("velocity/"+velocity.getFileName(),velocity);
        files.put("web/"+web.getFileName(),web);
        var manifest=new StringBuilder();
        for (var file:files.entrySet()) manifest.append(sha256(Files.newInputStream(file.getValue())))
                .append("  ").append(file.getKey()).append('\n');
        check(Files.readString(stage.resolve("SHA256SUMS")).contentEquals(manifest),"Incorrect installation checksums");
        files.put("SHA256SUMS",stage.resolve("SHA256SUMS"));
        for (String name:List.of("SETUP.md","LICENSE","THIRD_PARTY_NOTICES")) files.put(name,Path.of(name));
        try (var paths=Files.walk(stage)) {
            var names=paths.filter(Files::isRegularFile).map(p->stage.relativize(p).toString().replace('\\','/')).toList();
            check(files.keySet().equals(new HashSet<>(names)),"Unexpected files in CI staging directory");
        }
        try (var zip=new ZipFile(one("build/distributions","RiveCore-*.zip").toFile())) {
            var found=new HashSet<String>();
            for (var entry:Collections.list(zip.entries())) {
                if (entry.isDirectory()) continue;
                var name=entry.getName();
                check(files.containsKey(name) && found.add(name),"Unexpected installation entry "+name);
                var original=files.get(name);
                check(Files.mismatch(original,stage.resolve(name))==-1,"Staged content differs for "+name);
                check(sha256(Files.newInputStream(original)).equals(sha256(zip.getInputStream(entry))),"ZIP differs for "+name);
            }
            check(found.equals(files.keySet()),"Incomplete installation ZIP");
        }
    }
    public static void main(String[] args) throws Exception {
        try (var paper=new ZipFile("rive-paper/build/libs/RiveCore.jar");
             var velocity=new ZipFile("rive-velocity/build/libs/RiveCore-Velocity.jar");
             var web=new ZipFile(one("rive-web/build/distributions","rive-web-*.zip").toFile());
             var panel=new ZipFile(one("rive-web/build/libs","rive-web-*.jar").toFile())) {
            try (var api=new ZipFile(one("rive-api/build/libs","rive-api-*.jar").toFile())) {
                require(api,"dev/rive/api/RiveAPI.class","dev/rive/api/RankService.class","dev/rive/api/RankService$Definition.class");
                for (var entry:Collections.list(api.entries())) {
                    String name=entry.getName();
                    if (!name.endsWith(".class")) continue;
                    check(name.startsWith("dev/rive/api/"),"Unexpected thin API dependency "+name);
                    require(paper,name);
                    check(sha256(api.getInputStream(entry)).equals(sha256(paper.getInputStream(paper.getEntry(name)))),
                            "Mismatched thin API and Paper class "+name);
                }
                try (var loader=new java.net.URLClassLoader(new java.net.URL[]{Path.of(api.getName()).toUri().toURL()},
                        ClassLoader.getPlatformClassLoader())) {
                    var rank=loader.loadClass("dev.rive.api.RankService");
                    var stage=java.util.concurrent.CompletionStage.class;
                    check(rank.getMethod("ranks").getReturnType()==stage,"RankService.ranks");
                    for (String method:List.of("primary","presentation","cachedPrimary","cachedPresentation"))
                        check(rank.getMethod(method,UUID.class,Map.class).getReturnType()==
                                (method.startsWith("cached")?Optional.class:stage),"RankService."+method);
                    check(rank.getMethod("presentations",Collection.class,Map.class).getReturnType()==stage,
                            "RankService.presentations");
                    check(loader.loadClass("dev.rive.api.RiveAPI").getMethod("serverContext").getReturnType()==Map.class,
                            "RiveAPI.serverContext");
                }
            }
            require(paper,"dev/rive/storage/RankCache.class");
            inspect(paper,"com/google/gson/","org/bukkit/","org/slf4j/","com/zaxxer/hikari/","me/clip/placeholderapi/","net/milkbowl/vault/");
            require(paper,"plugin.yml","dev/rive/paper/RiveCore.class","dev/rive/internal/hikari/HikariDataSource.class",
                    "redis/clients/jedis/Jedis.class","dev/rive/api/RiveAPI.class","lang/en_US.yml","help.yml","lang/previous.yml",
                    "staff-tools.yml","placeholders.yml",
                    META+"licenses/mariadb-LGPL.txt",META+"licenses/jedis-MIT.txt");
            try (var sql=Files.newDirectoryStream(Path.of("rive-storage/src/main/resources/sql"),"v*.sql")) {
                for (var migration:sql) require(paper,"sql/"+migration.getFileName());
            }
            var drivers=contents(paper,"META-INF/services/java.sql.Driver").lines().map(String::trim).toList();
            for(var driver:List.of("org.sqlite.JDBC","org.postgresql.Driver","com.mysql.cj.jdbc.Driver","org.mariadb.jdbc.Driver")) {
                check(drivers.contains(driver),"Driver missing from service file "+driver);
                require(paper,driver.replace('.','/')+".class");
            }
            check(contents(paper,META+"RUNTIME_COMPONENTS.txt").contains("com.mysql:mysql-connector-j:"),"Connector inventory");
            inspect(velocity,"com/velocitypowered/","dev/rive/storage/","org/bukkit/");
            require(velocity,"velocity-plugin.json","dev/rive/velocity/RiveVelocity.class");
            inspect(panel);
            require(panel,"dev/rive/web/Web.class","static/app.js",META+"react/LICENSE",META+"react-dom/LICENSE",META+"scheduler/LICENSE");
            String root=Path.of(web.getName()).getFileName().toString().replaceFirst("[.]zip$","/");
            String jar=root+"lib/"+Path.of(panel.getName()).getFileName();
            require(web,root+"bin/rive-web",root+"bin/rive-web.bat",root+"notices/THIRD_PARTY_NOTICES",
                    root+"notices/LICENSE",root+"notices/RUNTIME_COMPONENTS.txt",jar);
            try(var packaged=web.getInputStream(web.getEntry(jar));var original=Files.newInputStream(Path.of(panel.getName()))) {
                check(Arrays.equals(packaged.readAllBytes(),original.readAllBytes()),"Panel JAR differs from distribution");
            }
            installation(Path.of(paper.getName()),Path.of(velocity.getName()),Path.of(web.getName()));
            System.out.println("Thin API, Paper, Velocity, web, installation ZIP and checksum checks passed");
        }
    }
}
