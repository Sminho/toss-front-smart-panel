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
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.app.AppCompatActivity;
import androidx.palette.graphics.Palette;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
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
        if (ACTION_FRAME_WAKE.equals(getIntent().getAction())) showFrame();
        else if (state != null && state.getBoolean("settings_mode")
                && !AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) showSettings();
        else if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) showFrame();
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
        if (ACTION_FRAME_WAKE.equals(intent.getAction())) showFrame();
        else if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) showFrame();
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
        if (!AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false) && (frameMode || shortcutMode)) {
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
        if (receiverRegistered) {
            try { unregisterReceiver(statusReceiver); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (frameMode && event.getAction() == MotionEvent.ACTION_DOWN) {
            showShortcutPage();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private void showDashboard() {
        frameMode = false;
        shortcutMode = false;
        settingsMode = false;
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

        addPinnedMonitorButton(main);

        setContentView(root);
        configureSystemBars(false);
        refreshStatus();
    }

    private void addPinnedMonitorButton(LinearLayout parent) {
        boolean monitoring = AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false);
        boolean always = AppPrefs.alwaysOn(this);
        MaterialButton monitor = button(
            monitoring ? (always ? "항상 켜짐 중지" : "모션 감지 중지")
                : (always ? "항상 켜짐 시작" : "모션 감지 시작"), accentColor(), bgColor(), 62);
        monitor.setTextSize(19);
        monitor.setOnClickListener(v -> {
            if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) stopMonitor();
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
                if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) {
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
        else if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) showFrame();
        else showDashboard();
    }

    @Override public void onBackPressed() {
        if (frameMode) {
            if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) moveTaskToBack(true);
            else showDashboard();
            return;
        }
        if (shortcutMode) {
            if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) showFrame();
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

    private void stopMonitor() {
        AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
        stopService(new Intent(this, MotionMonitorService.class));
        toast(AppPrefs.alwaysOn(this) ? "항상 켜짐을 중지했습니다." : "모션 감지를 중지했습니다.");
        showDashboard();
    }

    private void refreshStatus() {
        if (statusView == null) return;
        boolean monitoring = AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false);
        boolean always = AppPrefs.alwaysOn(this);
        if (monitoring && always)
            statusView.setText("항상 켜짐 표시 중 · 카메라를 사용하지 않습니다");
        else if (monitoring && lastServiceMessage != null)
            statusView.setText(lastServiceMessage);
        else if (monitoring)
            statusView.setText("전자액자 표시 중 · 화면이 꺼지면 움직임을 감지해 다시 켭니다");
        else if (always)
            statusView.setText("대기 중 · 항상 켜짐으로 시작할 수 있습니다");
        else statusView.setText("대기 중 · 시작하면 화면이 꺼질 때 움직임을 감지해 다시 켭니다");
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
