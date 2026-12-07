package com.minho.tossfacewake;

import android.Manifest;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.app.AppCompatActivity;
import androidx.palette.graphics.Palette;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends AppCompatActivity {
    static final String ACTION_FRAME_WAKE = "com.minho.tossfacewake.FRAME_WAKE";
    static final String ACTION_STATUS = "com.minho.tossfacewake.STATUS";
    private static final int CAMERA_REQUEST = 100;
    private static final int PHOTO_REQUEST = 102;
    private static final int CAMERA_LIST_REQUEST = 103;
    private static final int FOLDER_REQUEST = 104;
    private static final int DEMO_IMAGE_REQUEST = 105;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private TextView statusView;
    private ImageView photoView;
    private Runnable slideTick;
    private boolean frameMode;
    private boolean shortcutMode;
    private boolean settingsMode;
    private boolean receiverRegistered;
    private int photoIndex;
    private String lastServiceMessage;
    private boolean demoMode;
    private boolean demoPaymentWaiting;
    private int demoTotal;
    private final ArrayList<DemoItem> demoItems = new ArrayList<>();
    private final java.util.LinkedHashMap<String, Integer> demoCart = new java.util.LinkedHashMap<>();
    private TextView demoTotalView;
    private TextView demoWaitHintView;
    private Runnable demoPollTask;
    private long lastCardEventSeen;
    private long lastCardEventMsSeen;
    private MaterialButton demoPayButton;
    private Runnable demoProcessingTask;
    private String pendingItemName = "";
    private int pendingItemPrice;
    private String pendingItemImage = "";
    private int swipeKeyCount;
    private long lastSwipeKeyAt;
    private String demoSelectedMethod = "카드";
    private volatile boolean demoSerialRunning;
    private final ArrayList<Thread> demoSerialThreads = new ArrayList<>();
    private final ArrayList<InputStream> demoSerialStreams = new ArrayList<>();
    private final BroadcastReceiver demoCardReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            onCardDetectedSignal();
        }
    };

    private static final class DemoItem {
        final String name;
        final int price;
        final String image;

        DemoItem(String name, int price, String image) {
            this.name = name;
            this.price = price;
            this.image = image;
        }
    }

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            lastServiceMessage = intent.getStringExtra("message");
            if (!frameMode && statusView != null && lastServiceMessage != null)
                statusView.setText(lastServiceMessage);
        }
    };

    @Override public void onCreate(Bundle state) {
        applySavedTheme();
        super.onCreate(state);
        cancelWakeNotification();
        IntentFilter filter = new IntentFilter(ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(statusReceiver, filter);
        receiverRegistered = true;
        IntentFilter demoFilter = new IntentFilter("com.minho.tossfacewake.CARD_DETECTED");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(demoCardReceiver, demoFilter, Context.RECEIVER_EXPORTED);
        else registerReceiver(demoCardReceiver, demoFilter);
        boolean monitoring = syncMonitorState();
        if (ACTION_FRAME_WAKE.equals(getIntent().getAction())) showFrame();
        else if (state != null && state.getBoolean("settings_mode") && !monitoring) showSettings();
        else if (monitoring) showFrame();
        else {
            showDashboard();
            ui.postDelayed(this::guideScreenLockSetting, 350L);
        }
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean("settings_mode", settingsMode);
        super.onSaveInstanceState(outState);
    }

    private void applySavedTheme() {
        String mode = AppPrefs.themeMode(this);
        int nightMode = "light".equals(mode) ? AppCompatDelegate.MODE_NIGHT_NO
            : "dark".equals(mode) ? AppCompatDelegate.MODE_NIGHT_YES
            : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        AppCompatDelegate.setDefaultNightMode(nightMode);
    }

    private int bgColor() { return getColor(R.color.app_bg); }
    private int panelColor() { return getColor(R.color.app_panel); }
    private int accentColor() { return getColor(R.color.app_accent); }
    private int primaryTextColor() { return getColor(R.color.app_text); }
    private int mutedTextColor() { return getColor(R.color.app_muted); }
    private int borderColor() { return getColor(R.color.app_border); }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        cancelWakeNotification();
        boolean monitoring = syncMonitorState();
        if (ACTION_FRAME_WAKE.equals(intent.getAction())) showFrame();
        else if (monitoring) showFrame();
        else showDashboard();
    }

    private void cancelWakeNotification() {
        try {
            ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .cancel(46);
        } catch (Exception ignored) { }
    }

    @Override protected void onResume() {
        super.onResume();
        boolean monitoring = syncMonitorState();
        if (!monitoring && !demoMode && (frameMode || shortcutMode)) {
            showDashboard();
        } else if (frameMode) scheduleSlide();
        else if (!shortcutMode) refreshStatus();
    }

    @Override protected void onPause() {
        super.onPause();
        cancelSlide();
    }

    @Override protected void onDestroy() {
        cancelSlide();
        cancelDemoProcessing();
        if (receiverRegistered) {
            try { unregisterReceiver(statusReceiver); } catch (Exception ignored) { }
        }
        try { unregisterReceiver(demoCardReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (frameMode && event.getAction() == MotionEvent.ACTION_DOWN) {
            showShortcutPage();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    // A reader wedge (if present) sends a fast burst of key events on swipe.
    // Only the timing/count is used to detect the swipe; contents are discarded.
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (demoPaymentWaiting && event.getAction() == KeyEvent.ACTION_DOWN
            && event.getKeyCode() != KeyEvent.KEYCODE_BACK) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastSwipeKeyAt > 800L) swipeKeyCount = 0;
            lastSwipeKeyAt = now;
            if (++swipeKeyCount >= 8) {
                swipeKeyCount = 0;
                startDemoProcessing(demoSelectedMethod);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void showDashboard() {
        frameMode = false;
        shortcutMode = false;
        settingsMode = false;
        demoMode = false;
        demoPaymentWaiting = false;
        cancelDemoProcessing();
        cancelSlide();
        clearWakeFlags();

        root = new FrameLayout(this);
        root.setBackgroundColor(bgColor());
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        root.addView(main, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(26));
        scroll.addView(page);
        main.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("스마트 디스플레이", 25, primaryTextColor(), true);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));
        MaterialButton settings = iconButton(getDrawable(R.drawable.ic_settings_gear), "설정", 46);
        settings.setOnClickListener(v -> showSettings());
        top.addView(settings);
        page.addView(top);

        MaterialCardView statusCard = new MaterialCardView(this);
        statusCard.setRadius(dp(20));
        statusCard.setCardBackgroundColor(panelColor());
        statusCard.setStrokeWidth(dp(1));
        statusCard.setStrokeColor(borderColor());
        LinearLayout statusBox = new LinearLayout(this);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        statusBox.setPadding(dp(18), dp(14), dp(18), dp(14));
        statusBox.addView(text("카메라 모션 감지", 14, accentColor(), true));
        statusView = text("", 17, primaryTextColor(), true);
        statusView.setPadding(0, dp(5), 0, 0);
        statusBox.addView(statusView);
        statusCard.addView(statusBox);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(18);
        page.addView(statusCard, statusParams);

        LinearLayout section = new LinearLayout(this);
        section.setGravity(Gravity.CENTER_VERTICAL);
        section.setPadding(0, dp(20), 0, dp(7));
        section.addView(text("빠른 실행", 21, primaryTextColor(), true), new LinearLayout.LayoutParams(0, -2, 1f));
        MaterialButton selectApps = button("앱 선택", tonalColor(), accentColor(), 44);
        selectApps.setOnClickListener(v -> showAppPicker());
        section.addView(selectApps);
        page.addView(section);
        addSelectedAppsSummary(page);

        LinearLayout frameHeader = new LinearLayout(this);
        frameHeader.setPadding(0, dp(24), 0, dp(7));
        frameHeader.addView(text("전자액자", 21, primaryTextColor(), true), new LinearLayout.LayoutParams(0, -2, 1f));
        page.addView(frameHeader);

        LinearLayout photoRow = new LinearLayout(this);
        photoRow.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton photos = button("사진 선택", tonalColor(), primaryTextColor(), 54);
        photos.setOnClickListener(v -> choosePhotos());
        photoRow.addView(photos, weight());
        MaterialButton folder = button("폴더 선택", tonalColor(), primaryTextColor(), 54);
        folder.setOnClickListener(v -> chooseFolder());
        LinearLayout.LayoutParams folderParams = weight();
        folderParams.leftMargin = dp(8);
        photoRow.addView(folder, folderParams);
        page.addView(photoRow);

        MaterialButton frame = button("액자 미리보기", tonalColor(), primaryTextColor(), 54);
        frame.setOnClickListener(v -> showFrame());
        LinearLayout.LayoutParams frameBtnParams = new LinearLayout.LayoutParams(-1, -2);
        frameBtnParams.topMargin = dp(8);
        page.addView(frame, frameBtnParams);

        LinearLayout extraHeader = new LinearLayout(this);
        extraHeader.setPadding(0, dp(24), 0, dp(7));
        extraHeader.addView(text("부가기능", 21, primaryTextColor(), true), new LinearLayout.LayoutParams(0, -2, 1f));
        page.addView(extraHeader);

        MaterialButton demo = button("키오스크 결제 데모", tonalColor(), primaryTextColor(), 54);
        demo.setOnClickListener(v -> showDemoShop());
        page.addView(demo);

        addPinnedMonitorButton(main);

        setContentView(root);
        configureSystemBars(false);
        refreshStatus();
    }

    private void addPinnedMonitorButton(LinearLayout parent) {
        boolean monitoring = isMonitorServiceRunning();
        boolean always = AppPrefs.alwaysOn(this);
        MaterialButton monitor = button(
            monitoring ? (always ? "항상 켜짐 중지" : "모션 감지 중지")
                : (always ? "항상 켜짐 시작" : "모션 감지 시작"), accentColor(), bgColor(), 62);
        monitor.setTextSize(19);
        monitor.setOnClickListener(v -> {
            if (isMonitorServiceRunning()) stopMonitor();
            else askCameraAndStart();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(22), dp(10), dp(22), dp(14));
        parent.addView(monitor, params);
    }

    private void addSelectedAppsSummary(LinearLayout page) {
        int count = AppPrefs.getList(this, AppPrefs.KEY_APPS).size();
        TextView summary = text(count == 0 ? "선택된 앱 없음" : count + "개 선택됨",
            15, mutedTextColor(), false);
        summary.setPadding(dp(2), dp(2), dp(2), dp(2));
        page.addView(summary);
    }

    private void showShortcutPage() {
        frameMode = false;
        shortcutMode = true;
        settingsMode = false;
        cancelSlide();
        clearWakeFlags();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(14), dp(22), dp(14));
        page.setBackgroundColor(bgColor());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(4), dp(4), dp(4), dp(4));
        scroll.addView(grid);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        ArrayList<String> apps = AppPrefs.getList(this, AppPrefs.KEY_APPS);
        int count = apps.size();
        if (count == 0) {
            TextView empty = text("빠른 실행 앱이 없습니다.\n설정에서 앱을 추가하세요.", 20, mutedTextColor(), true);
            empty.setGravity(Gravity.CENTER);
            grid.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            int columns = count == 1 ? 1 : 2;
            int tileH = shortcutTileHeight(count, columns);
            LinearLayout row = null;
            for (int i = 0; i < count; i++) {
                if (i % columns == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
                    if (i > 0) rowParams.topMargin = dp(8);
                    grid.addView(row, rowParams);
                }
                MaterialCardView tile = makeAppTile(apps.get(i), tileH);
                LinearLayout.LayoutParams tileParams = weight();
                if (i % columns == 1) tileParams.leftMargin = dp(8);
                row.addView(tile, tileParams);
            }
            if (columns == 2 && count % 2 == 1 && row != null) {
                View spacer = new View(this);
                LinearLayout.LayoutParams spacerParams = weight();
                spacerParams.leftMargin = dp(8);
                row.addView(spacer, spacerParams);
            }
        }

        MaterialButton stop = button("설정", accentColor(), bgColor(), 62);
        stop.setTextSize(19);
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(-1, -2);
        stopParams.topMargin = dp(10);
        page.addView(stop, stopParams);
        stop.setOnClickListener(v -> showDashboard());

        if (AppPrefs.alwaysOn(this))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(page);
        configureSystemBars(true);
    }

    // Tile height scales with the number of rows so tiles fill the screen.
    private int shortcutTileHeight(int count, int columns) {
        int rows = (count + columns - 1) / columns;
        float density = getResources().getDisplayMetrics().density;
        float screenH = getResources().getDisplayMetrics().heightPixels / density;
        float reserved = 14f + 14f          // page top + bottom padding
            + 10f + 62f                     // 설정 button margin + height
            + 4f + 4f                       // grid top + bottom padding
            + (rows - 1) * 8f;              // gaps between rows
        float avail = screenH - reserved;
        return Math.max(80, Math.min(240, Math.round(avail / rows)));
    }

    private MaterialCardView makeAppTile(String packageName, int heightDp) {
        MaterialCardView tile = new MaterialCardView(this);
        tile.setRadius(dp(18));
        tile.setCardBackgroundColor(panelColor());
        tile.setStrokeWidth(dp(1));
        tile.setStrokeColor(borderColor());
        tile.setMinimumHeight(dp(heightDp));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setRippleColor(android.content.res.ColorStateList.valueOf(0x33ffffff));

        FrameLayout content = new FrameLayout(this);
        content.setPadding(dp(8), dp(8), dp(8), dp(8));

        ImageView iconView = new ImageView(this);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconView.setContentDescription(appLabel(packageName));
        Drawable icon = null;
        try {
            android.content.pm.PackageManager manager = getPackageManager();
            Intent launch = manager.getLaunchIntentForPackage(packageName);
            if (launch != null && launch.getComponent() != null) {
                try { icon = manager.getActivityIcon(launch.getComponent()); }
                catch (Exception ignored) { }
            }
            if (icon == null) icon = manager.getApplicationIcon(packageName);
            iconView.setImageDrawable(icon);
        } catch (Exception ignored) { }
        tile.setCardBackgroundColor(tileBackground(icon));

        int iconDp = Math.max(32, Math.min(88, Math.round(heightDp * 0.36f)));
        FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(dp(iconDp), dp(iconDp));
        iconParams.gravity = Gravity.CENTER;
        content.addView(iconView, iconParams);

        TextView label = text(appLabel(packageName), 16, primaryTextColor(), true);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(heightDp < 100 ? 1 : 2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams labelParams = new FrameLayout.LayoutParams(-1, -2);
        labelParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        labelParams.setMargins(dp(4), 0, dp(4), dp(6));
        content.addView(label, labelParams);

        // Fixed height = tile height, so Gravity.CENTER is the tile's exact center.
        tile.addView(content, new FrameLayout.LayoutParams(-1, dp(heightDp)));
        tile.setOnClickListener(v -> launchApp(packageName));
        return tile;
    }

    // App shortcut tile background: tint the panel with a color sampled from the app icon.
    private int tileBackground(Drawable icon) {
        int fallback = panelColor();
        if (icon == null) return fallback;
        try {
            Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            icon.setBounds(0, 0, 48, 48);
            icon.draw(canvas);
            Palette palette = Palette.from(bitmap).generate();
            Palette.Swatch swatch = palette.getVibrantSwatch();
            if (swatch == null) swatch = palette.getDominantSwatch();
            if (swatch == null) return fallback;
            return blendColor(swatch.getRgb(), panelColor(), 0.22f);
        } catch (Exception e) {
            return fallback;
        }
    }

    private int blendColor(int color, int base, float ratio) {
        int r = Math.round(Color.red(color) * ratio + Color.red(base) * (1f - ratio));
        int g = Math.round(Color.green(color) * ratio + Color.green(base) * (1f - ratio));
        int b = Math.round(Color.blue(color) * ratio + Color.blue(base) * (1f - ratio));
        return Color.rgb(r, g, b);
    }

    private void guideScreenLockSetting() {
        if (isFinishing()) return;
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (keyguard == null || !keyguard.isKeyguardSecure()) return;
        new AlertDialog.Builder(this)
            .setTitle("화면 잠금 설정 안내")
            .setMessage("PIN·패턴·비밀번호가 설정되어 있어 앱이 잠금을 자동으로 풀 수 없습니다. 전자액자와 빠른 실행을 바로 쓰려면 Android 설정의 보안 > 화면 잠금에서 ‘없음’ 또는 ‘스와이프’를 선택하세요.")
            .setPositiveButton("보안 설정 열기", (dialog, which) -> {
                try { startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); }
                catch (Exception e) { toast("보안 설정을 열지 못했습니다."); }
            })
            .setNegativeButton("나중에", null)
            .show();
    }

    private void showFrame() {
        frameMode = true;
        shortcutMode = false;
        demoMode = false;
        demoPaymentWaiting = false;
        cancelDemoProcessing();
        cancelSlide();
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
        if (AppPrefs.alwaysOn(this))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        photoView = new ImageView(this);
        photoView.setScaleType("crop".equals(AppPrefs.photoScale(this))
            ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        root.addView(photoView, new FrameLayout.LayoutParams(-1, -1));

        ArrayList<Uri> photos = AppPrefs.getPhotoUris(this);
        if (photos.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            TextView title = text("전자액자", 30, Color.WHITE, true);
            empty.addView(title);
            TextView hint = text("사진 선택에서 표시할 사진을 추가하세요.", 15, 0xFFB0B7C3, false);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(dp(24), dp(10), dp(24), 0);
            empty.addView(hint);
            root.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        }
        setContentView(root);
        configureSystemBars(true);
        dismissInsecureKeyguard();
        showPhoto();
        scheduleSlide();
    }

    private void showPhoto() {
        if (!frameMode || photoView == null) return;
        ArrayList<Uri> photos = AppPrefs.getPhotoUris(this);
        if (photos.isEmpty()) return;
        photoIndex %= photos.size();
        try { photoView.setImageURI(photos.get(photoIndex)); }
        catch (Exception ignored) { photoView.setImageDrawable(null); }
    }

    private void scheduleSlide() {
        cancelSlide();
        if (!frameMode || AppPrefs.getPhotoUris(this).size() < 2) return;
        slideTick = new Runnable() {
            @Override public void run() {
                if (!frameMode) return;
                photoIndex++;
                showPhoto();
                ui.postDelayed(this, AppPrefs.slideMs(MainActivity.this));
            }
        };
        ui.postDelayed(slideTick, AppPrefs.slideMs(this));
    }

    private void cancelSlide() {
        if (slideTick != null) ui.removeCallbacks(slideTick);
        slideTick = null;
    }

    private void clearWakeFlags() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(false);
            setTurnScreenOn(false);
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void configureSystemBars(boolean immersive) {
        if (Build.VERSION.SDK_INT >= 35) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (immersive) {
                    controller.hide(WindowInsets.Type.systemBars());
                    controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    controller.show(WindowInsets.Type.systemBars());
                }
            }
            if (root != null) {
                if (immersive) {
                    root.setOnApplyWindowInsetsListener(null);
                } else {
                    root.setOnApplyWindowInsetsListener((view, insets) -> {
                        android.graphics.Insets safe = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                        view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                        return insets;
                    });
                    root.requestApplyInsets();
                }
            }
            return;
        }

        getWindow().setStatusBarColor(bgColor());
        getWindow().setNavigationBarColor(bgColor());
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(true);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (immersive) {
                    controller.hide(WindowInsets.Type.systemBars());
                    controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else controller.show(WindowInsets.Type.systemBars());
            }
        } else if (immersive) {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void dismissInsecureKeyguard() {
        try {
            android.app.KeyguardManager manager =
                (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && manager != null && !manager.isKeyguardSecure()) {
                manager.requestDismissKeyguard(this, null);
            }
        } catch (Exception ignored) { }
    }

    private void choosePhotos() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, PHOTO_REQUEST); }
        catch (Exception e) { toast("사진 선택기를 열 수 없습니다."); }
    }

    private void chooseFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, FOLDER_REQUEST); }
        catch (Exception e) { toast("폴더 선택기를 열 수 없습니다."); }
    }

    private ArrayList<String> listImagesInFolder(Uri tree) {
        ArrayList<String> uris = new ArrayList<>();
        android.database.Cursor cursor = null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(tree);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
            cursor = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_MIME_TYPE},
                null, null, null);
            while (cursor != null && cursor.moveToNext()) {
                String mime = cursor.getString(1);
                if (mime != null && mime.startsWith("image/")) {
                    String id = cursor.getString(0);
                    uris.add(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString());
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return uris;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PHOTO_REQUEST && resultCode == RESULT_OK && data != null) {
            ArrayList<String> chosen = new ArrayList<>();
            try {
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                        Uri uri = data.getClipData().getItemAt(i).getUri();
                        keepUri(uri, data);
                        chosen.add(uri.toString());
                    }
                } else if (data.getData() != null) {
                    Uri uri = data.getData();
                    keepUri(uri, data);
                    chosen.add(uri.toString());
                }
            } catch (Exception ignored) { }
            if (!chosen.isEmpty()) {
                AppPrefs.putList(this, AppPrefs.KEY_PHOTOS, chosen);
                photoIndex = 0;
                toast(chosen.size() + "장 선택됨");
            }
            if (frameMode) showFrame(); else returnToCurrentPage();
        } else if (requestCode == FOLDER_REQUEST && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                    data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
                ArrayList<String> images = listImagesInFolder(tree);
                if (images.isEmpty()) {
                    toast("폴더에 사진이 없습니다.");
                } else {
                    AppPrefs.putList(this, AppPrefs.KEY_PHOTOS, images);
                    photoIndex = 0;
                    toast(images.size() + "장의 사진을 선택했습니다.");
                }
            } catch (Exception e) {
                toast("폴더를 읽지 못했습니다.");
            }
            if (frameMode) showFrame(); else returnToCurrentPage();
        } else if (requestCode == DEMO_IMAGE_REQUEST && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            keepUri(uri, data);
            pendingItemImage = uri.toString();
            showDemoAddDialog();
        }
    }

    private void keepUri(Uri uri, Intent data) {
        int flags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
        try { getContentResolver().takePersistableUriPermission(uri, flags); } catch (Exception ignored) { }
    }

    private void showAppPicker() {
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        @SuppressWarnings("deprecation")
        List<ResolveInfo> results = getPackageManager().queryIntentActivities(query, 0);
        Collections.sort(results, Comparator.comparing(a ->
            a.loadLabel(getPackageManager()).toString().toLowerCase(Locale.ROOT)));
        if (results.isEmpty()) {
            toast("선택할 수 있는 앱이 없습니다.");
            return;
        }
        ArrayList<ResolveInfo> unique = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (ResolveInfo info : results) {
            if (seen.add(info.activityInfo.packageName)) unique.add(info);
        }
        results = unique;
        ArrayList<String> packages = new ArrayList<>();
        String[] labels = new String[results.size()];
        boolean[] checked = new boolean[results.size()];
        ArrayList<String> old = AppPrefs.getList(this, AppPrefs.KEY_APPS);
        for (int i = 0; i < results.size(); i++) {
            ResolveInfo info = results.get(i);
            String name = info.activityInfo.packageName;
            packages.add(name);
            labels[i] = info.loadLabel(getPackageManager()).toString();
            checked[i] = old.contains(name);
        }
        new AlertDialog.Builder(this).setTitle("빠른 실행 앱 선택")
            .setMultiChoiceItems(labels, checked, (d, which, value) -> checked[which] = value)
            .setPositiveButton("저장", (d, which) -> {
                ArrayList<String> selected = new ArrayList<>();
                for (int i = 0; i < checked.length; i++) {
                    if (checked[i]) selected.add(packages.get(i));
                }
                AppPrefs.putList(this, AppPrefs.KEY_APPS, selected);
                returnToCurrentPage();
            }).setNegativeButton("취소", null).show();
    }

    private String appLabel(String packageName) {
        try {
            return getPackageManager().getApplicationLabel(
                getPackageManager().getApplicationInfo(packageName, 0)).toString();
        } catch (Exception e) { return packageName; }
    }

    private void launchApp(String packageName) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch == null) { toast("앱을 실행할 수 없습니다."); return; }
        try { startActivity(launch); } catch (Exception e) { toast("앱 실행에 실패했습니다."); }
    }

    private String themeModeLabel() {
        String mode = AppPrefs.themeMode(this);
        if ("light".equals(mode)) return "라이트 모드";
        if ("dark".equals(mode)) return "다크 모드";
        return "시스템 설정 따르기";
    }

    private void chooseThemeMode() {
        String[] labels = {"시스템 설정 따르기", "라이트 모드", "다크 모드"};
        String[] values = {"system", "light", "dark"};
        String current = AppPrefs.themeMode(this);
        int selected = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(current)) selected = i;
        new AlertDialog.Builder(this).setTitle("화면 테마")
            .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                AppPrefs.get(this).edit().putString(AppPrefs.KEY_THEME_MODE, values[which]).apply();
                dialog.dismiss();
                int mode = which == 1 ? AppCompatDelegate.MODE_NIGHT_NO
                    : which == 2 ? AppCompatDelegate.MODE_NIGHT_YES
                    : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
                AppCompatDelegate.setDefaultNightMode(mode);
                if (values[which].equals(current)) showSettings();
            }).setNegativeButton("닫기", null).show();
    }

    private void chooseSlideInterval() {
        long[] values = {10_000L, 30_000L, 60_000L, 300_000L};
        String[] labels = {"10초", "30초", "1분", "5분"};
        int selected = 2;
        for (int i = 0; i < values.length; i++) if (values[i] == AppPrefs.slideMs(this)) selected = i;
        new AlertDialog.Builder(this).setTitle("사진 전환 간격")
            .setSingleChoiceItems(labels, selected, (d, which) -> {
                AppPrefs.get(this).edit().putLong(AppPrefs.KEY_SLIDE_MS, values[which]).apply();
                d.dismiss();
                if (frameMode) scheduleSlide(); else returnToCurrentPage();
            }).setNegativeButton("닫기", null).show();
    }

    private String monitorModeLabel() {
        return AppPrefs.alwaysOn(this) ? "항상 켜짐 (카메라 사용 안 함)" : "모션 감지 (화면 꺼짐 시 감지)";
    }

    private void chooseMonitorMode() {
        String[] labels = {"모션 감지 (화면 꺼짐 시 감지)", "항상 켜짐 (카메라 사용 안 함)"};
        String[] values = {"motion", "always"};
        int selected = AppPrefs.alwaysOn(this) ? 1 : 0;
        new AlertDialog.Builder(this).setTitle("동작 모드")
            .setSingleChoiceItems(labels, selected, (d, which) -> {
                AppPrefs.get(this).edit().putString(AppPrefs.KEY_MODE, values[which]).apply();
                d.dismiss();
                if (isMonitorServiceRunning()) {
                    try {
                        startService(new Intent(this, MotionMonitorService.class)
                            .setAction(MotionMonitorService.ACTION_START));
                    } catch (Exception ignored) { }
                }
                returnToCurrentPage();
            }).setNegativeButton("닫기", null).show();
    }

    private String photoScaleLabel() {
        return "crop".equals(AppPrefs.photoScale(this)) ? "화면 채우기 (가장자리 자름)" : "비율 유지 (전체 표시)";
    }

    private void choosePhotoScale() {
        String[] labels = {"비율 유지 (전체 표시)", "화면 채우기 (가장자리 자름)"};
        String[] values = {"fit", "crop"};
        String current = AppPrefs.photoScale(this);
        int selected = "crop".equals(current) ? 1 : 0;
        new AlertDialog.Builder(this).setTitle("사진 표시 방식")
            .setSingleChoiceItems(labels, selected, (d, which) -> {
                AppPrefs.get(this).edit().putString(AppPrefs.KEY_PHOTO_SCALE, values[which]).apply();
                d.dismiss();
                if (frameMode) showFrame(); else returnToCurrentPage();
            }).setNegativeButton("닫기", null).show();
    }

    private void chooseCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_LIST_REQUEST);
            return;
        }
        ArrayList<String> ids = cameraIds();
        if (ids.isEmpty()) { toast("사용 가능한 카메라가 없습니다. 카메라 권한을 확인하세요."); return; }
        ArrayList<String> options = new ArrayList<>();
        options.add("자동 (카메라 목록 순서)");
        for (String id : ids) options.add("카메라 ID " + id);
        String current = AppPrefs.cameraId(this);
        int selected = 0;
        for (int i = 0; i < ids.size(); i++) if (ids.get(i).equals(current)) selected = i + 1;
        new AlertDialog.Builder(this).setTitle("모션 감지 카메라")
            .setSingleChoiceItems(options.toArray(new String[0]), selected, (d, which) -> {
                AppPrefs.get(this).edit().putString(AppPrefs.KEY_CAMERA_ID,
                    which == 0 ? "AUTO" : ids.get(which - 1)).apply();
                d.dismiss();
                returnToCurrentPage();
            }).setNegativeButton("닫기", null).show();
    }

    private ArrayList<String> cameraIds() {
        ArrayList<String> ids = new ArrayList<>();
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            Collections.addAll(ids, manager.getCameraIdList());
        } catch (Exception ignored) { }
        return ids;
    }

    private void showSettings() {
        frameMode = false;
        shortcutMode = false;
        settingsMode = true;
        cancelSlide();
        clearWakeFlags();

        root = new FrameLayout(this);
        root.setBackgroundColor(bgColor());
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        root.addView(main, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(26));
        scroll.addView(page);
        main.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("설정", 26, primaryTextColor(), true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
        top.addView(title, titleParams);
        // Back button at the same top-right spot as the settings entry button.
        MaterialButton back = iconButton(getDrawable(R.drawable.ic_arrow_back), "뒤로 가기", 46);
        back.setOnClickListener(v -> showDashboard());
        top.addView(back);
        page.addView(top);
        TextView hint = text("항목을 눌러 원하는 값으로 바꾸세요.", 14, mutedTextColor(), false);
        hint.setPadding(dp(2), dp(8), 0, dp(14));
        page.addView(hint);

        addSettingRow(page, "동작 모드", monitorModeLabel(), this::chooseMonitorMode);
        addSettingRow(page, "사진 전환 간격", duration(AppPrefs.slideMs(this)), this::chooseSlideInterval);
        addSettingRow(page, "사진 표시 방식", photoScaleLabel(), this::choosePhotoScale);
        addSettingRow(page, "화면 테마", themeModeLabel(), this::chooseThemeMode);
        String camera = AppPrefs.cameraId(this);
        String cameraValue = "AUTO".equals(camera) ? "자동 · 카메라 목록 순서" : "카메라 ID " + camera;
        addSettingRow(page, "모션 감지 카메라", cameraValue, this::chooseCamera);
        addSettingRow(page, "빠른 실행 앱", AppPrefs.getList(this, AppPrefs.KEY_APPS).size() + "개 선택됨", this::showAppPicker);
        addSettingRow(page, "전자액자 사진 관리", "사진 선택 또는 전체 삭제", this::showPhotoOptions);
        if (isSideloadBuild()) {
            addSettingRow(page, "잠금화면에서 액자 열기", "전체 화면 알림 권한 설정", this::requestFullScreenIntentAccess);
        }
        addSettingRow(page, "개인정보 처리 안내", "카메라 영상은 저장하지 않습니다", () ->
            startActivity(new Intent(this, PrivacyPolicyActivity.class)));

        addPinnedMonitorButton(main);
        setContentView(root);
        configureSystemBars(false);
    }

    private void addSettingRow(LinearLayout page, String title, String value, Runnable action) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(16));
        card.setCardBackgroundColor(panelColor());
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(borderColor());
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 16, primaryTextColor(), true));
        TextView summary = text(value, 13, mutedTextColor(), false);
        summary.setPadding(0, dp(4), 0, 0);
        labels.addView(summary);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView arrow = text("›", 27, mutedTextColor(), false);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(24), -2));
        card.addView(row);
        card.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(9);
        page.addView(card, params);
    }

    private void returnToCurrentPage() {
        if (settingsMode) showSettings();
        else if (syncMonitorState()) showFrame();
        else showDashboard();
    }

    @Override public void onBackPressed() {
        if (demoMode) {
            leaveDemo();
            return;
        }
        boolean monitoring = syncMonitorState();
        if (frameMode) {
            if (monitoring) moveTaskToBack(true);
            else showDashboard();
            return;
        }
        if (shortcutMode) {
            if (monitoring) showFrame();
            else showDashboard();
            return;
        }
        if (settingsMode) {
            showDashboard();
            return;
        }
        super.onBackPressed();
    }

    private boolean isSideloadBuild() {
        return "sideload".equals(BuildConfig.FLAVOR);
    }

    private void requestFullScreenIntentAccess() {
        if (!isSideloadBuild()) return;
        if (Build.VERSION.SDK_INT < 34) {
            toast("이 Android 버전에서는 추가 권한 설정이 필요하지 않습니다.");
            return;
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && manager.canUseFullScreenIntent()) {
            toast("잠금화면 자동 표시가 허용되어 있습니다.");
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                .setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            toast("전체 화면 알림 권한 설정을 열지 못했습니다.");
        }
    }

    private void showPhotoOptions() {
        String[] items = {"사진 선택 / 교체", "사진 모두 지우기"};
        new AlertDialog.Builder(this).setTitle("전자액자 사진")
            .setItems(items, (d, which) -> {
                if (which == 0) choosePhotos();
                else {
                    AppPrefs.putList(this, AppPrefs.KEY_PHOTOS, new ArrayList<>());
                    if (frameMode) showFrame(); else returnToCurrentPage();
                }
            }).show();
    }

    private void askCameraAndStart() {
        ArrayList<String> permissions = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.CAMERA);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!permissions.isEmpty()) requestPermissions(permissions.toArray(new String[0]), CAMERA_REQUEST);
        else startMonitorService();
    }

    @Override public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                                      @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == CAMERA_LIST_REQUEST) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                chooseCamera();
            else toast("카메라 목록을 보려면 카메라 권한을 허용하세요.");
            return;
        }
        if (requestCode == CAMERA_REQUEST) {
            boolean cameraGranted = checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
            boolean notificationsGranted = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            if (!cameraGranted) toast("모션 감지를 위해 카메라 권한을 허용하세요.");
            else if (!notificationsGranted) toast("화면 깨우기 알림을 위해 알림 권한도 허용하세요.");
            else startMonitorService();
        }
    }

    private void startMonitorService() {
        lastServiceMessage = null;
        AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, true).apply();
        Intent intent = new Intent(this, MotionMonitorService.class)
            .setAction(MotionMonitorService.ACTION_START);
        boolean started = false;
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
            started = true;
            toast(AppPrefs.alwaysOn(this) ? "항상 켜짐을 시작했습니다." : "모션 감지를 시작했습니다.");
        } catch (Exception e) {
            AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
            toast("카메라 서비스를 시작하지 못했습니다. 권한을 확인하세요.");
        }
        if (started) {
            showFrame();
            if (!AppPrefs.alwaysOn(this)) maybePromptFullScreenIntent();
        } else showDashboard();
    }

    private void maybePromptFullScreenIntent() {
        if (!isSideloadBuild() || Build.VERSION.SDK_INT < 34) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null || manager.canUseFullScreenIntent()) return;
        new AlertDialog.Builder(this)
            .setTitle("전체 화면 알림 권한이 필요합니다")
            .setMessage("화면이 꺼진 상태에서 움직임을 감지하면 전자액자를 자동으로 띄우려면 '전체 화면 알림' 권한을 허용해야 합니다. 지금 설정할까요?")
            .setPositiveButton("설정 열기", (d, w) -> requestFullScreenIntentAccess())
            .setNegativeButton("나중에", null)
            .show();
    }

    private boolean isMonitorServiceRunning() {
        try {
            android.app.ActivityManager manager = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (manager == null) return false;
            for (android.app.ActivityManager.RunningServiceInfo info : manager.getRunningServices(Integer.MAX_VALUE)) {
                if (info.service != null && MotionMonitorService.class.getName().equals(info.service.getClassName())) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    // KEY_MONITOR only records that monitoring was requested. After a reboot
    // or process death the service is gone but the flag survives, which made
    // the UI claim monitoring was running. Reconcile the flag with reality
    // so entry screen and start/stop button always reflect the actual service.
    // (Camera FGS cannot be auto-started after boot on modern Android, so a
    // manual restart by tapping the start button is the expected flow.)
    private boolean syncMonitorState() {
        boolean requested = AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false);
        boolean running = requested && isMonitorServiceRunning();
        if (requested && !running) {
            AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
            lastServiceMessage = "모션 감지가 중지돼 있습니다. 다시 시작하려면 시작 버튼을 누르세요.";
        }
        return running;
    }

    private void stopMonitor() {
        AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
        stopService(new Intent(this, MotionMonitorService.class));
        toast(AppPrefs.alwaysOn(this) ? "항상 켜짐을 중지했습니다." : "모션 감지를 중지했습니다.");
        showDashboard();
    }

    private void refreshStatus() {
        if (statusView == null) return;
        boolean monitoring = isMonitorServiceRunning();
        boolean always = AppPrefs.alwaysOn(this);
        if (monitoring && always)
            statusView.setText("항상 켜짐 표시 중 · 카메라를 사용하지 않습니다");
        else if (monitoring && lastServiceMessage != null)
            statusView.setText(lastServiceMessage);
        else if (monitoring)
            statusView.setText("전자액자 표시 중 · 화면이 꺼지면 움직임을 감지해 다시 켭니다");
        else if (lastServiceMessage != null)
            statusView.setText(lastServiceMessage);
        else if (always)
            statusView.setText("대기 중 · 항상 켜짐으로 시작할 수 있습니다");
        else statusView.setText("대기 중 · 시작하면 화면이 꺼질 때 움직임을 감지해 다시 켭니다");
    }

    private void enterDemo() {
        demoMode = true;
        frameMode = false;
        shortcutMode = false;
        settingsMode = false;
        demoPaymentWaiting = false;
        cancelSlide();
        cancelDemoProcessing();
        stopDemoSerialWatchers();
        clearWakeFlags();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void leaveDemo() {
        cancelDemoProcessing();
        stopDemoSerialWatchers();
        stopDemoCardPolling();
        demoMode = false;
        demoPaymentWaiting = false;
        swipeKeyCount = 0;
        showDashboard();
    }

    private String money(int value) {
        return String.format(Locale.ROOT, "%,d원", value);
    }

    private int parseDemoPrice(String text) {
        try { return Integer.parseInt(text.trim()); } catch (Exception e) { return 0; }
    }

    private void loadDemoItems() {
        demoItems.clear();
        String raw = AppPrefs.get(this).getString(AppPrefs.KEY_DEMO_ITEMS, null);
        if (raw == null) {
            demoItems.add(new DemoItem("아이스 아메리카노", 4500, ""));
            demoItems.add(new DemoItem("카페라떼", 5000, ""));
            demoItems.add(new DemoItem("치즈케이크", 6500, ""));
            demoItems.add(new DemoItem("쿠키", 3000, ""));
            saveDemoItems();
            return;
        }
        for (String row : AppPrefs.getList(this, AppPrefs.KEY_DEMO_ITEMS)) {
            String[] p = row.split("\t", -1);
            if (p.length >= 2) demoItems.add(new DemoItem(p[0], parseDemoPrice(p[1]), p.length > 2 ? p[2] : ""));
        }
    }

    private void saveDemoItems() {
        // Catalog changed: any in-progress order no longer matches, start over.
        clearDemoCart();
        ArrayList<String> rows = new ArrayList<>();
        for (DemoItem item : demoItems) {
            String safeName = item.name.replace("\t", " ").replace("\n", " ");
            rows.add(safeName + "\t" + item.price + "\t" + item.image);
        }
        AppPrefs.putList(this, AppPrefs.KEY_DEMO_ITEMS, rows);
    }

    private void cancelDemoProcessing() {
        if (demoProcessingTask != null) ui.removeCallbacks(demoProcessingTask);
    }

    private void showDemoShop() {
        enterDemo();
        loadDemoItems();
        recomputeDemoTotal();
        demoTotalView = null;
        demoPayButton = null;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(14));
        page.setBackgroundColor(bgColor());

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(text("주문", 26, primaryTextColor(), true), new LinearLayout.LayoutParams(0, -2, 1f));
        MaterialButton edit = button("상품 편집", tonalColor(), accentColor(), 44);
        edit.setOnClickListener(v -> showDemoEdit());
        top.addView(edit);
        page.addView(top);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(4), dp(8), dp(4), dp(4));
        scroll.addView(grid);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        if (demoItems.isEmpty()) {
            TextView empty = text("등록된 상품이 없습니다.\n상품 편집에서 추가하세요.", 17, mutedTextColor(), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(36), 0, 0);
            grid.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else {
            int columns = demoItems.size() == 1 ? 1 : 2;
            LinearLayout row = null;
            for (int i = 0; i < demoItems.size(); i++) {
                if (i % columns == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
                    if (i > 0) rowParams.topMargin = dp(8);
                    grid.addView(row, rowParams);
                }
                MaterialCardView tile = makeDemoTile(demoItems.get(i));
                LinearLayout.LayoutParams tileParams = weight();
                if (i % columns == 1) tileParams.leftMargin = dp(8);
                row.addView(tile, tileParams);
            }
            if (columns == 2 && demoItems.size() % 2 == 1 && row != null) {
                View spacer = new View(this);
                LinearLayout.LayoutParams spacerParams = weight();
                spacerParams.leftMargin = dp(8);
                row.addView(spacer, spacerParams);
            }
        }

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(-1, -2);
        bottomParams.topMargin = dp(6);
        demoTotalView = text(demoTotalLabel(), 20, primaryTextColor(), true);
        demoTotalView.setGravity(Gravity.CENTER);
        bottom.addView(demoTotalView);
        demoPayButton = button("주문 내역 보기", accentColor(), bgColor(), 62);
        demoPayButton.setTextSize(19);
        demoPayButton.setOnClickListener(v -> {
            if (demoTotal > 0) showDemoOrder();
            else toast("상품을 선택하세요.");
        });
        LinearLayout.LayoutParams payParams = new LinearLayout.LayoutParams(-1, -2);
        payParams.topMargin = dp(8);
        bottom.addView(demoPayButton, payParams);
        page.addView(bottom, bottomParams);

        setContentView(page);
        configureSystemBars(true);
        updateDemoBar();
    }

    private View demoThumb(DemoItem item) {
        if (item.image != null && !item.image.isEmpty()) {
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            try {
                image.setImageURI(Uri.parse(item.image));
                return image;
            } catch (Exception ignored) { }
        }
        TextView placeholder = text(item.name.isEmpty() ? "?" : item.name.substring(0, 1),
            30, accentColor(), true);
        placeholder.setGravity(Gravity.CENTER);
        return placeholder;
    }

    private MaterialCardView makeDemoTile(DemoItem item) {
        MaterialCardView tile = new MaterialCardView(this);
        tile.setRadius(dp(16));
        tile.setCardBackgroundColor(panelColor());
        tile.setStrokeWidth(dp(1));
        tile.setStrokeColor(borderColor());
        tile.setMinimumHeight(dp(132));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setRippleColor(android.content.res.ColorStateList.valueOf(0x33ffffff));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(10), dp(10), dp(10), dp(10));
        content.addView(demoThumb(item), new LinearLayout.LayoutParams(-1, dp(62)));
        TextView name = text(item.name, 16, primaryTextColor(), true);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
        nameParams.topMargin = dp(6);
        content.addView(name, nameParams);
        TextView price = text(money(item.price), 17, accentColor(), true);
        price.setGravity(Gravity.CENTER);
        content.addView(price);
        TextView badge = text("", 15, accentColor(), true);
        badge.setGravity(Gravity.CENTER);
        int initialQty = demoCartQty(item);
        badge.setVisibility(initialQty > 0 ? View.VISIBLE : View.GONE);
        if (initialQty > 0) badge.setText("×" + initialQty + " 선택됨");
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-1, -2);
        badgeParams.topMargin = dp(2);
        content.addView(badge, badgeParams);
        tile.addView(content, new FrameLayout.LayoutParams(-1, -1));
        tile.setOnClickListener(v -> {
            demoCartAdd(item, 1);
            int qty = demoCartQty(item);
            badge.setVisibility(qty > 0 ? View.VISIBLE : View.GONE);
            badge.setText(qty > 0 ? "×" + qty + " 선택됨" : "");
            updateDemoBar();
        });
        return tile;
    }

    private int demoCartQty(DemoItem item) {
        Integer qty = demoCart.get(item.name);
        return qty == null ? 0 : qty;
    }

    private int demoCartCount() {
        int count = 0;
        for (int qty : demoCart.values()) count += qty;
        return count;
    }

    private String demoTotalLabel() {
        return "합계 " + money(demoTotal) + " · " + demoCartCount() + "개";
    }

    private void demoCartAdd(DemoItem item, int delta) {
        int qty = demoCartQty(item) + delta;
        if (qty <= 0) demoCart.remove(item.name);
        else demoCart.put(item.name, qty);
        recomputeDemoTotal();
    }

    private void recomputeDemoTotal() {
        demoTotal = 0;
        java.util.Iterator<java.util.Map.Entry<String, Integer>> it = demoCart.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<String, Integer> entry = it.next();
            DemoItem match = null;
            for (DemoItem item : demoItems) {
                if (item.name.equals(entry.getKey())) { match = item; break; }
            }
            if (match == null) it.remove();
            else demoTotal += match.price * entry.getValue();
        }
    }

    private void clearDemoCart() {
        demoCart.clear();
        demoTotal = 0;
    }

    private void updateDemoBar() {
        if (demoTotalView != null) demoTotalView.setText(demoTotalLabel());
        if (demoPayButton != null) {
            demoPayButton.setEnabled(demoTotal > 0);
            demoPayButton.setAlpha(demoTotal > 0 ? 1f : 0.45f);
        }
    }

    private void showDemoOrder() {
        enterDemo();
        loadDemoItems();
        recomputeDemoTotal();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(14));
        page.setBackgroundColor(bgColor());

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton back = iconButton(getDrawable(R.drawable.ic_arrow_back), "주문으로 돌아가기", 46);
        back.setOnClickListener(v -> showDemoShop());
        top.addView(back);
        TextView title = text("주문 내역", 26, primaryTextColor(), true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
        titleParams.leftMargin = dp(8);
        top.addView(title, titleParams);
        page.addView(top);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(4), dp(10), dp(4), dp(4));
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        int shown = 0;
        for (DemoItem item : demoItems) {
            int qty = demoCartQty(item);
            if (qty <= 0) continue;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            android.graphics.drawable.GradientDrawable rowBg = new android.graphics.drawable.GradientDrawable();
            rowBg.setColor(panelColor());
            rowBg.setCornerRadius(dp(14));
            rowBg.setStroke(dp(1), borderColor());
            row.setBackground(rowBg);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            if (shown > 0) rowParams.topMargin = dp(8);
            shown++;

            row.addView(demoThumb(item), new LinearLayout.LayoutParams(dp(52), dp(52)));

            LinearLayout middle = new LinearLayout(this);
            middle.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams middleParams = new LinearLayout.LayoutParams(0, -2, 1f);
            middleParams.leftMargin = dp(10);
            row.addView(middle, middleParams);
            TextView name = text(item.name, 17, primaryTextColor(), true);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            middle.addView(name);
            middle.addView(text(money(item.price) + " / 개", 13, mutedTextColor(), false));

            LinearLayout stepper = new LinearLayout(this);
            stepper.setOrientation(LinearLayout.HORIZONTAL);
            stepper.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams stepperParams = new LinearLayout.LayoutParams(-1, -2);
            stepperParams.topMargin = dp(6);
            middle.addView(stepper, stepperParams);
            MaterialButton minus = button("-", tonalColor(), primaryTextColor(), 44);
            minus.setTextSize(20);
            minus.setOnClickListener(v -> { demoCartAdd(item, -1); showDemoOrder(); });
            stepper.addView(minus, new LinearLayout.LayoutParams(dp(48), dp(44)));
            TextView qtyView = text(String.valueOf(qty), 18, primaryTextColor(), true);
            qtyView.setGravity(Gravity.CENTER);
            stepper.addView(qtyView, new LinearLayout.LayoutParams(dp(44), -2));
            MaterialButton plus = button("+", tonalColor(), primaryTextColor(), 44);
            plus.setTextSize(20);
            plus.setOnClickListener(v -> { demoCartAdd(item, 1); showDemoOrder(); });
            stepper.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(44)));

            TextView lineTotal = text(money(item.price * qty), 17, accentColor(), true);
            lineTotal.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            LinearLayout.LayoutParams lineTotalParams = new LinearLayout.LayoutParams(dp(84), -2);
            lineTotalParams.leftMargin = dp(8);
            row.addView(lineTotal, lineTotalParams);

            list.addView(row, rowParams);
        }

        if (shown == 0) {
            TextView empty = text("선택한 상품이 없습니다.\n주문 화면에서 상품을 담아 주세요.", 17, mutedTextColor(), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(36), 0, 0);
            list.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        }

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(-1, -2);
        bottomParams.topMargin = dp(6);
        TextView summary = text("총 " + demoCartCount() + "개 · 합계 " + money(demoTotal), 20, primaryTextColor(), true);
        summary.setGravity(Gravity.CENTER);
        bottom.addView(summary);
        MaterialButton more = button("계속 주문하기", tonalColor(), primaryTextColor(), 54);
        more.setTextSize(17);
        more.setOnClickListener(v -> showDemoShop());
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(-1, -2);
        moreParams.topMargin = dp(8);
        bottom.addView(more, moreParams);
        MaterialButton pay = button("결제하기", accentColor(), bgColor(), 62);
        pay.setTextSize(19);
        pay.setEnabled(demoTotal > 0);
        pay.setAlpha(demoTotal > 0 ? 1f : 0.45f);
        pay.setOnClickListener(v -> {
            if (demoTotal > 0) showDemoPayment();
            else toast("상품을 선택하세요.");
        });
        LinearLayout.LayoutParams payParams = new LinearLayout.LayoutParams(-1, -2);
        payParams.topMargin = dp(8);
        bottom.addView(pay, payParams);
        page.addView(bottom, bottomParams);

        setContentView(page);
        configureSystemBars(true);
    }

    private void showDemoPayment() {
        enterDemo();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setPadding(dp(24), dp(16), dp(24), dp(16));
        page.setBackgroundColor(bgColor());

        TextView title = text("결제하기", 26, primaryTextColor(), true);
        title.setGravity(Gravity.CENTER);
        page.addView(title);
        TextView total = text(money(demoTotal), 40, primaryTextColor(), true);
        total.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams totalParams = new LinearLayout.LayoutParams(-1, -2);
        totalParams.topMargin = dp(10);
        page.addView(total, totalParams);
        TextView sub = text("결제 수단을 선택해 주세요", 15, mutedTextColor(), false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(6);
        page.addView(sub, subParams);

        MaterialCardView cardTile = makeMethodTile("신용카드", "IC · MS 카드", cardIconView(), () -> {
            demoSelectedMethod = "카드";
            showDemoReaderWait();
        });
        LinearLayout.LayoutParams cardTileParams = new LinearLayout.LayoutParams(-1, -2);
        cardTileParams.topMargin = dp(20);
        page.addView(cardTile, cardTileParams);

        setContentView(page);
        configureSystemBars(true);
    }

    private MaterialCardView makeMethodTile(String title, String sub, View icon, Runnable action) {
        MaterialCardView tile = new MaterialCardView(this);
        tile.setRadius(dp(18));
        tile.setCardBackgroundColor(tonalColor());
        tile.setMinimumHeight(dp(118));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setRippleColor(android.content.res.ColorStateList.valueOf(0x33ffffff));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(22), dp(18), dp(22), dp(18));

        FrameLayout iconBox = new FrameLayout(this);
        FrameLayout.LayoutParams iconIconParams = new FrameLayout.LayoutParams(-2, -2);
        iconIconParams.gravity = Gravity.CENTER;
        iconBox.addView(icon, iconIconParams);
        row.addView(iconBox, new LinearLayout.LayoutParams(dp(96), dp(72)));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 24, primaryTextColor(), true));
        TextView subView = text(sub, 15, mutedTextColor(), false);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(4);
        labels.addView(subView, subParams);
        LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        labelsParams.leftMargin = dp(14);
        row.addView(labels, labelsParams);

        TextView arrow = text("›", 30, mutedTextColor(), false);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(24), -2));

        tile.addView(row, new FrameLayout.LayoutParams(-1, -1));
        tile.setOnClickListener(v -> action.run());
        return tile;
    }

    private View cardIconView() {
        FrameLayout frame = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(accentColor());
        bg.setCornerRadius(dp(8));
        frame.setBackground(bg);
        View stripe = new View(this);
        stripe.setBackgroundColor(Color.BLACK);
        FrameLayout.LayoutParams stripeParams = new FrameLayout.LayoutParams(-1, dp(10));
        stripeParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        frame.addView(stripe, stripeParams);
        View chip = new View(this);
        chip.setBackgroundColor(Color.rgb(232, 200, 106));
        FrameLayout.LayoutParams chipParams = new FrameLayout.LayoutParams(dp(26), dp(19));
        chipParams.gravity = Gravity.BOTTOM | Gravity.START;
        chipParams.leftMargin = dp(10);
        chipParams.bottomMargin = dp(10);
        frame.addView(chip, chipParams);
        View line1 = new View(this);
        line1.setBackgroundColor(Color.argb(200, 255, 255, 255));
        FrameLayout.LayoutParams line1Params = new FrameLayout.LayoutParams(dp(36), dp(5));
        line1Params.gravity = Gravity.BOTTOM | Gravity.START;
        line1Params.leftMargin = dp(44);
        line1Params.bottomMargin = dp(20);
        frame.addView(line1, line1Params);
        View line2 = new View(this);
        line2.setBackgroundColor(Color.argb(160, 255, 255, 255));
        FrameLayout.LayoutParams line2Params = new FrameLayout.LayoutParams(dp(26), dp(5));
        line2Params.gravity = Gravity.BOTTOM | Gravity.START;
        line2Params.leftMargin = dp(44);
        line2Params.bottomMargin = dp(10);
        frame.addView(line2, line2Params);
        frame.setLayoutParams(new FrameLayout.LayoutParams(dp(84), dp(56)));
        return frame;
    }

    private void showDemoReaderWait() {
        enterDemo();
        demoPaymentWaiting = true;
        swipeKeyCount = 0;
        lastSwipeKeyAt = 0;
        boolean mobile = !"카드".equals(demoSelectedMethod);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setPadding(dp(24), dp(16), dp(24), dp(16));
        page.setBackgroundColor(bgColor());

        TextView label = text(mobile ? demoSelectedMethod + " 결제" : "카드 결제", 15, mutedTextColor(), false);
        label.setGravity(Gravity.CENTER);
        page.addView(label);
        TextView total = text(money(demoTotal), 40, primaryTextColor(), true);
        total.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams totalParams = new LinearLayout.LayoutParams(-1, -2);
        totalParams.topMargin = dp(8);
        page.addView(total, totalParams);
        demoWaitHintView = text(mobile ? "휴대폰을 리더기에 대주세요" : "카드를 넣어주세요", 18, primaryTextColor(), true);
        demoWaitHintView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = dp(16);
        page.addView(demoWaitHintView, hintParams);

        LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(-1, dp(170));
        slotParams.topMargin = dp(18);
        page.addView(makeReaderSlot(mobile), slotParams);

        TextView hint2 = text(mobile ? "휴대폰을 탭하거나 오른쪽으로 밀어보세요"
            : "IC 카드는 빼고 다시 꽂거나, 오른쪽으로 밀어 긁어주세요", 13, mutedTextColor(), false);
        hint2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hint2Params = new LinearLayout.LayoutParams(-1, -2);
        hint2Params.topMargin = dp(14);
        page.addView(hint2, hint2Params);

        setContentView(page);
        configureSystemBars(true);
        startDemoCardPolling();
    }

    private LinearLayout makeReaderSlot(boolean mobile) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        MaterialCardView track = new MaterialCardView(this);
        track.setRadius(dp(14));
        track.setCardBackgroundColor(Color.rgb(43, 47, 54));
        track.setMinimumHeight(dp(120));
        FrameLayout trackContent = new FrameLayout(this);
        trackContent.setPadding(dp(12), dp(8), dp(12), dp(8));

        final MaterialCardView mock = new MaterialCardView(this);
        mock.setRadius(dp(10));
        mock.setCardBackgroundColor(mobile ? Color.rgb(30, 32, 38) : accentColor());
        mock.setClickable(true);
        FrameLayout mockContent = new FrameLayout(this);
        mockContent.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (mobile) {
            TextView phoneText = text("휴대폰", 16, Color.WHITE, true);
            FrameLayout.LayoutParams phoneParams = new FrameLayout.LayoutParams(-2, -2);
            phoneParams.gravity = Gravity.CENTER;
            mockContent.addView(phoneText, phoneParams);
        } else {
            View stripe = new View(this);
            stripe.setBackgroundColor(Color.BLACK);
            FrameLayout.LayoutParams stripeParams = new FrameLayout.LayoutParams(-1, dp(10));
            stripeParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            mockContent.addView(stripe, stripeParams);
            View chip = new View(this);
            chip.setBackgroundColor(Color.rgb(232, 200, 106));
            FrameLayout.LayoutParams chipParams = new FrameLayout.LayoutParams(dp(40), dp(28));
            chipParams.gravity = Gravity.BOTTOM | Gravity.START;
            mockContent.addView(chip, chipParams);
            TextView cardText = text("CARD", 15, Color.WHITE, true);
            FrameLayout.LayoutParams cardTextParams = new FrameLayout.LayoutParams(-2, -2);
            cardTextParams.gravity = Gravity.BOTTOM | Gravity.END;
            mockContent.addView(cardText, cardTextParams);
        }
        mock.addView(mockContent, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams mockParams = new FrameLayout.LayoutParams(
            mobile ? dp(120) : dp(190), dp(92));
        mockParams.gravity = Gravity.CENTER;
        trackContent.addView(mock, mockParams);
        track.addView(trackContent, new FrameLayout.LayoutParams(-1, -1));

        final float[] startX = {0f};
        final float[] startY = {0f};
        mock.setOnTouchListener((view, event) -> {
            View parent = (View) view.getParent();
            float maxX = Math.max(0f, (parent.getWidth() - view.getWidth()) / 2f - dp(12));
            float maxY = Math.max(0f, (parent.getHeight() - view.getHeight()) / 2f - dp(8));
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX[0] = event.getRawX();
                    startY[0] = event.getRawY();
                    view.animate().cancel();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - startX[0];
                    float dy = event.getRawY() - startY[0];
                    view.setTranslationX(Math.max(0f, Math.min(dx, maxX)));
                    view.setTranslationY(Math.max(0f, Math.min(dy, maxY)));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float movedX = view.getTranslationX();
                    float movedY = view.getTranslationY();
                    boolean dragged = movedX > dp(24) || movedY > dp(24);
                    if (mobile) {
                        if (!dragged || movedX > maxX * 0.4f || movedY > maxY * 0.4f) {
                            startDemoProcessing(demoSelectedMethod);
                        } else {
                            view.animate().translationX(0f).translationY(0f).setDuration(200).start();
                        }
                    } else if (movedX > maxX * 0.55f || movedY > maxY * 0.55f) {
                        startDemoProcessing(demoSelectedMethod);
                    } else {
                        view.animate().translationX(0f).translationY(0f).setDuration(200).start();
                    }
                    return true;
                default:
                    return false;
            }
        });
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(-1, dp(120));
        box.addView(track, trackParams);
        return box;
    }

    private void onCardDetectedSignal() {
        // IC-card presence signal is only valid for the card method.
        if (!demoPaymentWaiting || !"카드".equals(demoSelectedMethod)) return;
        if (demoWaitHintView != null) demoWaitHintView.setText("카드가 감지되었습니다");
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 100);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
        } catch (Exception ignored) { }
        demoProcessingTask = () -> startDemoProcessing(demoSelectedMethod);
        ui.postDelayed(demoProcessingTask, 700);
    }

    private long readCardEventTs(String name, long lastSeen) {
        try {
            java.io.File file = new java.io.File(getFilesDir(), name);
            if (!file.exists()) return 0;
            FileInputStream input = new FileInputStream(file);
            byte[] buffer = new byte[64];
            int read = input.read(buffer);
            input.close();
            if (read <= 0) return 0;
            long ts = Long.parseLong(new String(buffer, 0, read).trim());
            if (ts != lastSeen) Log.i("TossDemo", name + " ts=" + ts);
            return ts;
        } catch (Exception e) {
            Log.i("TossDemo", name + " read failed: " + e);
            return 0;
        }
    }

    private void startDemoCardPolling() {
        stopDemoCardPolling();
        lastCardEventSeen = readCardEventTs("card_event.txt", 0);
        lastCardEventMsSeen = readCardEventTs("card_event_ms.txt", 0);
        demoPollTask = new Runnable() {
            @Override public void run() {
                if (!demoPaymentWaiting) return;
                long ts = readCardEventTs("card_event.txt", lastCardEventSeen);
                if (ts > lastCardEventSeen) {
                    lastCardEventSeen = ts;
                    onCardDetectedSignal();
                    return;
                }
                long tsMs = readCardEventTs("card_event_ms.txt", lastCardEventMsSeen);
                if (tsMs > lastCardEventMsSeen) {
                    lastCardEventMsSeen = tsMs;
                    onCardDetectedSignal();
                    return;
                }
                ui.postDelayed(this, 500);
            }
        };
        ui.postDelayed(demoPollTask, 500);
    }

    private void stopDemoCardPolling() {
        if (demoPollTask != null) ui.removeCallbacks(demoPollTask);
    }

    private void startDemoSerialWatchers() {
        stopDemoSerialWatchers();
        demoSerialRunning = true;
        String[] paths = {"/dev/ttyS3", "/dev/ttyS5", "/dev/ttyS6"};
        for (String path : paths) {
            Thread thread = new Thread(() -> watchSerialPath(path));
            synchronized (demoSerialThreads) {
                demoSerialThreads.add(thread);
            }
            thread.start();
        }
    }

    private void stopDemoSerialWatchers() {
        demoSerialRunning = false;
        synchronized (demoSerialStreams) {
            for (InputStream stream : demoSerialStreams) {
                try { stream.close(); } catch (Exception ignored) { }
            }
            demoSerialStreams.clear();
        }
        synchronized (demoSerialThreads) {
            demoSerialThreads.clear();
        }
    }

    private void watchSerialPath(String path) {
        InputStream input = null;
        try {
            input = new FileInputStream(path);
            synchronized (demoSerialStreams) {
                demoSerialStreams.add(input);
            }
            byte[] buffer = new byte[64];
            Log.i("TossDemo", "serial open ok: " + path);
            while (demoSerialRunning) {
                int read = input.read(buffer);
                if (read > 0) {
                    Log.i("TossDemo", "serial bytes=" + read + " path=" + path);
                    Arrays.fill(buffer, (byte) 0);
                    runOnUiThread(() -> startDemoProcessing(demoSelectedMethod));
                    break;
                }
                if (read < 0) break;
            }
        } catch (Exception e) {
            Log.i("TossDemo", "serial open/read failed: " + path + " " + e);
        } finally {
            if (input != null) {
                try { input.close(); } catch (Exception ignored) { }
            }
        }
    }

    private void startDemoProcessing(String method) {
        if (!demoMode || !demoPaymentWaiting) return;
        demoPaymentWaiting = false;
        cancelDemoProcessing();
        stopDemoSerialWatchers();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setPadding(dp(24), dp(16), dp(24), dp(16));
        page.setBackgroundColor(bgColor());

        ProgressBar bar = new ProgressBar(this);
        bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accentColor()));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(dp(72), dp(72));
        barParams.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(bar, barParams);
        TextView title = text("결제 처리 중입니다...", 24, primaryTextColor(), true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(20);
        page.addView(title, titleParams);
        TextView sub = text(method + " · " + money(demoTotal), 16, mutedTextColor(), false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(8);
        page.addView(sub, subParams);

        final int amount = demoTotal;
        demoProcessingTask = () -> {
            if (demoMode) showDemoComplete(method, amount);
        };
        ui.postDelayed(demoProcessingTask, 1800);
        setContentView(page);
        configureSystemBars(true);
    }

    private void addDemoHistory(String method, int amount) {
        String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA)
            .format(new java.util.Date());
        ArrayList<String> rows = AppPrefs.getList(this, AppPrefs.KEY_DEMO_HISTORY);
        rows.add(0, ts + "\t" + method + "\t" + amount + "\t완료");
        AppPrefs.putList(this, AppPrefs.KEY_DEMO_HISTORY, rows);
    }

    private void showDemoComplete(String method, int amount) {
        enterDemo();
        addDemoHistory(method, amount);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setPadding(dp(24), dp(16), dp(24), dp(16));
        page.setBackgroundColor(bgColor());

        TextView check = text("✓", 84, accentColor(), true);
        check.setGravity(Gravity.CENTER);
        page.addView(check);
        TextView title = text("결제가 완료되었습니다", 28, primaryTextColor(), true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(10);
        page.addView(title, titleParams);
        TextView sub = text(method + " · " + money(amount), 17, mutedTextColor(), false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(8);
        page.addView(sub, subParams);
        MaterialButton again = button("처음으로", accentColor(), bgColor(), 62);
        again.setTextSize(19);
        again.setOnClickListener(v -> {
            clearDemoCart();
            showDemoShop();
        });
        LinearLayout.LayoutParams againParams = new LinearLayout.LayoutParams(-1, -2);
        againParams.topMargin = dp(28);
        againParams.leftMargin = dp(24);
        againParams.rightMargin = dp(24);
        page.addView(again, againParams);

        setContentView(page);
        configureSystemBars(true);
    }

    private void showDemoEdit() {
        enterDemo();
        loadDemoItems();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(14));
        page.setBackgroundColor(bgColor());

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton back = iconButton(getDrawable(R.drawable.ic_arrow_back), "뒤로 가기", 46);
        back.setOnClickListener(v -> showDemoShop());
        top.addView(back);
        TextView title = text("상품 관리", 26, primaryTextColor(), true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
        titleParams.leftMargin = dp(14);
        top.addView(title, titleParams);
        page.addView(top);

        MaterialButton exit = button("초기화면으로 나가기", accentColor(), bgColor(), 54);
        exit.setOnClickListener(v -> leaveDemo());
        LinearLayout.LayoutParams exitParams = new LinearLayout.LayoutParams(-1, -2);
        exitParams.topMargin = dp(14);
        page.addView(exit, exitParams);

        MaterialButton add = button("＋ 상품 추가", tonalColor(), primaryTextColor(), 54);
        add.setOnClickListener(v -> showDemoAddDialog());
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(-1, -2);
        addParams.topMargin = dp(8);
        page.addView(add, addParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(4), dp(10), dp(4), dp(4));
        scroll.addView(list);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        scrollParams.topMargin = dp(6);
        page.addView(scroll, scrollParams);

        if (demoItems.isEmpty()) {
            TextView empty = text("등록된 상품이 없습니다.", 16, mutedTextColor(), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(30), 0, 0);
            list.addView(empty);
        }
        for (int i = 0; i < demoItems.size(); i++) {
            final int index = i;
            DemoItem item = demoItems.get(i);
            MaterialCardView row = new MaterialCardView(this);
            row.setRadius(dp(14));
            row.setCardBackgroundColor(panelColor());
            row.setStrokeWidth(dp(1));
            row.setStrokeColor(borderColor());
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            rowBox.setGravity(Gravity.CENTER_VERTICAL);
            rowBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            rowBox.addView(demoThumb(item), new LinearLayout.LayoutParams(dp(48), dp(48)));
            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(item.name, 16, primaryTextColor(), true));
            labels.addView(text(money(item.price), 14, mutedTextColor(), false));
            LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1f);
            labelsParams.leftMargin = dp(12);
            rowBox.addView(labels, labelsParams);
            MaterialButton del = button("삭제", tonalColor(), accentColor(), 44);
            del.setMinWidth(dp(64));
            del.setOnClickListener(v -> {
                demoItems.remove(index);
                saveDemoItems();
                showDemoEdit();
            });
            rowBox.addView(del);
            row.addView(rowBox);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rowParams.topMargin = dp(8);
            list.addView(row, rowParams);
        }

        TextView historyTitle = text("결제 기록", 18, primaryTextColor(), true);
        LinearLayout.LayoutParams historyTitleParams = new LinearLayout.LayoutParams(-1, -2);
        historyTitleParams.topMargin = dp(16);
        list.addView(historyTitle, historyTitleParams);
        ArrayList<String> history = AppPrefs.getList(this, AppPrefs.KEY_DEMO_HISTORY);
        if (history.isEmpty()) {
            TextView empty = text("아직 결제 기록이 없습니다.", 14, mutedTextColor(), false);
            LinearLayout.LayoutParams emptyParams = new LinearLayout.LayoutParams(-1, -2);
            emptyParams.topMargin = dp(8);
            list.addView(empty, emptyParams);
        } else {
            for (String row : history) {
                String[] p = row.split("\t", -1);
                String label = p.length >= 4
                    ? p[0] + " · " + p[1] + " · " + money(parseDemoPrice(p[2])) + " · " + p[3]
                    : row;
                TextView rowView = text(label, 14, primaryTextColor(), false);
                rowView.setPadding(dp(4), dp(6), dp(4), dp(6));
                list.addView(rowView);
            }
            MaterialButton clear = button("결제 기록 지우기", tonalColor(), accentColor(), 44);
            clear.setOnClickListener(v -> {
                AppPrefs.putList(this, AppPrefs.KEY_DEMO_HISTORY, new ArrayList<>());
                showDemoEdit();
            });
            LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(-1, -2);
            clearParams.topMargin = dp(8);
            list.addView(clear, clearParams);
        }

        setContentView(page);
        configureSystemBars(false);
    }

    private void resetPendingItem() {
        pendingItemName = "";
        pendingItemPrice = 0;
        pendingItemImage = "";
    }

    private void showDemoAddDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(6), dp(18), dp(2));
        EditText nameEt = new EditText(this);
        nameEt.setHint("상품명");
        nameEt.setSingleLine(true);
        nameEt.setText(pendingItemName);
        form.addView(nameEt);
        EditText priceEt = new EditText(this);
        priceEt.setHint("가격(원)");
        priceEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        priceEt.setSingleLine(true);
        if (pendingItemPrice > 0) priceEt.setText(String.valueOf(pendingItemPrice));
        LinearLayout.LayoutParams priceParams = new LinearLayout.LayoutParams(-1, -2);
        priceParams.topMargin = dp(8);
        form.addView(priceEt, priceParams);
        TextView imageLabel = text(pendingItemImage.isEmpty() ? "이미지 없음" : "이미지 선택됨",
            14, mutedTextColor(), false);
        LinearLayout.LayoutParams imageLabelParams = new LinearLayout.LayoutParams(-1, -2);
        imageLabelParams.topMargin = dp(10);
        form.addView(imageLabel, imageLabelParams);
        MaterialButton imageButton = button("이미지 선택", tonalColor(), primaryTextColor(), 48);
        final AlertDialog[] dialogHolder = new AlertDialog[1];
        imageButton.setOnClickListener(v -> {
            pendingItemName = nameEt.getText().toString();
            pendingItemPrice = parseDemoPrice(priceEt.getText().toString());
            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
            launchDemoImagePicker();
        });
        LinearLayout.LayoutParams imageBtnParams = new LinearLayout.LayoutParams(-1, -2);
        imageBtnParams.topMargin = dp(8);
        form.addView(imageButton, imageBtnParams);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle("상품 추가")
            .setView(form)
            .setPositiveButton("저장", (d, which) -> {
                String name = nameEt.getText().toString().trim();
                if (name.isEmpty()) {
                    toast("상품명을 입력하세요.");
                    resetPendingItem();
                    return;
                }
                demoItems.add(new DemoItem(name, parseDemoPrice(priceEt.getText().toString()), pendingItemImage));
                saveDemoItems();
                resetPendingItem();
                showDemoEdit();
            })
            .setNegativeButton("취소", (d, which) -> resetPendingItem());
        dialogHolder[0] = builder.show();
    }

    private void launchDemoImagePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, DEMO_IMAGE_REQUEST); }
        catch (Exception e) { toast("이미지 선택기를 열 수 없습니다."); }
    }

    private MaterialButton button(String label, int background, int foreground, int height) {
        MaterialButton button = new MaterialButton(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(foreground);
        button.setCornerRadius(dp(18));
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(background));
        // Buttons are filled/tonal, unlike outlined status cards: no stroke or shadow.
        button.setStrokeWidth(0);
        button.setElevation(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(dp(height));
        button.setMinimumHeight(dp(height));
        return button;
    }

    // Tonal surface for secondary (action) buttons: accent-tinted fill, no border.
    private int tonalColor() {
        return blendColor(accentColor(), panelColor(), 0.14f);
    }

    // Square tonal icon button with the icon centered in both axes.
    private MaterialButton iconButton(Drawable icon, String description, int heightDp) {
        MaterialButton button = button("", tonalColor(), primaryTextColor(), heightDp);
        if (icon != null) {
            button.setIcon(icon);
            button.setIconTint(android.content.res.ColorStateList.valueOf(iconForegroundColor()));
        }
        button.setIconSize(dp(24));
        button.setIconPadding(0);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(description);
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        return button;
    }

    // Explicit icon tint per theme mode so icons stay visible on tonal buttons
    // in both light (dark icon) and dark (light icon) modes.
    private int iconForegroundColor() {
        boolean dark;
        String mode = AppPrefs.themeMode(this);
        if ("light".equals(mode)) dark = false;
        else if ("dark".equals(mode)) dark = true;
        else dark = (getResources().getConfiguration().uiMode
            & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        return dark ? Color.parseColor("#F4F8FC") : Color.parseColor("#1A1C1E");
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        return view;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, -2, 1f);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String duration(long millis) {
        return millis < 60_000L ? millis / 1000L + "초" : millis / 60_000L + "분";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
