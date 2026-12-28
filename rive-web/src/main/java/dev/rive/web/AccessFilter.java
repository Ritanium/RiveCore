package dev.rive.web;

import dev.rive.storage.Editor;
import java.io.IOException;
import java.util.concurrent.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
final class AccessFilter extends OncePerRequestFilter {
    private final Editor editor;
    private final DiscordEndpoint discord;
    AccessFilter(Editor editor) {this(editor,null);}
    @org.springframework.beans.factory.annotation.Autowired
    AccessFilter(Editor editor,DiscordEndpoint discord) {this.editor=editor;this.discord=discord;}
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws IOException,ServletException {
        res.setHeader("Content-Security-Policy","default-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'none'");
        res.setHeader("Referrer-Policy","no-referrer");
        res.setHeader("X-Content-Type-Options","nosniff");
        res.setHeader("Cache-Control","no-store");
        if (!req.isSecure()) {res.setStatus(403);return;}
        res.setHeader("Strict-Transport-Security","max-age=31536000");
        String path=req.getRequestURI();
        if (path.equals("/discord/interactions") && discord!=null) {
            discord.handle(req,res);
            return; // Always terminate here. No signed request is forwarded into the panel.
        }
        if (!java.util.Set.of("/","/index.html","/app.js","/app.css").contains(path)) {
            String value=req.getHeader("Authorization");
            if (value==null || !value.matches("Bearer [A-Za-z0-9_-]{43}")) {res.setStatus(401);return;}
            String key=value.substring(7);
            req.setAttribute("key",key);
            if (!path.equals("/api/redeem")) {
                try {req.setAttribute("session",editor.authorize(key).join());}
                catch (CompletionException e) {res.setStatus(401);return;}
            }
        }
        chain.doFilter(req,res);
    }
}
