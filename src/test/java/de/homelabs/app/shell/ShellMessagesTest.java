package de.homelabs.app.shell;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shell's chrome texts: both languages carry the same keys, and every key the
 * templates use exists — a missing translation can never show a raw key.
 */
class ShellMessagesTest {

    @Test
    void bothLanguagesCarryTheSameKeys() throws IOException {
        assertThat(messages("messages_en").keySet()).isEqualTo(messages("messages").keySet());
    }

    @Test
    void everyKeyTheTemplatesUseExists() throws IOException {
        Set<String> used = new TreeSet<>();
        for (String template : new String[] { "templates/shell.html", "templates/state.html" }) {
            Matcher matcher = Pattern.compile("#\\{([a-zA-Z][a-zA-Z.]*)\\}").matcher(read(template));
            while (matcher.find()) {
                used.add(matcher.group(1));
            }
        }
        for (String state : new String[] { "noApps", "noAccess", "notFound", "loadError" }) {
            used.add("state." + state + ".title");
            used.add("state." + state + ".text");
        }

        assertThat(used).contains("rail.collapse");
        assertThat(messages("messages").stringPropertyNames()).containsAll(used);
    }

    private static Properties messages(String name) throws IOException {
        Properties properties = new Properties();
        properties.load(new java.io.StringReader(read(name + ".properties")));
        return properties;
    }

    private static String read(String path) throws IOException {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
