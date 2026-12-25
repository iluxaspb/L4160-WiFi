package local.l4160;

import java.io.IOException;
import java.util.*;

public final class Checks {
    interface Test { void run() throws IOException; }
    static int total, failed;
    static void test(String name, Test t) {
        total++;
        try { t.run(); System.out.println("PASS " + name); }
        catch(Throwable e) { failed++; System.err.println("FAIL "+name+" "+e+" "+e.getStackTrace()[0]); }
    }
    static void check(boolean b) { if(!b) throw new AssertionError(); }
    static void reject(Test t) { try {t.run(); throw new AssertionError("must reject");} catch(IOException expected) {} }
    public static void main(String[] args) {
        DiscoveryChecks.run();
        ReplyChecks.run();
        test("L4160 percentages and byte order",()->{
            PrinterSim s=new PrinterSim();
            Printer.Levels l=s.client().inspect();
            check(l.main==10913 && l.edge==1631 && l.mainPercent()==100 && l.edgePercent()==100);
            check(s.di==2 && s.remote==1 && s.reads==5 && s.writes.isEmpty());
        });
        test("shared high byte, bare block",()->{
            PrinterSim s=new PrinterSim(); s.cells[47]=1; s.fault="bare"; s.identity="MFG:EPSON;MDL:L4160;";
            Printer.Levels l=s.client().inspect();
            check(l.main==76449 && l.edge==67167);
        });
        for(String name:new String[]{"MDL:L4160;","MFG:OTHER;MDL:L4160;","MFG:EPSON;MDL:L4160X;","MFG:EPSON;MDL:L4168 Series;","MFG:EPSON;DES:L4160;","MFG:EPSON;MDL:L4160;MDL:L4150;","MFG:EPSON;MDL:L4160;MFG:OTHER;"})
            test("reject "+name,()->{
                PrinterSim s=new PrinterSim(); s.identity=name;
                reject(s.client()::inspect); check(s.packets==1);
            });
        for(String f:new String[]{"address","extra","ambiguous","cut","ber","snmp","id","oid"})
            test("reject response: "+f,()->{
                PrinterSim s=new PrinterSim(); s.fault=f;
                reject(s.client()::inspect); check(s.packets==(Arrays.asList("address","extra","ambiguous").contains(f)?3:1));
            });
        test("require both confirmations",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels l=p.inspect();
            reject(()->p.reset(l,false,true)); reject(()->p.reset(l,true,false)); check(s.writes.isEmpty());
        });
        test("model changed before reset",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels l=p.inspect();
            s.identity="MFG:EPSON;MDL:L4150;"; reject(()->p.reset(l,true,true));
            check(s.di==3 && s.writes.isEmpty());
        });
        test("changed counters abort",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels l=p.inspect();
            s.cells[51]++; reject(()->p.reset(l,true,true)); check(s.writes.isEmpty());
        });
        for(String f:new String[]{"timeout","denied","ignored","conflict","stale"})
            test("fail closed: "+f,()->{
                PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels l=p.inspect(); s.fault=f;
                reject(()->p.reset(l,true,true));
                check(s.writes.size()==(f.equals("timeout")?2:f.equals("stale")?10:1));
            });
        test("profile reset, read all back",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client();
            Printer.Levels l=p.reset(p.inspect(),true,true);
            check(l.main==0 && l.edge==0 && !p.pending(l));
            check(s.writes.equals(Arrays.asList(48,49,47,52,53,54,50,51,55,28)));
            check(s.after.containsAll(s.writes));
            for(int a:s.writes) check(s.cells[a]==(a==54 || a==55?94:0));
        });
        test("same model and levels, different physical printer",()->{
            PrinterSim s=new PrinterSim(); Printer.Levels l=s.client().inspect();
            s.cells[1612]='9'; reject(()->s.client().reset(l,true,true)); check(s.writes.isEmpty());
        });
        test("invalid serial blocks write",()->{
            PrinterSim s=new PrinterSim(); Arrays.fill(s.cells,1604,1614,'0');
            reject(()->{ Printer p=s.client(); p.reset(p.inspect(),true,true); }); check(s.writes.isEmpty());
        });
        test("unverified late write survives new session despite zero counters",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels l=p.inspect(); s.fault="stale";
            reject(()->p.reset(l,true,true)); s.fault="";
            Printer restarted=s.client(); Printer.Levels zero=restarted.inspect();
            check(zero.main==0 && zero.edge==0 && zero.unfinished && restarted.pending(zero));
        });
        test("serialize outstanding resolution across discovery restarts",()->{
            ResolveQueue queue=new ResolveQueue(); List<Integer> log=new ArrayList<>();
            queue.offer(()->log.add(1)); queue.offer(()->log.add(2)); check(log.equals(Arrays.asList(1)));
            queue.done(); check(log.equals(Arrays.asList(1,2)));
        });
        test("private IPv4 host in actual /23",()->{
            check(Lan.host("192.168.3.1","192.168.2.99",23).getHostAddress().equals("192.168.3.1"));
        });
        for(String ip:new String[]{"example.com","127.0.0.1","192.168.2.99","192.168.2.0","192.168.3.255","192.168.4.1","192.168.2.256","192.168.02.3","224.0.0.1","::1","8.8.8.8"})
            test("block "+ip,()->reject(()->Lan.host(ip,"192.168.2.99",23)));
        test("bad prefix",()->reject(()->Lan.host("10.1.1.1","10.2.2.2",0)));
        System.out.println((total-failed)+"/"+total+" passed"); if(failed>0) System.exit(1);
    }
}
