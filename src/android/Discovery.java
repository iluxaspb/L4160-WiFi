package local.l4160;

import android.net.nsd.*;
import android.net.wifi.WifiManager;
import android.os.*;
import java.net.*;
import java.util.*;
import java.io.IOException;
import java.util.concurrent.*;

/** Both producers publish untrusted announcements, never SNMP requests. UI owns all state. */
@SuppressWarnings("deprecation")
final class Discovery {
    interface Callback extends Candidates.View {
        void select(String ip);
        void done(int count, String note);
    }
    private static final ResolveQueue RESOLVES = new ResolveQueue();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final NsdManager nsd;
    private final Wifi wifi;
    private final Callback result;
    private final Candidates candidates;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ReadTask wsd = new ReadTask();
    private final List<Listener> listeners = new ArrayList<>();
    private final Queue<NsdServiceInfo> queue = new ArrayDeque<>();
    private final Set<String> services = new HashSet<>();
    private WifiManager.MulticastLock lock;
    private Resolve active;
    private boolean stopped, multicastFailed, wsdFailed;
    private final Runnable timeout = this::finish;

    Discovery(NsdManager nsd, Wifi wifi, Callback result) {
        this.nsd=nsd; this.wifi=wifi; this.result=result;
        candidates=wifi.candidates();
    }
    void start(WifiManager manager) {
        ui.postDelayed(timeout,15000);
        try {
            lock=manager.createMulticastLock("L4160:search");
            lock.setReferenceCounted(false);
            lock.acquire();
        } catch (RuntimeException e) { multicastFailed=true; }
        worker.execute(this::probe);
        for (String kind : Candidates.TYPES) {
            Listener listener = new Listener(kind);
            try {
                if (Build.VERSION.SDK_INT >= 33)
                    nsd.discoverServices(kind,NsdManager.PROTOCOL_DNS_SD,wifi.network,ui::post,listener);
                else nsd.discoverServices(kind,NsdManager.PROTOCOL_DNS_SD,listener);
                listeners.add(listener);
            } catch (RuntimeException ignored) { /* Other services and WSD remain independent. */ }
        }
    }
    void stop() {
        if (stopped) return;
        stopped=true;
        candidates.stop();
        ui.removeCallbacks(timeout);
        wsd.cancel(); worker.shutdownNow();
        for (Listener listener:listeners) {
            try { nsd.stopServiceDiscovery(listener); } catch (RuntimeException ignored) {}
        }
        RESOLVES.cancelWaiter(begin);
        if (active!=null) {
            active.owner=null;
            active.abort();
            active=null;
        }
        try { if (lock!=null && lock.isHeld()) lock.release(); } catch (RuntimeException ignored) {}
    }
    private void finish() {
        if (stopped) return;
        boolean incomplete=queued || active!=null;
        stop();
        String note="";
        if (multicastFailed) note+=" Не удалось включить multicast.";
        if (incomplete) note+=" DNS-SD не успел определить все адреса.";
        else if (listeners.isEmpty()) note+=" DNS-SD недоступен.";
        else if (!services.isEmpty() && candidates.size()==0) note+=" Есть объявления, но нет доступных адресов IPv4.";
        if (wsdFailed) note+=" WS-Discovery недоступен.";
        result.done(candidates.size(),note);
    }
    private void announce(String ip,String name,String protocol) {
        candidates.publish(ip,name,protocol,result,result::select);
    }

