package qupath.ext.controller.mapping;

import com.fasterxml.jackson.databind.ObjectMapper;
import qupath.lib.gui.prefs.PathPrefs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

/** Persistent, independently restorable snapshots of controller layouts. */
public class ProfileBackupStore {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private final Path directory;

    public ProfileBackupStore() {
        this.directory = null;
    }

    public ProfileBackupStore(Path directory) {
        this.directory = Objects.requireNonNull(directory);
    }

    private static Path defaultDirectory() {
        var configured = PathPrefs.userPathProperty().get();
        var userDirectory = configured == null || configured.isBlank()
                ? PathPrefs.getDefaultQuPathUserDirectory() : Path.of(configured);
        if (userDirectory == null) throw new IllegalStateException("QuPath user directory is unavailable");
        return userDirectory.resolve("controller-profile-backups");
    }

    public Path directory() { return directory == null ? defaultDirectory() : directory; }

    /** Back up the current layout and, when requested, every saved profile. */
    public void saveCurrentAndProfiles(MappingStore current, ProfileStore profiles,
                                       boolean includeSavedProfiles) throws IOException {
        var active = profiles.getActiveProfileName();
        save(current.toProfile(active == null || active.isBlank() ? "Current layout" : active), "current");
        if (includeSavedProfiles) {
            for (var name : profiles.listProfiles()) {
                var profile = profiles.load(name);
                if (profile == null) throw new IOException("Unable to read saved profile: " + name);
                save(profile, "saved");
            }
        }
    }

    public Path save(ControllerProfile profile) throws IOException {
        return save(profile, "profile");
    }

    private Path save(ControllerProfile profile, String kind) throws IOException {
        Objects.requireNonNull(profile);
        var json = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(profile);
        var directory = directory();
        Files.createDirectories(directory);
        var temporary = Files.createTempFile(directory, ".controller-backup-", ".tmp");
        try {
            Files.writeString(temporary, json);
            var name = profile.name().replaceAll("[^A-Za-z0-9._-]", "_");
            if (name.length() > 40) name = name.substring(0, 40);
            var file = directory.resolve(kind + "-" + name + "-" + TIMESTAMP.format(LocalDateTime.now())
                    + "-" + UUID.randomUUID() + ".json");
            Files.move(temporary, file);
            return file;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public ControllerProfile read(Path file) throws IOException {
        var root = MAPPER.readTree(file.toFile());
        if (root == null || !root.isObject() || !root.path("name").isTextual()
                || !root.path("pointerSensitivity").isNumber() || !root.path("panSensitivity").isNumber()
                || !root.path("zoomSensitivity").isNumber() || !root.path("mappings").isArray())
            throw new IOException("Backup is missing required profile settings");
        var profile = MAPPER.treeToValue(root, ControllerProfile.class);
        if (profile == null || profile.name() == null || profile.name().isBlank() || profile.mappings() == null)
            throw new IOException("Backup is missing a profile name or mappings");
        if (!Double.isFinite(profile.pointerSensitivity()) || !Double.isFinite(profile.panSensitivity())
                || !Double.isFinite(profile.zoomSensitivity())
                || (profile.touchpadSensitivity() != null && !Double.isFinite(profile.touchpadSensitivity()))
                || (profile.rotationSensitivity() != null && !Double.isFinite(profile.rotationSensitivity())))
            throw new IOException("Backup contains invalid sensitivity settings");
        var precision = profile.precisionSettings();
        if (precision != null && java.util.stream.Stream.of(precision.pointer(), precision.pan(),
                precision.touchpad(), precision.zoom(), precision.rotation())
                .anyMatch(value -> value != null && !Double.isFinite(value)))
            throw new IOException("Backup contains invalid precision settings");
        for (var mapping : profile.mappings()) {
            if (mapping == null || mapping.inputId() == null || mapping.inputId().isBlank()
                    || mapping.actionType() == null || mapping.actionValue() == null)
                throw new IOException("Backup contains an invalid mapping");
            try {
                ControllerMapping.ActionType.valueOf(mapping.actionType());
            } catch (IllegalArgumentException e) {
                throw new IOException("Backup contains an unknown mapping action", e);
            }
        }
        return profile;
    }
}
