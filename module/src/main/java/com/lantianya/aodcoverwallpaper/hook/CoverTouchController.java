package com.lantianya.aodcoverwallpaper.hook;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class CoverTouchController {

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "SamThings-cover-touch");
        thread.setDaemon(true);
        return thread;
    });

    private Boolean requestedState;

    synchronized void setDisabled(boolean disabled) {
        if (requestedState != null && requestedState == disabled) {
            return;
        }
        requestedState = disabled;
        executor.execute(() -> apply(disabled));
    }

    private void apply(boolean disabled) {
        int attempts = disabled ? 12 : 1;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (disabled && !isConcurrentDisplayState()) {
                sleep(250L);
                continue;
            }
            if (runServiceCall(disabled)) {
                return;
            }
            sleep(250L);
        }
        synchronized (this) {
            if (requestedState != null && requestedState == disabled) {
                requestedState = null;
            }
        }
    }

    private boolean isConcurrentDisplayState() {
        String state = runCommand("cmd device_state print-state");
        return "4".equals(state.trim());
    }

    private boolean runServiceCall(boolean disabled) {
        String arguments = disabled ? "i32 2 i32 21 i32 0" : "i32 2 i32 22 i32 1";
        String result = runCommand("service call SemInputDeviceManagerService 15 " + arguments);
        return result.contains("00000001");
    }

    private String runCommand(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            byte[] output = new byte[256];
            int length = process.getInputStream().read(output);
            if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                    || process.exitValue() != 0 || length <= 0) {
                return "";
            }
            return new String(output, 0, length, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            return "";
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return "";
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static void sleep(long durationMillis) {
        try {
            Thread.sleep(durationMillis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
