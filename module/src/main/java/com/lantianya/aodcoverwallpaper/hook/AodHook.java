package com.lantianya.aodcoverwallpaper.hook;

import android.content.Context;
import android.database.ContentObserver;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;


import java.lang.reflect.Field;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.WeakHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import com.lantianya.aodcoverwallpaper.settings.ModuleSettings;

/**
 * 让「在外屏上显示壁纸」在任意「何时显示」模式下都能开启并生效。
 *
 * <p>目标：三星 One UI 的「息屏提醒」（com.samsung.android.app.aodservice）。
 *
 * <h3>为什么原版不行</h3>
 * <ol>
 *   <li><b>设置项被隐藏</b>：{@code aod.g7#H()} 用
 *       {@code ha6.R && SettingsHelper#l()} 决定可见性，而 {@code l()} 只读
 *       {@code aod_tap_to_show_mode}。</li>
 *   <li><b>外屏窗口缺少 FLAG_SHOW_WALLPAPER</b>：外屏 AOD 界面在
 *       {@code SubScreenPresentation}（title=SubScreenLockWindow，type=NOTIFICATION_SHADE）
 *       里，壁纸图层只有在窗口带该 flag 时才可见。
 *       而 {@code PluginAODImpl#applyAODFlags} 只在 AOD policy 认为
 *       「环境壁纸已启用」时加 flag，该标志又要求 WonderLand 壁纸；
 *       普通壁纸（LayeredWallpaperService）永远拿不到。</li>
 *   <li><b>AOD 遮罩涂黑</b>：{@code AlwaysOnDisplayEx} 会涂黑壁纸容器，
 *       外屏 {@code aod_front_scrim} 还会播放黑色渐变。</li>
 * </ol>
 *
 * <h3>hook 清单</h3>
 * <table>
 *   <tr><td>row_visible</td><td>Preference#D(boolean)</td><td>设置项可见</td></tr>
 *   <tr><td>decision</td><td>aod.yv7#invokeSuspend</td><td>外屏渲染决策</td></tr>
 *   <tr><td>cover_apply</td><td>aod.xv7#invokeSuspend</td><td>决策落到窗口</td></tr>
 *   <tr><td>policy_flag</td><td>PluginAODImpl#applyAODFlags</td><td>AOD policy 标志</td></tr>
 *   <tr><td>adaptive_window_flag</td><td>SubUiWindowController 的窗口字段与方法结构</td><td>适配不同混淆版本</td></tr>
 *   <tr><td>window_flag</td><td>ViewRootImpl#setView</td><td>补 FLAG_SHOW_WALLPAPER</td></tr>
 *   <tr><td>backdrop</td><td>View#setBackgroundColor</td><td>壁纸背景透明、前景遮罩限幅</td></tr>
 * </table>
 *
 * <p>所有改动都只在内存中进行：不写系统设置、不修改系统分区。
 * 全部 hook 以「外屏壁纸开关已打开」为前提，关掉即回到官方行为。
 */
public final class AodHook extends XposedModule {

    private static final String PKG_SYSTEMUI = "com.android.systemui";
    private static final String PKG_AOD = "com.samsung.android.app.aodservice";

    private static final String CLS_PREFERENCE = "androidx.preference.Preference";
    private static final String CLS_DECISION = "aod.yv7";
    private static final String CLS_COVER_APPLY = "aod.xv7";
    private static final String CLS_PLUGIN_AOD =
            "com.samsung.android.app.aodservice.plugin.PluginAODImpl";
    private static final String CLS_SUB_UI_WINDOW_CONTROLLER =
            "com.samsung.android.app.subui.ui.controller.SubUiWindowController";
    private static final String CLS_SUB_UI_WINDOW_UTIL =
            "com.samsung.android.app.subui.ui.util.SubUiWindowUtil";
    private static final String CLS_SUBROOM_STATE_LISTENER =
            "com.samsung.android.app.sublauncher.presentation.plugin.component.listener."
                    + "SubLauncherSubRoomStateListener";
    private static final String CLS_NOWBAR_CONTROLLER =
            "com.samsung.android.app.sublauncher.presentation.plugin.controller.nowbar."
                    + "SubLauncherNowBarController";
    private static final String CLS_SUBLAUNCHER_DEFAULT_PAGE_DECORATOR = "aod.mr7";
    private static final String CLS_VIEW_ROOT = "android.view.ViewRootImpl";
    private static final String CLS_NAV_BAR_CONTROLLER =
            "com.android.systemui.navigationbar.NavigationBarControllerImpl";

    private static final String SETTING_COVER_WALLPAPER = "aod_show_cover_screen_wallpaper";

    private static final int FLAG_SHOW_WALLPAPER = 0x100000;
    private static final int MAX_FRONT_SCRIM_ALPHA = 0x99;
    private static final String WAKE_LOCK_TAG = "SamThings";
    private static final String TITLE_LOCK_WINDOW = "SubScreenLockWindow";
    private static final String TAG_FRONT_SCRIM = "aod_front_scrim";

    private static final String[] COVER_WALLPAPER_KEYS = {
            "prefsShowCoverWallpaper",
            "prefsShowCoverWallpaperSummary",
            "prefsShowCoverWallpaperSummaryTopMargin"};

    private final AtomicBoolean pluginHooked = new AtomicBoolean(false);
    private final AtomicBoolean aodClassLoaderHooked = new AtomicBoolean(false);
    private final AtomicBoolean navigationBarHooked = new AtomicBoolean(false);
    private final AtomicBoolean ensuringCoverNavigationBar = new AtomicBoolean(false);
    private final AtomicBoolean displayListenerRegistered = new AtomicBoolean(false);
    private final AtomicBoolean mediaDisplayListenerRegistered = new AtomicBoolean(false);
    private final AtomicBoolean settingsObserverRegistered = new AtomicBoolean(false);
    private final CoverTouchController coverTouchController = new CoverTouchController();
    private final MediaPlaybackTracker mediaPlaybackTracker = new MediaPlaybackTracker();
    private final AtomicReference<Object> navigationBarController = new AtomicReference<>();
    private final AtomicReference<Object> subScreenManager = new AtomicReference<>();
    private final AtomicReference<Object> nowBarStateListener = new AtomicReference<>();
    private final AtomicReference<Object> nowBarController = new AtomicReference<>();
    private final Set<Class<?>> adaptiveDecisionHooks = Collections.newSetFromMap(
            Collections.synchronizedMap(new WeakHashMap<>()));
    private final Set<Class<?>> adaptiveWindowFlagHooks = Collections.newSetFromMap(
            Collections.synchronizedMap(new WeakHashMap<>()));
    private final WeakHashMap<View, ScrimState> scrimStates = new WeakHashMap<>();
    private final Set<Class<?>> coverHomeDecoratorHooks = Collections.newSetFromMap(
            Collections.synchronizedMap(new WeakHashMap<>()));
    private final WeakHashMap<ViewGroup, Integer> coverHomeVisibilities = new WeakHashMap<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile ModuleSettings.Options cachedSettings;
    private volatile long settingsReadAt;
    private volatile boolean screenOn = true;
    private volatile boolean mediaPlaybackActive;
    private volatile boolean musicWidgetRequestSent;
    private volatile boolean mediaRequestedDualState;

