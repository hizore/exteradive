"""Run the actual VirusTotal HTTP client using cached OkHttp and in-process interceptors."""
import os
import subprocess
import zipfile
from pathlib import Path

import pytest

from test_client_1350_regressions import method

ROOT = Path(__file__).resolve().parents[1]
SECURITY = ROOT / 'TMessagesProj/src/main/java/app/exteraless/security'


@pytest.fixture(scope='module')
def vt_http_runtime(tmp_path_factory):
    caches = [Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')),
              Path.home() / 'scoop/apps/gradle/current/.gradle']
    cache = next((p / 'caches/modules-2/files-2.1' for p in caches
                  if (p / 'caches/modules-2/files-2.1/com.squareup.okhttp3/okhttp-android').exists()), None)
    if cache is None:
        pytest.skip('Build the Android app once to cache OkHttp')
    root = tmp_path_factory.mktemp('vt-http')
    aar = sorted((cache / 'com.squareup.okhttp3/okhttp-android').glob('*/*/*.aar'))[-1]
    with zipfile.ZipFile(aar) as z:
        (root / 'okhttp.jar').write_bytes(z.read('classes.jar'))
    jars = [root / 'okhttp.jar']
    for group, pattern in [('com.squareup.okio/okio-jvm', '*/*/*.jar'),
                           ('org.jetbrains.kotlin/kotlin-stdlib', '*/*/*.jar'),
                           ('org.json/json', '*/*/*.jar')]:
        candidates = sorted((cache / group).glob(pattern))
        assert candidates, group
        jars.append(candidates[-1])
    cp = os.pathsep.join(map(str, [root, *jars]))
    sources = {
        'android/os/Build.java': 'package android.os; public class Build { public static class VERSION { public static int SDK_INT=0; }}',
        'android/util/Log.java': 'package android.util; public class Log { public static boolean isLoggable(String tag,int level) { return false; } public static int println(int p,String t,String m) { return 0; } public static String getStackTraceString(Throwable t) { return t.toString(); }}',
        'android/os/SystemClock.java': 'package android.os; public class SystemClock { static long n; public static long elapsedRealtime() { return n+=20000; }}',
        'app/exteraless/security/VirusTotalClient.java': (SECURITY / 'VirusTotalClient.java').read_text('utf-8'),
        'app/exteraless/security/HttpTest.java': r'''
package app.exteraless.security;
import okhttp3.*;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.*;
public class HttpTest {
 static String hash="0".repeat(64), key="a".repeat(64);
 static void check(boolean b) { if(!b) throw new AssertionError(); }
 static OkHttpClient http(Interceptor handler) {
  return new OkHttpClient.Builder().addInterceptor(handler).build();
 }
 static Response reply(Interceptor.Chain c,int code,String text) {
  check(key.equals(c.request().header("x-apikey")));
  check(c.request().url().host().equals("www.virustotal.com"));
  return new Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code)
    .message("test").body(ResponseBody.create(MediaType.parse("application/json"),text)).build();
 }
 static VirusTotalClient client(OkHttpClient a,OkHttpClient b) {
  return new VirusTotalClient(key,i->{},a,b,b);
 }
 public static void main(String[] args) throws Exception {
  switch(args[0]) {
   case "big_file": {
    int[] calls={0};
    var uploadUrl="https://bigfiles.virustotal.com/_ah/upload/server-issued-token";
    var transport=http(c->{
     calls[0]++;
     if(c.request().method().equals("GET")) {
      check(c.request().url().toString().equals("https://www.virustotal.com/api/v3/files/upload_url"));
      return reply(c,200,"{\"data\":\""+uploadUrl+"\"}");
     }
     check(c.request().url().toString().equals(uploadUrl));
     check(key.equals(c.request().header("x-apikey")) && c.request().body().isOneShot());
     return new Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("test")
       .body(ResponseBody.create(MediaType.parse("application/json"),"{\"data\":{\"id\":\"analysis-large\"}}")).build();
    });
    var file=File.createTempFile("vt-large-",".apk");file.deleteOnExit();
    try(var output=new RandomAccessFile(file,"rw")) {output.setLength(33L*1024*1024);}
    check(client(transport,transport).upload(file).equals("analysis-large"));
    check(calls[0]==2);
    int[] upgraded={0};var httpUrlTransport=http(c->{
     upgraded[0]++;
     if(c.request().method().equals("GET")) return reply(c,200,"{\"data\":\"http://bigfiles.virustotal.com/_ah/upload/token?x=a%2Fb\"}");
     check(c.request().url().toString().equals("https://bigfiles.virustotal.com/_ah/upload/token?x=a%2Fb"));
     return new Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("test")
       .body(ResponseBody.create(MediaType.parse("application/json"),"{\"data\":{\"id\":\"analysis-upgraded\"}}")).build();
    });
    check(client(httpUrlTransport,httpUrlTransport).upload(file).equals("analysis-upgraded"));
    check(upgraded[0]==2);
    break;
   }
   case "upload_boundaries": {
    String[] forbidden={"http://bigfiles.virustotal.com:81/_ah/upload/x","https://bigfiles.virustotal.com.evil.test/",
       "https://evil.test/","https://bigfiles.virustotal.com:444/","https://user:secret@bigfiles.virustotal.com/",
       "https://bigfiles.virustotal.com/#secret","https://www.virustotal.com@evil.test/"};
    for(String url:forbidden) check(!VirusTotalClient.allowedEndpoint(VirusTotalClient.normalizeEndpoint(HttpUrl.parse(url),true),true));
    check(!VirusTotalClient.allowedEndpoint(HttpUrl.parse("https://bigfiles.virustotal.com/"),false));
    check(VirusTotalClient.allowedEndpoint(HttpUrl.parse("https://bigfiles.virustotal.com/_ah/upload/x?token=a%2Fb"),true));
    check(VirusTotalClient.allowedEndpoint(HttpUrl.parse("https://www.virustotal.com/_ah/upload/x"),true));
    var file=File.createTempFile("vt-boundary-",".apk");file.deleteOnExit();
    try(var out=new RandomAccessFile(file,"rw")) {out.setLength(33L*1024*1024);}
    for(String url:forbidden) {
     int[] calls={0};var transport=http(c->{
      calls[0]++;check(c.request().method().equals("GET"));
      return reply(c,200,"{\"data\":\""+url+"\"}");
     });
     try {client(transport,transport).upload(file);throw new AssertionError();}
     catch(VirusTotalClient.EndpointException expected) {check(calls[0]==1);}
    }
    var transport=http(c->{throw new AssertionError("must not send API key to upload host via ordinary request");});
    var request=VirusTotalClient.class.getDeclaredMethod("request",String.class,RequestBody.class);request.setAccessible(true);
    try {request.invoke(client(transport,transport),"https://bigfiles.virustotal.com/",null);throw new AssertionError();}
    catch(java.lang.reflect.InvocationTargetException e) {check(e.getCause() instanceof VirusTotalClient.EndpointException);}
    break;
   }
   case "upload_thresholds": {
    for(long size:new long[]{0,32L*1024*1024,32L*1024*1024+1}) {
     int[] get={0}, post={0};var transport=http(c->{
      if(c.request().method().equals("GET")) {get[0]++;return reply(c,200,"{\"data\":\"https://www.virustotal.com/_ah/upload/legacy\"}");}
      post[0]++;check(c.request().body().isOneShot());
      return reply(c,200,"{\"data\":{\"id\":\"analysis-ok\"}}");
     });
     var file=File.createTempFile("vt-threshold-",".apk");file.deleteOnExit();
     try(var out=new RandomAccessFile(file,"rw")) {out.setLength(size);}
     check(client(transport,transport).upload(file).equals("analysis-ok"));
     check(post[0]==1 && get[0]==(size>32L*1024*1024?1:0));
    }
    break;
   }
   case "routing": {
    var six=InetAddress.getByName("::1"); var four=InetAddress.getByName("127.0.0.1");
    var original=List.of(six,four,six); var sorted=VirusTotalClient.preferIpv4(original);
    check(sorted.equals(List.of(four,six,six)) && original.get(0)==six);
    check(VirusTotalClient.preferIpv4(List.of(six)).equals(List.of(six)));
    check(VirusTotalClient.preferIpv4(List.of(four)).equals(List.of(four)));
    check(VirusTotalClient.preferIpv4(List.of()).isEmpty());
    var f=VirusTotalClient.class.getDeclaredField("COMPATIBLE_HTTP"); f.setAccessible(true);
    var transport=(OkHttpClient)f.get(null);
    check(transport.protocols().equals(List.of(Protocol.HTTP_1_1)));
    check(!transport.retryOnConnectionFailure() && !transport.followRedirects() && !transport.followSslRedirects());
    check(transport.proxy()==null && transport.proxySelector()==java.net.ProxySelector.getDefault());
    check(transport.hostnameVerifier()==new OkHttpClient().hostnameVerifier());
    break;
   }
   case "retries": {
    int[] calls={0,0}, retries={0};
    var first=http(c->{calls[0]++;throw new SocketTimeoutException();});
    var fallback=http(c->{calls[1]++; return reply(c,200,"{\"data\":{\"attributes\":{\"status\":\"completed\"}}}");});
    var client=new VirusTotalClient(key,i->retries[0]++,first,fallback,fallback);
    check(client.lookup(hash).getString("status").equals("completed"));
    check(calls[0]==1 && calls[1]==1 && retries[0]==1);
    int[] bounded={0};
    var broken=http(c->{bounded[0]++;throw new IOException("reset");});
    try { client(broken,broken).lookup(hash); throw new AssertionError(); } catch(IOException expected) { }
    check(bounded[0]==3);
    var policy=new IOException[]{new UnknownHostException(),new SocketTimeoutException(),new SSLProtocolException("EOF")};
    for(var e:policy) {check(VirusTotalClient.shouldRetry(e,false,0));check(!VirusTotalClient.shouldRetry(e,true,0));check(!VirusTotalClient.shouldRetry(e,false,2));}
    check(!VirusTotalClient.shouldRetry(new SSLPeerUnverifiedException("host"),false,0));
    var certificate=new SSLHandshakeException("certificate");certificate.initCause(new java.security.cert.CertificateException());
    check(!VirusTotalClient.shouldRetry(certificate,false,0));
    int[] uploads={0};
    var badUpload=http(c->{uploads[0]++;check(c.request().body().isOneShot());throw new IOException("reset after body");});
    var file=File.createTempFile("vt-",".apk");file.deleteOnExit();
    try {client(first,badUpload).upload(file);throw new AssertionError();}catch(IOException expected){}
    check(uploads[0]==1);
    break;
   }
   case "errors": {
    for(int status:new int[]{401,403,429,502,503,504}) {
     var api=new VirusTotalClient.ApiException(status,"QuotaExceededError",0);
     check(VirusTotalClient.shouldRetry(api,false,0)==(status>=429));
     check(!VirusTotalClient.shouldRetry(api,true,0));
    }
    check(!VirusTotalClient.shouldRetry(new VirusTotalClient.ApiException(429,"",61),false,0));
    check(new VirusTotalClient.ApiException(403,"https://secret.example/?key=xxx",0).code.isEmpty());
    var denied=http(c->reply(c,403,"{\"error\":{\"code\":\"ForbiddenError\",\"message\":\"secret\"}}"));
    try {client(denied,denied).lookup(hash);throw new AssertionError();}
    catch(VirusTotalClient.ApiException e) {check(e.status==403 && e.code.equals("ForbiddenError") && !e.getMessage().contains("secret"));}
    var notFound=http(c->reply(c,404,"{}")); check(client(notFound,notFound).lookup(hash)==null);
    int[] service={0};var unavailable=http(c->{service[0]++;return reply(c,503,"{}");});
    try {client(unavailable,unavailable).analysis("abc");throw new AssertionError();}catch(VirusTotalClient.ApiException expected){}
    check(service[0]==3);
    var html=http(c->reply(c,200,"<html>blocked</html>"));
    try {client(html,html).lookup(hash);throw new AssertionError();}catch(org.json.JSONException expected){}
    break;
   }
   case "post_server": {
    var server=com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    int[] received={0};
    server.createContext("/upload", exchange->{
     received[0]++;exchange.getRequestBody().readAllBytes();
     exchange.getResponseHeaders().add("Retry-After","0");
     byte[] bytes="{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
     exchange.sendResponseHeaders(503,bytes.length);
     try(var out=exchange.getResponseBody()) {out.write(bytes);}
    });
    server.start();
    try {
     var url="http://127.0.0.1:"+server.getAddress().getPort()+"/upload";
     var local=new OkHttpClient.Builder().retryOnConnectionFailure(false)
       .addInterceptor(c->c.proceed(c.request().newBuilder().url(url).build())).build();
     var file=File.createTempFile("vt-single-",".apk");file.deleteOnExit();
     java.nio.file.Files.writeString(file.toPath(),"local test data");
     try {client(local,local).upload(file);throw new AssertionError();}
     catch(VirusTotalClient.ApiException e) {check(e.status==503);}
     check(received[0]==1);
    } finally {server.stop(0);}
    break;
   }
   case "boundaries": {
    int[] calls={0};var never=http(c->{calls[0]++;throw new AssertionError("unexpected network");});
    var client=client(never,never);
    var request=VirusTotalClient.class.getDeclaredMethod("request",String.class,RequestBody.class);request.setAccessible(true);
    for(String url:new String[]{"http://www.virustotal.com/api/v3/files","https://evil.test/","https://www.virustotal.com:444/api"}) {
      try {request.invoke(client,url,null);throw new AssertionError();}
      catch(java.lang.reflect.InvocationTargetException e) {check(e.getCause() instanceof IOException);}
    }
    try {client.analysis("abc/../../x");throw new AssertionError();}catch(IOException expected){}
    client.cancel();try {client.lookup(hash);throw new AssertionError();}catch(IOException expected){}
    check(calls[0]==0);
    var huge=http(c->reply(c,200,"x".repeat(2*1024*1024+1)));
    try {client(huge,huge).lookup(hash);throw new AssertionError();}catch(ProtocolException expected){}
    var cancel=new VirusTotalClient[1];
    var broken=http(c->{throw new IOException("reset");});
    cancel[0]=new VirusTotalClient(key,i->cancel[0].cancel(),broken,never,never);
    try {cancel[0].lookup(hash);throw new AssertionError();}catch(IOException expected){}
    check(calls[0]==0);
    break;
   }
   default: throw new AssertionError();
  }
  System.out.println(args[0]+" passed");
 }
}''',
    }
    for name, value in sources.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(value, encoding='utf-8')
    result = subprocess.run(['javac', '-encoding', 'UTF-8', '-cp', cp, '-d', str(root),
                             *[str(root / name) for name in sources]], capture_output=True, text=True)
    assert result.returncode == 0, result.stdout + result.stderr
    return cp


