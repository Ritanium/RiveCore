import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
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
            files.forEach(list::add);
            check(list.size()==1,"Expected one "+glob+" after clean build");
            return list.getFirst();
        }
    }
    public static void main(String[] args) throws Exception {
        try (var paper=new ZipFile("rive-paper/build/libs/RiveCore.jar");
             var velocity=new ZipFile("rive-velocity/build/libs/RiveCore-Velocity.jar");
             var web=new ZipFile(one("rive-web/build/distributions","rive-web-*.zip").toFile());
             var panel=new ZipFile(one("rive-web/build/libs","rive-web-*.jar").toFile())) {
            inspect(paper,"com/google/gson/","org/bukkit/","org/slf4j/","com/zaxxer/hikari/","me/clip/placeholderapi/","net/milkbowl/vault/");
            require(paper,"plugin.yml","dev/rive/paper/RiveCore.class","dev/rive/internal/hikari/HikariDataSource.class",
                    "redis/clients/jedis/Jedis.class","dev/rive/api/RiveAPI.class","lang/en_US.yml","placeholders.yml",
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
            System.out.println("Paper, Velocity and web package checks passed");
        }
    }
}
