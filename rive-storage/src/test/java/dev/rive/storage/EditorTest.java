package dev.rive.storage;

import dev.rive.common.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class EditorTest {
    Database db;
    Access access;
    Editor editor;
    UUID id=UUID.randomUUID();
    Actor actor=new Actor(id.toString(),"Staff");
    Editor.Edit edit=new Editor.Edit("rank","mod","test.use","allow","server=local","1h");
    @BeforeEach void open() {
        db=new Database(new Settings("local","jdbc:sqlite::memory:","","",2),Logger.getAnonymousLogger());
        db.open().join();
        access=new Access(db,List.of());
        access.seed(Map.of("default",0,"mod",10),List.of()).join();
        editor=new Editor(db);
        access.set(Actor.CONSOLE,"user",id.toString(),"rivecore.admin.editor",true,Map.of(),Long.MAX_VALUE).join();
    }
    @AfterEach void close() {db.close();}
    @Test void tokenIsSingleUseAndReadOnly() {
        var code=editor.issue(actor,List.of()).join();
        var key=editor.redeem(code).join();
        assertThrows(CompletionException.class,()->editor.redeem(code).join());
        var session=editor.authorize(key).join();
        assertFalse(session.write());
        assertThrows(CompletionException.class,()->editor.apply(key,session,1,List.of(edit)).join());
        db.write(tx->tx.update("UPDATE web_sessions SET expires=0")).join();
        assertThrows(CompletionException.class,()->editor.authorize(key).join());
    }
    @Test void previewChecksSubjectsAndBatchFieldsBeforeWriting() {
        assertThrows(CompletionException.class,()->editor.preview("rank","missing").join());
        assertThrows(CompletionException.class,()->editor.preview("user","0-0-0-0-0").join());
        assertEquals(editor.preview("rank","mod").join(),editor.preview("rank","MOD").join());
        assertThrows(IllegalArgumentException.class,()->new Editor.Edit("rank","mod",null,"allow","","1h"));
        assertThrows(IllegalArgumentException.class,()->new Editor.Edit("rank","mod","n".repeat(161),"allow","","1h"));
        assertThrows(IllegalArgumentException.class,()->editor.apply("",null,0,Arrays.asList(edit,null)));
    }
    @Test void commitsAtomicallyAndRejectsConflicts() {
        access.set(Actor.CONSOLE,"user",id.toString(),"rivecore.policy.root",true,Map.of(),Long.MAX_VALUE).join();
        var key=editor.redeem(editor.issue(actor,List.of()).join()).join();
        var session=editor.authorize(key).join();
        long version=editor.preview("rank","mod").join().revision();
        var cycle=new Editor.Edit("parent","mod","mod","allow","","permanent");
        assertThrows(CompletionException.class,()->editor.apply(key,session,version,List.of(edit,cycle)).join());
        assertTrue(editor.preview("rank","mod").join().rules().isEmpty());
        assertEquals(1,editor.apply(key,session,version,List.of(edit)).join());
        assertThrows(CompletionException.class,()->editor.apply(key,session,version,List.of(edit)).join());
        access.set(Actor.CONSOLE,"user",id.toString(),"rivecore.admin.editor",false,Map.of(),Long.MAX_VALUE).join();
        assertThrows(CompletionException.class,()->editor.authorize(key).join());
    }
}