@pytest.mark.parametrize('scenario', ['routing', 'retries', 'errors', 'boundaries', 'post_server', 'big_file', 'upload_boundaries', 'upload_thresholds'])
def test_actual_http_client(vt_http_runtime, scenario):
    result = subprocess.run(['java', '-cp', vt_http_runtime, 'app.exteraless.security.HttpTest', scenario],
                            capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, result.stdout + result.stderr


def test_retry_resumes_existing_analysis_and_requires_upload_consent():
    source = (SECURITY / 'VirusTotalUi.java').read_text('utf-8')
    retry = method(source, 'private void retry()')
    assert 'analysisId != null' in retry and 'pollAnalysis();' in retry
    assert 'upload()' not in retry and 'lookup();' in retry
    failure = method(source, 'private void fail(')
    assert 'progress.offer(' in failure and 'R.string.Retry' in failure
    for kind in ['DnsError', 'TlsError', 'Timeout', 'ResponseError', 'AccessDenied', 'ServerError', 'ConnectionError']:
        assert 'DiveVirusTotal' + kind in failure
    client = (SECURITY / 'VirusTotalClient.java').read_text('utf-8')
    assert '.bindSocket(' not in client and '.bindProcessToNetwork(' not in client
    assert 'Proxy.NO_PROXY' not in client and '.socketFactory(' not in client
    assert '.sslSocketFactory(' not in client and '.hostnameVerifier(' not in client
    assert 'Dns.SYSTEM.lookup(host)' in client
