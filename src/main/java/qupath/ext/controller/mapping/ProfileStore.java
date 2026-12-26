package qupath.ext.controller.mapping;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import javafx.beans.property.StringProperty;
import qupath.lib.gui.prefs.PathPrefs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

public class ProfileStore {

    private static final ObjectMapper mapper = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private static final StringProperty activeProfilePref =
            PathPrefs.createPersistentPreference("controller.activeProfile", null);
    private static final StringProperty profileNamesPref =
            PathPrefs.createPersistentPreference("controller.profileNames", "[]");
    private static final List<StringProperty> profileSlots = List.of(
            PathPrefs.createPersistentPreference("controller.profile.0", null),
            PathPrefs.createPersistentPreference("controller.profile.1", null),
            PathPrefs.createPersistentPreference("controller.profile.2", null),
            PathPrefs.createPersistentPreference("controller.profile.3", null));

    public String getActiveProfileName() {
        return activeProfilePref.get();
    }

    public void setActiveProfileName(String name) {
        activeProfilePref.set(name);
    }

    public List<String> listProfiles() {
        var names = new ArrayList<>(readAll().stream()
                .map(ControllerProfile::name)
                .toList());
        if (names.remove("Default"))
            names.add(0, "Default");
        return Collections.unmodifiableList(names);
    }

    public static final int MAX_PROFILES = 4;

    public void save(ControllerProfile profile) {
        if (!isValidName(profile.name())) {
            throw new IllegalArgumentException("Invalid profile name");
        }
        var profiles = new ArrayList<>(readAll());
        profiles.removeIf(p -> p.name().equals(profile.name()));
        if (profiles.size() >= MAX_PROFILES) {
            throw new IllegalStateException("Maximum of " + MAX_PROFILES + " profiles reached");
        }
        profiles.add(profile);
        writeAll(profiles);
    }

    public ControllerProfile load(String name) {
        if (!isValidName(name)) {
            return null;
        }
        return readAll().stream()
                .filter(p -> p.name().equals(name))
                .findFirst()
                .orElse(null);
    }

    public void delete(String name) {
        if (!isValidName(name) || "Default".equals(name)) {
            throw new IllegalArgumentException("Invalid profile name");
        }
        var profiles = new ArrayList<>(readAll());
        profiles.removeIf(p -> p.name().equals(name));
        writeAll(profiles);
        if (name.equals(getActiveProfileName()))
            setActiveProfileName("Default");
    }

    private static List<ControllerProfile> readAll() {
        try {
            var names = mapper.readValue(profileNamesPref.get(), STRING_LIST_TYPE);
            if (names == null || names.size() > profileSlots.size())
                throw new IllegalStateException("Invalid saved profile list");
            var result = new ArrayList<ControllerProfile>();
            var seen = new HashSet<String>();
            for (int i = 0; i < names.size(); i++) {
                var json = profileSlots.get(i).get();
                if (json == null) throw new IllegalStateException("A saved profile is missing");
                var profile = mapper.readValue(json, ControllerProfile.class);
                if (profile == null || !isValidName(profile.name()) || profile.mappings() == null
                        || !profile.name().equals(names.get(i)) || !seen.add(profile.name()))
                    throw new IllegalStateException("A saved profile is invalid");
                result.add(profile);
            }
            return result;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to read saved profiles; no profiles were changed", e);
        }
    }

    private static void writeAll(List<ControllerProfile> profiles) {
        try {
            var values = new ArrayList<String>();
            for (var profile : profiles) {
                var json = mapper.writeValueAsString(profile);
                if (json.length() > java.util.prefs.Preferences.MAX_VALUE_LENGTH)
                    throw new IllegalStateException("Profile is too large to save");
                values.add(json);
            }
            var names = mapper.writeValueAsString(profiles.stream().map(ControllerProfile::name).toList());
            if (names.length() > java.util.prefs.Preferences.MAX_VALUE_LENGTH)
                throw new IllegalStateException("Profile list is too large to save");
            for (int i = 0; i < profileSlots.size(); i++)
                profileSlots.get(i).set(i < values.size() ? values.get(i) : null);
            profileNamesPref.set(names);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialize profiles; no profiles were changed", e);
        }
    }

    private static boolean isValidName(String name) {
        return name != null && !name.isBlank() && name.equals(name.strip());
    }
}
