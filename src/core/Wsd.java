package local.l4160;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** WS-Discovery wire format only. Addresses advertised by peers are not used. */
final class Wsd {
    private static final int MAX_PACKET_BYTES = 16384;
    private static final int MAX_DEPTH = 32;
    private static final String SOAP = "http://www.w3.org/2003/05/soap-envelope";
    private static final String PRINT = "http://schemas.microsoft.com/windows/2006/08/wdp/print";
    private static final Pattern MESSAGE_ID = Pattern.compile(
            "urn:uuid:[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern XML_DECLARATION = Pattern.compile("^<\\?xml[ \\t\\r\\n]");
    private static final Pattern ENCODING = Pattern.compile("[ \\t\\r\\n]encoding\\s*=\\s*(['\"])([^'\"]*)\\1");

    private enum Version {
        LEGACY("http://schemas.xmlsoap.org/ws/2005/04/discovery",
                "http://schemas.xmlsoap.org/ws/2004/08/addressing",
                "urn:schemas-xmlsoap-org:ws:2005:04:discovery"),
        MODERN("http://docs.oasis-open.org/ws-dd/ns/discovery/2009/01",
                "http://www.w3.org/2005/08/addressing",
                "urn:docs-oasis-open-org:ws-dd:ns:discovery:2009:01");

        final String discovery;
        final String addressing;
        final String to;

        Version(String discovery, String addressing, String to) {
            this.discovery = discovery;
            this.addressing = addressing;
            this.to = to;
        }
    }

    private Wsd() {}

    private static boolean validId(String id) {
        return id != null && MESSAGE_ID.matcher(id).matches();
    }

    static byte[] probe(String id, boolean modern) {
        if (!validId(id)) throw new IllegalArgumentException("Expected a urn:uuid message ID");
        Version version = modern ? Version.MODERN : Version.LEGACY;
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<s:Envelope xmlns:s=\"" + SOAP + "\" xmlns:a=\"" + version.addressing
                + "\" xmlns:d=\"" + version.discovery + "\" xmlns:wprt=\"" + PRINT + "\">"
                + "<s:Header><a:Action>" + version.discovery + "/Probe</a:Action>"
                + "<a:MessageID>" + id + "</a:MessageID><a:To>" + version.to + "</a:To></s:Header>"
                + "<s:Body><d:Probe><d:Types>wprt:PrintDevice</d:Types></d:Probe></s:Body></s:Envelope>";
        return xml.getBytes(StandardCharsets.UTF_8);
    }

    static boolean accept(byte[] packet, String id, boolean modern) {
        if (packet == null || packet.length == 0 || packet.length > MAX_PACKET_BYTES || !validId(id)) {
            return false;
        }
        try {
            String xml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(packet)).toString();
            if (xml.startsWith("\uFEFF")) xml = xml.substring(1);
            // Reject the literal DTD opener before SAX sees it. This deliberately also
            // rejects it in comments, without depending on optional SAX security features.
            if (xml.contains("<!DOCTYPE") || !declaresUtf8(xml)) return false;

            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            XMLReader reader = factory.newSAXParser().getXMLReader();
            Reply reply = new Reply(id, modern ? Version.MODERN : Version.LEGACY);
            reader.setContentHandler(reply);
            reader.setEntityResolver(reply);
            reader.setErrorHandler(reply);
            reader.parse(new InputSource(new StringReader(xml)));
            return reply.actionSeen && reply.correlated && reply.printer;
        } catch (IOException | SAXException | ParserConfigurationException invalid) {
            return false;
        }
    }

    private static boolean declaresUtf8(String xml) {
        if (!XML_DECLARATION.matcher(xml).find()) return true;
        int end = xml.indexOf("?>");
        if (end < 0) return false;
        Matcher encoding = ENCODING.matcher(xml.substring(0, end));
        return !encoding.find() || "UTF-8".equalsIgnoreCase(encoding.group(2));
    }

    private enum Element { ENVELOPE, HEADER, BODY, ACTION, RELATES_TO, MATCHES, MATCH, TYPES, OTHER }

    private static final class Reply extends DefaultHandler {
        private final String id;
        private final Version version;
        private final Deque<Element> path = new ArrayDeque<>();
        private final Map<String, Deque<String>> namespaces = new HashMap<>();
        private final StringBuilder text = new StringBuilder();
        private boolean headerSeen;
        private boolean bodySeen;
        private boolean actionSeen;
        private boolean relationSeen;
        private boolean matchesSeen;
        boolean correlated;
        boolean printer;

