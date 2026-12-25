package local.l4160;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** In-memory SNMP peer. Parses the actual datagram, not the client's command objects. */
final class PrinterSim {
    String identity = "MFG:EPSON;CMD:ESCPL2,BDC,D4,D4PX,ESCPR1;MDL:L4160 Series;CLS:PRINTER;DES:EPSON L4160 Series;";
    String fault = "";
    String deviceId, remoteId;
    String header="\0@BDC PS\r\n";
    int di, remote, reads, packets;
    int[] cells = new int[1614];
    final java.io.File dir = new java.io.File(System.getProperty("sim.root"), UUID.randomUUID().toString());
    Printer client() { return new Printer(this::reply, dir); }
    List<Integer> writes = new ArrayList<>(), after = new ArrayList<>();
    Set<Integer> ids = new HashSet<>();
    PrinterSim() {
        require(dir.mkdir());
        Arrays.fill(cells, 3);
        for(int i=0;i<10;i++) cells[1604+i]="TST1234567".charAt(i);
        cells[48]=0xa1; cells[49]=42; cells[47]=0;
        cells[50]=95; cells[51]=6;
    }
    static void require(boolean b) { if(!b) throw new AssertionError("unexpected SNMP request"); }
    byte[] reply(byte[] q) throws IOException {
        packets++;
        // All requests here use short lengths; variable-size INTEGER request ID.
        int p=0;
        for (int octet : new int[]{48,q.length-2,2,1,0,4,6,112,117,98,108,105,99,160,q.length-15,2})
            require((q[p++]&255)==octet);
        int n=q[p++], id=0;
        require(n>0 && n<=4 && q[p]>=0);
        while(n-->0) id=id*256+(q[p++]&255);
        require(ids.add(id));
        int status=p+2;
        for(int v:new int[]{2,1,0,2,1,0,48,q.length-p-8,48,q.length-p-10,6,q.length-p-14})
            require(q[p++]==v);
        List<Integer> path=new ArrayList<>();
        while(p<q.length-2) {
            int num=0;
            do { num=num*128+(q[p]&127); } while(q[p++]<0);
            path.add(num);
        }
        require(q[p]==5 && q[p+1]==0);
        boolean direct=path.equals(Arrays.asList(43,6,1,4,1,1248,1,2,2,1,1,1,1,1));
        require(direct || path.subList(0,14).equals(Arrays.asList(43,6,1,4,1,1248,1,2,2,44,1,1,2,1)));
        List<Integer> op=path.subList(14,path.size());
        String body, raw=null;
        if(direct || op.equals(Arrays.asList(100,105,1,0,1))) {
            di++;
            if(!direct) remote++;
            if(direct && fault.equals("mibTimeout")) throw new java.net.SocketTimeoutException();
            raw=direct?deviceId:remoteId;
            body=identity;
        } else if(op.size()==11) {
            int a=op.get(9)+256*op.get(10);
            require(a<256 || a>=1604 && a<=1613);
            require(op.equals(Arrays.asList(124,124,7,0,73,8,65,190,160,a%256,a/256)));
            if(a<256) reads++;
            if(writes.size()==10) after.add(a);
            body=String.format(Locale.ROOT,"EE:%04X%02x;",fault.equals("address")?30:a,cells[a]);
            if(fault.equals("extra")) body=body.replace(";","F;");
            if(fault.equals("ambiguous")) body+=body;
            if(fault.equals("serialCut") && a==1604) raw=header+body;
            if(fault.equals("stale") && writes.size()==10 && a==28) body="EE:001C01;";
        } else {
            int a=op.get(9), v=op.get(11);
            require(op.equals(Arrays.asList(124,124,16,0,73,8,66,189,33,a,0,v,66,115,98,111,117,106,103,112)));
            require(di>=2 && reads>=5);
            writes.add(a);
            if(fault.equals("timeout") && writes.size()==2) throw new java.net.SocketTimeoutException();
            body="||:42:OK;";
            if(fault.equals("denied")) body="||:42:NA;";
            else if(fault.equals("conflict")) body+="||:42:NA;";
            else if(!fault.equals("ignored")) cells[a]=v;
        }
        String framed=raw!=null?raw:(fault.equals("bare")?"":header)+body+(fault.equals("cut")?"":"\f");
        byte[] val=framed.getBytes(StandardCharsets.ISO_8859_1);
        byte[] res=Arrays.copyOf(q,p+2+val.length);
        System.arraycopy(val,0,res,p+2,val.length);
        res[13]=(byte)162; res[p]=4; res[p+1]=(byte)val.length;
        if(fault.equals("snmp")) res[status]=2;
        if(fault.equals("id")) res[17]^=1;
        if(fault.equals("oid")) res[p-1]^=1;
        if(direct && fault.startsWith("noSuch")) {
            res=Arrays.copyOf(res,p+2); res[p]=5; res[p+1]=0;
            res[status]=2; res[status+3]=1;
            if(fault.equals("noSuchWrongOid")) res[p-1]^=1;
        }
        if(fault.equals("ackCut") && !writes.isEmpty() && op.size()>11)
            res=Arrays.copyOf(res,res.length-1);
        for(int pos:new int[]{p+1,status+7,status+5,14,1}) {
            int size=res.length-pos-1;
            if(size>=128) {
                int old=res.length, count=size>255?2:1;
                res=Arrays.copyOf(res,old+count);
                System.arraycopy(res,pos+1,res,pos+1+count,old-pos-1);
                res[pos++]=(byte)(128+count);
                if(count==2) res[pos++]=(byte)(size>>>8);
            }
            res[pos]=(byte)size;
        }
        return fault.equals("ber")?Arrays.copyOf(res,res.length-1):res;
    }
}
