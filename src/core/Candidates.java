package local.l4160;

import java.io.IOException;
import java.util.*;

/** Main-thread list of unverified printer announcements. Never authorizes a write. */
final class Candidates {
    static final List<String> TYPES = Collections.unmodifiableList(Arrays.asList(
        "_ipp._tcp", "_ipps._tcp", "_printer._tcp", "_pdl-datastream._tcp", "_riousbprint._tcp"));
    static String protocol(String kind) {
        if (kind == null) return null;
        String type = kind.toLowerCase(Locale.ROOT).replaceFirst("^\\.", "").replaceFirst("(?:\\.local)?\\.?$", "");
        if (!TYPES.contains(type)) return null;
        return type.substring(1,type.indexOf('.')).toUpperCase(Locale.ROOT);
    }
    private static final class Entry {
        String name = "";
        final Set<String> protocols = new LinkedHashSet<>();
    }
    private final Map<String,Entry> entries = new LinkedHashMap<>();
    private final String local;
    private final int prefix;
    private boolean stopped;
    Candidates(String local, int prefix) { this.local=local; this.prefix=prefix; }
    interface View { void found(String ip, String label, Runnable click); }
    void publish(String ip,String name,String via,View view,java.util.function.Consumer<String> select) {
        if (add(ip,name,via)) view.found(ip,label(ip),()->select.accept(ip));
    }
    boolean add(String ip, String name, String via) {
        if (stopped || via==null) return false;
        try { Lan.host(ip,local,prefix); } catch (IOException e) { return false; }
        Entry entry=entries.get(ip);
        if (entry==null) {
            if (entries.size()>=32) return false;
            entry=new Entry(); entries.put(ip,entry);
        }
        boolean changed=entry.protocols.add(via);
        if (entry.name.isEmpty() && name!=null) {
            String clean=name.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]"," ").trim();
            entry.name=clean.substring(0,Math.min(clean.length(),64));
            changed |= !entry.name.isEmpty();
        }
        return changed;
    }
    String label(String ip) {
        Entry e=entries.get(ip);
        return (e.name.isEmpty()?"Сетевой принтер":e.name)+"\n"+ip+"  ·  "+String.join(", ",e.protocols);
    }
    int size() { return entries.size(); }
    void stop() { stopped=true; }
}
