package com.lantianya.aodcoverwallpaper.ui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.LocaleManager;
import android.content.Intent;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.text.TextUtils;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.BaseAdapter;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.lantianya.samthings.R;
import com.lantianya.aodcoverwallpaper.compat.Compat;
import com.lantianya.aodcoverwallpaper.settings.CoverRotation;
import com.lantianya.aodcoverwallpaper.settings.ModuleSettings;

import java.io.IOException;
import java.io.File;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import android.text.Editable;
import android.text.TextWatcher;

/**
 * One UI 风格设置界面，使用原生 View，不依赖额外 UI 库。
 */
public final class SettingsActivity extends Activity {

    private static final String COVER_RETURN_ACTIVITY =
            "com.lantianya.samthings/"
                    + "com.lantianya.aodcoverwallpaper.ui.CoverReturnActivity";
    private static final String STATE_SCROLL_Y = "scroll_y";

    private Compat.Report report;
    private ScrollView pageScroll;
    private FrameLayout titleSlot;
    private TextView pageTitle;
    private boolean hasResumedOnce;
    private SharedPreferences modulePreferences;
    private boolean coverRotationUpdating;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (resetPerAppLocale()) {
            return;
        }
        report = Compat.read(this);
        modulePreferences = getSharedPreferences(ModuleSettings.PREFERENCES, MODE_PRIVATE);
        int scrollY = savedInstanceState == null ? dp(180)
                : savedInstanceState.getInt(STATE_SCROLL_Y, dp(180));
        setContentView(build(scrollY));
        // 必须在 setContentView 之后调用：DecorView 那时才存在，
        // 否则 Window#getInsetsController() 会抛 NullPointerException。
        applySystemBars();
    }

    private boolean resetPerAppLocale() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        LocaleManager localeManager = getSystemService(LocaleManager.class);
        if (localeManager == null || localeManager.getApplicationLocales().isEmpty()) {
            return false;
        }
        localeManager.setApplicationLocales(LocaleList.getEmptyLocaleList());
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pageScroll == null) {
            return;
        }
        if (!hasResumedOnce) {
            hasResumedOnce = true;
            return;
        }
        int scrollY = pageScroll.getScrollY();
        report = Compat.read(this);
        setContentView(build(scrollY));
        applySystemBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pageScroll != null) {
            outState.putInt(STATE_SCROLL_Y, pageScroll.getScrollY());
        }
    }

    /**
     * 状态栏/导航栏跟随页面底色，图标明暗按<b>实际底色</b>决定。
     *
     * <p>不能只看 uiMode：三星的 DayNight 主题在深色模式下仍可能解析出浅色资源，
     * 直接按主题实际背景色判断，避免背景和系统栏图标明暗不匹配。
     */
    private void applySystemBars() {
        Window w = getWindow();
        if (w == null) {
            return;
        }
        int surface = themeColor(android.R.attr.colorBackground);
        w.setStatusBarColor(surface);
        w.setNavigationBarColor(surface);

        View decor = w.getDecorView();
        if (decor == null) {
            return;
        }
        boolean lightBackground = isColorLight(surface);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = w.getInsetsController();
            if (c == null) {
                return;
            }
            // 浅色背景 -> 需要深色图标（LIGHT_* 标志置位）
            c.setSystemBarsAppearance(
                    lightBackground ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            c.setSystemBarsAppearance(
                    lightBackground ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            int flags = decor.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            if (lightBackground) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    /** 颜色是否偏亮（决定系统栏图标该用深色还是浅色）。 */
    private static boolean isColorLight(int color) {
        double luminance = 0.299 * ((color >> 16) & 0xFF)
                + 0.587 * ((color >> 8) & 0xFF)
                + 0.114 * (color & 0xFF);
        return luminance > 160;
    }

    private int themeColor(int attribute) {
        android.util.TypedValue value = new android.util.TypedValue();
        if (!getTheme().resolveAttribute(attribute, value, true)) {
            return 0xFF000000;
        }
        if (value.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return getColor(value.resourceId);
    }

    // ---------------------------------------------------------------- 布局

    private View build(int scrollY) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(8), 0, dp(32));

        int headerTravel = dp(180);
        root.addView(buildHeader(headerTravel));
        root.addView(buildQuickToolsCard());
        root.addView(buildWallpaperSettingsCard());
        root.addView(buildStatusCard());
        root.addView(buildDeviceCard());
        root.addView(buildAboutCard());

        pageScroll = new HeaderScrollView(root, headerTravel, scrollY);
        return pageScroll;
    }

    private View buildHeader(int headerTravel) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(28), dp(24), dp(16));

        titleSlot = new FrameLayout(this);
        titleSlot.setPadding(0, headerTravel, 0, 0);
        titleSlot.setMinimumHeight(dp(56) + headerTravel);
        titleSlot.setClipToPadding(false);
        box.addView(titleSlot, matchWrap());

        pageTitle = new TextView(this);
        pageTitle.setText(R.string.app_name);
        pageTitle.setTextAppearance(this, R.style.TextAppearance_M3_Headline);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL);
        titleSlot.addView(pageTitle, titleParams);

        TextView sub = new TextView(this);
        sub.setText(R.string.app_subtitle);
        sub.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        box.addView(sub, matchWrap());

        return box;
    }

    private View buildQuickToolsCard() {
        LinearLayout card = card();
        card.addView(sectionTitle(R.string.title_quick_tools));
        card.addView(actionRow(R.string.servicemode_title, R.string.servicemode_desc,
                view -> openServiceMode()));
        card.addView(actionRow(R.string.health_monitor_title, R.string.health_monitor_desc,
                view -> openHealthMonitor()));
        card.addView(actionRow(R.string.cover_app_title, R.string.cover_app_desc,
                view -> showCoverAppPicker()));
        card.addView(actionRow(R.string.cover_rotation_title, coverRotationSummary(),
                view -> showCoverRotationPicker()));
        addSettingsSwitch(card, R.string.cover_touch_off_title,
                R.string.cover_touch_off_desc,
                modulePreferences.getBoolean(ModuleSettings.KEY_COVER_TOUCH_OFF, false),
                ModuleSettings.KEY_COVER_TOUCH_OFF, null, null, this::setCoverTouchOff);
        addSettingsSwitch(card, R.string.show_cover_media_title,
                R.string.show_cover_media_desc,
                modulePreferences.getBoolean(ModuleSettings.KEY_SHOW_COVER_MEDIA, true),
                ModuleSettings.KEY_SHOW_COVER_MEDIA);
        card.addView(actionRow(R.string.cover_app_exit_title, R.string.cover_app_exit_desc,
                view -> confirmExitDualMode()));
        card.addView(actionRow(R.string.restart_button, R.string.restart_message,
                view -> confirmRestart()));
        return card;
    }

    private int coverRotationSummary() {
        int rotation = CoverRotation.normalize(modulePreferences.getInt(
                ModuleSettings.KEY_COVER_ROTATION, CoverRotation.AUTO));
        return coverRotationLabels()[rotation - CoverRotation.AUTO];
    }

    private int[] coverRotationLabels() {
        return new int[] {
                R.string.cover_rotation_auto,
                R.string.cover_rotation_0,
                R.string.cover_rotation_90,
                R.string.cover_rotation_180,
                R.string.cover_rotation_270
        };
    }

    private void showCoverRotationPicker() {
        if (coverRotationUpdating) {
            return;
        }
        int[] labels = coverRotationLabels();
        String[] options = new String[labels.length];
        for (int index = 0; index < labels.length; index++) {
            options[index] = getString(labels[index]);
        }
        int storedRotation = CoverRotation.normalize(modulePreferences.getInt(
                ModuleSettings.KEY_COVER_ROTATION, CoverRotation.AUTO));
        new AlertDialog.Builder(this)
                .setTitle(R.string.cover_rotation_title)
                .setSingleChoiceItems(options, storedRotation - CoverRotation.AUTO,
                        (dialog, which) -> {
                            dialog.dismiss();
                            applyCoverRotation(which + CoverRotation.AUTO);
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void applyCoverRotation(int mode) {
        coverRotationUpdating = true;
        runRootCommand(CoverRotation.command(mode),
                R.string.cover_rotation_waiting, R.string.cover_rotation_applied,
                R.string.cover_rotation_failed, success -> {
                    coverRotationUpdating = false;
                    if (success) {
                        modulePreferences.edit().putInt(
                                ModuleSettings.KEY_COVER_ROTATION, mode).apply();
                        refreshSettingsPage();
                    }
                });
    }

    private void showCoverAppPicker() {
        PackageManager packageManager = getPackageManager();
        ExecutorService executor = Executors.newFixedThreadPool(3);
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint(R.string.cover_app_search_hint);
        search.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        TextView emptyMessage = new TextView(this);
        emptyMessage.setText(R.string.cover_app_loading);
        emptyMessage.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        emptyMessage.setGravity(Gravity.CENTER);

        ProgressBar loading = new ProgressBar(this);
        loading.setIndeterminate(true);

        CoverAppAdapter adapter = new CoverAppAdapter(packageManager, executor);
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setVisibility(View.GONE);
        FrameLayout results = new FrameLayout(this);
        results.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        results.addView(emptyMessage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);
        content.addView(search, matchWrap());
        FrameLayout.LayoutParams loadingParams = new FrameLayout.LayoutParams(
                dp(36), dp(36), Gravity.CENTER);
        results.addView(loading, loadingParams);
        content.addView(results, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(420)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.cover_app_picker_title)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        Window dialogWindow = dialog.getWindow();
        dialogWindow.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels
                - dp(32), dp(560)), ViewGroup.LayoutParams.WRAP_CONTENT);
        list.setOnItemClickListener((parent, view, position, id) -> {
            ResolveInfo selected = adapter.getItem(position).resolveInfo;
            dialog.dismiss();
            launchOnCover(selected);
        });
        dialog.setOnDismissListener(ignored -> executor.shutdownNow());
        dialog.setOnShowListener(ignored -> {
            executor.execute(() -> {
                Intent launcherIntent = new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> launchActivities = packageManager.queryIntentActivities(
                        launcherIntent, PackageManager.MATCH_ALL);
                List<CoverAppEntry> entries = new ArrayList<>();
                for (ResolveInfo info : launchActivities) {
                    if (info.activityInfo == null
                            || getPackageName().equals(info.activityInfo.packageName)) {
                        continue;
                    }
                    CharSequence label = info.loadLabel(packageManager);
                    entries.add(new CoverAppEntry(info, label == null
                            ? info.activityInfo.packageName : label.toString()));
                }
                Collator collator = Collator.getInstance(getResources().getConfiguration()
                        .getLocales().get(0));
                entries.sort((left, right) -> collator.compare(left.label, right.label));
                runOnUiThread(() -> {
                    if (!dialog.isShowing()) {
                        return;
                    }
                    loading.setVisibility(View.GONE);
                    adapter.setEntries(entries);
                    search.addTextChangedListener(new TextWatcher() {
                        @Override
                        public void beforeTextChanged(CharSequence value, int start,
                                int count, int after) { }

                        @Override
                        public void onTextChanged(CharSequence value, int start,
                                int before, int count) {
                            adapter.filter(value.toString());
                            updateCoverAppEmptyState(adapter.getCount(), emptyMessage, list);
                        }

                        @Override
                        public void afterTextChanged(Editable value) { }
                    });
                    updateCoverAppEmptyState(adapter.getCount(), emptyMessage, list);
                });
            });
        });
        dialog.show();
    }

    private void updateCoverAppEmptyState(int count, TextView message, ListView list) {
        if (count == 0) {
            message.setText(((CoverAppAdapter) list.getAdapter()).getTotalCount() == 0
                    ? R.string.cover_app_none : R.string.cover_app_no_matches);
            message.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
        } else {
            message.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
        }
    }

    private final class CoverAppAdapter extends BaseAdapter {
        private final PackageManager packageManager;
        private final ExecutorService executor;
        private final Map<ComponentName, Drawable> icons = new HashMap<>();
        private final Set<ComponentName> pendingIcons = new HashSet<>();
        private final List<CoverAppEntry> allEntries = new ArrayList<>();
        private final List<CoverAppEntry> visibleEntries = new ArrayList<>();
        private String query = "";

        CoverAppAdapter(PackageManager packageManager, ExecutorService executor) {
            this.packageManager = packageManager;
            this.executor = executor;
        }

        void setEntries(List<CoverAppEntry> entries) {
            allEntries.clear();
            allEntries.addAll(entries);
            filter(query);
        }

        int getTotalCount() {
            return allEntries.size();
        }

        void filter(String value) {
            query = value.trim().toLowerCase(Locale.getDefault());
            visibleEntries.clear();
            for (CoverAppEntry entry : allEntries) {
                if (entry.label.toLowerCase(Locale.getDefault()).contains(query)
                        || entry.component.getPackageName().toLowerCase(Locale.getDefault())
                                .contains(query)) {
                    visibleEntries.add(entry);
                }
            }
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return visibleEntries.size();
        }

        @Override
        public CoverAppEntry getItem(int position) {
            return visibleEntries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return getItem(position).component.hashCode();
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            CoverAppRow row = convertView instanceof CoverAppRow
                    ? (CoverAppRow) convertView : new CoverAppRow();
            CoverAppEntry entry = getItem(position);
            row.bind(entry);
            Drawable icon = icons.get(entry.component);
            if (icon != null) {
                row.icon.setImageDrawable(icon);
            } else {
                row.icon.setImageResource(android.R.drawable.sym_def_app_icon);
                loadIcon(entry.component);
            }
            return row;
        }

        private void loadIcon(ComponentName component) {
            if (icons.containsKey(component) || !pendingIcons.add(component)) {
                return;
            }
            executor.execute(() -> {
                Drawable icon = null;
                try {
                    icon = packageManager.getActivityIcon(component);
                } catch (PackageManager.NameNotFoundException ignored) {
                    // The app may be uninstalled while the picker is open.
                }
                Drawable loadedIcon = icon;
                runOnUiThread(() -> {
                    pendingIcons.remove(component);
                    if (loadedIcon != null) {
                        icons.put(component, loadedIcon);
                        notifyDataSetChanged();
                    }
                });
            });
        }
    }

    private final class CoverAppRow extends LinearLayout {
        private final ImageView icon = new ImageView(SettingsActivity.this);
        private final TextView label = new TextView(SettingsActivity.this);
        private final TextView packageName = new TextView(SettingsActivity.this);
        private ComponentName component;

        CoverAppRow() {
            super(SettingsActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setOrientation(HORIZONTAL);
            setPadding(dp(8), dp(7), dp(8), dp(7));
            setMinimumHeight(dp(64));
            setBackgroundResource(R.drawable.bg_touch_ripple);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            LinearLayout text = new LinearLayout(SettingsActivity.this);
            text.setOrientation(VERTICAL);
            text.setPadding(dp(14), 0, 0, 0);
            label.setTextAppearance(SettingsActivity.this, R.style.TextAppearance_M3_BodyLarge);
            packageName.setTextAppearance(SettingsActivity.this,
                    R.style.TextAppearance_M3_BodyMedium);
            packageName.setTextColor(themeColor(android.R.attr.textColorSecondary));
            text.addView(label, matchWrap());
            text.addView(packageName, matchWrap());
            addView(text, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        void bind(CoverAppEntry entry) {
            component = entry.component;
            setTag(component);
            label.setText(entry.label);
            packageName.setText(entry.component.getPackageName());
            setContentDescription(entry.label);
        }
    }

    private static final class CoverAppEntry {
        final ResolveInfo resolveInfo;
        final String label;
        final ComponentName component;

        CoverAppEntry(ResolveInfo resolveInfo, String label) {
            this.resolveInfo = resolveInfo;
            this.label = label;
            component = new ComponentName(resolveInfo.activityInfo.packageName,
                    resolveInfo.activityInfo.name);
        }
    }

    private void launchOnCover(ResolveInfo app) {
        ComponentName component = new ComponentName(app.activityInfo.packageName,
                app.activityInfo.name);
        String command = "cmd device_state state 4 && sleep 1 && am start"
                + " --display 1 --user current --es target_component "
                + shellQuote(component.flattenToString())
                + " --ez restore_cover_touch "
                + modulePreferences.getBoolean(ModuleSettings.KEY_COVER_TOUCH_OFF, false)
                + " -n " + shellQuote(COVER_RETURN_ACTIVITY);
        if (modulePreferences.getBoolean(ModuleSettings.KEY_COVER_TOUCH_OFF, false)) {
            command += " && service call SemInputDeviceManagerService 15"
                    + " i32 2 i32 21 i32 0 | grep -q 00000001";
        }
        runRootCommand(command, R.string.cover_app_waiting_root,
                R.string.cover_app_started, R.string.cover_app_failed);
    }

    private void setCoverTouchOff(boolean turnOff, Consumer<Boolean> completion) {
        if (!turnOff) {
            String state = currentDeviceState();
            if (!"4".equals(state)) {
                modulePreferences.edit().putBoolean(
                        ModuleSettings.KEY_COVER_TOUCH_OFF, false).apply();
                completion.accept(true);
                return;
            }
        }
        String command = "[ \"$(cmd device_state print-state)\" = 4 ] || exit 3; "
                + "result=$(service call SemInputDeviceManagerService 15"
                + (turnOff ? " i32 2 i32 21 i32 0" : " i32 2 i32 22 i32 1")
                + "); case \"$result\" in *00000001*) ;; *) exit 4;; esac";
        runRootCommand(command, R.string.cover_touch_waiting,
                turnOff ? R.string.cover_touch_off_done : R.string.cover_touch_on_done,
                R.string.cover_touch_failed, success -> {
                    if (success) {
                        modulePreferences.edit().putBoolean(
                                ModuleSettings.KEY_COVER_TOUCH_OFF, turnOff).apply();
                    }
                    completion.accept(success);
                });
    }

    private String currentDeviceState() {
        try {
            Process process = new ProcessBuilder("su", "-c", "cmd device_state print-state")
                    .redirectErrorStream(true).start();
            byte[] output = new byte[64];
            int length = process.getInputStream().read(output);
            if (process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0
                    && length > 0) {
                return new String(output, 0, length, java.nio.charset.StandardCharsets.UTF_8)
                        .trim();
            }
            process.destroyForcibly();
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        return "";
    }

    private void refreshSettingsPage() {
        if (pageScroll == null) {
            return;
        }
        int scrollY = pageScroll.getScrollY();
        setContentView(build(scrollY));
        applySystemBars();
    }

    private void confirmExitDualMode() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.cover_app_exit_title)
                .setMessage(R.string.cover_app_exit_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.cover_app_exit_title,
                        (dialog, which) -> runRootCommand(
                                "result=$(service call SemInputDeviceManagerService 15"
                                        + " i32 2 i32 22 i32 1); case \"$result\" in"
                                        + " *00000001*) ;; *) exit 4;; esac;"
                                        + " cmd device_state state reset",
                                R.string.cover_app_exit_waiting,
                                R.string.cover_app_exit_done,
                                R.string.cover_app_exit_failed, success -> {
                                    if (success) {
                                        modulePreferences.edit()
                                                .putBoolean(ModuleSettings.KEY_COVER_TOUCH_OFF,
                                                        false).apply();
                                        refreshSettingsPage();
                                    }
                                }))
                .show();
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private View actionRow(int titleRes, int descriptionRes, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        row.setMinimumHeight(dp(64));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackgroundResource(R.drawable.bg_touch_ripple);
        row.setOnClickListener(listener);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextAppearance(this, R.style.TextAppearance_M3_BodyLarge);
        text.addView(title, matchWrap());
        TextView description = new TextView(this);
        description.setText(descriptionRes);
        description.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        LinearLayout.LayoutParams descriptionParams = matchWrap();
        descriptionParams.topMargin = dp(2);
        text.addView(description, descriptionParams);
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextAppearance(this, R.style.TextAppearance_M3_BodyLarge);
        arrow.setTextSize(24);
        arrow.setTextColor(themeColor(android.R.attr.textColorSecondary));
        arrow.setContentDescription(getString(R.string.action_open));
        LinearLayout.LayoutParams arrowParams = wrapWrap();
        arrowParams.setMargins(dp(12), 0, dp(4), 0);
        row.addView(arrow, arrowParams);
        return row;
    }

    private final class HeaderScrollView extends ScrollView {
        private final LinearLayout content;
        private final FrameLayout slot = titleSlot;
        private final TextView title = pageTitle;
        private final int headerTravel;
        private final Runnable snapHeader = this::settleHeader;
        private int initialScrollY;
        private boolean touching;
        private boolean scrolledDuringTouch;
        private ValueAnimator snapAnimator;

        HeaderScrollView(LinearLayout content, int headerTravel, int scrollY) {
            super(SettingsActivity.this);
            this.content = content;
            this.headerTravel = headerTravel;
            initialScrollY = scrollY;
            setOverScrollMode(View.OVER_SCROLL_NEVER);
            setVerticalScrollBarEnabled(false);
            addView(content, matchWrap());
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int minHeight = MeasureSpec.getSize(heightSpec) + headerTravel;
            if (content.getMinimumHeight() != minHeight) {
                content.setMinimumHeight(minHeight);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (initialScrollY >= 0) {
                scrollTo(0, initialScrollY);
                initialScrollY = -1;
            }
            updateTitlePosition(getScrollY());
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                stopHeaderSnap();
                touching = true;
                scrolledDuringTouch = false;
            }
            boolean handled;
            if (action == MotionEvent.ACTION_UP && scrolledDuringTouch && isBetweenStops()) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                handled = super.dispatchTouchEvent(cancel);
                cancel.recycle();
            } else {
                handled = super.dispatchTouchEvent(event);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                settleHeader();
            }
            return handled;
        }

        @Override
        protected void onScrollChanged(int x, int y, int oldX, int oldY) {
            super.onScrollChanged(x, y, oldX, oldY);
            updateTitlePosition(y);
            if (touching) {
                scrolledDuringTouch |= y != oldY;
            } else if (snapAnimator == null || !snapAnimator.isRunning()) {
                removeCallbacks(snapHeader);
                if (isBetweenStops()) {
                    postDelayed(snapHeader, 100);
                }
            }
        }

        private void updateTitlePosition(int scrollY) {
            float progress = 1f - Math.min(1f, scrollY / (float) headerTravel);
            float centerOffset = (slot.getWidth() - title.getWidth()) * 0.5f;
            if (title.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) {
                centerOffset = -centerOffset;
            }
            title.setTranslationX(centerOffset * progress);
            title.setTranslationY(-headerTravel * 0.5f * progress);
        }

        private boolean isBetweenStops() {
            return getScrollY() > 0 && getScrollY() < headerTravel;
        }

        private void settleHeader() {
            if (touching || !isBetweenStops()) {
                return;
            }
            stopHeaderSnap();
            int scrollY = getScrollY();
            int target = headerTravel - scrollY >= dp(72) ? 0 : headerTravel;
            snapAnimator = ValueAnimator.ofInt(scrollY, target);
            snapAnimator.setDuration(240);
            snapAnimator.setInterpolator(new DecelerateInterpolator());
            snapAnimator.addUpdateListener(animation -> scrollTo(0, (int) animation.getAnimatedValue()));
            snapAnimator.start();
        }

        private void stopHeaderSnap() {
            removeCallbacks(snapHeader);
            if (snapAnimator != null) {
                snapAnimator.cancel();
                snapAnimator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            stopHeaderSnap();
            super.onDetachedFromWindow();
        }
    }

    private void confirmRestart() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.restart_title)
                .setMessage(R.string.restart_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.restart_button, (dialog, which) -> restartServices())
                .show();
    }

    private void openServiceMode() {
        runRootCommand("am broadcast -a com.samsung.android.action.SECRET_CODE"
                + " -d android_secret_code://27663368378"
                + " -n com.sec.android.RilServiceModeApp/.SecKeyStringBroadcastReceiver",
                R.string.servicemode_waiting_root, R.string.servicemode_success,
                R.string.servicemode_failed);
    }

    private void openHealthMonitor() {
        Intent launchIntent = getPackageManager()
                .getLaunchIntentForPackage("com.samsung.android.shealthmonitor");
        if (launchIntent == null) {
            Toast.makeText(this, R.string.health_monitor_unavailable,
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(launchIntent);
        } catch (RuntimeException exception) {
            Toast.makeText(this, R.string.health_monitor_unavailable,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void restartServices() {
        runRootCommand("am force-stop com.samsung.android.app.aodservice"
                + " && killall com.android.systemui >/dev/null 2>&1",
                R.string.restart_waiting_root, R.string.restart_success,
                R.string.restart_failed);
    }

    private void runRootCommand(String command, int waitingMessageRes,
            int successMessageRes, int failureMessageRes) {
        runRootCommand(command, waitingMessageRes, successMessageRes, failureMessageRes, null);
    }

    private void runRootCommand(String command, int waitingMessageRes,
            int successMessageRes, int failureMessageRes, Consumer<Boolean> completion) {
        Toast.makeText(this, waitingMessageRes, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int exitCode = -1;
            boolean completed = false;
            Process process = null;
            try {
                process = new ProcessBuilder("su", "-c", command)
                        .redirectErrorStream(true).redirectOutput(new File("/dev/null")).start();
                completed = process.waitFor(15, TimeUnit.SECONDS);
                if (completed) {
                    exitCode = process.exitValue();
                } else {
                    process.destroyForcibly();
                }
            } catch (IOException | InterruptedException exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
            boolean success = completed && exitCode == 0;
            runOnUiThread(() -> {
                Toast.makeText(this, success ? successMessageRes : failureMessageRes,
                        Toast.LENGTH_LONG).show();
                if (completion != null) {
                    completion.accept(success);
                }
            });
        }, "aod-root-restart").start();
    }

    private View buildStatusCard() {
        LinearLayout card = card();

        boolean matchesBaseline = report.isExactBaseline();
        TextView badge = new TextView(this);
        badge.setText(matchesBaseline ? R.string.baseline_match : R.string.baseline_diff);
        badge.setTextSize(15);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(14), dp(7), dp(14), dp(7));
        badge.setTextColor(getColor(matchesBaseline ? R.color.state_ok : R.color.state_warn));
        badge.setBackground(badgeBackground(matchesBaseline
                ? R.color.state_ok_container : R.color.state_warn_container));
        LinearLayout.LayoutParams blp = wrapWrap();
        blp.bottomMargin = dp(12);
        card.addView(badge, blp);

        TextView desc = new TextView(this);
        desc.setText(matchesBaseline ? getString(R.string.compat_baseline_ok)
                : getString(R.string.compat_baseline_diff) + "\n" + report.deviation);
        desc.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        if (!matchesBaseline) {
            desc.setTextColor(getColor(R.color.state_warn));
        }
        card.addView(desc, matchWrap());

        TextView hint = new TextView(this);
        hint.setText(R.string.compat_hint_generic);
        hint.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        LinearLayout.LayoutParams hlp = matchWrap();
        hlp.topMargin = dp(12);
        card.addView(hint, hlp);
        return card;
    }

    private View buildWallpaperSettingsCard() {
        LinearLayout card = card();
        card.addView(sectionTitle(R.string.title_wallpaper_options));

        addSettingsSwitch(card, R.string.keep_wallpaper_bright,
                R.string.keep_wallpaper_bright_desc,
                modulePreferences.getBoolean(ModuleSettings.KEY_KEEP_WALLPAPER_BRIGHT, false),
                ModuleSettings.KEY_KEEP_WALLPAPER_BRIGHT);

        int interval = modulePreferences.getInt(ModuleSettings.KEY_DIM_INTERVAL_SECONDS,
                ModuleSettings.DEFAULT_INTERVAL_SECONDS);
        TextView intervalSummary = new TextView(this);
        intervalSummary.setText(getString(R.string.dim_interval_value, interval));
        addSettingsSwitch(card, R.string.periodic_dim, R.string.periodic_dim_desc,
                modulePreferences.getBoolean(ModuleSettings.KEY_PERIODIC_DIM, false),
                ModuleSettings.KEY_PERIODIC_DIM, intervalSummary,
                view -> showDimIntervalDialog(intervalSummary));
        return card;
    }

    private void addSettingsSwitch(LinearLayout card, int titleRes, int descriptionRes,
            boolean checked, String preferenceKey) {
        addSettingsSwitch(card, titleRes, descriptionRes, checked, preferenceKey,
                null, null);
    }

    private void addSettingsSwitch(LinearLayout card, int titleRes, int descriptionRes,
            boolean checked, String preferenceKey, TextView additionalSummary,
            View.OnClickListener moreOptionsClick) {
        addSettingsSwitch(card, titleRes, descriptionRes, checked, preferenceKey,
                additionalSummary, moreOptionsClick, null);
    }

    private void addSettingsSwitch(LinearLayout card, int titleRes, int descriptionRes,
            boolean checked, String preferenceKey, TextView additionalSummary,
            View.OnClickListener moreOptionsClick, AsyncSwitchAction onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextAppearance(this, R.style.TextAppearance_M3_BodyLarge);
        textColumn.addView(title, matchWrap());

        TextView description = new TextView(this);
        description.setText(descriptionRes);
        description.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        LinearLayout.LayoutParams descriptionParams = matchWrap();
        descriptionParams.topMargin = dp(2);
        textColumn.addView(description, descriptionParams);
        if (additionalSummary != null) {
            additionalSummary.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
            LinearLayout.LayoutParams summaryParams = matchWrap();
            summaryParams.topMargin = dp(2);
            textColumn.addView(additionalSummary, summaryParams);
        }
        if (moreOptionsClick != null) {
            textColumn.setClickable(true);
            textColumn.setFocusable(true);
            textColumn.setBackgroundResource(R.drawable.bg_touch_ripple);
            textColumn.setOnClickListener(moreOptionsClick);
        }
        row.addView(textColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (moreOptionsClick != null) {
            View divider = new View(this);
            divider.setBackgroundColor(themeColor(android.R.attr.textColorSecondary));
            divider.setAlpha(0.45f);
            LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                    dp(1), dp(22));
            dividerParams.setMargins(dp(12), 0, dp(12), 0);
            row.addView(divider, dividerParams);
        }

        OneUiToggle toggle = new OneUiToggle(titleRes, checked);
        toggle.setOnCheckedChangeListener(value -> {
            if (onChange == null) {
                modulePreferences.edit().putBoolean(preferenceKey, value).apply();
                if (ModuleSettings.KEY_SHOW_COVER_MEDIA.equals(preferenceKey)) {
                    ModuleSettings.notifyChanged(SettingsActivity.this);
                }
            } else {
                toggle.setEnabled(false);
                onChange.apply(value, success -> {
                    if (!success) {
                        toggle.setCheckedSilently(!value);
                    } else if (ModuleSettings.KEY_COVER_TOUCH_OFF.equals(preferenceKey)) {
                        toggle.setEnabled(true);
                        refreshSettingsPage();
                        return;
                    }
                    toggle.setEnabled(true);
                });
            }
        });
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(dp(56), dp(32));
        toggleParams.setMargins(dp(4), dp(8), 0, dp(8));
        row.addView(toggle, toggleParams);
        if (moreOptionsClick == null) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackgroundResource(R.drawable.bg_touch_ripple);
            row.setOnClickListener(view -> toggle.setChecked(!toggle.isChecked()));
        }

        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.topMargin = dp(8);
        rowParams.bottomMargin = dp(8);
        card.addView(row, rowParams);
    }

    private interface AsyncSwitchAction {
        void apply(boolean checked, Consumer<Boolean> completion);
    }

    private final class OneUiToggle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final int labelRes;
        private boolean checked;
        private float thumbPosition;
        private ValueAnimator animator;
        private Consumer<Boolean> checkedChangeListener;

        OneUiToggle(int labelRes, boolean checked) {
            super(SettingsActivity.this);
            this.labelRes = labelRes;
            this.checked = checked;
            this.thumbPosition = checked ? 1f : 0f;
            setClickable(true);
            setFocusable(true);
            setOnClickListener(view -> setChecked(!this.checked));
        }

        boolean isChecked() {
            return checked;
        }

        void setChecked(boolean value) {
            if (!isEnabled() || checked == value) return;
            setCheckedInternal(value, true);
        }

        void setCheckedSilently(boolean value) {
            if (checked == value) return;
            setCheckedInternal(value, false);
        }

        private void setCheckedInternal(boolean value, boolean notify) {
            checked = value;
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(thumbPosition, value ? 1f : 0f);
            animator.setDuration(180L);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(animation -> {
                thumbPosition = (float) animation.getAnimatedValue();
                invalidate();
            });
            animator.start();
            sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
            if (notify && checkedChangeListener != null) checkedChangeListener.accept(value);
        }

        void setOnCheckedChangeListener(Consumer<Boolean> listener) {
            checkedChangeListener = listener;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float height = getHeight();
            float inset = dp(1);
            float radius = height / 2f;
            track.set(inset, inset, getWidth() - inset, height - inset);
            int selectedTrack = getColor(R.color.toggle_selected_track);
            int unselectedFill = getColor(R.color.toggle_unselected_track);
            int unselectedBorder = getColor(R.color.toggle_unselected_border);
            int thumbColor = getColor(checked
                    ? R.color.toggle_selected_thumb : R.color.toggle_unselected_thumb);
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeWidth(dp(2));
            paint.setColor(checked ? selectedTrack : unselectedFill);
            canvas.drawRoundRect(track, radius, radius, paint);
            if (!checked) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(unselectedBorder);
                canvas.drawRoundRect(track, radius, radius, paint);
            }

            float thumbRadius = dp(10);
            float left = dp(16);
            float right = getWidth() - dp(16);
            float centerX = left + (right - left) * thumbPosition;
            float centerY = height / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(thumbColor);
            canvas.drawCircle(centerX, centerY, thumbRadius, paint);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(
                android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(checked);
            info.setText(getString(labelRes));
        }
    }

    private void showDimIntervalDialog(TextView intervalSummary) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(String.valueOf(modulePreferences.getInt(
                ModuleSettings.KEY_DIM_INTERVAL_SECONDS,
                ModuleSettings.DEFAULT_INTERVAL_SECONDS)));
        input.setSelection(input.length());
        int horizontalPadding = dp(24);
        input.setPadding(horizontalPadding, dp(8), horizontalPadding, dp(8));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.dim_interval_title)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    int seconds;
                    try {
                        seconds = Integer.parseInt(input.getText().toString());
                    } catch (NumberFormatException exception) {
                        seconds = 0;
                    }
                    if (seconds < ModuleSettings.MIN_INTERVAL_SECONDS
                            || seconds > ModuleSettings.MAX_INTERVAL_SECONDS) {
                        input.setError(getString(R.string.dim_interval_error));
                        return;
                    }
                    modulePreferences.edit()
                            .putInt(ModuleSettings.KEY_DIM_INTERVAL_SECONDS, seconds).apply();
                    intervalSummary.setText(getString(R.string.dim_interval_value, seconds));
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private View buildDeviceCard() {
        LinearLayout card = card();
        card.addView(sectionTitle(R.string.title_device));

        card.addView(row(R.string.label_model, report.model));
        card.addView(row(R.string.label_android, report.androidVersion));
        card.addView(row(R.string.label_oneui,
                Compat.formatOneUi(parseInt(report.oneUiVersion))));
        card.addView(row(R.string.label_aod,
                TextUtils.isEmpty(report.aodVersion) ? "?" : report.aodVersion));
        card.addView(row(R.string.label_cover, getString(report.coverDisplay
                ? R.string.value_yes : R.string.value_no)));
        return card;
    }

    private View buildAboutCard() {
        LinearLayout card = card();
        card.addView(sectionTitle(R.string.title_about));

        card.addView(row(null, getString(R.string.about_version, versionName())));
        card.addView(row(null, getString(R.string.about_baseline,
                Compat.expectedModels(report.model),
                String.valueOf(Compat.expectedSdk(report.model)),
                Compat.formatOneUi(Compat.expectedOneUi(report.model)),
                Compat.expectedAod(report.model))));
        card.addView(row(null, getString(R.string.about_scope)));
        return card;
    }

    // ---------------------------------------------------------------- 组件

    private TextView sectionTitle(int textRes) {
        TextView title = new TextView(this);
        title.setText(textRes);
        title.setTextAppearance(this, R.style.TextAppearance_M3_SectionTitle);
        LinearLayout.LayoutParams params = matchWrap();
        params.bottomMargin = dp(8);
        title.setLayoutParams(params);
        return title;
    }

    private View row(Integer labelRes, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setPadding(0, dp(10), 0, dp(10));

        if (labelRes != null) {
            TextView label = new TextView(this);
            label.setText(labelRes);
            label.setTextAppearance(this, R.style.TextAppearance_M3_BodyLarge);
            box.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextAppearance(this, R.style.TextAppearance_M3_BodyMedium);
        val.setGravity(labelRes == null ? Gravity.START : Gravity.END);
        box.addView(val, labelRes == null ? matchWrap() : wrapWrap());
        return box;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(16), dp(8), dp(16), dp(8));
        card.setLayoutParams(lp);
        card.setPadding(dp(20), dp(16), dp(20), dp(16));
        return card;
    }

    private GradientDrawable badgeBackground(int colorRes) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(10));
        d.setColor(getColor(colorRes));
        return d;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