        Reply(String id, Version version) {
            this.id = id;
            this.version = version;
        }

        @Override public void startPrefixMapping(String prefix, String uri) {
            Deque<String> bindings = namespaces.get(prefix);
            if (bindings == null) {
                bindings = new ArrayDeque<>();
                namespaces.put(prefix, bindings);
            }
            bindings.push(uri);
        }

        @Override public void endPrefixMapping(String prefix) {
            Deque<String> bindings = namespaces.get(prefix);
            bindings.pop();
            if (bindings.isEmpty()) namespaces.remove(prefix);
        }

        @Override public void startElement(String uri, String local, String qName, Attributes attributes)
                throws SAXException {
            if (path.size() >= MAX_DEPTH) throw new SAXException("XML nesting limit");
            Element element = classify(uri, local);
            if (element == Element.ACTION || element == Element.RELATES_TO || element == Element.TYPES) text.setLength(0);
            path.push(element);
        }

        private Element classify(String uri, String local) throws SAXException {
            if (path.isEmpty()) {
                if (SOAP.equals(uri) && "Envelope".equals(local)) return Element.ENVELOPE;
                throw new SAXException("Expected SOAP envelope");
            }
            switch (path.peek()) {
                case ENVELOPE:
                    if (SOAP.equals(uri) && "Header".equals(local) && !headerSeen && !bodySeen) {
                        headerSeen = true;
                        return Element.HEADER;
                    }
                    if (SOAP.equals(uri) && "Body".equals(local) && !bodySeen) {
                        bodySeen = true;
                        return Element.BODY;
                    }
                    throw new SAXException("Unexpected SOAP envelope child");
                case HEADER:
                    if (version.addressing.equals(uri) && "Action".equals(local)) {
                        if (actionSeen) throw new SAXException("Ambiguous Action");
                        actionSeen=true;
                        return Element.ACTION;
                    }
                    if (version.addressing.equals(uri) && "RelatesTo".equals(local)) {
                        if (relationSeen) throw new SAXException("Ambiguous RelatesTo");
                        relationSeen = true;
                        return Element.RELATES_TO;
                    }
                    break;
                case BODY:
                    if (version.discovery.equals(uri) && "ProbeMatches".equals(local) && !matchesSeen) {
                        matchesSeen = true;
                        return Element.MATCHES;
                    }
                    throw new SAXException("Expected a single ProbeMatches");
                case MATCHES:
                    if (version.discovery.equals(uri) && "ProbeMatch".equals(local)) return Element.MATCH;
                    break;
                case MATCH:
                    if (version.discovery.equals(uri) && "Types".equals(local)) return Element.TYPES;
                    break;
                case ACTION:
                case RELATES_TO:
                case TYPES:
                    throw new SAXException("Expected simple text");
                default:
                    break;
            }
            return Element.OTHER;
        }

        @Override public void characters(char[] ch, int start, int length) {
            Element element = path.peek();
            if (element == Element.ACTION || element == Element.RELATES_TO || element == Element.TYPES) text.append(ch, start, length);
        }

        @Override public void endElement(String uri, String local, String qName) throws SAXException {
            Element element = path.pop();
            if (element == Element.ACTION && !(version.discovery+"/ProbeMatches").equals(text.toString().trim()))
                throw new SAXException("Unexpected Action");
            if (element == Element.RELATES_TO) correlated = id.equals(text.toString().trim());
            if (element == Element.TYPES && !printer) printer = hasPrintType();
        }

        private boolean hasPrintType() {
            for (String token : text.toString().split("[ \\t\\r\\n]+")) {
                int colon = token.indexOf(':');
                if (colon == 0 || !"PrintDevice".equals(token.substring(colon + 1))) continue;
                String prefix = colon < 0 ? "" : token.substring(0, colon);
                Deque<String> bindings = namespaces.get(prefix);
                if (bindings != null && PRINT.equals(bindings.peek())) return true;
            }
            return false;
        }

        @Override public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
            throw new SAXException("External entities disabled");
        }

        @Override public void skippedEntity(String name) throws SAXException {
            throw new SAXException("Unexpected entity reference");
        }

        @Override public void error(SAXParseException error) throws SAXException { throw error; }
        @Override public void fatalError(SAXParseException error) throws SAXException { throw error; }
    }
}
