package local.l4160;

import java.nio.charset.StandardCharsets;

public final class WsdChecks {
    private static final String ID = "urn:uuid:564fe122-118a-41a3-a43c-64c792253d8c";
    private static final String PRINT = "http://schemas.microsoft.com/windows/2006/08/wdp/print";
    private static final String SOAP = "http://www.w3.org/2003/05/soap-envelope";
    private static final String LEGACY_D = "http://schemas.xmlsoap.org/ws/2005/04/discovery";
    private static final String LEGACY_A = "http://schemas.xmlsoap.org/ws/2004/08/addressing";
    private static final String MODERN_D = "http://docs.oasis-open.org/ws-dd/ns/discovery/2009/01";
    private static final String MODERN_A = "http://www.w3.org/2005/08/addressing";
    private static int passed;

    private static byte[] utf8(String xml) {
        return xml.getBytes(StandardCharsets.UTF_8);
    }

    private static String reply(boolean modern, String types) {
        return "<s:Envelope xmlns:s='" + SOAP + "' xmlns:a='" + (modern ? MODERN_A : LEGACY_A)
                + "' xmlns:d='" + (modern ? MODERN_D : LEGACY_D) + "' xmlns:p='" + PRINT + "'>"
                + "<s:Header><a:Action>" + (modern ? MODERN_D : LEGACY_D) + "/ProbeMatches</a:Action>"
                + "<a:RelatesTo>" + ID + "</a:RelatesTo></s:Header>"
                + "<s:Body><d:ProbeMatches><d:ProbeMatch>" + types
                + "<d:XAddrs>https://example.invalid/device</d:XAddrs>"
                + "</d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>";
    }

