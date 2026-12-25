package local.l4160;

import java.io.IOException;
import java.util.*;
import static local.l4160.Checks.*;

final class DiscoveryChecks {
    static void run() {
        test("resolve timeout never releases system slot; cancelled waiters removed",()->{
            ResolveQueue queue=new ResolveQueue(); List<String> events=new ArrayList<>();
            Runnable first=()->events.add("old"), cancelled=()->events.add("cancelled");
            queue.offer(first); queue.offer(cancelled); queue.cancelWaiter(first);
            queue.cancelWaiter(cancelled); queue.offer(()->events.add("new"));
            check(events.equals(Arrays.asList("old")));
            queue.done(); check(events.equals(Arrays.asList("old","new")));
        });
        test("announcement -> UI click -> model/read failure; cancelled UI callback ignored",()->{
            PrinterSim s=new PrinterSim(); Map<String,Runnable> buttons=new LinkedHashMap<>();
            List<String> status=new ArrayList<>();
            Candidates list=new Candidates("10.0.0.2",24);
            Candidates.View view=(ip,label,click)->{check(label.contains(ip)); buttons.put(ip,click);};
            java.util.function.Consumer<String> select=ip->{
                list.stop(); ReadTask task=new ReadTask();
                try { s.client().inspect(()->task.confirm(()->status.add("read"))); }
                catch(IOException failure){status.add(task.failure(ip));}
            };
            list.publish("10.0.0.8","Epson","IPP",view,select);
            list.publish("10.0.0.9","","WS-Discovery",view,select);
            check(buttons.size()==2 && s.packets==0);
            s.fault="snmp"; buttons.get("10.0.0.8").run();
            check(status.size()==1 && status.get(0).contains("Модель не подтверждена"));
            s.fault="address"; buttons.get("10.0.0.9").run();
            check(status.size()==3 && status.get(1).equals("read") && status.get(2).contains("Ошибка чтения"));
            list.publish("10.0.0.10","","IPP",view,select);
            ReadTask late=new ReadTask(); late.cancel(); late.confirm(()->status.add("late"));
            check(buttons.size()==2 && status.size()==3 && s.writes.isEmpty());
        });
        test("both announcements selectable before SNMP; failed model keeps list",()->{
            PrinterSim s=new PrinterSim(); s.fault="snmp";
            Candidates c=new Candidates("192.168.0.2",24);
            check(c.add("192.168.0.25","Epson","IPP"));
            check(c.add("192.168.0.26","Other","WSD"));
            check(s.packets==0 && c.size()==2);
            c.stop();
            List<String> phases=new ArrayList<>();
            reject(()->s.client().inspect(()->phases.add("read")));
            check(s.packets==1 && phases.isEmpty() && s.writes.isEmpty());
            check(c.label("192.168.0.25").contains("Epson") && c.label("192.168.0.26").contains("Other"));
        });
        test("failed EE after confirmed model leaves IP visible",()->{
            PrinterSim s=new PrinterSim(); s.fault="address";
            Candidates c=new Candidates("10.0.0.2",24);
            check(c.add("10.0.0.8","L4160","IPPS"));
            List<Integer> at=new ArrayList<>();
            reject(()->s.client().inspect(()->at.add(s.packets)));
            check(at.equals(Arrays.asList(2)) && s.packets==3 && s.writes.isEmpty());
            check(c.label("10.0.0.8").contains("10.0.0.8"));
        });
        test("wrong printer never reaches read phase",()->{
            PrinterSim s=new PrinterSim(); s.identity="MFG:EPSON;MDL:L4161;";
            reject(()->s.client().inspect(()->{throw new AssertionError();}));
            check(s.di==1 && s.reads==0);
        });
        test("discovery deduplicates by IP and ignores late results",()->{
            Candidates c=new Candidates("10.0.0.2",24);
            check(c.add("10.0.0.9","","WS-Discovery"));
            check(c.add("10.0.0.9","Epson\n\u202e","IPP"));
            check(!c.add("10.0.0.9","Epson","IPP"));
            String label=c.label("10.0.0.9");
            check(c.size()==1 && label.contains("Epson") && label.contains("IPP") && label.contains("WS-Discovery") && !label.contains("\u202e"));
            c.stop(); check(!c.add("10.0.0.10","p","IPP") && c.size()==1);
        });
        test("reject off-link, self, multicast, URLs and broadcast",()->{
            Candidates c=new Candidates("10.0.0.2",24);
            for(String ip:new String[]{"10.0.0.2","10.0.0.255","10.0.1.3","239.255.255.250","https://10.0.0.3/"})
                check(!c.add(ip,"printer","IPP"));
            check(c.size()==0);
        });
        test("bounded candidate list",()->{
            Candidates c=new Candidates("10.0.0.2",24);
            for(int i=10;i<80;i++) c.add("10.0.0."+i,"printer","IPP");
            check(c.size()==32);
        });
        test("DNS-SD Android dotted names and printer-only types",()->{
            for(String kind:new String[]{"_ipp._tcp","_printer._tcp.","._ipps._tcp.","_PDL-DATASTREAM._tcp.local.","_ipp._tcp.local"})
                check(Candidates.protocol(kind)!=null);
            for(String kind:new String[]{null,"_http._tcp","_ipp._tcp.fake","_scanner._tcp"}) check(Candidates.protocol(kind)==null);
        });
        test("cancelled read closes socket and ignores late registration",()->{
            ReadTask t=new ReadTask(); int[] closed={0};
            t.attach(()->closed[0]++); t.cancel(); t.cancel();
            check(closed[0]==1 && t.cancelled());
            reject(()->t.attach(()->closed[0]++)); check(closed[0]==2);
        });
    }
}
