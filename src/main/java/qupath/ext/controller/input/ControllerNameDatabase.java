package qupath.ext.controller.input;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Names from SDL's controller database; this does not interpret input mappings. */
final class ControllerNameDatabase {
    private static final Logger logger = LoggerFactory.getLogger(ControllerNameDatabase.class);
    private static final String RESOURCE = "/qupath/ext/controller/gamecontrollerdb/gamecontrollerdb.txt";
    private static final ControllerNameDatabase BUNDLED = loadBundled();

    private record DeviceId(int vendor, int product) {}
    private final Map<DeviceId, String> names;

    private ControllerNameDatabase(Map<DeviceId, String> names) {
        this.names = Map.copyOf(names);
    }

    static ControllerNameDatabase bundled() {
        return BUNDLED;
    }

    String find(int vendor, int product) {
        return names.get(new DeviceId(vendor, product));
    }

    static ControllerNameDatabase read(Reader source, String platform) throws IOException {
        var candidates = new HashMap<DeviceId, Set<String>>();
        var unrestricted = new HashSet<DeviceId>();
        try (var reader = new BufferedReader(source)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var fields = line.split(",");
                if (fields.length < 3) continue;
                var guid = fields[0];
                if (!guid.matches("(?i)(0300|0500)[0-9a-f]{28}")
                        || !guid.substring(12, 16).equals("0000")
                        || !guid.substring(20, 24).equals("0000")) continue;
                boolean matchesPlatform = false;
                boolean hasCrc = false;
                for (int i = 2; i < fields.length; i++) {
                    if (fields[i].equals("platform:" + platform)) matchesPlatform = true;
                    if (fields[i].startsWith("crc:")) hasCrc = true;
                }
                if (!matchesPlatform || fields[1].isBlank()) continue;
                var id = new DeviceId(littleEndianId(guid, 8), littleEndianId(guid, 16));
                if (id.vendor() == 0 || id.product() == 0) continue;
                candidates.computeIfAbsent(id, ignored -> new HashSet<>()).add(fields[1].strip());
                if (!hasCrc && guid.substring(4, 8).equals("0000")) unrestricted.add(id);
            }
        }
        var names = new HashMap<DeviceId, String>();
        candidates.forEach((id, options) -> {
            if (options.size() == 1 && unrestricted.contains(id))
                names.put(id, options.iterator().next());
        });
        return new ControllerNameDatabase(names);
    }

    private static int littleEndianId(String guid, int offset) {
        return Integer.parseInt(guid.substring(offset + 2, offset + 4)
                + guid.substring(offset, offset + 2), 16);
    }

    private static ControllerNameDatabase loadBundled() {
        var os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        var platform = os.startsWith("windows") ? "Windows"
                : os.startsWith("mac") ? "Mac OS X" : os.startsWith("linux") ? "Linux" : null;
        if (platform == null) return new ControllerNameDatabase(Map.of());
        var stream = ControllerNameDatabase.class.getResourceAsStream(RESOURCE);
        if (stream == null) {
            logger.warn("Bundled controller name database is missing; using HID device names");
            return new ControllerNameDatabase(Map.of());
        }
        try {
            return read(new InputStreamReader(stream, StandardCharsets.UTF_8), platform);
        } catch (IOException e) {
            logger.warn("Unable to read controller name database; using HID device names", e);
            return new ControllerNameDatabase(Map.of());
        }
    }
}
