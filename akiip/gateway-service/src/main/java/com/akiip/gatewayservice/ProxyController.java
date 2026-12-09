package com.akiip.gatewayservice;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The proxy (Day 27). Every /api/** request: (1) JWT already validated by Spring Security (webhooks excepted),
 * (2) rate limit per user, (3) X-Request-Id added, (4) forwarded with its body as a stream, (5) the answer copied back
 * as a stream, flushing every piece of a Server-Sent-Events answer so tokens reach the browser at once.
 */
@RestController
class ProxyController {

    private static final Logger log = LoggerFactory.getLogger(ProxyController.class);

    /** Not forwarded: hop-by-hop headers, and the ones the JDK HTTP client sets itself. */
    static final Set<String> SKIP_REQUEST = Set.of("connection", "keep-alive", "transfer-encoding", "te", "trailer",
            "upgrade", "host", "content-length", "expect", "proxy-authorization", "http2-settings");
    static final Set<String> SKIP_RESPONSE = Set.of("connection", "keep-alive", "transfer-encoding", "te", "trailer",
            "upgrade", "content-length", ":status");

    private final RouteTable routes;
    private final RateLimiter limiter;
    private final EdgeProperties properties;
    private final AntPathMatcher paths = new AntPathMatcher();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();

    ProxyController(RouteTable routes, RateLimiter limiter, EdgeProperties properties) {
        this.routes = routes;
        this.limiter = limiter;
        this.properties = properties;
    }

    @RequestMapping("/api/**")
    void proxy(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getRequestURI();
        String requestId = Optional.ofNullable(request.getHeader("X-Request-Id")).filter(id -> id.length() <= 100)
                .orElse(UUID.randomUUID().toString());
        response.setHeader("X-Request-Id", requestId);

        Optional<RouteTable.Route> route = routes.match(path);
        if (route.isEmpty()) {
            problem(response, 404, "not-found", "No service handles " + path);
            return;
        }
        boolean llm = properties.llmPaths().stream().anyMatch(p -> paths.match(p, path));
        int limit = llm ? properties.llmRequestsPerMinute() : properties.requestsPerMinute();
        RateLimiter.Decision decision = limiter.take(caller(request) + (llm ? "|llm" : "|api"), limit);
        response.setHeader("RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("RateLimit-Remaining", String.valueOf(decision.remaining()));
        if (!decision.allowed()) {
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
            problem(response, 429, "rate-limited", "Too many requests: at most " + limit + " per minute"
                    + (llm ? " for answers and briefings" : "") + ". Try again in " + decision.retryAfterSeconds() + " s.");
            return;
        }

        RouteTable.Route target = route.get();
        String query = request.getQueryString();
        URI uri = URI.create(target.target() + target.targetPath(path) + (query == null ? "" : "?" + query));
        HttpRequest.Builder forward = HttpRequest.newBuilder(uri).timeout(properties.timeout());
        for (String name : Collections.list(request.getHeaderNames())) {
            if (!SKIP_REQUEST.contains(name.toLowerCase(Locale.ROOT))) {
                for (String value : Collections.list(request.getHeaders(name))) {
                    forward.header(name, value);
                }
            }
        }
        forward.setHeader("X-Request-Id", requestId);
        forward.header("X-Forwarded-For", request.getRemoteAddr());
        forward.header("X-Forwarded-Proto", request.getScheme());
        forward.header("X-Forwarded-Host", String.valueOf(request.getHeader("Host")));
        boolean hasBody = request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null;
        forward.method(request.getMethod(), hasBody
                ? HttpRequest.BodyPublishers.ofInputStream(() -> {
                    try {
                        return request.getInputStream();
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                })
                : HttpRequest.BodyPublishers.noBody());

        HttpResponse<InputStream> upstream;
        try {
            upstream = http.send(forward.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (ConnectException e) {
            problem(response, 503, "service-unavailable", target.service() + " is not reachable at " + target.target());
            return;
        } catch (HttpTimeoutException e) {
            problem(response, 504, "gateway-timeout", target.service() + " did not answer within " + properties.timeout());
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            problem(response, 503, "service-unavailable", "Interrupted");
            return;
        }

        response.setStatus(upstream.statusCode());
        upstream.headers().map().forEach((name, values) -> {
            if (!SKIP_RESPONSE.contains(name.toLowerCase(Locale.ROOT)) && !name.equalsIgnoreCase("X-Request-Id")) {
                values.forEach(v -> response.addHeader(name, v));
            }
        });
        boolean streaming = upstream.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream");
        try (InputStream in = upstream.body(); OutputStream out = response.getOutputStream()) {
            byte[] buffer = new byte[streaming ? 1024 : 16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (streaming) {
                    out.flush();   // every token to the browser at once
                }
            }
        } catch (IOException e) {
            log.debug("Client or service closed the stream of {}: {}", path, e.toString());
        }
    }

    /** The user (JWT sub) for authenticated calls; the client address for public ones (webhooks). */
    static String caller(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return "user:" + jwt.getToken().getSubject();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private static void problem(HttpServletResponse response, int status, String type, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        String body = "{\"type\":\"https://akiip.dev/problems/" + type + "\",\"title\":\"" + type + "\",\"status\":" + status
                + ",\"detail\":\"" + detail.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
    }
}