    private static String repeat(String text, int times) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < times; i++) result.append(text);
        return result.toString();
    }

    private static void check(String name, boolean result) {
        if (!result) throw new AssertionError(name);
        passed++;
    }

    private static void accepts(String name, String xml, boolean modern) {
        check(name, Wsd.accept(utf8(xml), ID, modern));
    }

    private static void rejects(String name, String xml, boolean modern) {
        check(name, !Wsd.accept(utf8(xml), ID, modern));
    }

    private static void checkProbe(boolean modern) {
        String probe = new String(Wsd.probe(ID, modern), StandardCharsets.UTF_8);
        String discovery = modern ? MODERN_D : LEGACY_D;
        String to = modern ? "urn:docs-oasis-open-org:ws-dd:ns:discovery:2009:01"
                : "urn:schemas-xmlsoap-org:ws:2005:04:discovery";
        check("SOAP 1.2 Probe", probe.contains(SOAP) && probe.contains("<d:Probe>"));
        check("discovery namespace", probe.contains("xmlns:d=\"" + discovery + "\""));
        check("addressing namespace", probe.contains(modern ? MODERN_A : LEGACY_A));
        check("Probe action", probe.contains(">" + discovery + "/Probe<"));
        check("discovery destination", probe.contains(">" + to + "<"));
        check("Probe message ID", probe.contains("<a:MessageID>" + ID + "</a:MessageID>"));
        check("printer filter", probe.contains("xmlns:wprt=\"" + PRINT + "\"")
                && probe.contains("<d:Types>wprt:PrintDevice</d:Types>"));
    }

    public static void main(String[] args) {
        checkProbe(false);
        checkProbe(true);
        String types = "<d:Types>p:PrintDevice</d:Types>";
        String legacy = reply(false, types);
        String modern = reply(true, types);
        accepts("legacy printer", legacy, false);
        accepts("modern printer", modern, true);
        String action="<a:Action>"+MODERN_D+"/ProbeMatches</a:Action>";
        rejects("wrong Action",modern.replace("/ProbeMatches</a:Action>","/Hello</a:Action>"),true);
        rejects("missing Action",modern.replace(action,""),true);
        rejects("duplicate Action",modern.replace(action,action+action),true);
        accepts("UTF-8 declaration and BOM", "\uFEFF<?xml version='1.0' encoding='utf-8'?>" + modern, true);
        accepts("QName list and Types-local prefix", reply(true,
                "<d:Types xmlns:print='" + PRINT + "'>p:Other\tprint:PrintDevice\n p:Extra</d:Types>"), true);
        accepts("unprefixed QName uses default namespace", reply(true,
                "<d:Types xmlns='" + PRINT + "'>PrintDevice</d:Types>"), true);
        accepts("shadowed prefix restored after sibling", reply(true,
                "<extra xmlns:p='urn:other'/><d:Types>p:PrintDevice</d:Types>"), true);
        accepts("printer can be in second ProbeMatch", modern.replace("<d:ProbeMatch>",
                "<d:ProbeMatch><d:Types>p:Other</d:Types></d:ProbeMatch><d:ProbeMatch>"), true);
        check("wrong correlation", !Wsd.accept(utf8(modern), ID.replace('4', '3'), true));
        rejects("mixed addressing version", modern.replace(MODERN_A, LEGACY_A), true);
        rejects("modern response to legacy probe", modern, false);
        rejects("legacy response to modern probe", legacy, true);
        rejects("SOAP namespace mismatch", modern.replace(SOAP, "urn:not-soap"), true);
        rejects("missing RelatesTo", modern.replace("<a:RelatesTo>" + ID + "</a:RelatesTo>", ""), true);
        rejects("ambiguous RelatesTo", modern.replace("</s:Header>",
                "<a:RelatesTo>urn:uuid:other</a:RelatesTo></s:Header>"), true);
        rejects("RelatesTo not a direct header child", modern.replace("<a:RelatesTo>", "<x><a:RelatesTo>")
                .replace("</a:RelatesTo>", "</a:RelatesTo></x>"), true);
        rejects("RelatesTo cannot contain child elements", modern.replace(ID, "<x/>" + ID), true);
        rejects("wrong response container", modern.replace("ProbeMatches", "Hello"), true);
        rejects("nested fake ProbeMatches", modern.replace("<d:ProbeMatches>", "<x><d:ProbeMatches>")
                .replace("</d:ProbeMatches>", "</d:ProbeMatches></x>"), true);
        rejects("empty ProbeMatches", modern.replaceAll("<d:ProbeMatch>.*</d:ProbeMatch>", ""), true);
        rejects("wrong Types namespace", modern.replace("d:Types", "a:Types"), true);
        rejects("Types must belong to ProbeMatch", modern.replace(types, "<x>" + types + "</x>"), true);
        rejects("local name alone is not enough", reply(true, "<d:Types>PrintDevice</d:Types>"), true);
        rejects("unbound prefix", reply(true, "<d:Types>q:PrintDevice</d:Types>"), true);
        rejects("namespace lookalike", modern.replace(PRINT, PRINT + "/"), true);
        rejects("wrong local name", modern.replace("PrintDevice", "PrintDeviceExtra"), true);
        rejects("QName prefix shadowed inside Types", reply(true,
                "<d:Types xmlns:p='urn:other'>p:PrintDevice</d:Types>"), true);
        rejects("QName cannot contain child elements", reply(true,
                "<d:Types>p:Print<x/>Device</d:Types>"), true);
        rejects("must parse entire packet", modern + "<trailing/>", true);
        rejects("truncated packet", modern.substring(0, modern.length() - 1), true);
        rejects("depth limit applies to ignored elements", modern.replace("</d:ProbeMatch>",
                repeat("<x>", 64) + repeat("</x>", 64) + "</d:ProbeMatch>"), true);
        String limit = modern + repeat(" ", 16384 - utf8(modern).length);
        accepts("16384 bytes are allowed", limit, true);
        rejects("oversize packet", limit + " ", true);
        String utf8Overflow = modern + "<!--" + repeat("\u044f", 9000) + "-->";
        rejects("limit is measured in bytes, not characters", utf8Overflow, true);
        check("null packet", !Wsd.accept(null, ID, true));
        check("empty packet", !Wsd.accept(new byte[0], ID, true));
        check("null ID", !Wsd.accept(utf8(modern), null, true));
        check("UTF-16 packet", !Wsd.accept(modern.getBytes(StandardCharsets.UTF_16), ID, true));
        rejects("non-UTF-8 declaration", "<?xml version='1.0' encoding='ISO-8859-1'?>" + modern, true);
        byte[] malformed = utf8(modern + "<!--x-->");
        malformed[malformed.length - 4] = (byte) 0xc0;
        check("invalid UTF-8 even in ignored content", !Wsd.accept(malformed, ID, true));
        rejects("DOCTYPE with no entity", "<!DOCTYPE s:Envelope>" + modern, true);
        rejects("external DTD", "<!DOCTYPE s:Envelope SYSTEM 'urn:example:external'>" + modern, true);
        rejects("custom entity in printer type", "<!DOCTYPE s:Envelope [<!ENTITY t 'p:PrintDevice'>]>"
                + modern.replace("p:PrintDevice", "&t;"), true);
        System.out.println(passed + " WSD checks passed");
    }
}
