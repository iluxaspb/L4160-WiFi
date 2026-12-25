package local.l4160;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.security.SecureRandom;

/** Single-varbind SNMPv1 GET. The response must echo this exact request's ID and OID. */
final class Snmp {
    private static final AtomicInteger IDS = new AtomicInteger(new SecureRandom().nextInt());
    private static final byte[] COMMUNITY = "public".getBytes(StandardCharsets.US_ASCII);
    private final Printer.Transport io;

    Snmp(Printer.Transport io) { this.io = io; }

    private static byte[] field(int tag, byte[]... parts) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(tag);
        buf.write(0);
        for (byte[] part : parts) buf.write(part, 0, part.length);
        byte[] result = buf.toByteArray();
        // All outbound PDUs in this fixed profile fit the BER short form.
        if (result.length > 129) throw new IllegalArgumentException();
        result[1] = (byte)(result.length - 2);
        return result;
    }

    private static byte[] oid(int[] command, boolean deviceId) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int[] base = deviceId ? new int[]{43, 6, 1, 4, 1, 1248, 1, 2, 2, 1, 1, 1, 1, 1}
                              : new int[]{43, 6, 1, 4, 1, 1248, 1, 2, 2, 44, 1, 1, 2, 1};
        for (int[] path : new int[][]{base, command}) {
            for (int arc : path) {
                if (arc >= 128) out.write(128 | (arc >>> 7));
                out.write(arc & 127);
            }
        }
        return out.toByteArray();
    }

    String deviceId() throws IOException { return request(true); }
    String get(int... command) throws IOException { return request(false, command); }

    private String request(boolean deviceId, int... command) throws IOException {
        int id = IDS.incrementAndGet() & 0x7fffffff;
        byte[] name = oid(command, deviceId);
        byte[] zero = field(2, new byte[]{0});
        byte[] binding = field(48, field(6, name), field(5));
        byte[] pdu = field(0xa0, field(2, BigInteger.valueOf(id).toByteArray()), zero, zero, field(48, binding));
        byte[] reply = io.exchange(field(48, zero, field(4, COMMUNITY), pdu));
        Cursor message = new Cursor(reply).only(48);
        if (message.number() != 0 || !Arrays.equals(message.take(4), COMMUNITY)) throw invalid();
        Cursor response = message.only(0xa2);
        if (response.number() != id) throw invalid();
        int status = response.number(), index = response.number();
        Cursor value = response.only(48).only(48);
        if (!Arrays.equals(value.take(6), name)) throw invalid();
        // SNMPv1 noSuchName must echo the original single NULL binding.
        if (deviceId && status == 2 && index == 1 && value.only(5).data.length == 0) return "";
        if (status != 0 || index != 0) throw new IOException("Принтер вернул ошибку SNMP: "+status+".");
        return new String(value.only(4).data, StandardCharsets.ISO_8859_1);
    }

    private static IOException invalid() { return new IOException("Повреждённый или чужой ответ SNMP."); }

    private static final class Cursor {
        final byte[] data;
        int pos;
        Cursor(byte[] bytes) { data = bytes; }
        int next() throws IOException {
            if (pos >= data.length) throw invalid();
            return data[pos++] & 255;
        }
        byte[] take(int type) throws IOException {
            if (next() != type) throw invalid();
            int length = next();
            if (length >= 128) {
                int count = length - 128;
                if (count < 1 || count > 2) throw invalid();
                length = 0;
                while (count-- > 0) length = length * 256 + next();
            }
            if (length > data.length - pos) throw invalid();
            pos += length;
            return Arrays.copyOfRange(data, pos - length, pos);
        }
        Cursor only(int type) throws IOException {
            byte[] item = take(type);
            if (pos != data.length) throw invalid();
            return new Cursor(item);
        }
        int number() throws IOException {
            byte[] encoded = take(2);
            if (encoded.length == 0 || encoded.length > 4 || encoded[0] < 0) throw invalid();
            return new BigInteger(encoded).intValue();
        }
    }
}
