package local.l4160;

import android.net.*;
import java.io.IOException;
import java.net.*;
import java.util.Arrays;

/** Pin an operation to the originally selected Wi-Fi and directly attached IPv4 prefix. */
@SuppressWarnings("deprecation")
final class Wifi {
    private final ConnectivityManager cm;
    private final java.io.File directory;
    final Network network;
    private final LinkAddress link;

    private static boolean wifi(ConnectivityManager cm, Network net) {
        NetworkCapabilities c = cm.getNetworkCapabilities(net);
        return c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
    }
    static Wifi current(ConnectivityManager cm, java.io.File directory) throws IOException {
        Network active = cm.getActiveNetwork();
        if (active != null && wifi(cm, active)) return new Wifi(cm, directory, active);
        Network found = null;
        for (Network n : cm.getAllNetworks()) {
            if (!wifi(cm,n)) continue;
            if (found != null) throw new IOException("Выберите одну сеть Wi-Fi.");
            found = n;
        }
        if (found == null) throw lost();
        return new Wifi(cm, directory, found);
    }
    private Wifi(ConnectivityManager cm, java.io.File directory, Network net) throws IOException {
        this.directory = directory;
        this.cm = cm;
        network = net;
        LinkProperties props = cm.getLinkProperties(net);
        if (props != null) for (LinkAddress a : props.getLinkAddresses()) {
            if (a.getAddress() instanceof Inet4Address && a.getAddress().isSiteLocalAddress()) {
                link = a;
                return;
            }
        }
        throw lost();
    }
    private static IOException lost() { return new IOException("Проверьте подключение к частной сети Wi-Fi с принтером."); }
    InetAddress destination(String ip) throws IOException {
        return Lan.host(ip,link.getAddress().getHostAddress(),link.getPrefixLength());
    }
    private void ensure(InetAddress peer) throws IOException {
        LinkProperties props = cm.getLinkProperties(network);
        if (props == null || !wifi(cm,network) || !props.getLinkAddresses().contains(link)) throw lost();
        for (RouteInfo route : props.getRoutes()) {
            InetAddress gateway = route.getGateway();
            if (route.matches(peer) && gateway != null && !gateway.isAnyLocalAddress()
                    && route.getDestination().getPrefixLength() >= link.getPrefixLength()) throw lost();
        }
    }
    Candidates candidates() {
        return new Candidates(link.getAddress().getHostAddress(), link.getPrefixLength());
    }
    void bindDiscovery(MulticastSocket socket) throws IOException {
        ensure(link.getAddress());
        NetworkInterface iface = NetworkInterface.getByInetAddress(link.getAddress());
        if (iface == null) throw lost();
        network.bindSocket(socket);
        socket.bind(new InetSocketAddress(link.getAddress(),0));
        socket.setNetworkInterface(iface);
        socket.setTimeToLive(1);
    }
    Printer.Levels run(String ip, Printer.Levels before, boolean main, boolean edge,
                       ReadTask read, Runnable confirmed) throws IOException {
        boolean enteredReset=false;
        try {
            InetAddress peer = destination(ip);
            ensure(peer);
            try (DatagramSocket socket = new DatagramSocket(null)) {
                if (before == null) read.attach(socket);
                network.bindSocket(socket);
                socket.bind(new InetSocketAddress(link.getAddress(),0));
                socket.connect(new InetSocketAddress(peer,161));
                socket.setSoTimeout(2500);
                Printer printer = new Printer(bytes -> {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Операция остановлена.");
                    ensure(peer);
                    socket.send(new DatagramPacket(bytes,bytes.length,peer,161));
                    DatagramPacket reply = new DatagramPacket(new byte[8193],8193);
                    socket.receive(reply);
                    if (reply.getLength() > 8192 || !peer.equals(reply.getAddress()) || reply.getPort()!=161)
                        throw new IOException("Неожиданный ответ по Wi-Fi.");
                    return Arrays.copyOf(reply.getData(),reply.getLength());
                }, directory);
                if (before == null) return printer.inspect(confirmed);
                enteredReset=true;
                return printer.reset(before,main,edge);
            }
        } catch (IOException | RuntimeException error) {
            if (before!=null && !enteredReset)
                throw new Printer.BeforeWrite(new IOException("Проверьте соединение Wi-Fi с принтером."));
            throw error;
        }
    }
}
