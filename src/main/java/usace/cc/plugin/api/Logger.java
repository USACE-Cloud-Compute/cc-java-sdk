package usace.cc.plugin.api;

import java.util.Locale;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public class Logger {
    private final org.slf4j.Logger logger;
    private final Level threshold;

    public Logger(String logname) {
        logger = LoggerFactory.getLogger(logname);
        threshold = parseLevel(System.getenv(EnvironmentVariables.CC_LOGGING_LEVEL));
    }

    static Level parseLevel(String value) {
        if (value == null) return Level.INFO;
        String name = value.trim().toUpperCase(Locale.ROOT);
        return switch (name) {
            case "DEBUG" -> Level.DEBUG;
            case "WARN" -> Level.WARN;
            case "ERROR", "FATAL" -> Level.ERROR;
            default -> {
                try {
                    int number = Integer.parseInt(name);
                    if (number >= 70) yield Level.ERROR;
                    if (number >= 60) yield Level.WARN;
                    if (number >= 1 && number < 30) yield Level.DEBUG;
                } catch (NumberFormatException ignored) {
                    // INFO, ACTION, MESSAGE and unknown settings use the default.
                }
                yield Level.INFO;
            }
        };
    }

    public void info(String msg, Object... fields) {
        log(Level.INFO, "INFO", msg, fields);
    }

    public void debug(String msg, Object... fields) {
        log(Level.DEBUG, "DEBUG", msg, fields);
    }

    public void warn(String msg, Object... fields) {
        log(Level.WARN, "WARN", msg, fields);
    }

    public void error(String msg, Object... fields) {
        log(Level.ERROR, "ERROR", msg, fields);
    }

    public void action(String msg, Object... fields) {
        log(Level.INFO, "ACTION", msg, fields);
    }

    public void sendMessage(String msg, Object... fields) {
        log(Level.INFO, "SENDMESSAGE", msg, fields);
    }

    private void log(Level severity, String label, String msg, Object[] fields) {
        boolean status = label.equals("SENDMESSAGE");
        if (!status && severity.toInt() < threshold.toInt()) return;
        if (fields.length % 2 != 0) {
            throw new IllegalArgumentException("Expected key/value pairs");
        }
        var event = logger.atLevel(severity).addKeyValue("level", label);
        String eventId = System.getenv(EnvironmentVariables.CC_EVENT_IDENTIFIER);
        boolean channel = false;
        boolean hasEvent = false;
        for (int i = 0; i < fields.length; i += 2) {
            String key = fields[i].toString();
            if (key.equals("time") || key.equals("level") || key.equals("msg")
                    || (status && (key.equals("manifest") || key.equals("payload")))) continue;
            if (key.equals("channel")) channel = true;
            if (key.equals("event")) hasEvent = true;
            event.addKeyValue(key, fields[i + 1]);
        }
        if (!hasEvent && eventId != null && !eventId.isBlank()) event.addKeyValue("event", eventId);
        if (status) {
            if (!channel) event.addKeyValue("channel", "status");
            event.addKeyValue("manifest", System.getenv().getOrDefault(EnvironmentVariables.CC_MANIFEST_ID, ""));
            event.addKeyValue("payload", System.getenv().getOrDefault(EnvironmentVariables.CC_PAYLOAD_ID, ""));
        }
        event.log(msg);
    }

    public static Object[] append(Object[] array1, Object[] array2) {
        Object[] result = new Object[array1.length + array2.length];
        System.arraycopy(array1, 0, result, 0, array1.length);
        System.arraycopy(array2, 0, result, array1.length, array2.length);
        return result;
    }
}
