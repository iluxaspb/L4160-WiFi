package local.l4160;

import java.io.IOException;
import java.net.InetAddress;

final class Lan {
    private static int parse(String text) throws IOException {
        if (text == null || !text.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) throw invalid();
        int result = 0;
        for (String part : text.split("\\.")) {
            int octet = Integer.parseInt(part);
            if (octet > 255 || !Integer.toString(octet).equals(part)) throw invalid();
            result = (result << 8) | octet;
        }
        return result;
    }

    private static IOException invalid() {
        return new IOException("Укажите IPv4-адрес принтера из своей частной сети Wi-Fi.");
    }

    static InetAddress host(String target, String local, int bits) throws IOException {
        int ip = parse(target), me = parse(local);
        int minimum;
        if (me >>> 24 == 10) minimum = 8;
        else if ((me & 0xfff00000) == 0xac100000) minimum = 12;
        else if (me >>> 16 == 0xc0a8) minimum = 16;
        else throw invalid();
        if (bits < minimum || bits > 30) throw invalid();
        int mask = -1 << (32 - bits);
        if (ip == me || ((ip ^ me) & mask) != 0 || (ip & ~mask) == 0 || (ip | mask) == -1) throw invalid();
        return InetAddress.getByAddress(new byte[]{(byte)(ip >>> 24), (byte)(ip >>> 16), (byte)(ip >>> 8), (byte)ip});
    }
}
