package dev.cloudflight;

import java.io.*;import java.net.*;import java.net.http.*;import java.nio.ByteBuffer;import java.time.Duration;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.Flow;
import javax.net.ssl.*;

/** In-memory HTTP bodies still pass through the production bounded response subscriber; never opens a socket. */
final class UpdateHttpFixture extends HttpClient {
 final Map<String,byte[]> bodies=new HashMap<>();final List<String> requests=new ArrayList<>();String fail="";Runnable beforeJar;
 public Optional<CookieHandler> cookieHandler(){return Optional.empty();}public Optional<Duration> connectTimeout(){return Optional.empty();}public Redirect followRedirects(){return Redirect.NEVER;}
 public Optional<ProxySelector> proxy(){return Optional.empty();}public Optional<Authenticator> authenticator(){return Optional.empty();}public Optional<Executor> executor(){return Optional.empty();}public Version version(){return Version.HTTP_1_1;}
 public SSLContext sslContext(){try{return SSLContext.getDefault();}catch(Exception e){throw new AssertionError(e);}}public SSLParameters sslParameters(){return new SSLParameters();}
 public <T> HttpResponse<T> send(HttpRequest request,HttpResponse.BodyHandler<T> handler){throw new AssertionError("Use async transport");}
 public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,HttpResponse.BodyHandler<T> handler,HttpResponse.PushPromiseHandler<T> push){return sendAsync(request,handler);}
 public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,HttpResponse.BodyHandler<T> handler){
  String url=request.uri().toString();requests.add(url);
  if(url.equals(fail))return CompletableFuture.failedFuture(new IOException("fixture connection interrupted"));
  byte[] bytes=bodies.get(url);if(bytes==null)throw new AssertionError("Unexpected URL: "+url);
  if(url.endsWith(".jar")&&beforeJar!=null){var callback=beforeJar;beforeJar=null;callback.run();}
  var headers=HttpHeaders.of(Map.of("Content-Length",List.of(""+bytes.length)),(a,b)->true);
  var body=handler.apply(new HttpResponse.ResponseInfo(){public int statusCode(){return 200;}public HttpHeaders headers(){return headers;}public Version version(){return Version.HTTP_1_1;}});
  body.onSubscribe(new Flow.Subscription(){public void request(long n){}public void cancel(){}});body.onNext(List.of(ByteBuffer.wrap(bytes)));body.onComplete();
  return body.getBody().toCompletableFuture().thenApply(data->new HttpResponse<T>(){
   public int statusCode(){return 200;}public HttpRequest request(){return request;}public Optional<HttpResponse<T>> previousResponse(){return Optional.empty();}
   public HttpHeaders headers(){return headers;}public T body(){return data;}public Optional<SSLSession> sslSession(){return Optional.empty();}public URI uri(){return request.uri();}public Version version(){return Version.HTTP_1_1;}
  });
 }
}
