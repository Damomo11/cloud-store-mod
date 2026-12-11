package dev.cloudflight;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.*;

/** Self-hosted updates use HTTPS directly; legacy GitHub migration only follows its official asset CDN. */
final class HubUpdateTransport {
    private static final Set<String> GITHUB_HOSTS=Set.of("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com");
    private HubUpdateTransport() {}
    static URI secureUri(String text) {
        URI uri=URI.create(text.strip());
        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null)
            throw new IllegalArgumentException("更新地址需要 HTTPS");
        return uri;
    }
    static URI redirect(URI from,String location) throws IOException {
        URI target;
        try{target=secureUri(from.resolve(location).toString());}
        catch(IllegalArgumentException error){throw new IOException("更新重定向地址不安全",error);}
        if(!github(from)||!github(target))throw new IOException("更新重定向仅允许 GitHub 官方下载域名");
        return target;
    }
    private static boolean github(URI uri){return GITHUB_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))&&(uri.getPort()==-1||uri.getPort()==443);}
    static byte[] fetch(HttpClient http,URI uri,int maximum) throws Exception {
        return fetch(http,uri,maximum,Duration.ofMinutes(2));
    }
    static byte[] fetch(HttpClient http,URI uri,int maximum,Duration budget) throws Exception {
        return fetch(http,uri,maximum,budget,null);
    }
    static URI sameOrigin(URI source,URI url) {
        source=secureUri(source.toString());
        url=secureUri(url.toString());
        if(!source.getHost().equalsIgnoreCase(url.getHost())||port(source)!=port(url))
            throw new IllegalArgumentException("模组下载必须与目录使用相同的 HTTPS 主机与端口");
        return url;
    }
    private static int port(URI uri){return uri.getPort()==-1?443:uri.getPort();}
    static byte[] fetchSameOrigin(HttpClient http,URI source,URI uri,int maximum) throws Exception {
        return fetch(http,sameOrigin(source,uri),maximum,Duration.ofMinutes(2),source);
    }
    private static byte[] fetch(HttpClient http,URI uri,int maximum,Duration budget,URI origin) throws Exception {
        if(http.followRedirects()!=HttpClient.Redirect.NEVER)throw new IllegalArgumentException("Update redirects must be verified explicitly");
        if(maximum<0||budget.isNegative()||budget.isZero())throw new IllegalArgumentException("Invalid update response limit");
        uri=secureUri(uri.toString());
        long deadline=System.nanoTime()+budget.toNanos();
        for(int hop=0;hop<5;hop++) {
            long remaining=deadline-System.nanoTime();
            if(remaining<=0)throw new HttpTimeoutException("更新下载超时");
            var request=HttpRequest.newBuilder(uri).timeout(Duration.ofNanos(remaining))
                .header("User-Agent","TSL-Hub-Updater").header("Cache-Control","no-cache").GET().build();
            var pending=http.sendAsync(request,BoundedBodyHandler.bytes(maximum,"更新响应超出允许大小"));
            HttpResponse<byte[]> response;
            try{response=pending.get(Math.max(1,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);}
            catch(TimeoutException error){pending.cancel(true);throw new HttpTimeoutException("更新下载超时");}
            catch(InterruptedException error){pending.cancel(true);throw error;}
            catch(ExecutionException error){if(error.getCause() instanceof IOException io)throw io;throw new IOException("更新连接失败",error.getCause());}
            int status=response.statusCode();
            if(status==200)return response.body();
            if(status==301||status==302||status==303||status==307||status==308) {
                String location=response.headers().firstValue("Location").orElseThrow(()->new IOException("更新重定向缺少地址"));
                if(origin==null)uri=redirect(uri,location);
                else {
                    try{uri=sameOrigin(origin,uri.resolve(location));}
                    catch(IllegalArgumentException error){throw new IOException("模组下载重定向不安全",error);}
                }
                continue;
            }
            throw new IOException("更新源 HTTP "+status);
        }
        throw new IOException("更新重定向次数过多");
    }
}
