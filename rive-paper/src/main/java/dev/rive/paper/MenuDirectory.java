package dev.rive.paper;

import java.util.*;
import java.util.function.Predicate;

/** Cursor for a list of command arguments. Never treat the search string as an argument. */
record MenuDirectory(String query,int page,int origin) {
    static final MenuDirectory FIRST=new MenuDirectory("",0,0);

    record Layout(int rows,int previous,int search,int close,int back,int next) {
        Layout {
            if (rows<2 || rows>6) throw new IllegalArgumentException("directory.rows");
            var slots=Set.of(previous,search,close,back,next);
            if (slots.stream().anyMatch(i->i<0 || i>8)) throw new IllegalArgumentException("directory.footer");
        }
        int capacity() {return (rows-1)*9;}
    }
    record Page(List<String> entries,boolean more) {}

    MenuDirectory {
        query=query.strip().toLowerCase(Locale.ROOT);
        if (page<0 || origin<0 || query.length()>64 || query.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("invalid");
    }
    MenuDirectory search(String text) {
        if (text.isBlank()) return back();
        return new MenuDirectory(text,0,query.isEmpty()?page:origin);
    }
    MenuDirectory back() {return new MenuDirectory("",query.isEmpty()?page:origin,0);}
    MenuDirectory step(int delta) {return new MenuDirectory(query,Math.addExact(page,delta),origin);}

    // Test visibility before counting an entry toward the page, including the lookahead.
    Page slice(List<String> names,Layout layout,Predicate<String> visible) {
        int size=layout.capacity();
        long skip=(long)page*size;
        var entries=new ArrayList<String>(size);
        for (var name:names) {
            if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (!visible.test(name)) continue;
            if (skip>0) {skip--;continue;}
            if (entries.size()==size) return new Page(List.copyOf(entries),true);
            entries.add(name);
        }
        return new Page(List.copyOf(entries),false);
    }
}
