package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class ControllerNameDatabaseTest {
    @Test
    void matchesOnlyUnambiguousUnrestrictedIdsForTheCurrentPlatform() throws Exception {
        var mappings = """
                # comment
                03000000341200007856000000000000,Example Pad,a:b0,platform:Windows,
                05000000341200007856000001000000,Example Pad,a:b0,platform:Windows,
                03000000341200007856000000000000,Other Platform,a:b0,platform:Linux,
                03000000341200007956000000000000,First,a:b0,platform:Windows,
                05000000341200007956000000000000,Second,a:b0,platform:Windows,
                03000000341200008056000000000000,CRC-only,a:b0,crc:abcd,platform:Windows,
                0300abcd341200008156000000000000,CRC-guid,a:b0,platform:Windows,
                0500000047532047616d657061640000,Name GUID,a:b0,platform:Windows,
                not-a-guid,Invalid,a:b0,platform:Windows,
                """;
        var names = ControllerNameDatabase.read(new StringReader(mappings), "Windows");
        assertEquals("Example Pad", names.find(0x1234, 0x5678));
        assertNull(names.find(0x1234, 0x5679));
        assertNull(names.find(0x1234, 0x5680));
        assertNull(names.find(0x1234, 0x5681));
        assertNull(names.find(0, 0));
        assertEquals("Other Platform",
                ControllerNameDatabase.read(new StringReader(mappings), "Linux").find(0x1234, 0x5678));
    }

    @Test
    void bundledDatabaseIncludesSn30AcrossSupportedPlatforms() throws Exception {
        for (var platform : new String[]{"Windows", "Mac OS X", "Linux"}) {
            var stream = Objects.requireNonNull(ControllerNameDatabase.class.getResourceAsStream(
                    "/qupath/ext/controller/gamecontrollerdb/gamecontrollerdb.txt"));
            var names = ControllerNameDatabase.read(new InputStreamReader(stream, StandardCharsets.UTF_8), platform);
            assertEquals("8BitDo SN30 Pro", names.find(0x2dc8, 0x6101));
        }
    }
}
