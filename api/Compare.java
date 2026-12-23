import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.spi.ToolProvider;

class Compare {
    public static void main(String[] args) throws Exception {
        var baseline = declarations(Files.readString(Path.of(args[1])));
        var current = declarations(inspect(args[0]));
        if (baseline.isEmpty()) throw new IllegalArgumentException("Empty API baseline");
        var missing = new TreeSet<>(baseline);
        missing.removeAll(current);
        current.removeAll(baseline);
        System.out.printf("%d baseline declarations, %d additions, %d missing or changed%n",
                baseline.size(), current.size(), missing.size());
        missing.forEach(System.err::println);
        if (!missing.isEmpty()) System.exit(1);
    }

    private static String inspect(String path) throws Exception {
        var options = new ArrayList<>(List.of("-protected", "-s", "-classpath", path));
        try (var jar = new JarFile(path)) {
            jar.stream().map(entry -> entry.getName())
                    .filter(name -> name.startsWith("usace/cc/") && name.endsWith(".class"))
                    .map(name -> name.substring(0, name.length() - 6).replace('/', '.'))
                    .sorted().forEach(options::add);
        }
        var output = new StringWriter();
        var javap = ToolProvider.findFirst("javap").orElseThrow();
        int status = javap.run(new PrintWriter(output), new PrintWriter(System.err, true),
                options.toArray(String[]::new));
        if (status != 0) throw new IllegalStateException("javap failed: " + output);
        return output.toString();
    }

    private static Set<String> declarations(String text) {
        var result = new TreeSet<String>();
        String owner = null;
        String signature = null;
        for (String line : text.lines().toList()) {
            if (line.startsWith("public ")) {
                owner = line;
                result.add(owner);
            } else if (line.startsWith("}")) {
                owner = null;
            } else if (owner != null) {
                if (line.startsWith("  public ") || line.startsWith("  protected ")) {
                    signature = line.strip();
                } else if (line.strip().startsWith("descriptor:")) {
                    result.add(owner + " " + signature + " " + line.strip());
                }
            }
        }
        return result;
    }
}
