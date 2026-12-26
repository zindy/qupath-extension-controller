package qupath.ext.controller;

import javafx.application.Platform;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public final class FxTestSupport {
    private static boolean started;

    private FxTestSupport() {}

    public static synchronized void start() throws InterruptedException {
        if (started) return;
        var latch = new CountDownLatch(1);
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            latch.countDown();
        });
        if (!latch.await(10, TimeUnit.SECONDS))
            throw new IllegalStateException("JavaFX did not start");
        started = true;
    }

    public static void run(Runnable task) throws Exception {
        var future = new FutureTask<Void>(task, null);
        Platform.runLater(future);
        future.get(30, TimeUnit.SECONDS);
    }
}
