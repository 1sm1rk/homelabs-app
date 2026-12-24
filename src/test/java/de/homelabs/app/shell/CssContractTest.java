package de.homelabs.app.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The CSS contract between the shell and the micro frontends: {@code sh-} is private to the
 * shell, {@code ui-} is shared, {@code is-} is a state. Bare elements are styled in
 * {@code base.css} only.
 */
class CssContractTest {

    private static final Path STATIC = Path.of("src/main/resources/static/shell");

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");

    @Test
    void theShellStylesOnlyItsOwnSharedAndStateClasses() throws IOException {
        assertThat(classes(selectors("shell.css"))).allMatch(name -> name.matches("(sh|ui|is)-.+"));
    }

    @Test
    void theSharedComponentsStayInTheirNamespace() throws IOException {
        assertThat(classes(selectors("ui.css"))).allMatch(name -> name.matches("(ui|is)-.+"));
    }

    @Test
    void everySharedOrShellRuleStartsFromAClass() throws IOException {
        for (String file : new String[] { "shell.css", "ui.css" }) {
            assertThat(selectors(file)).as(file).allMatch(selector -> selector.matches("(from|to|\\d+%|\\.).*"));
        }
    }

    @Test
    void theTemplatesUseOnlyPrefixedClasses() throws IOException {
        List<String> used = new ArrayList<>();
        try (Stream<Path> files = Files.walk(TEMPLATES)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Matcher matcher = Pattern.compile("(?<![:-])class=\"([^\"]*)\"").matcher(Files.readString(file));
                while (matcher.find()) {
                    used.addAll(List.of(matcher.group(1).trim().split("\\s+")));
                }
            }
        }
        assertThat(used).isNotEmpty().allMatch(name -> name.matches("(sh|ui|is)-.+"));
    }

    private static List<String> selectors(String file) throws IOException {
        String css = Files.readString(STATIC.resolve(file), StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
        List<String> selectors = new ArrayList<>();
        Matcher matcher = Pattern.compile("([^{};]+)\\{").matcher(css);
        while (matcher.find()) {
            for (String selector : matcher.group(1).split(",")) {
                String trimmed = selector.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("@")) {
                    selectors.add(trimmed);
                }
            }
        }
        return selectors;
    }

    private static List<String> classes(List<String> selectors) {
        Pattern pattern = Pattern.compile("\\.([a-zA-Z][\\w-]*)");
        return selectors.stream().flatMap(selector -> pattern.matcher(selector).results()).map(r -> r.group(1))
                .toList();
    }
}
