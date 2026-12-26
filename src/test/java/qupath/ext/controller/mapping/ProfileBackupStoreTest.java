package qupath.ext.controller.mapping;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProfileBackupStoreTest {
    @Test
    void savesDistinctRecoverableSnapshots(@TempDir Path directory) throws Exception {
        var store = new ProfileBackupStore(directory);
        var profile = new ControllerProfile("SpaceMouse", 30, 8, 18, 8.0, 10.0,
                new ControllerProfile.PrecisionSettings(1.0, 1.25, 2.0, 3.0, 5.0),
                List.of(new ControllerProfile.ProfileMapping("spacemouse.btn1", "KEY", "A")));
        var first = store.save(profile);
        var second = store.save(profile);
        assertNotEquals(first, second);
        assertEquals(profile, store.read(first));
        assertEquals(profile, store.read(second));
    }

    @Test
    void rejectsIncompleteOrUnknownMappings(@TempDir Path directory) throws Exception {
        var store = new ProfileBackupStore(directory);
        var file = directory.resolve("invalid.json");
        Files.writeString(file, "{\"name\":\"Bad\",\"mappings\":[]}");
        assertThrows(IOException.class, () -> store.read(file));
        Files.writeString(file, """
                {"name":"Bad","pointerSensitivity":30,"panSensitivity":8,"zoomSensitivity":18,
                 "mappings":[{"inputId":"axis","actionType":"UNKNOWN","actionValue":""}]}
                """);
        assertThrows(IOException.class, () -> store.read(file));
    }

    @Test
    void reportsBackupWriteFailure(@TempDir Path directory) throws Exception {
        var nonDirectory = Files.createFile(directory.resolve("not-a-directory"));
        var store = new ProfileBackupStore(nonDirectory);
        var profile = new ControllerProfile("Test", 30, 8, 18, null, null, null, List.of());
        assertThrows(IOException.class, () -> store.save(profile));
    }
}
