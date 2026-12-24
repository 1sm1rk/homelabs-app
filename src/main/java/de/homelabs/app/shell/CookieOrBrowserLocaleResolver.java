package de.homelabs.app.shell;

import java.util.Locale;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** German or English: the cookie {@code app.locale}, else the browser's language, else German. */
@Configuration
class CookieOrBrowserLocaleResolver {

    static final String COOKIE = "app.locale";

    @Bean
    LocaleResolver localeResolver() {
        return new LocaleResolver() {
            @Override
            public Locale resolveLocale(HttpServletRequest request) {
                Cookie[] cookies = request.getCookies();
                if (cookies != null) {
                    for (Cookie cookie : cookies) {
                        if (COOKIE.equals(cookie.getName()) && ("de".equals(cookie.getValue())
                                || "en".equals(cookie.getValue()))) {
                            return Locale.of(cookie.getValue());
                        }
                    }
                }
                String browser = request.getHeader("Accept-Language") == null ? "" : request.getLocale().getLanguage();
                return Locale.of("en".equals(browser) ? "en" : "de");
            }

            @Override
            public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale) {
                throw new UnsupportedOperationException("the shell script sets the cookie");
            }
        };
    }
}