    private volatile Context appContext;
    private final Map<String, Runnable> alarmActions = new HashMap<>();
    private BroadcastReceiver alarmReceiver;
    private BroadcastReceiver screenOnReceiver;
    private int nextAlarmId;

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (!PKG_SYSTEMUI.equals(pkg) && !PKG_AOD.equals(pkg)) {
            return;
        }
        ClassLoader cl = param.getClassLoader();
        hookRowVisible(cl);
        hookDecision(cl);
        hookPolicyFlag(cl);
        hookWindowFlag(cl);
        hookBackdrop(cl);
        if (PKG_AOD.equals(pkg)) {
            hookCoverWindowPolicy(cl);
            hookAdaptiveSubUiWindowFlag(load(CLS_SUB_UI_WINDOW_CONTROLLER, cl));
            hookAodClassLoader(cl);
        }
        if (PKG_SYSTEMUI.equals(pkg)) {
            hookDualDisplayNavigationBar(cl);
            hookSubScreenManager(cl);
            registerMediaSessionListener(resolveContext());
            hookPluginLoader();
        }
    }

    private void hookSubScreenManager(ClassLoader cl) {
        Class<?> managerClass = load("com.android.systemui.subscreen.SubScreenManager", cl);
        if (managerClass == null) {
            return;
        }
        for (Constructor<?> constructor : managerClass.getDeclaredConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            if (parameters.length == 0 || !Context.class.isAssignableFrom(parameters[0])) {
                continue;
            }
            install(constructor, "systemui:cover-music-manager", chain -> {
                Object result = chain.proceed();
                Object manager = chain.getThisObject();
                subScreenManager.set(manager);
                registerMediaSessionListener((Context) readObjectField(manager, "mContext"));
                return result;
            });
        }
        for (Method method : managerClass.getDeclaredMethods()) {
            if (!"onPluginConnected".equals(method.getName())
                    || method.getParameterCount() != 2) {
                continue;
            }
            install(method, "systemui:cover-music-plugin", chain -> {
                Object result = chain.proceed();
                Object manager = chain.getThisObject();
                subScreenManager.set(manager);
                hookCoverDefaultPageWidgets(manager);
                registerMediaSessionListener((Context) readObjectField(manager, "mContext"));
                requestCoverMusicWidget();
                return result;
            });
        }
    }

    private void registerMediaSessionListener(Context context) {
        registerSettingsObserver(context);
        mediaPlaybackTracker.start(context, this::onMediaPlaybackChanged);
        registerMediaDisplayListener(context);
    }

    private void registerSettingsObserver(Context context) {
        if (context == null
                || !settingsObserverRegistered.compareAndSet(false, true)) {
            return;
        }
        try {
            context.getContentResolver().registerContentObserver(Uri.parse(ModuleSettings.URI),
                    true, new ContentObserver(mainHandler) {
                        @Override
                        public void onChange(boolean selfChange) {
                            cachedSettings = ModuleSettings.read(resolveContext());
                            settingsReadAt = android.os.SystemClock.elapsedRealtime();
                            syncCoverHomeWidgetVisibility();
                            syncCoverTouchState();
                            if (cachedSettings.showCoverMedia) {
                                if (mediaPlaybackActive) {
                                    requestCoverMusicWidget();
                                }
                            } else {
                                musicWidgetRequestSent = false;
                                setCoverMusicWidgetVisible(false);
                                releaseDualDisplayForMedia();
                            }
                        }
                    });
        } catch (Throwable ignored) {
            settingsObserverRegistered.set(false);
        }
    }

    private void registerMediaDisplayListener(Context context) {
        if (context == null
                || !mediaDisplayListenerRegistered.compareAndSet(false, true)) {
            return;
        }
        DisplayManager displayManager = (DisplayManager) context.getSystemService(
                Context.DISPLAY_SERVICE);
        if (displayManager == null) {
            mediaDisplayListenerRegistered.set(false);
            return;
        }
        displayManager.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {
                syncCoverHomeWidgetVisibility();
                syncCoverTouchState();
                requestCoverMusicWidget();
            }

            @Override
            public void onDisplayChanged(int displayId) {
                syncCoverHomeWidgetVisibility();
                syncCoverTouchState();
                requestCoverMusicWidget();
            }

            @Override
            public void onDisplayRemoved(int displayId) {
                musicWidgetRequestSent = false;
                syncCoverHomeWidgetVisibility();
                syncCoverTouchState();
            }
        }, mainHandler);
    }

    private void syncCoverTouchState() {
        boolean disableTouch = moduleSettings().coverTouchOff
                && isDualDisplayActive(subScreenManager.get());
        coverTouchController.setDisabled(disableTouch);
    }

    private void onMediaPlaybackChanged(boolean playing) {
        mediaPlaybackActive = playing;
        syncCoverHomeWidgetVisibility();
        if (!playing) {
            musicWidgetRequestSent = false;
            setCoverMusicWidgetVisible(false);
            releaseDualDisplayForMedia();
            return;
        }
        requestCoverMusicWidget();
    }

    private void requestCoverMusicWidget() {
        if (!mediaPlaybackActive || !moduleSettings().showCoverMedia) {
            return;
        }
        Object manager = subScreenManager.get();
        requestDualDisplayForMedia(manager);
        if (!isDualDisplayActive(manager)) {
            return;
        }
        syncCoverHomeWidgetVisibility();
        if (moduleSettings().coverTouchOff) {
            coverTouchController.setDisabled(true);
        }
        Object plugin = readObjectField(manager, "mSubScreenPlugin");
        if (plugin == null) {
            return;
        }
        Object listener = nowBarStateListener.get();
        if (listener == null) {
            return;
        }
        Object nowBarState = readObjectField(listener, "nowBarState");
        if (nowBarState == null) {
            return;
        }
        if (musicWidgetRequestSent) {
            setCoverMusicWidgetVisible(true);
            return;
        }
        setCoverMusicWidgetVisible(true);
        musicWidgetRequestSent = true;
    }

    private void setCoverMusicWidgetVisible(boolean visible) {
        Object listener = nowBarStateListener.get();
        Object nowBarState = readObjectField(listener, "nowBarState");
        if (nowBarState != null) {
            try {
                Method setNowBarVisible = nowBarState.getClass().getMethod(
                        "d", boolean.class);
                setNowBarVisible.invoke(nowBarState, visible);
            } catch (ReflectiveOperationException ignored) {
            }
        }
        Object controller = nowBarController.get();
        Object root = readObjectField(controller, "nowBarRootView");
        if (root instanceof View) {
            View view = (View) root;
            view.setAlpha(visible ? 1f : 0f);
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
            view.invalidate();
            view.requestLayout();
        }
    }

    private void requestDualDisplayForMedia(Object manager) {
        if (manager == null || mediaRequestedDualState || !moduleSettings().showCoverMedia) {
            return;
        }
        Object deviceState = readObjectField(manager, "mDeviceState");
        Object mainDisplayState = readObjectField(manager, "mMainDisplayState");
        if (!(deviceState instanceof Number) || !(mainDisplayState instanceof Number)
                || (((Number) deviceState).intValue() != 2
                && ((Number) deviceState).intValue() != 3)
                || ((Number) mainDisplayState).intValue() != 2) {
            return;
        }
        invokeDualStateRequest(manager, true);
    }

    private boolean shouldHideCoverHomeWidgets() {
        return mediaPlaybackActive && moduleSettings().showCoverMedia
                && isDualDisplayActive(subScreenManager.get());
    }

    private void syncCoverHomeWidgetVisibility() {
        boolean hideWidgets = shouldHideCoverHomeWidgets();
        List<ViewGroup> roots;
        synchronized (coverHomeVisibilities) {
            roots = new ArrayList<>(coverHomeVisibilities.keySet());
        }
        for (ViewGroup root : roots) {
            setCoverHomeWidgetsHidden(root, hideWidgets);
        }
    }

    private void setCoverHomeWidgetsHidden(ViewGroup root, boolean hidden) {
        synchronized (coverHomeVisibilities) {
            if (hidden) {
                if (!coverHomeVisibilities.containsKey(root)) {
                    coverHomeVisibilities.put(root, root.getVisibility());
                }
                root.setVisibility(View.GONE);
                return;
            }
            Integer originalVisibility = coverHomeVisibilities.remove(root);
            if (originalVisibility != null) {
                root.setVisibility(originalVisibility);
            }
        }
    }

    private void releaseDualDisplayForMedia() {
        if (!mediaRequestedDualState) {
            return;
        }
        Object manager = subScreenManager.get();
        if (manager != null) {
            if (moduleSettings().coverTouchOff) {
                coverTouchController.setDisabled(false);
            }
            invokeDualStateRequest(manager, false);
        }
        mediaRequestedDualState = false;
    }

    private void invokeDualStateRequest(Object manager, boolean enable) {
        try {
            Method request = manager.getClass().getMethod("requestDualState", boolean.class);
            request.invoke(manager, enable);
            mediaRequestedDualState = enable;
        } catch (ReflectiveOperationException ignored) {
        }
    }

    private void hookDualDisplayNavigationBar(ClassLoader cl) {
        if (!navigationBarHooked.compareAndSet(false, true)) {
            return;
        }
        Class<?> controllerClass = load(CLS_NAV_BAR_CONTROLLER, cl);
        if (controllerClass == null) {
            navigationBarHooked.set(false);
            return;
        }
        Field folded = field(controllerClass, "isLargeCoverFolded");
        if (folded == null || folded.getType() != boolean.class) {
            navigationBarHooked.set(false);
            return;
        }
        int installed = 0;
        for (Method candidate : controllerClass.getDeclaredMethods()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (!"createNavigationBar".equals(candidate.getName())
                    || parameters.length != 3 || parameters[0] != Display.class
                    || candidate.getReturnType() != void.class) {
                continue;
            }
            if (install(candidate, "systemui:dual-nav:" + candidate.getParameterCount(),
                    chain -> {
                        Object owner = chain.getThisObject();
                        if (navigationBarController.compareAndSet(null, owner)) {
                            Object controllerContext = readObjectField(owner, "mContext");
                            if (controllerContext instanceof Context) {
                                registerDualDisplayListener((Context) controllerContext);
                            }
                        }
                        Object value = chain.getArg(0);
                        boolean dualDisplay = value instanceof Display
                                && ((Display) value).getDisplayId() == 1
                                && isDualDisplayActive(owner);
                        if (!dualDisplay) {
                            return chain.proceed();
                        }
                        boolean original = folded.getBoolean(owner);
                        try {
                            folded.setBoolean(owner, true);
                            return chain.proceed();
                        } finally {
                            folded.setBoolean(owner, original);
                        }
                    })) {
                installed++;
            }
        }
        if (installed == 0) {
            navigationBarHooked.set(false);
        }
    }

    private boolean isDualDisplayActive(Object controller) {
        Object contextValue = readObjectField(controller, "mContext");
        Context context = contextValue instanceof Context
                ? (Context) contextValue : resolveContext();
        if (context == null) {
            return false;
        }
        DisplayManager displayManager = (DisplayManager) context.getSystemService(
                Context.DISPLAY_SERVICE);
        if (displayManager == null) {
            return false;
        }
        Display inner = displayManager.getDisplay(0);
        Display cover = displayManager.getDisplay(1);
        return inner != null && cover != null
                && inner.getState() == Display.STATE_ON
                && cover.getState() == Display.STATE_ON;
    }

    private void registerDualDisplayListener(Context context) {
        if (!displayListenerRegistered.compareAndSet(false, true)) {
            return;
        }
        if (context == null) {
            displayListenerRegistered.set(false);
            return;
        }
        DisplayManager displayManager = (DisplayManager) context.getSystemService(
                Context.DISPLAY_SERVICE);
        if (displayManager == null) {
            displayListenerRegistered.set(false);
            return;
        }
        displayManager.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {
                ensureDualNavigationBar();
            }

            @Override
            public void onDisplayChanged(int displayId) {
                ensureDualNavigationBar();
            }

            @Override
            public void onDisplayRemoved(int displayId) {
            }
        }, mainHandler);
    }

    private void ensureDualNavigationBar() {
        Object controller = navigationBarController.get();
        if (controller == null || !isDualDisplayActive(controller)
                || !ensuringCoverNavigationBar.compareAndSet(false, true)) {
            return;
        }
        try {
            Object displayManager = readObjectField(controller, "mDisplayManager");
            if (displayManager == null) {
                return;
            }
            Method getDisplay = displayManager.getClass().getMethod("getDisplay", int.class);
            Object display = getDisplay.invoke(displayManager, 1);
            if (!(display instanceof Display)) {
                return;
            }
            for (Method candidate : controller.getClass().getDeclaredMethods()) {
                Class<?>[] parameters = candidate.getParameterTypes();
                if ("createNavigationBar".equals(candidate.getName())
                        && parameters.length == 3 && parameters[0] == Display.class) {
                    candidate.setAccessible(true);
                    candidate.invoke(controller, display, null, null);
                    return;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            ensuringCoverNavigationBar.set(false);
        }
    }

    private static Object readObjectField(Object owner, String name) {
        if (owner == null) {
            return null;
        }
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field target = type.getDeclaredField(name);
                target.setAccessible(true);
                return target.get(owner);
            } catch (NoSuchFieldException ignored) {
                // Continue through the hierarchy.
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------- row_visible
    /** Preference#setVisible(boolean) 在本版本为 final 的 D(boolean)。 */
    private void hookRowVisible(ClassLoader cl) {
        Class<?> cls = load(CLS_PREFERENCE, cl);
        if (cls == null) {
            return;
        }
        for (Method m : cls.getDeclaredMethods()) {
            if (("D".equals(m.getName()) || "I".equals(m.getName())
                    || "setVisible".equals(m.getName()))
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == boolean.class
                    && m.getReturnType() == void.class) {
                install(m, "row:visible:" + m.getName(), chain -> {
                    if (Boolean.FALSE.equals(chain.getArg(0))
                            && isCoverWallpaperRow(chain.getThisObject())) {
                        return chain.proceed(new Object[]{Boolean.TRUE});
                    }
                    return chain.proceed();
                });
            }
        }
    }

    private static boolean isCoverWallpaperRow(Object pref) {
        Object key = readKey(pref);
        if (!(key instanceof String)) {
            return false;
        }
        for (String k : COVER_WALLPAPER_KEYS) {
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * "z" 声明在 Preference 基类，实际对象通常是 SwitchPreference /
     * PreferenceCategory 等子类，必须沿继承链向上查找。
     */
    private static Object readKey(Object pref) {
        if (pref == null) {
            return null;
        }
        for (Class<?> c = pref.getClass(); c != null && c != Object.class;
                c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getType() != String.class || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(pref);
                    for (String key : COVER_WALLPAPER_KEYS) {
                        if (key.equals(value)) {
                            return value;
                        }
                    }
                } catch (Throwable ignored) {
                    // Continue looking through fields and superclasses.
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- decision
    /** 强制外屏壁纸渲染决策为 true。 */
    private void hookDecision(ClassLoader cl) {
        Class<?> cls = load(CLS_DECISION, cl);
        if (cls == null) {
            return;
        }
        Method m = method(cls, "invokeSuspend", Object.class);
        if (m == null) {
            return;
        }
        install(m, "cover:decision", chain -> {
            Object r = chain.proceed();
            if (Boolean.FALSE.equals(r) && isCoverWallpaperEnabled()) {
                return Boolean.TRUE;
            }
            return r;
        });
    }

    // ------------------------------------------------------------ cover_apply
    /** aod.xv7 把决策落到窗口；在方法体执行前把决策字段 p 置 true。 */
    private void hookCoverApply(ClassLoader cl) {
        Class<?> cls = load(CLS_COVER_APPLY, cl);
        if (cls == null) {
            return;
        }
        final Field decision = field(cls, "p");
        final Field variant = field(cls, "o");
        Method m = method(cls, "invokeSuspend", Object.class);
        if (decision == null || variant == null || m == null
                || decision.getType() != boolean.class) {
            return;
        }
        install(m, "cover:apply", chain -> {
            Object self = chain.getThisObject();
            if (self != null && isCoverWallpaperEnabled()) {
                try {
                    // o==1 才是真正的渲染分支
                    if (variant.getInt(self) == 1 && !decision.getBoolean(self)) {
                        decision.setBoolean(self, true);
                    }
                } catch (Throwable ignored) {
                    // 继续原逻辑
                }
            }
            return chain.proceed();
        });
    }

    // ------------------------------------------------------------ policy_flag
    /** PluginAODImpl#applyAODFlags 只在 aod.z5#f 为 true 时补 FLAG_SHOW_WALLPAPER。 */
    private void hookPolicyFlag(ClassLoader cl) {
        Class<?> pluginCls = load(CLS_PLUGIN_AOD, cl);
        if (pluginCls == null) {
            return;
        }
        Method m = method(pluginCls, "applyAODFlags",
                WindowManager.LayoutParams.class, boolean.class, boolean.class);
        if (m == null) {
            return;
        }
        install(m, "aod:policy-flag", chain -> {
            if (chain.getArg(0) instanceof WindowManager.LayoutParams
                    && isCoverWallpaperEnabled()) {
                Field flag = findWallpaperPolicyFlag(chain.getThisObject());
                if (flag != null) {
                    try {
                        Object policy = findWallpaperPolicy(chain.getThisObject());
                        if (policy != null && !flag.getBoolean(policy)) {
                            flag.setBoolean(policy, true);
                        }
                    } catch (Throwable ignored) {
                        // Continue with Samsung's original policy.
                    }
                }
            }
            return chain.proceed();
        });
    }

    private static Field findWallpaperPolicyFlag(Object plugin) {
        Object policy = findWallpaperPolicy(plugin);
        return policy == null ? null : field(policy.getClass(), "f");
    }

    private static Object findWallpaperPolicy(Object plugin) {
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Object> pending = new ArrayList<>();
        pending.add(plugin);
        for (int index = 0; index < pending.size() && index < 256; index++) {
            Object current = pending.get(index);
            if (current == null || !visited.add(current)) {
                continue;
            }
            String className = current.getClass().getName();
            if (!className.startsWith("aod.")
                    && !className.startsWith("com.samsung.android.app.aodservice")) {
                continue;
            }
            try {
                if (current.toString().contains("mIsWonderLandAmbientWallpaperEnabled")) {
                    return current;
                }
            } catch (Throwable ignored) {
                // Skip objects whose string representation is not safe to evaluate.
            }
            for (Class<?> type = current.getClass(); type != null && type != Object.class;
                    type = type.getSuperclass()) {
                for (Field candidate : type.getDeclaredFields()) {
                    if (Modifier.isStatic(candidate.getModifiers())
                            || candidate.getType().isPrimitive()
                            || candidate.getType().isArray()) {
                        continue;
                    }
                    String fieldType = candidate.getType().getName();
                    if (!fieldType.startsWith("aod.")
                            && !fieldType.startsWith("com.samsung.android.app.aodservice")) {
                        continue;
                    }
                    try {
                        candidate.setAccessible(true);
                        Object value = candidate.get(current);
                        if (value != null && !visited.contains(value)) {
                            pending.add(value);
                        }
                    } catch (Throwable ignored) {
                        // Hidden fields may not be accessible on every release.
                    }
                }
            }
        }
        return null;
    }

    /**
     * 在 SubUI 窗口控制器更新策略后补回壁纸 flag。方法名由三星混淆，
     * 通过其 WindowUtil 字段和 boolean 参数方法结构定位，适配不同 AOD 版本。
     */
    private void hookAdaptiveSubUiWindowFlag(Class<?> candidate) {
        if (candidate == null) {
            return;
        }
        String className = candidate.getName();
        boolean subUiClass = className.startsWith("com.samsung.android.app.subui.");
        if (!subUiClass && !className.startsWith("aod.")) {
            return;
        }

        synchronized (adaptiveWindowFlagHooks) {
            if (adaptiveWindowFlagHooks.contains(candidate)) {
                return;
            }

            Field windowOwner = null;
            Field windowField = null;
            boolean hasNamedWindowUtil = false;
            for (Class<?> type = candidate; type != null && type != Object.class;
                    type = type.getSuperclass()) {
                for (Field owner : type.getDeclaredFields()) {
                    if (Modifier.isStatic(owner.getModifiers())
                            || owner.getType().isPrimitive() || owner.getType().isArray()) {
                        continue;
                    }
                    Field nestedWindow = findWindowField(owner.getType());
                    if (nestedWindow == null) {
                        continue;
                    }
                    if (windowField != null) {
                        return;
                    }
                    windowOwner = owner;
                    windowField = nestedWindow;
                    hasNamedWindowUtil |= "SubUiWindowUtil".equals(
                            owner.getType().getSimpleName());
                }
            }
            if (windowField == null
                    || (!subUiClass && !hasNamedWindowUtil)
                    || (!className.endsWith("WindowController") && !hasNamedWindowUtil)) {
                return;
            }

            final Field targetOwner = windowOwner;
            final Field targetWindow = windowField;
            try {
                if (targetOwner != null) {
                    targetOwner.setAccessible(true);
                }
                targetWindow.setAccessible(true);
            } catch (Throwable ignored) {
                return;
            }

            boolean installed = false;
            for (Method method : candidate.getDeclaredMethods()) {
                if (method.getReturnType() != void.class
                        || method.getParameterCount() != 1
                        || method.getParameterTypes()[0] != boolean.class) {
                    continue;
                }
                installed |= install(method, "aod:auto-subui-wallpaper-flag", chain -> {
                    Object result = chain.proceed();
                    if (isCoverWallpaperEnabled()) {
                        applyWallpaperFlag(chain.getThisObject(), targetOwner, targetWindow);
                    }
                    return result;
                });
            }
            if (installed) {
                adaptiveWindowFlagHooks.add(candidate);
            }
        }
    }

    /**
     * One UI 8.5 的 SubUI 使用独立的 sub_ui_show_wallpaper 状态。
     * AOD 设置页仍然写入 aod_show_cover_screen_wallpaper，两个状态在国行版本中
     * 不会同步，导致窗口在设置已开启时仍被判定为黑色壁纸。
     */
    private void hookCoverWindowPolicy(ClassLoader cl) {
        Class<?> utilClass = load(CLS_SUB_UI_WINDOW_UTIL, cl);
        if (utilClass != null) {
            for (Method method : utilClass.getDeclaredMethods()) {
                if (!"d".equals(method.getName())
                        || method.getParameterCount() != 1
                        || method.getParameterTypes()[0] != boolean.class
                        || method.getReturnType() != boolean.class) {
                    continue;
                }
                install(method, "aod:subui-show-wallpaper", chain -> {
                    Object result = chain.proceed();
                    return isCoverWallpaperEnabled() ? Boolean.TRUE : result;
                });
            }
        }
    }

    private static Field findWindowField(Class<?> ownerClass) {
        for (Class<?> type = ownerClass; type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())
                        && Window.class.isAssignableFrom(field.getType())) {
                    return field;
                }
            }
        }
        return null;
    }

    private static void applyWallpaperFlag(Object controller, Field windowOwner,
            Field windowField) {
        if (controller == null) {
            return;
        }
        try {
            Object owner = windowOwner == null ? controller : windowOwner.get(controller);
            if (owner == null) {
                return;
            }
            Object value = windowField.get(owner);
            if (!(value instanceof Window)) {
                return;
            }
            Window window = (Window) value;
            WindowManager.LayoutParams attributes = window.getAttributes();
            if ((attributes.flags & FLAG_SHOW_WALLPAPER) == 0) {
                attributes.flags |= FLAG_SHOW_WALLPAPER;
                window.setAttributes(attributes);
            }
        } catch (Throwable ignored) {
            // Keep Samsung's window update path intact if this release differs.
        }
    }

    private void hookAodClassLoader(ClassLoader cl) {
        if (!aodClassLoaderHooked.compareAndSet(false, true)) {
            return;
        }
        Class<?> loaderClass = load("dalvik.system.BaseDexClassLoader", cl);
        Method findClass = loaderClass == null ? null : method(loaderClass, "findClass",
                String.class);
        if (findClass == null) {
            aodClassLoaderHooked.set(false);
            return;
        }
        if (!install(findClass, "aod:auto-window-controller-discovery", chain -> {
            Object result = chain.proceed();
            if (result instanceof Class<?>) {
                hookAdaptiveSubUiWindowFlag((Class<?>) result);
            }
            return result;
        })) {
            aodClassLoaderHooked.set(false);
        }
    }

    private void hookAdaptiveSubLauncherDecision(Class<?> candidate) {
        if (candidate == null || !candidate.getName().startsWith("aod.")) {
            return;
        }
        synchronized (adaptiveDecisionHooks) {
            if (adaptiveDecisionHooks.contains(candidate)) {
                return;
            }
            Class<?> subLauncherWindow = load(
                    "com.samsung.android.app.sublauncher.presentation.inf.component.ISubLauncherWindow",
                    candidate.getClassLoader());
            if (subLauncherWindow == null) {
                return;
            }
            Field windowOwner = null;
            Field decision = null;
            for (Field field : candidate.getDeclaredFields()) {
                if (field.getType() == boolean.class) {
                    if (decision != null) {
                        return;
                    }
                    decision = field;
                } else if (subLauncherWindow.isAssignableFrom(field.getType())) {
                    if (windowOwner != null) {
                        return;
                    }
                    windowOwner = field;
                }
            }
            Method suspend = method(candidate, "invokeSuspend", Object.class);
            if (windowOwner == null || decision == null || suspend == null) {
                return;
            }
            final Field decisionField = decision;
            decisionField.setAccessible(true);
            if (install(suspend, "cover:adaptive-window-decision", chain -> {
                Object self = chain.getThisObject();
                if (self != null && isCoverWallpaperEnabled()) {
                    decisionField.setBoolean(self, true);
                }
                return chain.proceed();
            })) {
                adaptiveDecisionHooks.add(candidate);
            }
        }
    }

    // ------------------------------------------------------------ window_flag
    /** 外屏窗口首次提交属性时补 FLAG_SHOW_WALLPAPER，让壁纸图层可见。 */
    private void hookWindowFlag(ClassLoader cl) {
        Class<?> cls = load(CLS_VIEW_ROOT, cl);
        if (cls == null) {
            return;
        }
        for (Method cand : cls.getDeclaredMethods()) {
            if (!"setView".equals(cand.getName())) {
                continue;
            }
            final Method target = cand;
            install(target, "vri:setView" + cand.getParameterCount(), chain -> {
                ensureCoverNavigationBar(chain.getThisObject());
                for (int i = 0; i < target.getParameterCount(); i++) {
                    Object arg = chain.getArg(i);
                    if (arg instanceof WindowManager.LayoutParams
                            && isCoverWallpaperEnabled()) {
                        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                        CharSequence title = lp.getTitle();
                        if (isCoverWindowTitle(title)) {
                            lp.flags |= FLAG_SHOW_WALLPAPER;
                        }
                    }
                }
                return chain.proceed();
            });
        }
    }

    private void ensureCoverNavigationBar(Object viewRoot) {
        int rootDisplayId = getViewRootDisplayId(viewRoot);
        if (rootDisplayId != 1
                || !ensuringCoverNavigationBar.compareAndSet(false, true)) {
            return;
        }
        if (!isDualDisplayActive(navigationBarController.get())) {
            ensuringCoverNavigationBar.set(false);
            return;
        }
        Object controller = navigationBarController.get();
        if (controller == null) {
            ensuringCoverNavigationBar.set(false);
            return;
        }
        Object displayManager = readObjectField(controller, "mDisplayManager");
        if (displayManager == null) {
            ensuringCoverNavigationBar.set(false);
            return;
        }
        try {
            Method getDisplay = displayManager.getClass().getMethod("getDisplay", int.class);
            Object display = getDisplay.invoke(displayManager, 1);
            if (!(display instanceof Display)) {
                return;
            }
            Method create = null;
            for (Method candidate : controller.getClass().getDeclaredMethods()) {
                Class<?>[] parameters = candidate.getParameterTypes();
                if ("createNavigationBar".equals(candidate.getName())
                        && parameters.length == 3 && parameters[0] == Display.class) {
                    create = candidate;
                    break;
                }
            }
            if (create != null) {
                create.setAccessible(true);
                create.invoke(controller, display, null, null);
            }
        } catch (Throwable ignored) {
        } finally {
            ensuringCoverNavigationBar.set(false);
        }
    }

    private static int getViewRootDisplayId(Object viewRoot) {
        Object display = readObjectField(viewRoot, "mDisplay");
        if (!(display instanceof Display) && viewRoot != null) {
            try {
                Method getDisplay = viewRoot.getClass().getDeclaredMethod("getDisplay");
                getDisplay.setAccessible(true);
                display = getDisplay.invoke(viewRoot);
            } catch (Throwable ignored) {
                // Fall back to the cached display id.
            }
        }
        if (display instanceof Display) {
            return ((Display) display).getDisplayId();
        }
        Object displayId = readObjectField(viewRoot, "mDisplayId");
        return displayId instanceof Integer ? (Integer) displayId : -1;
    }

    private static boolean isCoverWindowTitle(CharSequence title) {
        if (title == null) {
            return false;
        }
        String value = title.toString();
        return TITLE_LOCK_WINDOW.contentEquals(value)
                || value.contains("SubLauncherWindow")
                || value.contains("SubScreenPresentation");
    }

    // --------------------------------------------------------------- backdrop
    /**
     * AOD 给外屏容器涂的黑底会盖住壁纸。
     *
     * <p>必须严格限定作用范围：只处理 AOD 覆盖容器
     * （tag = {@code aod_overlay_container}）、外屏前景遮罩及覆盖容器的子视图。
     * 早期版本在这里无条件拦截所有黑色背景，结果把 SystemUI 的启动遮罩、
     * 充电界面等无关视图也改成了透明，导致整个系统被冲淡成白色。
     */
    private void hookBackdrop(ClassLoader cl) {
        Method m = method(View.class, "setBackgroundColor", int.class);
        if (m == null) {
            return;
        }
        install(m, "aod:black-bg", chain -> {
            Object arg = chain.getArg(0);
            Object self = chain.getThisObject();
            if (arg instanceof Integer
                    && (((Integer) arg) & 0x00FFFFFF) == 0
                    && self instanceof View) {
                View v = (View) self;
                boolean match = isAodBackdrop(v);
                if (match && isCoverWallpaperEnabled()) {
                    if (isFrontScrim(v)) {
                        ScrimState state = scrimState(v);
                        state.lastColor = (Integer) arg;
                        ModuleSettings.Options options = moduleSettings();
                        updateDimCycle(v, state, options);

                        int color = scrimColor(state.lastColor, options);
                        return chain.proceed(new Object[]{Integer.valueOf(color)});
                    }
                    if (isClockItemBackdrop(v)) {
                        int color = (Integer) arg;
                        if (moduleSettings().keepWallpaperBright) {
                            return chain.proceed(new Object[]{Integer.valueOf(
                                    color & 0x00FFFFFF)});
                        }
                        int alpha = color >>> 24;
                        if (alpha > MAX_FRONT_SCRIM_ALPHA) {
                            int dimmed = (MAX_FRONT_SCRIM_ALPHA << 24)
                                    | (color & 0x00FFFFFF);
                            return chain.proceed(new Object[]{Integer.valueOf(dimmed)});
                        }
                    } else {
                        return chain.proceed(new Object[]{Integer.valueOf(0)});
                    }
                }
            }
            return chain.proceed();
        });
    }

    private ModuleSettings.Options moduleSettings() {
        long now = android.os.SystemClock.elapsedRealtime();
        ModuleSettings.Options options = cachedSettings;
        if (options == null || now - settingsReadAt >= 2000L) {
            synchronized (this) {
                if (cachedSettings == null || now - settingsReadAt >= 2000L) {
                    cachedSettings = ModuleSettings.read(resolveContext());
                    settingsReadAt = now;
                }
                options = cachedSettings;
            }
        }
        return options;
    }

    private static int scrimColor(int color, ModuleSettings.Options options) {
        if (options.keepWallpaperBright) {
            return color & 0x00FFFFFF;
        }
        int alpha = color >>> 24;
        return alpha > MAX_FRONT_SCRIM_ALPHA
                ? (MAX_FRONT_SCRIM_ALPHA << 24) | (color & 0x00FFFFFF) : color;
    }

    private ScrimState scrimState(View view) {
        synchronized (scrimStates) {
            ScrimState state = scrimStates.get(view);
            if (state == null) {
                state = new ScrimState();
                scrimStates.put(view, state);
            }
            return state;
        }
    }

    private void updateDimCycle(View view, ScrimState state,
            ModuleSettings.Options options) {
        boolean enabled = options.periodicDim && isCoverWallpaperEnabled();
        long intervalMillis = options.dimIntervalSeconds * 1000L;
        if (!enabled) {
            stopDimCycle(view, state);
            state.intervalMillis = 0;
            return;
        }
        ensureScreenOnReceiver();
        if (screenOn) {
            stopDimCycle(view, state);
            state.intervalMillis = 0;
            return;
        }
        if (state.intervalMillis == intervalMillis
                && (state.pending != null || state.alarmIntent != null)) {
            return;
        }
        cancelDimAlarm(view, state);
        if (state.pending != null) view.removeCallbacks(state.pending);
        state.pending = null;
        state.intervalMillis = intervalMillis;
        scheduleDimCycle(view, state, intervalMillis);
    }

    private void scheduleDimCycle(View view, ScrimState state, long intervalMillis) {
        WeakReference<View> viewReference = new WeakReference<>(view);
        Runnable startDim = () -> {
            state.pending = null;
            View target = viewReference.get();
            if (target == null || !target.isAttachedToWindow()) {
                return;
            }
            ModuleSettings.Options options = moduleSettings();
            if (!options.periodicDim || !isCoverWallpaperEnabled()) {
                updateDimCycle(target, state, options);
                return;
            }
            long currentInterval = options.dimIntervalSeconds * 1000L;
            if (currentInterval != state.intervalMillis) {
                updateDimCycle(target, state, options);
                return;
            }
            if (screenOn) {
                updateDimCycle(target, state, options);
                return;
            }

            state.blackout = true;
            applyWallpaperDim(target, state);
            scheduleRestore(target, state, () -> {
                state.pending = null;
                View currentView = viewReference.get();
                if (currentView == null || !currentView.isAttachedToWindow()) {
                    state.blackout = false;
                    restoreWallpaperDim(state);
                    return;
                }
                state.blackout = false;
                restoreWallpaperDim(state);
                scheduleDimCycle(currentView, state, state.intervalMillis);
            });
        };
        scheduleAlarm(view, state, intervalMillis, startDim);
    }

    private void scheduleAlarm(View view, ScrimState state, long delayMillis, Runnable action) {
        Context context = resolveContext();
        Object service = context == null ? null : context.getSystemService(Context.ALARM_SERVICE);
        if (service instanceof AlarmManager) {
            try {
                ensureAlarmReceiver(context);
                int alarmId = nextAlarmId++;
                String key = Integer.toString(alarmId);
                Intent intent = new Intent(context.getPackageName() + ".AOD_DIM")
                        .setPackage(context.getPackageName())
                        .putExtra("alarm_id", alarmId);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
                PendingIntent alarmIntent = PendingIntent.getBroadcast(context,
                        alarmId, intent, flags);
                Runnable dispatch = () -> {
                    state.alarmIntent = null;
                    state.alarmKey = null;
                    action.run();
                };
                synchronized (alarmActions) {
                    alarmActions.put(key, dispatch);
                }
                state.alarmIntent = alarmIntent;
                state.alarmKey = key;
                ((AlarmManager) service).setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        android.os.SystemClock.elapsedRealtime() + delayMillis,
                        alarmIntent);
                return;
            } catch (Throwable ignored) {
                cancelDimAlarm(view, state);
            }
        }
        state.pending = action;
        view.postDelayed(action, delayMillis);
    }

    private void ensureAlarmReceiver(Context context) {
        if (alarmReceiver != null) return;
        alarmReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent intent) {
                String key = Integer.toString(intent.getIntExtra("alarm_id", -1));
                Runnable action;
                synchronized (alarmActions) {
                    action = alarmActions.remove(key);
                }
                if (action != null) action.run();
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(context.getPackageName() + ".AOD_DIM");
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(alarmReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(alarmReceiver, filter);
        }
    }

    private void ensureScreenOnReceiver() {
        if (screenOnReceiver != null) return;
        Context context = resolveContext();
        if (context == null) return;
        Object service = context.getSystemService(Context.POWER_SERVICE);
        if (service instanceof PowerManager) {
            screenOn = ((PowerManager) service).isInteractive();
        }
        screenOnReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent intent) {
                handleScreenState(Intent.ACTION_SCREEN_ON.equals(intent.getAction()));
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(screenOnReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(screenOnReceiver, filter);
            }
        } catch (Throwable ignored) {
            screenOnReceiver = null;
        }
    }

    private void handleScreenState(boolean isScreenOn) {
        screenOn = isScreenOn;
        synchronized (scrimStates) {
            for (Map.Entry<View, ScrimState> entry : scrimStates.entrySet()) {
                View view = entry.getKey();
                ScrimState state = entry.getValue();
                if (isScreenOn) {
                    stopDimCycle(view, state);
                    state.intervalMillis = 0;
                } else if (view != null) {
                    updateDimCycle(view, state, moduleSettings());
                }
            }
        }
    }

    private void stopDimCycle(View view, ScrimState state) {
        cancelDimAlarm(view, state);
        if (state.pending != null) {
            mainHandler.removeCallbacks(state.pending);
            view.removeCallbacks(state.pending);
            state.pending = null;
        }
        if (state.wakeLock != null) {
            if (state.wakeLock.isHeld()) state.wakeLock.release();
            state.wakeLock = null;
        }
        if (state.blackout || state.wallpaperDimView != null) {
            state.blackout = false;
            restoreWallpaperDim(state);
        }
    }

    private void scheduleRestore(View view, ScrimState state, Runnable action) {
        Context context = resolveContext();
        Object service = context == null ? null : context.getSystemService(Context.POWER_SERVICE);
        if (service instanceof PowerManager) {
            try {
                PowerManager.WakeLock wakeLock = ((PowerManager) service).newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG + ":periodic-dim");
                wakeLock.acquire(ModuleSettings.DIM_DURATION_MILLIS + 3000L);
                state.wakeLock = wakeLock;
                Runnable restore = () -> {
                    state.pending = null;
                    try {
                        action.run();
                    } finally {
                        if (wakeLock.isHeld()) wakeLock.release();
                        state.wakeLock = null;
                    }
                };
                state.pending = restore;
                mainHandler.postDelayed(restore, ModuleSettings.DIM_DURATION_MILLIS);
                return;
            } catch (Throwable ignored) {
            }
        }
        state.pending = action;
        view.postDelayed(action, ModuleSettings.DIM_DURATION_MILLIS);
    }

    private void applyWallpaperDim(View scrim, ScrimState state) {
        ViewParent parent = scrim.getParent();
        if (!(parent instanceof ViewGroup)) return;
        ViewGroup host = (ViewGroup) parent;
        if (host.getChildCount() == 0) return;
        View wallpaperDimView = host.getChildAt(0);
        if (wallpaperDimView == scrim) return;
        if (state.wallpaperDimView != null) restoreWallpaperDim(state);
        state.wallpaperDimView = wallpaperDimView;
        ColorDrawable blackoutOverlay = new ColorDrawable(Color.BLACK);
        blackoutOverlay.setBounds(0, 0, wallpaperDimView.getWidth(),
                wallpaperDimView.getHeight());
        state.wallpaperDimOverlay = blackoutOverlay;
        wallpaperDimView.getOverlay().add(blackoutOverlay);
        wallpaperDimView.invalidate();
        host.invalidate();
    }

    private void restoreWallpaperDim(ScrimState state) {
        View wallpaperDimView = state.wallpaperDimView;
        if (wallpaperDimView == null) return;
        Drawable blackoutOverlay = state.wallpaperDimOverlay;
        if (blackoutOverlay != null) {
            wallpaperDimView.getOverlay().remove(blackoutOverlay);
        }
        wallpaperDimView.invalidate();
        ViewParent parent = wallpaperDimView.getParent();
        if (parent instanceof View) ((View) parent).invalidate();
        state.wallpaperDimView = null;
        state.wallpaperDimOverlay = null;
    }

    private void cancelDimAlarm(View view, ScrimState state) {
        if (state.alarmIntent != null) {
            Context context = resolveContext();
            Object service = context == null ? null : context.getSystemService(Context.ALARM_SERVICE);
            if (service instanceof AlarmManager) {
                ((AlarmManager) service).cancel(state.alarmIntent);
            }
            state.alarmIntent.cancel();
            state.alarmIntent = null;
            if (state.alarmKey != null) {
                synchronized (alarmActions) {
                    alarmActions.remove(state.alarmKey);
                }
                state.alarmKey = null;
            }
        }
    }

    private static final class ScrimState {
        private int lastColor = Color.BLACK;
        private long intervalMillis;
        private boolean blackout;
        private Runnable pending;
        private PendingIntent alarmIntent;
        private String alarmKey;
        private PowerManager.WakeLock wakeLock;
        private View wallpaperDimView;
        private Drawable wallpaperDimOverlay;
    }

    private static final String TAG_OVERLAY_CONTAINER = "aod_overlay_container";
    private static final String CLS_CLOCK_ITEM_CONTAINER = "SubLauncherClockItemView";

    /**
     * 判断某个 View 是否属于「外屏 AOD 的背景层」。
     *
     * <p>只修改 AOD 覆盖容器和外屏前景遮罩：
     * <ol>
     *   <li>{@code AODOverlayContainer}（tag = aod_overlay_container）—— AOD 覆盖容器；</li>
     *   <li>{@code aod_front_scrim} —— 外屏前景遮罩。</li>
     * </ol>
     * 时钟项中的匿名视图是三星原生壁纸压暗层，只限制其黑色遮罩不全黑。
     * 这样也避免误伤 SystemUI 的其它黑色背景（启动遮罩、充电界面等）。
     */
    private static boolean isAodBackdrop(View v) {
        Object tag = v.getTag();
        if ((tag instanceof String && (TAG_OVERLAY_CONTAINER.equals(tag)
                || TAG_FRONT_SCRIM.equals(tag))) || hasResourceName(v, TAG_FRONT_SCRIM)) {
            return true;
        }
        android.view.ViewParent parent = v.getParent();
        if (parent instanceof View) {
            View p = (View) parent;
            Object parentTag = p.getTag();
            if ((parentTag instanceof String && (TAG_OVERLAY_CONTAINER.equals(parentTag)
                    || TAG_FRONT_SCRIM.equals(parentTag)))
                    || hasResourceName(p, TAG_FRONT_SCRIM)) {
                return true;
            }
        }
        return isClockItemBackdrop(v);
    }

    private static boolean isClockItemBackdrop(View view) {
        android.view.ViewParent parent = view.getParent();
        if (!(parent instanceof View)) {
            return false;
        }
        for (Class<?> type = parent.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            if (CLS_CLOCK_ITEM_CONTAINER.equals(type.getSimpleName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFrontScrim(View view) {
        if (TAG_FRONT_SCRIM.equals(view.getTag()) || hasResourceName(view, TAG_FRONT_SCRIM)) {
            return true;
        }
        android.view.ViewParent parent = view.getParent();
        if (parent instanceof View) {
            View parentView = (View) parent;
            return TAG_FRONT_SCRIM.equals(parentView.getTag())
                    || hasResourceName(parentView, TAG_FRONT_SCRIM);
        }
        return false;
    }

    private static boolean hasResourceName(View view, String name) {
        if (view.getId() == View.NO_ID) {
            return false;
        }
        try {
            return name.equals(view.getResources().getResourceEntryName(view.getId()));
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ----------------------------------------------------------- plugin loader
    /**
     * aod.* 是插件类，由 SystemUI 用独立 classloader 加载，
     * 所以 decision / cover_apply / policy_flag 需要在插件出现后补挂。
     */
    private void hookPluginLoader() {
        try {
            Method m = Class.forName("dalvik.system.BaseDexClassLoader")
                    .getDeclaredMethod("findClass", String.class);
            install(m, "plugin:loader", chain -> {
                Object r = chain.proceed();
                if (r instanceof Class) {
                    String name = ((Class<?>) r).getName();
                    Class<?> loadedClass = (Class<?>) r;
                    if (CLS_SUBROOM_STATE_LISTENER.equals(name)) {
                        hookNowBarStateListener(loadedClass);
                    }
                    if (CLS_NOWBAR_CONTROLLER.equals(name)) {
                        hookNowBarController(loadedClass);
                    }
                    if (CLS_SUBLAUNCHER_DEFAULT_PAGE_DECORATOR.equals(name)) {
                        hookCoverDefaultPageWidgets(loadedClass);
                    }
                    if (name.startsWith("com.samsung.android.app.subui.")
                            || name.startsWith("aod.")) {
                        hookAdaptiveSubUiWindowFlag(loadedClass);
                    }
                    if (name != null && name.startsWith("aod.")) {
                        ClassLoader loader = loadedClass.getClassLoader();
                        if (loader != null && loader != ClassLoader.getSystemClassLoader()) {
                            hookAdaptiveSubLauncherDecision(loadedClass);
                            if (pluginHooked.compareAndSet(false, true)) {
                                hookDecision(loader);
                                hookCoverApply(loader);
                                hookPolicyFlag(loader);
                            }
                        }
                    }
                }
                return r;
            });
        } catch (Throwable ignored) {
        }
    }

    private void hookCoverDefaultPageWidgets(Object manager) {
        Object plugin = readObjectField(manager, "mSubScreenPlugin");
        if (plugin == null) {
            return;
        }
        ClassLoader loader = plugin.getClass().getClassLoader();
        if (loader != null) {
            hookCoverDefaultPageWidgets(load(CLS_SUBLAUNCHER_DEFAULT_PAGE_DECORATOR, loader));
        }
    }

    private void hookCoverDefaultPageWidgets(Class<?> decoratorClass) {
        if (decoratorClass == null) {
            return;
        }
        synchronized (coverHomeDecoratorHooks) {
            if (coverHomeDecoratorHooks.contains(decoratorClass)) {
                return;
            }
        }
        for (Method method : decoratorClass.getDeclaredMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (!"a".equals(method.getName()) || parameters.length != 1
                    || !ViewGroup.class.isAssignableFrom(parameters[0])
                    || method.getReturnType() != void.class) {
                continue;
            }
            if (install(method, "plugin:media-cover-home-widgets", chain -> {
                Object result = chain.proceed();
                Object root = chain.getArg(0);
                if (root instanceof ViewGroup) {
                    ViewGroup rootView = (ViewGroup) root;
                    setCoverHomeWidgetsHidden(rootView, shouldHideCoverHomeWidgets());
                }
                return result;
            })) {
                coverHomeDecoratorHooks.add(decoratorClass);
                return;
            }
        }
    }

    private void hookNowBarStateListener(Class<?> listenerClass) {
        for (Constructor<?> constructor : listenerClass.getDeclaredConstructors()) {
            install(constructor, "plugin:nowbar-state-listener", chain -> {
                Object result = chain.proceed();
                nowBarStateListener.set(chain.getThisObject());
                if (mediaPlaybackActive) {
                    requestCoverMusicWidget();
                }
                return result;
            });
        }
    }

    private void hookNowBarController(Class<?> controllerClass) {
        for (Constructor<?> constructor : controllerClass.getDeclaredConstructors()) {
            install(constructor, "plugin:nowbar-controller-instance", chain -> {
                Object result = chain.proceed();
                nowBarController.set(chain.getThisObject());
                if (mediaPlaybackActive) {
                    requestCoverMusicWidget();
                }
                return result;
            });
        }
        for (Method method : controllerClass.getDeclaredMethods()) {
            if (!"resolveNowBarVisibilityMode".equals(method.getName())
                    || method.getParameterCount() != 2) {
                continue;
            }
            install(method, "plugin:nowbar-visible-while-dual", chain -> {
                nowBarController.set(chain.getThisObject());
                if (mediaPlaybackActive && moduleSettings().showCoverMedia
                        && isDualDisplayActive(subScreenManager.get())) {
                    Object snapshot = chain.getArg(1);
                    if (snapshot != null) {
                        Field folderClosed = field(snapshot.getClass(), "a");
                        Field mediaExpandedOnHome = field(snapshot.getClass(), "n");
                        if (folderClosed != null && folderClosed.getType() == boolean.class) {
                            folderClosed.setBoolean(snapshot, true);
                        }
                        if (mediaExpandedOnHome != null
                                && mediaExpandedOnHome.getType() == boolean.class) {
                            mediaExpandedOnHome.setBoolean(snapshot, true);
                        }
                    }
                }
                return chain.proceed();
            });
        }
    }


    // ------------------------------------------------------------------ utils

    /** 外屏壁纸开关，默认 1，与官方 SettingsHelper#i() 一致。 */
    private boolean isCoverWallpaperEnabled() {
        Context ctx = resolveContext();
        if (ctx == null) {
            return true;
        }
        try {
            return Settings.System.getInt(ctx.getContentResolver(),
                    SETTING_COVER_WALLPAPER, 1) != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    private Context resolveContext() {
        Context ctx = appContext;
        if (ctx != null) {
            return ctx;
        }
        try {
            Method m = Class.forName("android.app.ActivityThread")
                    .getDeclaredMethod("currentApplication");
            m.setAccessible(true);
            Object app = m.invoke(null);
            if (app instanceof Context) {
                appContext = (Context) app;
                return appContext;
            }
        } catch (Throwable ignored) {
            // 稍后重试
        }
        return null;
    }

    private static Class<?> load(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method method(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getDeclaredMethod(name, params);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field field(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    private interface Interceptor {
        Object intercept(XposedInterface.Chain chain) throws Throwable;
    }

    private boolean install(Executable executable, String id, Interceptor interceptor) {
        try {
            hook(executable).setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(interceptor::intercept);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
