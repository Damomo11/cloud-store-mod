package dev.cloudflight;

import com.google.gson.*;
import java.io.*;
import java.util.Set;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/** Independent implementation of the documented warehouse HTTP contract. */
public final class HubCloudApi {
    public static boolean flag(JsonObject object,String key){return object!=null && object.has(key) && object.get(key).isJsonPrimitive() && object.getAsJsonPrimitive(key).isBoolean() && object.get(key).getAsBoolean();}
    public static final String DEFAULT_ENDPOINT = "http://106.15.65.173:25555";
    public static final String DOMAIN_ENDPOINT = "http://tslmc.cc.cd:25555";
    static final class Unreachable extends IOException {
        Unreachable(String message, Throwable cause) { super(message, cause); }
    }
    public static final class Rejected extends IOException {
        final boolean unauthorized;
        int status;
        Rejected(String message) { this(message, false); }
        Rejected(String message, boolean unauthorized) { super(message); this.unauthorized = unauthorized; }
    }
    static final String BUILD_ENDPOINT = "https://101.42.109.219/build-store";
    private String buildKey = "";
    private boolean shared;
    static HubCloudApi sharedWarehouse(String official, String session) {
        if (!officialEndpoint(official) || session.isEmpty()) throw new IllegalArgumentException("请先登录官方云仓");
        var client = new HubCloudApi(BUILD_ENDPOINT, Duration.ofSeconds(15));
        client.session(session);
        client.shared = true;
        return client;
    }
    static HubCloudApi privateWarehouse(String key) {
        if (!key.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("建造私仓凭据无效");
        var client = new HubCloudApi(BUILD_ENDPOINT, Duration.ofSeconds(12));
        client.buildKey = key;
        return client;
    }
    private final URI base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private volatile String session = "";
    private final Duration timeout;
    private final URI restockEndpoint;
    HubCloudApi(String endpoint) { this(endpoint, Duration.ofSeconds(30)); }
    HubCloudApi(String endpoint, Duration timeout) {
        this(endpoint, timeout, URI.create("https://101.42.109.219/tsl-hub/bridge/restock"));
    }
    HubCloudApi(String endpoint, Duration timeout, URI restockEndpoint) {
        base = endpoint(endpoint); this.timeout = timeout; this.restockEndpoint = restockEndpoint;
    }
    String session() { return session; }
    boolean shared() { return shared; }
    void session(String cookie) {
        if (!buildKey.isEmpty() && !cookie.isEmpty()) throw new IllegalArgumentException("私仓不能使用公共会话");
        if (!cookie.isEmpty() && !cookie.matches("cs_sid=[A-Za-z0-9_-]{1,256}")) throw new IllegalArgumentException("无效的云仓会话");
        session = cookie;
    }
    private static boolean officialHttp(String address) {
        return DEFAULT_ENDPOINT.equalsIgnoreCase(address) || DOMAIN_ENDPOINT.equalsIgnoreCase(address);
    }
    boolean usesOfficialDomain() { return base.toString().equalsIgnoreCase(DOMAIN_ENDPOINT + "/"); }
    static URI endpoint(String value) {
        String address = value.strip();
        if (address.endsWith("/")) address = address.substring(0, address.length() - 1);
        if (officialHttp("http://" + address)) address = "http://" + address;
        URI uri = URI.create(address);
        if (!("https".equalsIgnoreCase(uri.getScheme()) || officialHttp(address)) || uri.getHost() == null || uri.getUserInfo() != null ||
                uri.getFragment() != null || uri.getQuery() != null) throw new IllegalArgumentException("云仓地址需要使用 HTTPS，或官方入口 " + DEFAULT_ENDPOINT + "、" + DOMAIN_ENDPOINT);
        return URI.create(uri.toString().replaceAll("/+$", "") + "/");
    }
    static boolean officialEndpoint(String value) {
        URI uri = endpoint(value);
        return officialHttp(uri.toString().replaceAll("/+$", "")) || ("https".equalsIgnoreCase(uri.getScheme()) && "tslmc.cc.cd".equalsIgnoreCase(uri.getHost())
            && uri.getPath().equals("/") && (uri.getPort() == -1 || uri.getPort() == 443));
    }
    JsonObject request(String route, JsonObject body) throws IOException, InterruptedException {
        if (!route.startsWith("/api/")) throw new IllegalArgumentException("无效的云仓接口");
        URI target = URI.create(base.toString().replaceAll("/+$", "") + route);
        try {
            JsonObject response = exchange(target, body, true);
            if (route.equals("/api/me") && !new JsonPrimitive(false).equals(response.get("loggedIn"))) {
                if (!flag(response,"loggedIn") || !response.has("user") || !response.get("user").isJsonObject()
                        || text(response.getAsJsonObject("user"),"username","").isBlank()
                        || !response.has("owners") || !response.get("owners").isJsonArray())
                    throw new IOException("云仓账户响应不完整");
                for (var row : response.getAsJsonArray("owners"))
                    if (!row.isJsonObject() || text(row.getAsJsonObject(),"ownerUuid","").isBlank())
                        throw new IOException("云仓仓库列表不完整");
            }
            return response;
        }
        catch (Rejected error) {
            // A server can be upgraded independently of the universal client.
            if (route.equals("/api/inventory/query") && error.status == 404)
                return request("/api/action/withdraw/plan", body);
            throw error;
        }
    }
    JsonObject construction(String route,JsonObject body)throws IOException,InterruptedException{
        if(!Set.of("preferences","binding","unbind","heartbeat","bot").contains(route))throw new IllegalArgumentException("建造通知接口无效");
        return exchange(URI.create("https://101.42.109.219/tsl-hub/bridge/construction/"+route),body,false);
    }
    JsonObject remindRestock(JsonObject body) throws IOException, InterruptedException {
        return exchange(restockEndpoint, body, false);
    }
    JsonObject buildRecords(String route,JsonObject body)throws IOException,InterruptedException {
        if(!route.matches("(?:events|checkpoints|summary(?:\\?(?:user=all|player=[A-Za-z0-9_]{3,16}))?|(?:project-export|export)\\?after=[0-9]+|shared-buildings(?:\\?server=[a-f0-9]{24}&after=[0-9]+)?)"))throw new IllegalArgumentException("记录接口无效");
        return exchange(URI.create("https://101.42.109.219/tsl-hub/records/"+route),body,false);
    }
    private JsonObject exchange(URI target, JsonObject body, boolean warehouse) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(target).timeout(timeout).header("Accept", "application/json").header("Accept-Encoding", "gzip");
        boolean paired = !buildKey.isEmpty();
        if (paired || shared) {
            if (!warehouse || !target.normalize().toString().startsWith(BUILD_ENDPOINT + "/api/"))
                throw new IOException("私仓凭据只能用于已绑定的建造仓接口");
            if (shared && (session.isEmpty() || target.normalize().getPath().startsWith("/build-store/api/op/")))
                throw new IOException("建造共享仓仅允许本人存取与合成");
            request.header("Authorization", "Bearer " + (paired ? buildKey : session));
        } else if (!session.isEmpty()) request.header(warehouse ? "Cookie" : "Authorization", warehouse ? session : "Bearer " + session);
        if (body == null) request.GET();
        else request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        var pending = http.sendAsync(request.build(), BoundedBodyHandler.bytes(12_000_000));
        HttpResponse<byte[]> response;
        try { response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
        catch (TimeoutException error) { pending.cancel(true); throw new Unreachable("云仓请求超时，请稍后重试", error); }
        catch (ExecutionException error) {
            var cause = error.getCause();
            if (cause instanceof HttpTimeoutException) throw new Unreachable("云仓请求超时，请稍后重试", cause);
            String message = "云仓连接失败：" + cause.getMessage();
            if (cause instanceof SocketException || cause instanceof UnknownHostException
                    || cause instanceof EOFException || cause.getCause() instanceof EOFException || cause.getCause() instanceof SocketException)
                throw new Unreachable(message, cause);
            throw new IOException(message, cause);
        }
        catch (InterruptedException error) { pending.cancel(true); throw error; }
        String encoding = response.headers().firstValue("Content-Encoding").orElse("identity");
        InputStream bodyStream = new ByteArrayInputStream(response.body());
        if (encoding.equalsIgnoreCase("gzip")) bodyStream = new GZIPInputStream(bodyStream);
        else if (!encoding.equalsIgnoreCase("identity")) throw new IOException("不支持的云仓响应压缩格式");
        try (InputStream stream = bodyStream) {
            byte[] bytes = stream.readNBytes(12_000_001);
            if (bytes.length > 12_000_000) throw new IOException("云仓响应过大");
            for (String cookie : warehouse && !paired && !shared ? response.headers().allValues("set-cookie") : java.util.List.<String>of()) {
                String first = cookie.split(";", 2)[0].strip();
                if (first.matches("cs_sid=[A-Za-z0-9_-]{1,256}")) session = first;
            }
            if (paired && response.statusCode() == 401) throw new Rejected("私仓授权无效，请检查该角色的本机配对", true);
            if (warehouse && response.statusCode() == 401) { session = ""; throw new Rejected("登录已过期，请重新登录云仓", true); }
            if (response.statusCode() == 404) { var error = new Rejected("云仓尚未提供此接口"); error.status = 404; throw error; }
            JsonObject json;
            try { json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject(); }
            catch (RuntimeException error) {
                String message = "云仓返回了无法识别的响应（HTTP " + response.statusCode() + "）";
                if (response.statusCode() / 100 == 4) throw new Rejected(message);
                if (response.statusCode() >= 502 && response.statusCode() <= 504) throw new Unreachable(message, error);
                throw new IOException(message);
            }
            if (response.statusCode() / 100 != 2 || !flag(json, "ok")) {
                var error = new Rejected(text(json, "error", text(json, "message", "请求失败（HTTP " + response.statusCode() + "）")));
                error.status = response.statusCode();
                throw error;
            }
            return warehouse?ownTask(json):json;
        }
    }
    static JsonObject ownTask(JsonObject json)throws IOException {
        if(json.has("ownActive")) {
            var task=json.get("ownActive");
            if(!task.isJsonNull() && !task.isJsonObject())throw new IOException("云仓返回了无法识别的本玩家任务状态");
            json.add("active",task);
        }
        return json;
    }
    public static boolean hasTaskState(JsonObject reply){
        return reply.has("active")&&(reply.get("active").isJsonNull()||reply.get("active").isJsonObject());
    }
    public static String text(JsonObject value, String key, String fallback) {
        return value != null && value.has(key) && value.get(key).isJsonPrimitive() ? value.get(key).getAsString() : fallback;
    }
    public static long number(JsonObject value, String key, long fallback) {
        try { return value != null && value.has(key) && !value.get(key).isJsonNull() ? value.get(key).getAsBigDecimal().longValueExact() : fallback; }
        catch (RuntimeException error) { return fallback; }
    }
    public static JsonArray array(JsonObject value, String key) {
        return value != null && value.has(key) && value.get(key).isJsonArray() ? value.getAsJsonArray(key) : new JsonArray();
    }
    public static JsonArray requiredArray(JsonObject value,String key){
        if(value==null || !value.has(key) || !value.get(key).isJsonArray())throw new IllegalStateException("云仓报价缺少有效的 "+key+" 数组；尚未提交取货");
        return value.getAsJsonArray(key);
    }
    public static String withdrawalReturns(String owner,String player) {
        return "/api/transactions?type=withdraw_overage_return&pageSize=100&owner="+query(owner)+"&operator="+query(player);
    }
    static String query(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
