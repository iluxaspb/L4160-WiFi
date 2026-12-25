package local.l4160;

import java.io.IOException;

/** IEEE 1284 identity, not the PS envelope of a service command. */
final class DeviceId {
    private static IOException invalid(String raw, String source) {
        // Report structure, never vendor data, serial numbers or the packet itself.
        String shape = (raw.contains("@BDC ") ? "B" : "-") + (raw.contains("\f") ? "F" : "-")
                + (raw.contains("\0") ? "N" : "-");
        return new IOException("Не удалось разобрать модель. Код: ID/"+source+"/"+raw.length()+"/"+shape+".");
    }

    static String check(String raw, String source) throws IOException {
        String info = raw;
        // Some transports keep the two-byte big-endian count (including itself).
        if (raw.length() >= 2 && ((raw.charAt(0) << 8) | raw.charAt(1)) == raw.length())
            info = raw.substring(2);
        else if (info.startsWith("\0") || info.startsWith("\1@BDC ")) info = info.substring(1);
        boolean framed = info.startsWith("@BDC PS\r\n");
        if (framed || info.startsWith("@BDC DI\r\n") || info.startsWith("@EJL ID\r\n"))
            info = info.substring(9);
        if (info.trim().startsWith("@")) throw invalid(raw, source);
        info = info.replaceFirst("(?:\\r?\\n)?\\x00?\\z", "");
        if (info.endsWith("\f")) info = info.substring(0, info.length()-1);
        else if (framed) throw invalid(raw, source);
        if (!info.endsWith(";") || info.matches("(?s).*[\\x00-\\x1f\\x7f].*")
                || info.contains(":NA;") || info.contains(":ERR;")) throw invalid(raw, source);

        String manufacturer=null, model=null;
        for (String part : info.split(";")) {
            if (part.trim().isEmpty()) continue;
            int split = part.indexOf(':');
            if (split < 1) throw invalid(raw, source);
            String key = part.substring(0, split).trim();
            String value = part.substring(split+1).trim();
            if ("MFG".equalsIgnoreCase(key) || "MANUFACTURER".equalsIgnoreCase(key)) {
                if (manufacturer != null) throw invalid(raw, source);
                manufacturer = value;
            } else if ("MDL".equalsIgnoreCase(key) || "MODEL".equalsIgnoreCase(key)) {
                if (model != null) throw invalid(raw, source);
                model = value;
            }
        }
        if (manufacturer == null || model == null) throw invalid(raw, source);
        if (!"EPSON".equalsIgnoreCase(manufacturer) || !model.matches("(?i)(EPSON )?L4160( Series)?"))
            throw new IOException("Выбран не Epson L4160. Проверьте модель на корпусе принтера.");
        // Include the source: don't silently change identity channels during a reset.
        return source+":"+info;
    }
}
