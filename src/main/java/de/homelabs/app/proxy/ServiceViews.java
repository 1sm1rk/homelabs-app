package de.homelabs.app.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import de.homelabs.app.mfe.MfeRegistrations;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Fetches the HTML of a micro frontend view: {@code /<id>/x} of the app is {@code /ui/x} of
 * the service. The answer is buffered because a page navigation wraps it into the shell.
 */
@Component
public class ServiceViews {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceViews.class);

    /** htmx headers a service may answer with; no other header of a view reaches the browser. */
    private static final List<String> HTMX_RESPONSE = List.of(
            "HX-Location", "HX-Push-Url", "HX-Redirect", "HX-Refresh", "HX-Reswap", "HX-Retarget", "HX-Trigger");

    private static final List<String> FORWARDED = List.of("Content-Type", "HX-Request", "HX-Target", "HX-Trigger-Name");

    private final MfeRegistrations registrations;

    private final TokenRelay tokens;

    private final Duration timeout;

    private final HttpClient http;

    ServiceViews(MfeRegistrations registrations, TokenRelay tokens,
            @Value("${app.proxy.timeout:10s}") Duration timeout) {
        this.registrations = registrations;
        this.tokens = tokens;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public enum Outcome {
        /** The service answered; {@code html} is absent if it did not answer with a page. */
        ANSWERED,
        SIGNED_OUT,
        BAD_PATH,
        TOO_LARGE,
        UNAVAILABLE
    }

    public record View(Outcome outcome, int status, Optional<byte[]> html, Map<String, String> htmxHeaders) {

        static View failed(Outcome outcome, int status) {
            return new View(outcome, status, Optional.empty(), Map.of());
        }
    }

    public View fetch(String id, Locale locale, Authentication authentication, HttpServletRequest request,
            HttpServletResponse response) throws IOException {
        Optional<String> rest = ProxyRules.backendPath(request.getRequestURI().substring(id.length() + 1));
        if (rest.isEmpty()) {
            return View.failed(Outcome.BAD_PATH, 400);
        }
        long length = request.getContentLengthLong();
        if (length > ProxyRules.MAX_BODY_BYTES) {
            return View.failed(Outcome.TOO_LARGE, 413);
        }
        Optional<String> token = tokens.accessToken(authentication, request, response);
        if (token.isEmpty()) {
            return View.failed(Outcome.SIGNED_OUT, 401);
        }

        String query = request.getQueryString();
        URI target = registrations.mfes().get(id).resolve("/ui" + rest.get() + (query == null ? "" : "?" + query));
        byte[] body = request.getInputStream().readNBytes((int) ProxyRules.MAX_BODY_BYTES + 1);
        if (body.length > ProxyRules.MAX_BODY_BYTES) {
            return View.failed(Outcome.TOO_LARGE, 413);
        }
        HttpRequest.Builder outgoing = HttpRequest.newBuilder(target).timeout(timeout)
                .method(request.getMethod(), body.length == 0 ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Authorization", "Bearer " + token.get())
                .header("Accept", "text/html")
                .header("Accept-Language", locale.getLanguage())
                .header("X-Base-Path", "/" + id);
        for (String name : FORWARDED) {
            Collections.list(request.getHeaders(name)).forEach(value -> outgoing.header(name, value));
        }

        try {
            HttpResponse<InputStream> answer = http.send(outgoing.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = answer.body()) {
                byte[] content = in.readNBytes((int) ProxyRules.MAX_BODY_BYTES + 1);
                if (answer.statusCode() >= 500 || content.length > ProxyRules.MAX_BODY_BYTES) {
                    LOG.warn("{} {} answered {} ({} bytes)", request.getMethod(), target, answer.statusCode(),
                            content.length);
                    return View.failed(Outcome.UNAVAILABLE, 502);
                }
                Map<String, String> htmx = new LinkedHashMap<>();
                HTMX_RESPONSE.forEach(name -> answer.headers().firstValue(name).ifPresent(v -> htmx.put(name, v)));
                boolean page = answer.headers().firstValue("Content-Type").orElse("").startsWith("text/html");
                return new View(Outcome.ANSWERED, answer.statusCode(),
                        page ? Optional.of(content) : Optional.empty(), htmx);
            }
        } catch (IOException e) {
            LOG.warn("{} {} failed: {}", request.getMethod(), target, e.toString());
            return View.failed(Outcome.UNAVAILABLE, 502);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return View.failed(Outcome.UNAVAILABLE, 502);
        }
    }
}
