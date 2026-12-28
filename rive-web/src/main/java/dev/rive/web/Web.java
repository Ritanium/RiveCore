package dev.rive.web;

import dev.rive.common.Settings;
import dev.rive.storage.*;
import java.util.*;
import java.util.logging.Logger;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class Web {
    public static void main(String[] args) { SpringApplication.run(Web.class,args); }
    @Bean(destroyMethod="close") Database database() {
        var env=System.getenv();
        var settings=new Settings("panel",Objects.requireNonNull(env.get("RIVE_JDBC_URL")),
                env.getOrDefault("RIVE_DB_USER",""),env.getOrDefault("RIVE_DB_PASSWORD",""),4);
        var db=new Database(settings,Logger.getLogger("RiveWeb"));
        db.open().join();
        return db;
    }
    @Bean Editor editor(Database db) {return new Editor(db);}
}
