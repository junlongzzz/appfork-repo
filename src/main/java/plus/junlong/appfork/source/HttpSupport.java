package plus.junlong.appfork.source;

import plus.junlong.appfork.script.ScriptVars;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Set;

/**
 * HTTP 请求辅助：统一超时、UA 与 429/5xx 重试
 */
public final class HttpSupport {

    private static final Set<Integer> RETRYABLE = Set.of(429, 500, 502, 503, 504);
    // 每主机并发上限，避免批量请求触发限流
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Semaphore> HOST_LIMITS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private HttpSupport() {
    }

    static HttpResponse<String> send(HttpClient client, HttpRequest.Builder builder) {
        HttpRequest request = builder.timeout(ScriptVars.REQUEST_TIMEOUT).build();
        String host = request.uri().getHost() == null ? "" : request.uri().getHost().toLowerCase();
        java.util.concurrent.Semaphore semaphore = HOST_LIMITS.computeIfAbsent(host,
                key -> new java.util.concurrent.Semaphore(4));
        try {
            semaphore.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpdateException("请求等待被中断 " + request.uri(), e);
        }
        try {
            RuntimeException last = null;
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    if (!RETRYABLE.contains(response.statusCode()) || attempt == 3) {
                        return response;
                    }
                } catch (IOException e) {
                    last = new UpdateException("请求失败 " + request.uri() + ": " + e.getMessage(), e);
                    if (attempt == 3) {
                        throw last;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new UpdateException("请求被中断 " + request.uri(), e);
                }
                sleep(attempt);
            }
            throw last != null ? last : new UpdateException("请求失败 " + request.uri());
        } finally {
            semaphore.release();
        }
    }

    private static void sleep(int attempt) {
        try {
            Thread.sleep(1000L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static HttpResponse<String> get(HttpClient client, String url, String... headers) {
        HttpRequest.Builder builder = ScriptVars.newRequestBuilder().uri(java.net.URI.create(url)).GET();
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.setHeader(headers[i], headers[i + 1]);
        }
        return send(client, builder);
    }

    public static void require2xx(HttpResponse<String> response, String what) {
        int code = response.statusCode();
        if (code < 200 || code >= 300) {
            throw new UpdateException(what + " 返回 HTTP " + code);
        }
    }

    static String stripLeadingV(String version) {
        if (version == null) {
            return null;
        }
        if (version.startsWith("v") || version.startsWith("V")) {
            return version.substring(1);
        }
        return version;
    }
}
