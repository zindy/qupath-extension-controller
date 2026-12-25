package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InputActivityTest {
    private final InputActivity activity = new InputActivity();
    private final List<ControllerInput> inputs = List.of(
            new ControllerInput("axis", "Axis", true),
            new ControllerInput("button", "Button", false));

    @Test
    void showsNegativeAxesAndBriefPressesThenExpires() {
        activity.record(inputs, Map.of("axis", -0.5f, "button", 1f), 0);
        activity.record(inputs, Map.of("axis", 0f, "button", 0f), 1);
        assertEquals(Set.of("axis", "button"), activity.recent(TimeUnit.MILLISECONDS.toNanos(599)));
        assertEquals(Set.of(), activity.recent(TimeUnit.MILLISECONDS.toNanos(600)));
    }

    @Test
    void ignoresNeutralValuesAndClearsOnDisconnect() {
        activity.record(inputs, Map.of("axis", 0.001f, "button", 0.49f), 0);
        assertEquals(Set.of(), activity.recent(0));
        activity.record(inputs, Map.of("axis", 0.5f, "button", 1f), 1);
        activity.clear();
        assertEquals(Set.of(), activity.recent(1));
    }

    @Test
    void repeatedActivityExtendsOnlyTheRelevantInput() {
        activity.record(inputs, Map.of("axis", 1f, "button", 1f), 0);
        activity.record(inputs, Map.of("axis", 1f, "button", 0f), TimeUnit.MILLISECONDS.toNanos(400));
        assertEquals(Set.of("axis"), activity.recent(TimeUnit.MILLISECONDS.toNanos(600)));
    }
}
