import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * CA Service Desk'ten, henuz Jira kaydi acilmamis cagrilari ceker ve UTF-8 CSV'ye yazar.
 *
 * Ortam degiskenleri: CA_USER, CA_PASSWORD (zorunlu), CA_URL (istege bagli)
 * Program argumani:   cikti dosyasi (istege bagli, varsayilan: ca_cagrilar.csv)
 */
public class CATicketCsvExporter {

    static final String DEFAULT_URL = "http://hdhvkk:8080/axis/services/USD_R11_WebService";
    private static final MediaType XML = MediaType.parse("text/xml; charset=utf-8");

    /** doSelect tek cagrida en fazla 250 kayit dondurur. */
    private static final int MAX_ROWS = 250;

    /** Turkce Excel ayirici olarak ';' bekler. Virgul istersen ',' yap. */
    private static final char SEPARATOR = ';';

    // \u0131 = noktasiz i, \u015f = s-cedilla. Kaynak dosya kodlamasindan etkilenmemesi icin boyle yazildi.
    private static final String WHERE_CLAUSE =
            "status.sym = 'Yaz\u0131l\u0131mGeli\u015ftirme'"
                    + " AND category.sym LIKE '02-MYS%'"
                    + " AND external_system_ticket IS NULL";

    private static final String[] ATTRIBUTES = {
            "summary", "ref_num", "priority.sym", "category.sym", "z_mysurum_id.sym",
            "description", "open_date"
    };

    /** CSV kolonlari, yazilma sirasiyla: { CA alan adi, CSV basligi } */
    private static final String[][] COLUMNS = {
            {"summary", "Konu"},
            {"ref_num", "HelpDesk Id"},
            {"priority.sym", "\u00d6nem derecesi"},
            {"category.sym", "Mod\u00fcl ad\u0131"},
            {"z_mysurum_id.sym", "S\u00fcr\u00fcm"},
            {"TEST_SEVIYESI", "Test seviyesi"},
            {"description", "description"},
            {"open_date", "open_date"},
            {"Handle", "Handle"}
    };

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(ZoneId.of("Europe/Istanbul"));

    private final String url;
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build();

    public CATicketCsvExporter(String url) {
        this.url = url;
    }

    public static void main(String[] args) throws Exception {
        String user = requiredEnv("CA_USER");
        String password = requiredEnv("CA_PASSWORD");
        String envUrl = System.getenv("CA_URL");
        String url = envUrl == null || envUrl.isEmpty() ? DEFAULT_URL : envUrl;
        Path output = Paths.get(args.length > 0 ? args[0] : "ca_cagrilar.csv");

        CATicketCsvExporter exporter = new CATicketCsvExporter(url);
        String sid = exporter.login(user, password);
        List<Map<String, String>> tickets;
        try {
            tickets = exporter.selectTickets(sid);
        } finally {
            exporter.logout(sid);
        }

        writeCsv(tickets, output);
        System.out.println(tickets.size() + " kayit yazildi: " + output.toAbsolutePath());
        if (tickets.size() >= MAX_ROWS) {
            System.err.println("UYARI: " + MAX_ROWS + " kayit sinirina ulasildi, listede olmayan cagrilar olabilir.");
        }
    }

    // ---------------------------------------------------------------- CA cagrilari

    public String login(String user, String password) throws Exception {
        return call("<usd:login>"
                + "<usd:username>" + escapeXml(user) + "</usd:username>"
                + "<usd:password>" + escapeXml(password) + "</usd:password>"
                + "</usd:login>", "loginReturn").trim();
    }

    public void logout(String sid) {
        try {
            call("<usd:logout><usd:sid>" + escapeXml(sid) + "</usd:sid></usd:logout>", null);
        } catch (Exception e) {
            System.err.println("Oturum kapatilamadi: " + e.getMessage());
        }
    }

    public List<Map<String, String>> selectTickets(String sid) throws Exception {
        StringBuilder body = new StringBuilder()
                .append("<usd:doSelect>")
                .append("<usd:sid>").append(escapeXml(sid)).append("</usd:sid>")
                .append("<usd:objectType>cr</usd:objectType>")
                .append("<usd:whereClause>").append(escapeXml(WHERE_CLAUSE)).append("</usd:whereClause>")
                .append("<usd:maxRows>").append(MAX_ROWS).append("</usd:maxRows>")
                .append("<usd:attributes>");
        for (String attribute : ATTRIBUTES) {
            body.append("<usd:string>").append(attribute).append("</usd:string>");
        }
        body.append("</usd:attributes></usd:doSelect>");

        // Sonuc, SOAP yanitinin icinde metin olarak gomulu ikinci bir XML'dir.
        return parseTickets(call(body.toString(), "doSelectReturn"));
    }

