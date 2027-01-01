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
    private static final int MAX_ATTEMPTS = 5;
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
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                try {
                    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    if (!isRetryable(response) || attempt == MAX_ATTEMPTS) {
                        return response;
                    }
                    sleep(attempt, response);
                } catch (IOException e) {
                    last = new UpdateException("请求失败 " + request.uri() + ": " + e.getMessage(), e);
                    if (attempt == MAX_ATTEMPTS) {
                        throw last;
                    }
                    sleep(attempt, null);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new UpdateException("请求被中断 " + request.uri(), e);
                }
            }
            throw last != null ? last : new UpdateException("请求失败 " + request.uri());
        } finally {
            semaphore.release();
        }
    }

    private static boolean isRetryable(HttpResponse<?> response) {
        int code = response.statusCode();
        if (RETRYABLE.contains(code) || (code >= 520 && code <= 530)) {
            return true;
        }
        // GitHub 等接口的限流 403：仅当明确是限额/Retry-After 时才重试
        if (code == 403) {
            boolean rateLimited = response.headers().firstValue("x-ratelimit-remaining")
                    .map("0"::equals).orElse(false);
            return rateLimited || response.headers().firstValue("retry-after").isPresent();
        }
        return false;
    }

    private static void sleep(int attempt, HttpResponse<?> response) {
        long millis = 1000L * (1L << attempt); // 2s, 4s, 8s, 16s
        if (response != null) {
            String retryAfter = response.headers().firstValue("retry-after").orElse(null);
            if (retryAfter != null && retryAfter.matches("\\d+")) {
                millis = Long.parseLong(retryAfter) * 1000L;
            }
        }
        millis = Math.min(millis, 30_000L);
        try {
            Thread.sleep(millis);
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
