package dev.rive.web;

import dev.rive.common.Settings;
import dev.rive.storage.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

class AccessFilterTest {
    @Test void requiresTlsAndValidSession() throws Exception {
        try(var db=new Database(new Settings("test","jdbc:sqlite::memory:","","",2),Logger.getAnonymousLogger())) {
            db.open().join();
            var filter=new AccessFilter(new Editor(db));
            var request=new MockHttpServletRequest("GET","/api/summary");
            var first=new MockHttpServletResponse();
            filter.doFilter(request,first,new MockFilterChain());
            assertEquals(403,first.getStatus());
            request.setSecure(true);
            var second=new MockHttpServletResponse();
            filter.doFilter(request,second,new MockFilterChain());
            assertEquals(401,second.getStatus());
            request.addHeader("Authorization","Bearer "+"A".repeat(43));
            var third=new MockHttpServletResponse();
            filter.doFilter(request,third,new MockFilterChain());
            assertEquals(401,third.getStatus());
        }
    }
}
