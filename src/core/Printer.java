package local.l4160;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only the L4160 profile. No caller-supplied EEPROM addresses or values. */
final class Printer {
    interface Transport { byte[] exchange(byte[] data) throws IOException; }
    private final Snmp snmp;
    private static final Pattern CELL = Pattern.compile("EE:([0-9a-fA-F]{4})([0-9a-fA-F]{2});");
    private static final int[][] RESET = {
        {48,0}, {49,0}, {47,0}, {52,0}, {53,0}, {54,94}, {50,0}, {51,0}, {55,94}, {28,0}
    };
    private final java.io.File directory;
    Printer(Transport io, java.io.File dir) {
        snmp = new Snmp(io);
        directory = dir;
    }
    private java.io.File marker(Levels l) {
        return new java.io.File(directory, "unfinished-" + l.serial);
    }
    boolean pending(Levels l) { return l.identified() && marker(l).exists(); }

    static final class Levels {
        final int main, edge;
        private final String identity, serial;
        final boolean unfinished;
        private Levels(String identity, String serial, int main, int edge, boolean unfinished) {
            this.identity = identity;
            this.serial = serial;
            this.main = main;
            this.edge = edge;
            this.unfinished = unfinished;
        }
        boolean identified() { return serial.matches("[A-Z0-9]{10}") && !serial.matches("(.)\\1{9}"); }
        String suffix() { return serial.substring(6); }
        double mainPercent() { return main * 100.0 / 10913; }
        double edgePercent() { return edge * 100.0 / 1631; }
    }

    private static String payload(String raw, String phase) throws IOException {
        if (!raw.endsWith("\f") || raw.indexOf('\f') != raw.length()-1) throw malformed(phase, raw);
        String body = raw.substring(0, raw.length()-1).replaceFirst("^(?:[\\x00\\x01]?@BDC PS\\r\\n|\\x00)?", "");
        if (body.contains(":NA;") || body.contains(":ERR;")) throw new IOException("Принтер отклонил команду.");
        if (!body.endsWith(";") || body.indexOf('\0') >= 0) throw malformed(phase, raw);
        return body;
    }
    private static IOException malformed(String phase, String raw) {
        return new IOException("Не удалось проверить ответ Epson. Код: "+phase+"/"+raw.length()
                + (raw.endsWith("\f") ? "/F." : "/-."));
    }

    private String identify() throws IOException {
        String direct;
        try { direct = snmp.deviceId(); }
        catch (java.net.SocketTimeoutException unavailable) { direct = ""; }
        // A valid MIB must never override a negative or contradictory DI reply.
        String mib = direct.isEmpty() ? "" : DeviceId.check(direct, "MIB");
        String remote = snmp.get('d','i',1,0,1);
        if (remote.isEmpty() && !mib.isEmpty()) return mib;
        return mib + "\0" + DeviceId.check(remote, "DI");
    }

    private int read(int address) throws IOException {
        String phase = address >= 1604 ? "SN" : "EE";
        String raw = snmp.get('|','|',7,0,73,8,65,190,160,address & 255,address >>> 8);
        Matcher cell = CELL.matcher(payload(raw, phase));
        if (!cell.matches() || Integer.parseInt(cell.group(1),16) != address) throw malformed(phase,raw);
        return Integer.parseInt(cell.group(2),16);
    }

    private void verify(int[] cell) throws IOException {
        if (read(cell[0]) != cell[1]) throw new IOException("Контрольное чтение не совпало с записью.");
    }

    private Levels counters(String identity) throws IOException {
        int main = read(48) | (read(49) << 8);
        int high = read(47) << 16;
        int edge = read(50) | (read(51) << 8);
        StringBuilder serial = new StringBuilder(10);
        for (int a = 1604; a < 1614; a++) serial.append((char) read(a));
        Levels l = new Levels(identity, serial.toString(), high | main, high | edge, false);
        return pending(l) ? new Levels(identity, l.serial, l.main, l.edge, true) : l;
    }

    Levels inspect() throws IOException { return counters(identify()); }
    Levels inspect(Runnable confirmed) throws IOException {
        String identity = identify();
        confirmed.run();
        return counters(identity);
    }

    static final class BeforeWrite extends IOException {
        BeforeWrite(IOException cause) {
            super("Запись не началась. "+(cause.getClass()==IOException.class && cause.getMessage()!=null
                    ? cause.getMessage() : "Проверьте связь с принтером."), cause);
        }
    }

    private void preflight(Levels before, boolean mainReplaced, boolean edgeReplaced) throws IOException {
        if (before == null || !mainReplaced || !edgeReplaced) throw new IOException("Подтвердите обе замены.");
        if (before.main == 0 && before.edge == 0) throw new IOException("Оба счётчика уже на нуле.");
        if (!before.identified()) throw new IOException("Серийный номер не подтверждён.");
        Levels fresh = inspect();
        if (!fresh.identity.equals(before.identity) || !fresh.serial.equals(before.serial)
                || fresh.main != before.main || fresh.edge != before.edge)
            throw new IOException("Данные принтера изменились. Заново проверьте показания.");
        if (!identify().equals(before.identity)) throw new IOException("Принтер сменился.");
    }

    Levels reset(Levels before, boolean mainReplaced, boolean edgeReplaced) throws IOException {
        try { preflight(before,mainReplaced,edgeReplaced); }
        catch (IOException e) { throw new BeforeWrite(e); }
        // Never clear on a timeout, process death or a simple read of two zero counters.
        boolean created;
        try { created=marker(before).createNewFile(); }
        catch (IOException | SecurityException failure) {
            throw new BeforeWrite(new IOException("Не удалось сохранить отметку на телефоне. Проверьте свободное место."));
        }
        if (!created) throw new BeforeWrite(new IOException("Предыдущая запись не подтверждена. Не повторяйте сброс. Нужна сервисная проверка."));
        for (int[] cell : RESET) {
            String ack = payload(snmp.get('|','|',16,0,73,8,66,189,33,cell[0],0,cell[1],66,115,98,111,117,106,103,112), "ACK");
            if (!ack.matches("(?:\\|\\|(?::42)?|EE):OK;")) throw new IOException("Нет подтверждения записи.");
            verify(cell);
        }
        for (int[] cell : RESET) verify(cell);
        Levels result = inspect();
        if (!before.identity.equals(result.identity) || !before.serial.equals(result.serial)
                || result.main != 0 || result.edge != 0 || !marker(before).delete())
            throw new IOException("Принтер не подтвердил сброс обоих счётчиков.");
        return new Levels(result.identity, result.serial, result.main, result.edge, false);
    }
}
