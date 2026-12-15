package com.lantianya.aodcoverwallpaper.ui;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

import java.io.IOException;

public final class CoverReturnActivity extends Activity {

    private static final String EXTRA_TARGET_COMPONENT = "target_component";
    private static final String EXTRA_RESTORE_COVER_TOUCH = "restore_cover_touch";

    private ComponentName targetComponent;
    private boolean restoreCoverTouch;
    private boolean targetLaunched;
    private boolean restoringDeviceState;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        targetComponent = ComponentName.unflattenFromString(
                getIntent().getStringExtra(EXTRA_TARGET_COMPONENT));
        restoreCoverTouch = getIntent().getBooleanExtra(EXTRA_RESTORE_COVER_TOUCH, false);
        if (targetComponent == null) {
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (targetComponent == null || restoringDeviceState) {
            return;
        }
        if (!targetLaunched) {
            launchTarget();
            return;
        }
        restoreDeviceState();
    }

    private void launchTarget() {
        targetLaunched = true;
        Intent intent = new Intent().setComponent(targetComponent);
        try {
            ActivityOptions options = ActivityOptions.makeBasic();
            options.setLaunchDisplayId(getDisplay().getDisplayId());
            startActivity(intent, options.toBundle());
        } catch (RuntimeException exception) {
            restoreDeviceState();
        }
    }

    private void restoreDeviceState() {
        if (restoringDeviceState) {
            return;
        }
        restoringDeviceState = true;
        Thread restoreThread = new Thread(() -> {
            String command = restoreCoverTouch
                    ? "service call SemInputDeviceManagerService 15 i32 2 i32 22 i32 1"
                            + " >/dev/null 2>&1 && "
                    : "";
            command += "cmd device_state state reset";
            try {
                Process process = new ProcessBuilder("su", "-c", command)
                        .redirectErrorStream(true).start();
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (IOException exception) {
                // The activity still finishes so the system can return to its home task.
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            runOnUiThread(this::finish);
        }, "SamThings-cover-return");
        restoreThread.start();
    }
}