    private void probe() {
        // Two typed Probes, one per WS-D dialect. Replies are unicast to this ephemeral port.
        long deadline=SystemClock.elapsedRealtime()+6500;
        try (MulticastSocket socket=new MulticastSocket(null)) {
            wsd.attach(socket);
            wifi.bindDiscovery(socket);
            InetAddress group=InetAddress.getByAddress(new byte[]{(byte)239,-1,-1,(byte)250});
            String[] ids={"urn:uuid:"+UUID.randomUUID(),"urn:uuid:"+UUID.randomUUID()};
            for (int i=0; i<ids.length; i++) {
                if (wsd.cancelled()) return;
                byte[] packet=Wsd.probe(ids[i],i==1);
                socket.send(new DatagramPacket(packet,packet.length,group,3702));
            }
            byte[] buffer=new byte[16385];
            for (int i=0; i<64 && !wsd.cancelled(); i++) {
                long remaining=deadline-SystemClock.elapsedRealtime();
                if (remaining<=0) break;
                socket.setSoTimeout((int)remaining);
                DatagramPacket reply=new DatagramPacket(buffer,buffer.length);
                try { socket.receive(reply); } catch (SocketTimeoutException end) { break; }
                if (reply.getLength()>=buffer.length || !(reply.getAddress() instanceof Inet4Address)) continue;
                String ip=reply.getAddress().getHostAddress();
                try { wifi.destination(ip); } catch(IOException ignored) { continue; }
                byte[] body=Arrays.copyOf(buffer,reply.getLength());
                if (Wsd.accept(body,ids[0],false) || Wsd.accept(body,ids[1],true))
                    ui.post(()->announce(ip,"","WS-Discovery"));
            }
        } catch(IOException | RuntimeException e) {
            if(!wsd.cancelled()) ui.post(()->wsdFailed=true);
        }
    }

    private final class Listener implements NsdManager.DiscoveryListener {
        final String kind;
        Listener(String kind) { this.kind=kind; }
        public void onServiceFound(NsdServiceInfo info) {
            ui.post(() -> {
                if (stopped || services.size()>=48 || info==null) return;
                String via=Candidates.protocol(kind);
                if (!via.equals(Candidates.protocol(info.getServiceType()))) return;
                if (services.add(kind+":"+info.getServiceName())) { queue.offer(info); resolveNext(); }
            });
        }
        public void onStartDiscoveryFailed(String t,int e) { ui.post(() -> listeners.remove(this)); }
        public void onDiscoveryStarted(String t) {}
        public void onServiceLost(NsdServiceInfo i) {}
        public void onDiscoveryStopped(String t) {}
        public void onStopDiscoveryFailed(String t,int e) {}
    }
    private boolean queued;
    private final Runnable begin=this::beginResolve;
    private void resolveNext() {
        if (stopped || queued || active!=null || queue.isEmpty()) return;
        queued=true;
        RESOLVES.offer(begin);
    }
    private void beginResolve() {
        queued=false;
        Resolve r=new Resolve(this,queue.remove());
        active=r;
        if (Build.VERSION.SDK_INT>=34) ui.postDelayed(r.expire,3000);
        try { nsd.resolveService(r.service,r); }
        catch (RuntimeException e) { r.complete(null); }
    }
    private void resolved(NsdServiceInfo service,NsdServiceInfo info) {
        active=null;
        if (info!=null && (Build.VERSION.SDK_INT<33 || info.getNetwork()==null || wifi.network.equals(info.getNetwork()))) {
            List<InetAddress> addresses = Build.VERSION.SDK_INT>=34 ? info.getHostAddresses() : Collections.singletonList(info.getHost());
            for (InetAddress address:addresses) {
                if (address instanceof Inet4Address)
                    announce(address.getHostAddress(),service.getServiceName(),Candidates.protocol(service.getServiceType()));
            }
        }
        resolveNext();
    }
    private static final class Resolve implements NsdManager.ResolveListener {
        Discovery owner;
        final NsdServiceInfo service;
        final Handler ui;
        final NsdManager nsd;
        final Runnable expire=this::abort;
        boolean complete, stopping;
        Resolve(Discovery owner,NsdServiceInfo service) {
            this.owner=owner; this.service=service; ui=owner.ui; nsd=owner.nsd;
        }
        void abort() {
            if (Build.VERSION.SDK_INT>=34 && !stopping) {
                stopping=true;
                try { nsd.stopServiceResolution(this); } catch(RuntimeException ignored) {}
            }
        }
        public void onResolveFailed(NsdServiceInfo i,int e) { ui.post(() -> complete(null)); }
        public void onServiceResolved(NsdServiceInfo i) { ui.post(() -> complete(i)); }
        public void onResolutionStopped(NsdServiceInfo i) { ui.post(()->complete(null)); }
        void complete(NsdServiceInfo info) {
            if (complete) return;
            complete=true;
            ui.removeCallbacks(expire);
            RESOLVES.done();
            if (owner!=null) owner.resolved(service,info);
            owner=null;
        }
    }
}
