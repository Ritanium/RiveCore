package dev.rive.paper;

import java.util.*;
import java.util.function.Function;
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
    record Page<T>(List<T> entries,boolean more) {}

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

    Page<String> slice(List<String> names,Layout layout,Predicate<String> visible) {
        return slice(names,layout,Function.identity(),visible);
    }

    // Preserve the exact target object that was shown. Never resolve a click by the display name.
    <T> Page<T> slice(Iterable<? extends T> values,Layout layout,Function<T,String> label,Predicate<T> visible) {
        int size=layout.capacity();
        long skip=(long)page*size;
        var entries=new ArrayList<T>(size);
        for (T value:values) {
            if (!query.isEmpty() && !label.apply(value).toLowerCase(Locale.ROOT).contains(query)) continue;
            if (!visible.test(value)) continue;
            if (skip>0) {skip--;continue;}
            if (entries.size()==size) return new Page<>(List.copyOf(entries),true);
            entries.add(value);
        }
        return new Page<>(List.copyOf(entries),false);
    }
}
