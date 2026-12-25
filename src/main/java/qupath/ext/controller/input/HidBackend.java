package qupath.ext.controller.input;

import java.util.List;

interface HidBackend {
    List<HidDevice> enumerate();
}
