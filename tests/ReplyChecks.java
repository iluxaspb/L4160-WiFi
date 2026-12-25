package local.l4160;

import java.io.IOException;
import static local.l4160.Checks.*;

final class ReplyChecks {
    private static final String ID="MFG:EPSON;CMD:ESCPL2,BDC,D4,D4PX,ESCPR1;MDL:L4160 Series;CLS:PRINTER;DES:EPSON L4160 Series;CID:EpsonRGB;FID:FXN,DPN,WFA,ETN,AFN,DAN;RID:40;";
    private static String sized(String body) {
        int size=body.length()+2;
        return ""+(char)(size>>8)+(char)(size&255)+body;
    }
    static void run() {
        test("MIB cannot hide explicit wrong model in DI",()->{
            PrinterSim s=new PrinterSim(); s.deviceId=ID; s.remoteId="MFG:EPSON;MDL:L4150;";
            Printer p=s.client(); reject(()->p.reset(p.inspect(),true,true));
            check(s.reads==0 && s.writes.isEmpty());
        });
        test("silent MIB still allows known DI, no repeated request",()->{
            PrinterSim s=new PrinterSim(); s.fault="mibTimeout"; s.remoteId=ID;
            check(s.client().inspect().identified() && s.di==2 && s.remote==1);
        });
        test("unknown BDC frame cannot hide behind a valid model",()->{
            PrinterSim s=new PrinterSim(); s.deviceId="@BDC BAD:foo;MFG:EPSON;MDL:L4160;\f";
            reject(s.client()::inspect); check(s.reads==0 && s.writes.isEmpty());
        });
        test("BDC DI without PS terminator, corroborated by MIB",()->{
            PrinterSim s=new PrinterSim(); s.remoteId="\0@BDC DI\r\n"+ID; s.deviceId=ID;
            check(s.client().inspect().identified() && s.remote==1);
        });
        test("different DI at final preflight stops write despite constant MIB",()->{
            PrinterSim s=new PrinterSim(); s.deviceId=ID; s.remoteId=ID;
            Printer p=s.client(); Printer.Levels before=p.inspect(); s.remoteId=ID.replace("L4160","L4150");
            reject(()->p.reset(before,true,true)); check(s.writes.isEmpty());
        });
        test("plain Epson device ID with absent DI, full cycle",()->{
            PrinterSim s=new PrinterSim(); s.deviceId=ID; s.remoteId="";
            Printer p=s.client(); Printer.Levels l=p.inspect();
            check(l.identified() && l.main==10913 && l.edge==1631 && s.remote==1);
            Printer.Levels after=p.reset(l,true,true);
            check(s.di==8 && s.remote==4 && s.writes.size()==10 && !after.unfinished && after.main==0 && after.edge==0);
        });
        test("IEEE 1284 big-endian length, nested BER lengths >255",()->{
            PrinterSim s=new PrinterSim(); s.deviceId=sized(ID+"X:"+ID.replace(';',',')+";");
            check(s.client().inspect().identified() && s.remote==1);
        });
        test("expanded keys, leading and terminal NUL padding",()->{
            PrinterSim s=new PrinterSim(); s.deviceId="\0MANUFACTURER: Epson;MODEL: EPSON L4160 Series;\r\n\0";
            check(s.client().inspect().identified() && s.remote==1);
        });
        test("unsupported Epson ID OID uses remote DI for each identification",()->{
            PrinterSim s=new PrinterSim(); s.fault="noSuch"; s.remoteId="\0@BDC DI\r\n"+ID+"\f";
            Printer p=s.client(); p.reset(p.inspect(),true,true);
            check(s.di==8 && s.remote==4 && s.writes.size()==10);
        });
        test("empty device ID uses unframed DI; no switching identity during reset",()->{
            PrinterSim s=new PrinterSim(); s.deviceId=""; s.remoteId=ID;
            Printer p=s.client(); Printer.Levels before=p.inspect(); check(s.remote==1);
            s.remoteId=ID.replace("RID:40","RID:41");
            reject(()->p.reset(before,true,true)); check(s.writes.isEmpty() && s.remote==2);
        });
        test("remote EJL identification is not a PS service response",()->{
            PrinterSim s=new PrinterSim(); s.deviceId=""; s.remoteId="\0@EJL ID\r\n"+ID;
            check(s.client().inspect().identified() && s.remote==1);
        });
        test("SOH before BDC PS on EE and ACK, including readback",()->{
            PrinterSim s=new PrinterSim(); s.header="\1@BDC PS\r\n"; s.deviceId=ID;
            Printer p=s.client(); check(!p.reset(p.inspect(),true,true).unfinished && s.writes.size()==10);
        });
        test("noSuchName for another OID does not trigger fallback",()->{
            PrinterSim s=new PrinterSim(); s.fault="noSuchWrongOid";
            reject(s.client()::inspect); check(s.remote==0 && s.packets==1);
        });
        for(String bad:new String[]{ID+"MODEL:L4150;",ID+"MANUFACTURER:OTHER;",ID+"MDL:L4160;",
                "MFG:EPSON;MDL:L4160X;", "MDL:L4160;", "MFG:EPSON;DES:L4160;", ID+"\0MDL:L4150;",
                "MFG:EPSON;MDL:L4160", "\0\5"+ID, "\0@BDC DI\r\n"+ID+"\f"+ID, ID+"di:NA;"}) {
            test("contradictory or corrupt ID cannot fall back #"+total,()->{
                PrinterSim s=new PrinterSim(); s.deviceId=bad; s.remoteId=ID;
                reject(()->s.client().inspect(()->{throw new AssertionError();}));
                check(s.packets==1 && s.remote==0 && s.reads==0 && s.writes.isEmpty());
            });
        }
        test("safe format diagnostic without ID contents",()->{
            PrinterSim s=new PrinterSim(); s.deviceId="@BDC DI\r\nMFG:EPSON;MDL:L4160;SN:PRIVATE123;\fgarbage";
            try { s.client().inspect(); throw new AssertionError(); }
            catch(IOException e) { check(e.getMessage().contains("ID/") && !e.getMessage().contains("PRIVATE")); }
        });
        test("model changed before write: unambiguous stop message",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels before=p.inspect();
            s.deviceId="MFG:EPSON;MDL:L4150;";
            try { p.reset(before,true,true); throw new AssertionError(); }
            catch(IOException e) { check(e.getMessage().contains("Запись не началась") && s.writes.isEmpty()); }
        });
        test("bad counter address names phase and never displays data",()->{
            PrinterSim s=new PrinterSim(); s.fault="address";
            try { s.client().inspect(); throw new AssertionError(); }
            catch(IOException e) { check(e.getMessage().contains("EE/") && !e.getMessage().contains("001E")); }
        });
        test("invalid service reply when reading serial is identifiable",()->{
            PrinterSim s=new PrinterSim(); s.fault="serialCut";
            try { s.client().inspect(); throw new AssertionError(); }
            catch(IOException e) { check(e.getMessage().contains("SN/") && s.reads==5 && s.writes.isEmpty()); }
        });
        test("unwritable marker stops before write and reports it",()->{
            PrinterSim s=new PrinterSim(); Printer p=new Printer(s::reply,new java.io.File(s.dir,"missing/folder"));
            Printer.Levels before=p.inspect();
            try { p.reset(before,true,true); throw new AssertionError(); }
            catch(IOException e) { check(e instanceof Printer.BeforeWrite && e.getMessage().contains("Запись не началась") && s.writes.isEmpty()); }
        });
        test("existing marker warns about previous operation and never repeats",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels before=p.inspect(); s.fault="denied";
            reject(()->p.reset(before,true,true)); s.fault="";
            try { p.reset(before,true,true); throw new AssertionError(); }
            catch(IOException e) { check(e.getMessage().contains("Предыдущая запись") && s.writes.size()==1); }
        });
        test("missing ACK terminator never retried, pending survives",()->{
            PrinterSim s=new PrinterSim(); Printer p=s.client(); Printer.Levels before=p.inspect(); s.fault="ackCut";
            try { p.reset(before,true,true); throw new AssertionError(); }
            catch(IOException e) { check(e.getMessage().contains("ACK/") && !e.getMessage().contains("Запись не началась")); }
            check(s.writes.size()==1 && s.client().pending(before));
        });
    }
}
