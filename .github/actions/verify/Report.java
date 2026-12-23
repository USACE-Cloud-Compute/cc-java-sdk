import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import org.w3c.dom.Element;

class Report {
    public static void main(String[] args) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        // JaCoCo declares a DTD. Read only the data in the local report.
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var xml = factory.newDocumentBuilder();
        System.out.println("## Java 17 verification");
        int tests = 0, failures = 0, errors = 0, skipped = 0;
        Path results = Path.of("build/test-results/test");
        if (Files.isDirectory(results)) {
            try (var files = Files.newDirectoryStream(results, "TEST-*.xml")) {
                for (Path file : files) {
                    var suite = xml.parse(file.toFile()).getDocumentElement();
                    tests += number(suite, "tests");
                    failures += number(suite, "failures");
                    errors += number(suite, "errors");
                    skipped += number(suite, "skipped");
                }
            }
        }
        System.out.printf("- JUnit: %d tests, %d failed, %d errors, %d skipped%n",
                tests, failures, errors, skipped);
        if (tests == skipped) throw new IllegalStateException("No JUnit tests executed");

        var report = xml.parse("build/reports/jacoco/test/jacocoTestReport.xml");
        var xpath = XPathFactory.newInstance().newXPath();
        var counter = (Element) xpath.evaluateExpression("/report/counter[@type='LINE']", report,
                org.w3c.dom.Node.class);
        int covered = number(counter, "covered");
        System.out.println("- JaCoCo line coverage: " + coverage(covered, covered + number(counter, "missed")));
        if (args.length > 0 && !args[0].isBlank()) {
            var changed = changedLines(args[0]);
            int hits = 0, total = 0;
            for (var node : xpath.evaluateExpression("/report/package/sourcefile/line", report,
                    javax.xml.xpath.XPathNodes.class)) {
                var source = (Element) node.getParentNode();
                var pkg = (Element) source.getParentNode();
                var path = "src/main/java/" + pkg.getAttribute("name") + "/" + source.getAttribute("name");
                var line = (Element) node;
                if (changed.contains(path + ":" + number(line, "nr"))) {
                    total++;
                    if (number(line, "ci") > 0) hits++;
                }
            }
            System.out.println("- Changed executable lines: " + coverage(hits, total) + " (proposed target 80%)");
        }
        if (failures + errors > 0) throw new IllegalStateException("JUnit reported failed tests");
    }

    private static int number(Element element, String name) {
        return Integer.parseInt(element.getAttribute(name));
    }

    private static String coverage(int covered, int total) {
        return total == 0 ? "N/A" : String.format(Locale.ROOT, "%d/%d (%.1f%%)", covered, total,
                100.0 * covered / total);
    }

    private static Set<String> changedLines(String base) throws Exception {
        var git = new ProcessBuilder("git", "diff", "--no-renames", "--unified=0", base, "HEAD",
                "--", "src/main/java").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        var hunk = Pattern.compile("^@@ -[0-9,]+ [+]([0-9]+)(?:,([0-9]+))? @@");
        var changed = new HashSet<String>();
        String path = "";
        try (var reader = git.inputReader()) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("+++ b/")) path = line.substring(6);
                var match = hunk.matcher(line);
                if (match.find()) {
                    int start = Integer.parseInt(match.group(1));
                    int count = match.group(2) == null ? 1 : Integer.parseInt(match.group(2));
                    for (int i = 0; i < count; i++) changed.add(path + ":" + (start + i));
                }
            }
        }
        if (git.waitFor() != 0) throw new IllegalStateException("Git diff failed");
        return changed;
    }
}
