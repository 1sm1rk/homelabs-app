package de.homelabs.app.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import de.homelabs.app.mfe.MfeRegistry;
import de.homelabs.app.proxy.ServiceViews;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The shell, rendered server side. A page navigation answers with the whole shell around the
 * content; an htmx request answers with the content alone. A micro frontend's content is the
 * HTML its service renders.
 *
 * <p>The id pattern excludes the reserved first segments (BFF, proxy, shell assets, login,
 * health), so a mistyped API path is a 404, never the shell page.
 */
@Controller
class ShellController {

    /** First path segments that belong to the BFF, not to a micro frontend. */
    private static final String MFE_ID =
            "{id:(?!(?:bff|api|mfe|shell|oauth2|login|logout|health|error|design)$)[a-z][a-z0-9-]*}";

    private final MfeRegistry registry;

    private final ServiceViews views;

    ShellController(MfeRegistry registry, ServiceViews views) {
        this.registry = registry;
        this.views = views;
    }

    record MenuItem(String id, String label, String icon) {
    }

    @GetMapping("/")
    String start(Authentication authentication, @AuthenticationPrincipal OidcUser user, CsrfToken csrf,
            Locale locale, Model model) {
        List<MfeRegistry.Mfe> permitted = registry.permitted(authentication.getAuthorities());
        if (!permitted.isEmpty()) {
            return "redirect:/" + permitted.getFirst().id();
        }
        chrome(model, permitted, user, csrf, locale);
        model.addAttribute("state", "noApps");
        return "shell";
    }

    @GetMapping("/design")
    String design(Authentication authentication, @AuthenticationPrincipal OidcUser user, CsrfToken csrf,
            Locale locale, Model model, HttpServletRequest request) {
        if (isFragment(request)) {
            return "design :: design";
        }
        chrome(model, registry.permitted(authentication.getAuthorities()), user, csrf, locale);
        model.addAttribute("design", true);
        return "shell";
    }

    @RequestMapping(path = { "/" + MFE_ID, "/" + MFE_ID + "/**" },
            method = { RequestMethod.GET, RequestMethod.POST })
    String view(@PathVariable String id, Authentication authentication, @AuthenticationPrincipal OidcUser user,
            CsrfToken csrf, Locale locale, Model model, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        boolean fragment = isFragment(request);
        ServiceViews.View view = null;
        String state = null;
        // Stage one of authorization. Whether an application exists for others is none of this
        // person's business: no role and no such id look the same.
        if (!registry.grants(id, authentication.getAuthorities())) {
            state = "notFound";
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        } else {
            view = views.fetch(id, locale, authentication, request, response);
            switch (view.outcome()) {
                case SIGNED_OUT -> {
                    if (fragment) {
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        response.setHeader("HX-Refresh", "true");
                        return null;
                    }
                    return "redirect:/oauth2/authorization/keycloak";
                }
                case BAD_PATH, TOO_LARGE -> state = "notFound";
                case UNAVAILABLE -> state = "loadError";
                case ANSWERED -> {
                    if (view.html().isEmpty() && view.htmxHeaders().isEmpty()) {
                        state = view.status() == 403 ? "noAccess"
                                : view.status() == 404 ? "notFound" : "loadError";
                    }
                }
            }
            response.setStatus(view.status());
        }

        Optional<String> content = view == null || state != null ? Optional.empty()
                : view.html().map(bytes -> new String(bytes, StandardCharsets.UTF_8));
        if (fragment) {
            if (state != null) {
                model.addAttribute("kind", state);
                return "state :: state(kind=${kind})";
            }
            view.htmxHeaders().forEach(response::setHeader);
            response.setContentType("text/html;charset=UTF-8");
            if (content.isPresent()) {
                response.getWriter().write(content.get());
            }
            return null;
        }
        chrome(model, registry.permitted(authentication.getAuthorities()), user, csrf, locale);
        model.addAttribute("state", state);
        model.addAttribute("content", content.orElse(null));
        return "shell";
    }

    /** htmx asks for content alone — except when it restores history, which needs the page. */
    private static boolean isFragment(HttpServletRequest request) {
        return "true".equals(request.getHeader("HX-Request"))
                && !"true".equals(request.getHeader("HX-History-Restore-Request"));
    }

    private static void chrome(Model model, List<MfeRegistry.Mfe> permitted, OidcUser user, CsrfToken csrf,
            Locale locale) {
        boolean english = "en".equals(locale.getLanguage());
        model.addAttribute("menu", permitted.stream()
                .map(mfe -> new MenuItem(mfe.id(), english ? mfe.nav().label().en() : mfe.nav().label().de(),
                        mfe.nav().icon()))
                .toList());
        model.addAttribute("styles", permitted.stream().flatMap(mfe -> mfe.styles().stream()).toList());
        String name = user.getPreferredUsername() != null ? user.getPreferredUsername() : user.getSubject();
        model.addAttribute("name", name);
        model.addAttribute("initials", initials(name));
        model.addAttribute("_csrf", csrf);
    }

    private static String initials(String name) {
        String[] parts = name.split("[\\s._-]+");
        String letters = parts.length > 1 && !parts[0].isEmpty() && !parts[1].isEmpty()
                ? "" + parts[0].charAt(0) + parts[1].charAt(0)
                : name.substring(0, Math.min(2, name.length()));
        return letters.toUpperCase(Locale.ROOT);
    }
}
