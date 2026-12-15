package com.lantianya.aodcoverwallpaper.hook;

import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

final class MediaPlaybackTracker {

    private static final long TRANSITION_GRACE_MILLIS = 5000L;

    interface Listener {
        void onPlaybackChanged(boolean playing);
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<MediaController, MediaController.Callback> callbacks =
            new IdentityHashMap<>();
    private final Runnable finishTransition = this::finishTransition;

    private MediaSessionManager sessionManager;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsListener;
    private Listener listener;
    private List<MediaController> sessions = new ArrayList<>();
    private boolean playing;

    void start(Context context, Listener playbackListener) {
        if (sessionsListener != null || context == null) {
            return;
        }
        sessionManager = (MediaSessionManager) context.getSystemService(
                Context.MEDIA_SESSION_SERVICE);
        if (sessionManager == null) {
            return;
        }
        listener = playbackListener;
        sessionsListener = controllers -> {
            for (Map.Entry<MediaController, MediaController.Callback> entry
                    : callbacks.entrySet()) {
                entry.getKey().unregisterCallback(entry.getValue());
            }
            callbacks.clear();
            sessions = controllers == null
                    ? new ArrayList<>() : new ArrayList<>(controllers);
            for (MediaController controller : sessions) {
                MediaController.Callback callback = new MediaController.Callback() {
                    @Override
                    public void onPlaybackStateChanged(PlaybackState state) {
                        updatePlaybackState();
                    }

                    @Override
                    public void onSessionDestroyed() {
                        updatePlaybackState();
                    }
                };
                callbacks.put(controller, callback);
                controller.registerCallback(callback, mainHandler);
            }
            updatePlaybackState();
        };
        try {
            sessionManager.addOnActiveSessionsChangedListener(sessionsListener, null, mainHandler);
            sessionsListener.onActiveSessionsChanged(sessionManager.getActiveSessions(null));
        } catch (SecurityException exception) {
            sessionsListener = null;
        }
    }

    private void updatePlaybackState() {
        if (hasPlayingSession()) {
            mainHandler.removeCallbacks(finishTransition);
            playing = true;
            notifyListener(true);
            return;
        }
        if (playing) {
            mainHandler.removeCallbacks(finishTransition);
            mainHandler.postDelayed(finishTransition, TRANSITION_GRACE_MILLIS);
        }
    }

    private void finishTransition() {
        if (hasPlayingSession()) {
            return;
        }
        if (playing) {
            playing = false;
            notifyListener(false);
        }
    }

    private boolean hasPlayingSession() {
        for (MediaController controller : sessions) {
            PlaybackState state = controller.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                return true;
            }
        }
        return false;
    }

    private void notifyListener(boolean isPlaying) {
        Listener currentListener = listener;
        if (currentListener != null) {
            currentListener.onPlaybackChanged(isPlaying);
        }
    }
}