    /** Acilan Jira numarasini cagrinin external_system_ticket alanina yazar. */
    public void writeJiraKey(String sid, String handle, String jiraKey) throws Exception {
        call("<usd:updateObject>"
                + "<usd:sid>" + escapeXml(sid) + "</usd:sid>"
                + "<usd:objectHandle>" + escapeXml(handle) + "</usd:objectHandle>"
                + "<usd:attrVals><usd:string>external_system_ticket</usd:string>"
                + "<usd:string>" + escapeXml(jiraKey) + "</usd:string></usd:attrVals>"
                + "<usd:attributes><usd:string>external_system_ticket</usd:string></usd:attributes>"
                + "</usd:updateObject>", "updateObjectReturn");
    }

    /** SOAP istegini gonderir; returnElement verilmisse o elemanin metnini dondurur. */
    private String call(String soapBody, String returnElement) throws Exception {
        String envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " xmlns:usd=\"http://www.ca.com/UnicenterServicePlus/ServiceDesk\">"
                + "<soapenv:Header/><soapenv:Body>" + soapBody + "</soapenv:Body></soapenv:Envelope>";

        Request request = new Request.Builder()
                .url(url)
                .header("SOAPAction", "\"\"")
                .post(RequestBody.create(envelope, XML))
                .build();

        int status;
        byte[] bytes;
        try (Response response = client.newCall(request).execute()) {
            status = response.code();
            bytes = response.body().bytes();
        }

        Document document;
        try {
            document = parseXml(new InputSource(new ByteArrayInputStream(bytes)));
        } catch (Exception e) {
            throw new IOException("CA gecerli bir XML dondurmedi (HTTP " + status + ")", e);
        }

        String fault = firstText(document.getDocumentElement(), "faultstring");
        if (fault != null || status != 200) {
            throw new IOException("CA hatasi (HTTP " + status + "): " + fault);
        }
        if (returnElement == null) {
            return null;
        }
        String result = firstText(document.getDocumentElement(), returnElement);
        if (result == null) {
            throw new IOException("Yanitta <" + returnElement + "> bulunamadi");
        }
        return result;
    }

    // ---------------------------------------------------------------- XML

    static List<Map<String, String>> parseTickets(String xml) throws Exception {
        List<Map<String, String>> tickets = new ArrayList<>();
        if (xml.trim().isEmpty()) {
            return tickets;
        }
        Document document = parseXml(new InputSource(new StringReader(xml.trim())));
        NodeList objects = document.getElementsByTagNameNS("*", "UDSObject");
        for (int i = 0; i < objects.getLength(); i++) {
            Element object = (Element) objects.item(i);
            Map<String, String> ticket = new LinkedHashMap<>();
            ticket.put("Handle", firstText(object, "Handle"));

            NodeList attributes = object.getElementsByTagNameNS("*", "Attribute");
            for (int j = 0; j < attributes.getLength(); j++) {
                Element attribute = (Element) attributes.item(j);
                ticket.put(firstText(attribute, "AttrName"), firstText(attribute, "AttrValue"));
            }
            tickets.add(ticket);
        }
        return tickets;
    }

    private static Document parseXml(InputSource source) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(source);
    }

    private static String firstText(Element parent, String localName) {
        NodeList nodes = parent.getElementsByTagNameNS("*", localName);
        return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent();
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ---------------------------------------------------------------- CSV

    static void writeCsv(List<Map<String, String>> tickets, Path output) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            writer.write('\uFEFF'); // BOM: Excel'in dosyayi UTF-8 olarak acmasi icin

            List<String> headers = new ArrayList<>();
            for (String[] column : COLUMNS) {
                headers.add(column[1]);
            }
            writeRow(writer, headers);

            for (Map<String, String> ticket : tickets) {
                List<String> values = new ArrayList<>();
                for (String[] column : COLUMNS) {
                    values.add(formatValue(column[0], ticket.get(column[0])));
                }
                writeRow(writer, values);
            }
        }
    }

    static String formatValue(String attribute, String value) {
        if ("TEST_SEVIYESI".equals(attribute)) {
            return "Canli Kullanim (CK)";
        }
        if ("open_date".equals(attribute)) {
            return formatDate(value);
        }
        if ("priority.sym".equals(attribute) && value != null) {
            // "1.Dusuk" -> "1"
            return value.trim().replaceAll("^(\\d+).*$", "$1");
        }
        return value;
    }

    private static void writeRow(BufferedWriter writer, List<String> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                writer.write(SEPARATOR);
            }
            String value = values.get(i) == null ? "" : values.get(i);
            writer.write('"' + value.replace("\"", "\"\"") + '"');
        }
        writer.write("\r\n");
    }

    private static String formatDate(String epochSeconds) {
        if (epochSeconds == null || epochSeconds.trim().isEmpty()) {
            return "";
        }
        return DATE_FORMAT.format(Instant.ofEpochSecond(Long.parseLong(epochSeconds.trim())));
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException(name + " ortam degiskeni tanimli degil");
        }
        return value;
    }
}
