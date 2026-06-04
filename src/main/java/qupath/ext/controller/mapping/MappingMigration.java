package qupath.ext.controller.mapping;

import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A single conditional migration applied to a persisted {@link ControllerMapping}.
 * <p>
 * Each driver provides its own list of {@code MappingMigration} instances (via
 * {@link qupath.ext.controller.input.ControllerDriver#migrations()}).  When
 * {@code MappingStore} loads a saved mapping it asks the owning driver for its
 * migrations and applies the first one whose {@link #matches} predicate
 * returns {@code true}.
 *
 * <pre>{@code
 * // Example: rename a deprecated action type
 * new MappingMigration(
 *     m -> "dualsense.create".equals(m.inputId())
 *          && m.actionType() == ActionType.QUPATH_SCREENSHOT,
 *     m -> new ControllerMapping(m.inputId(), m.inputName(),
 *              ActionType.QUPATH_COMMAND,
 *              "File > Export snapshot... > Main window screenshot..."));
 * }</pre>
 */
public record MappingMigration(
        Predicate<ControllerMapping> matches,
        Function<ControllerMapping, ControllerMapping> migrate) {

    /**
     * If this migration applies to {@code mapping}, return the migrated
     * version; otherwise return {@code mapping} unchanged.
     */
    public ControllerMapping apply(ControllerMapping mapping) {
        return matches.test(mapping) ? migrate.apply(mapping) : mapping;
    }
}
