import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import okhttp3.Credentials;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Jira Server 7.x REST istemcisi. */
public class JiraClient {

    private static final String PROJECT_ID = "10160";  // MY_BAKIM
    private static final String ISSUE_TYPE_ID = "23";  // BK_Request

    /** { CA alan adi, Jira'daki alan adi }. Jira'daki ad farkliysa yalnizca sagdakini degistir. */
    private static final String[][] MAPPING = {
            {"summary", "summary"},
            {"description", "description"},
            {"ref_num", "HelpDesk Id"},
            {"priority.sym", "Önem derecesi"},
            {"category.sym", "Modül adı"},
            {"z_mysurum_id.sym", "Sürüm"},
            {"TEST_SEVIYESI", "Test seviyesi"},
            {"open_date", "Uymazlık Tespit Tarihi"},
    };

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");

    private final String baseUrl;
    private final String authorization;
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build();

    /** Kayit acma ekranindaki alanlar: "customfield_123" -> tanim */
    private JsonObject fields;

    public JiraClient(String baseUrl, String user, String password) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.authorization = Credentials.basic(user, password, StandardCharsets.UTF_8);
    }

    /** Oturumu dener, kayit acma ekranindaki alanlari okur ve MAPPING ile karsilastirir. */
    public void connect() throws IOException {
        JsonArray projects = send("/rest/api/2/issue/createmeta?projectIds=" + PROJECT_ID
                + "&issuetypeIds=" + ISSUE_TYPE_ID + "&expand=projects.issuetypes.fields", null)
                .getAsJsonArray("projects");
        if (projects.size() == 0 || projects.get(0).getAsJsonObject().getAsJsonArray("issuetypes").size() == 0) {
            throw new IOException("Bu kullanıcının Jira'da MY_BAKIM / BK_Request kaydı açma yetkisi yok.");
        }
        fields = projects.get(0).getAsJsonObject().getAsJsonArray("issuetypes")
                .get(0).getAsJsonObject().getAsJsonObject("fields");

        List<String> missing = new ArrayList<>();
        for (String[] map : MAPPING) {
            if (findFieldId(map[1]) == null) {
                missing.add(map[1]);
            }
        }
        if (!missing.isEmpty()) {
            List<String> available = new ArrayList<>();
            for (Map.Entry<String, JsonElement> field : fields.entrySet()) {
                available.add(field.getValue().getAsJsonObject().get("name").getAsString());
            }
            throw new IOException("Jira ekranında bulunamayan alanlar: " + missing
                    + "\nJira ekranındaki alanlar: " + available
                    + "\nJiraClient içindeki MAPPING tablosunu düzeltin.");
        }
    }

    /** Bu HelpDesk Id ile daha once acilmis kaydin numarasi; yoksa null. */
    public String findExisting(String refNum) throws IOException {
        String id = findFieldId(jiraName("ref_num"));
        boolean number = "number".equals(schema(id, "type"));

        JsonArray wanted = new JsonArray();
        wanted.add(id);
        JsonObject query = new JsonObject();
        query.addProperty("jql", "project = " + PROJECT_ID + " AND cf[" + id.replace("customfield_", "") + "] "
                + (number ? "= " + new BigDecimal(refNum) : "~ \"" + refNum.replaceAll("[\"\\\\]", "") + "\""));
        query.add("fields", wanted);

        for (JsonElement element : send("/rest/api/2/search", query).getAsJsonArray("issues")) {
            JsonObject issue = element.getAsJsonObject();
            JsonElement value = issue.getAsJsonObject("fields").get(id);
            if (value != null && value.isJsonPrimitive()
                    && value.getAsString().trim().replaceAll("\\.0$", "").equals(refNum)) {
                return issue.get("key").getAsString();
            }
        }
        return null;
    }

    public String create(Map<String, String> ticket) throws IOException {
        return send("/rest/api/2/issue", buildIssue(ticket)).get("key").getAsString();
    }

    /** Jira'ya gonderilecek JSON. Hicbir sey gondermez, onizlemede de kullanilir. */
    public JsonObject buildIssue(Map<String, String> ticket) throws IOException {
        JsonObject values = new JsonObject();
        values.add("project", idObject(PROJECT_ID));
        values.add("issuetype", idObject(ISSUE_TYPE_ID));
        for (String[] map : MAPPING) {
            String raw = ticket.get(map[0]);
            // Tarih ham (epoch) kalir; digerleri CSV'deki ile ayni bicimlenir.
            String value = "open_date".equals(map[0]) ? raw : CATicketCsvExporter.formatValue(map[0], raw);
            if (value != null && !value.trim().isEmpty()) {
                String id = findFieldId(map[1]);
                values.add(id, toJira(id, map[1], value.trim(), "open_date".equals(map[0])));
            }
        }
        JsonObject issue = new JsonObject();
        issue.add("fields", values);
        return issue;
    }

    /** Degeri, Jira alaninin tipine gore dogru JSON bicimine cevirir. */
    private JsonElement toJira(String id, String name, String value, boolean epoch) throws IOException {
        JsonObject field = fields.getAsJsonObject(id);
        String type = schema(id, "type");
        JsonElement result;

        if (field.has("allowedValues")) {
            result = findOption(name, value, field.getAsJsonArray("allowedValues"));
        } else if (epoch) {
            String pattern = "date".equals(type) ? "yyyy-MM-dd"
                    : "datetime".equals(type) ? "yyyy-MM-dd'T'HH:mm:ss.SSSZ" : "dd.MM.yyyy HH:mm:ss";
            result = text(DateTimeFormatter.ofPattern(pattern).withZone(ZONE)
                    .format(Instant.ofEpochSecond(Long.parseLong(value))));
        } else if ("number".equals(type)) {
            try {
                result = new JsonPrimitive(new BigDecimal(value));
            } catch (NumberFormatException e) {
                throw new IOException(name + " alanı sayı olmalı, gelen değer: " + value);
            }
        } else if ("summary".equals(id)) {
            String line = value.replaceAll("\\s+", " "); // Jira: tek satir, en fazla 255 karakter
            result = text(line.length() > 255 ? line.substring(0, 252) + "..." : line);
        } else {
            result = text(value);
        }

        if ("array".equals(type)) {
            JsonArray array = new JsonArray();
            array.add(result);
            return array;
        }
        return result;
    }

    private static JsonObject findOption(String name, String value, JsonArray options) throws IOException {
        List<String> labels = new ArrayList<>();
        for (JsonElement element : options) {
            JsonObject option = element.getAsJsonObject();
            JsonElement label = option.has("value") ? option.get("value") : option.get("name");
            if (label != null && label.getAsString().trim().equalsIgnoreCase(value)) {
                return idObject(option.get("id").getAsString());
            }
            labels.add(label == null ? "?" : label.getAsString());
        }
        throw new IOException(name + ": \"" + value + "\" Jira'da yok. Seçenekler: " + labels);
    }

    private String findFieldId(String name) {
        for (Map.Entry<String, JsonElement> field : fields.entrySet()) {
            if (field.getKey().equals(name)
                    || field.getValue().getAsJsonObject().get("name").getAsString().trim().equalsIgnoreCase(name)) {
                return field.getKey();
            }
        }
        return null;
    }

    private String schema(String id, String key) {
        JsonElement value = fields.getAsJsonObject(id).getAsJsonObject("schema").get(key);
        return value == null ? null : value.getAsString();
    }

    private static String jiraName(String caName) {
        for (String[] map : MAPPING) {
            if (map[0].equals(caName)) {
                return map[1];
            }
        }
        throw new IllegalStateException(caName + " MAPPING tablosunda yok");
    }

    private static JsonElement text(String value) {
        return new JsonPrimitive(value);
    }

    private static JsonObject idObject(String id) {
        JsonObject object = new JsonObject();
        object.addProperty("id", id);
        return object;
    }

    /** body null ise GET, degilse POST. */
    private JsonObject send(String path, JsonObject body) throws IOException {
        Request.Builder request = new Request.Builder()
                .url(baseUrl + path)
                .header("Authorization", authorization)
                .header("Accept", "application/json");
        if (body != null) {
            request.post(RequestBody.create(body.toString(), JSON));
        }
        try (Response response = client.newCall(request.build()).execute()) {
            String content = new String(response.body().bytes(), StandardCharsets.UTF_8);
            int status = response.code();
            if (status == 401) {
                throw new IOException("Jira kullanıcı adı veya şifresi hatalı.");
            }
            if (status == 403) {
                throw new IOException("Jira erişimi reddetti (403). Çok sayıda hatalı girişten sonra olduysa "
                        + "tarayıcıdan Jira'ya girip güvenlik kodunu doğrulayın.");
            }
            if (status < 200 || status > 299) {
                throw new IOException("Jira hatası (HTTP " + status + "): " + content);
            }
            try {
                return JsonParser.parseString(content).getAsJsonObject();
            } catch (RuntimeException e) {
                throw new IOException("Jira JSON döndürmedi. JIRA_URL adresini kontrol edin.");
            }
        }
    }
}
