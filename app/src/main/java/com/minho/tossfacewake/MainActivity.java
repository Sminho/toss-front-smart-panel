package com.minho.tossfacewake;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends AppCompatActivity {
    static final String ACTION_FRAME_WAKE = "com.minho.tossfacewake.FRAME_WAKE";
    static final String ACTION_TOUCH = "com.minho.tossfacewake.TOUCH";
    static final String ACTION_STATUS = "com.minho.tossfacewake.STATUS";
    private static final int CAMERA_REQUEST = 100;
    private static final int ADMIN_REQUEST = 101;
    private static final int PHOTO_REQUEST = 102;
    private static final int CAMERA_LIST_REQUEST = 103;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockView != null && !frameMode) {
                clockView.setText(new SimpleDateFormat("HH:mm", Locale.KOREA).format(new Date()));
                ui.postDelayed(this, 30_000L);
            }
        }
    };
    private FrameLayout root;
    private TextView statusView;
    private TextView clockView;
    private ImageView photoView;
    private Runnable slideTick;
    private boolean frameMode;
    private boolean settingsMode;
    private boolean startAfterAdmin;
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

    private static final int BG = 0xff0b121e;
    private static final int PANEL = 0xff142033;
    private static final int ACCENT = 0xff51deb7;
    private static final int WHITE = 0xfff4f8fc;
    private static final int MUTED = 0xffa1b2c5;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        cancelWakeNotification();
        IntentFilter filter = new IntentFilter(ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(statusReceiver, filter);
        receiverRegistered = true;
        showDashboard();
        if (ACTION_FRAME_WAKE.equals(getIntent().getAction())) showFrame();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        cancelWakeNotification();
        if (ACTION_FRAME_WAKE.equals(intent.getAction())) showFrame();
    }

    private void cancelWakeNotification() {
        try {
            ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .cancel(46);
        } catch (Exception ignored) { }
    }

    @Override protected void onResume() {
        super.onResume();
        if (frameMode) scheduleSlide();
        else refreshStatus();
    }

    @Override protected void onPause() {
        super.onPause();
        cancelSlide();
    }

    @Override protected void onDestroy() {
        cancelSlide();
        ui.removeCallbacks(clockTick);
        if (receiverRegistered) {
            try { unregisterReceiver(statusReceiver); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (frameMode && event.getAction() == MotionEvent.ACTION_DOWN) {
            showDashboard();
            pingService();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        pingService();
    }

    private void showDashboard() {
        frameMode = false;
        settingsMode = false;
        cancelSlide();
        ui.removeCallbacks(clockTick);
        clearWakeFlags();

        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(26));
        scroll.addView(page);
        root.addView(scroll);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("Toss Smart Panel", 14, ACCENT, true);
        brand.setLetterSpacing(.13f);
        top.addView(brand, new LinearLayout.LayoutParams(0, dp(42), 1f));
        clockView = text("", 17, WHITE, true);
        top.addView(clockView);
        MaterialButton settings = button("⚙", PANEL, WHITE, 46);
        settings.setMinWidth(dp(48));
        settings.setOnClickListener(v -> showSettings());
        top.addView(settings);
        page.addView(top);

        TextView title = text("스마트 디스플레이", 29, WHITE, true);
        title.setPadding(0, dp(10), 0, dp(4));
        page.addView(title);
        page.addView(text("전자액자 · 스마트홈 · 음악 제어", 15, MUTED, false));

        MaterialCardView statusCard = new MaterialCardView(this);
        statusCard.setRadius(dp(20));
        statusCard.setCardBackgroundColor(PANEL);
        statusCard.setStrokeWidth(dp(1));
        statusCard.setStrokeColor(0xff27374a);
        LinearLayout statusBox = new LinearLayout(this);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        statusBox.setPadding(dp(18), dp(14), dp(18), dp(14));
        statusBox.addView(text("카메라 모션 감지", 14, ACCENT, true));
        statusView = text("", 17, WHITE, true);
        statusView.setPadding(0, dp(5), 0, 0);
        statusBox.addView(statusView);
        String wakeNote = isSideloadBuild()
            ? "감지되면 화면을 켜고 사진 액자를 표시합니다."
            : "화면이 꺼져 있을 때 감지되면 알림을 띄웁니다. 눌러서 액자를 여세요.";
        TextView note = text(wakeNote, 13, MUTED, false);
        note.setPadding(0, dp(5), 0, 0);
        statusBox.addView(note);
        statusCard.addView(statusBox);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(18);
        page.addView(statusCard, statusParams);

        LinearLayout section = new LinearLayout(this);
        section.setGravity(Gravity.CENTER_VERTICAL);
        section.setPadding(0, dp(20), 0, dp(7));
        section.addView(text("빠른 실행", 21, WHITE, true), new LinearLayout.LayoutParams(0, -2, 1f));
        MaterialButton selectApps = button("앱 선택", PANEL, ACCENT, 44);
        selectApps.setOnClickListener(v -> showAppPicker());
        section.addView(selectApps);
        page.addView(section);
        addTiles(page);

        MaterialButton monitor = button(
            AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false) ? "모션 감지 중지" : "모션 감지 시작",
            ACCENT, BG, 62);
        monitor.setTextSize(19);
        monitor.setOnClickListener(v -> {
            if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) stopMonitor();
            else askCameraAndStart();
        });
        LinearLayout.LayoutParams monitorParams = new LinearLayout.LayoutParams(-1, -2);
        monitorParams.topMargin = dp(16);
        page.addView(monitor, monitorParams);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton photos = button("사진 선택", PANEL, WHITE, 54);
        photos.setOnClickListener(v -> choosePhotos());
        controls.addView(photos, weight());
        MaterialButton frame = button("액자 미리보기", PANEL, WHITE, 54);
        frame.setOnClickListener(v -> showFrame());
        LinearLayout.LayoutParams frameParams = weight();
        frameParams.leftMargin = dp(8);
        controls.addView(frame, frameParams);
        LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(-1, -2);
        controlsParams.topMargin = dp(8);
        page.addView(controls, controlsParams);

        TextView privacy = text("화면 꺼짐 중 카메라가 감지용으로 계속 동작합니다. 영상은 저장하지 않습니다.", 12, MUTED, false);
        privacy.setPadding(dp(2), dp(15), dp(2), 0);
        page.addView(privacy);

        setContentView(root);
        configureSystemBars(false);
        refreshStatus();
        clockTick.run();
    }

    private void addTiles(LinearLayout page) {
        ArrayList<String> apps = AppPrefs.getList(this, AppPrefs.KEY_APPS);
        if (apps.isEmpty()) {
            MaterialButton empty = button("＋ 앱 추가", PANEL, MUTED, 78);
            empty.setOnClickListener(v -> showAppPicker());
            page.addView(empty, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        int count = Math.min(apps.size(), AppPrefs.tileCount(this));
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) rowParams.topMargin = dp(8);
                page.addView(row, rowParams);
            }
            final String packageName = apps.get(i);
            MaterialButton tile = button(appLabel(packageName), PANEL, WHITE, 80);
            tile.setTextSize(18);
            tile.setOnClickListener(v -> launchApp(packageName));
            LinearLayout.LayoutParams tileParams = weight();
            if (i % 2 == 1) tileParams.leftMargin = dp(8);
            row.addView(tile, tileParams);
        }
        if (count % 2 == 1 && row != null) {
            MaterialButton add = button("＋ 앱", PANEL, MUTED, 80);
            add.setOnClickListener(v -> showAppPicker());
            LinearLayout.LayoutParams addParams = weight();
            addParams.leftMargin = dp(8);
            row.addView(add, addParams);
        }
    }

    private void showFrame() {
        frameMode = true;
        cancelSlide();
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        photoView = new ImageView(this);
        photoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(photoView, new FrameLayout.LayoutParams(-1, -1));

        ArrayList<Uri> photos = AppPrefs.getPhotoUris(this);
        if (photos.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            TextView title = text("전자액자", 30, WHITE, true);
            empty.addView(title);
            TextView hint = text("사진 선택에서 표시할 사진을 추가하세요.", 15, MUTED, false);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(dp(24), dp(10), dp(24), 0);
            empty.addView(hint);
            root.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        }
        setContentView(root);
        configureSystemBars(true);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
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
        } else if (requestCode == ADMIN_REQUEST) {
            if (isAdminActive()) {
                if (startAfterAdmin) startMonitorService();
                else toast("화면 끄기 권한을 설정했습니다.");
            } else toast("화면 자동 끄기를 사용하려면 권한을 허용해야 합니다.");
            startAfterAdmin = false;
            returnToCurrentPage();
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
                for (int i = 0; i < checked.length && selected.size() < AppPrefs.tileCount(this); i++) {
                    if (checked[i]) selected.add(packages.get(i));
                }
                AppPrefs.putList(this, AppPrefs.KEY_APPS, selected);
                showDashboard();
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

    private void chooseTileCount() {
        int[] counts = {2, 4, 6, 8};
        String[] labels = {"2개", "4개", "6개", "8개"};
        int selected = 1;
        for (int i = 0; i < counts.length; i++) if (counts[i] == AppPrefs.tileCount(this)) selected = i;
        new AlertDialog.Builder(this).setTitle("빠른 실행 타일 개수")
            .setSingleChoiceItems(labels, selected, (d, which) -> {
                AppPrefs.get(this).edit().putInt(AppPrefs.KEY_TILE_COUNT, counts[which]).apply();
                d.dismiss();
                returnToCurrentPage();
            }).setNegativeButton("닫기", null).show();
    }

    private void chooseIdleTime() {
        long[] values = {20_000L, 60_000L, 300_000L};
        String[] labels = {"20초", "1분", "5분"};
        int selected = 1;
        for (int i = 0; i < values.length; i++) if (values[i] == AppPrefs.idleMs(this)) selected = i;
        new AlertDialog.Builder(this).setTitle("움직임이 없을 때 화면 끄기")
            .setSingleChoiceItems(labels, selected, (d, which) -> {
                AppPrefs.get(this).edit().putLong(AppPrefs.KEY_IDLE_MS, values[which]).apply();
                d.dismiss();
                returnToCurrentPage();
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
        settingsMode = true;
        cancelSlide();
        ui.removeCallbacks(clockTick);
        clearWakeFlags();

        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(16), dp(22), dp(26));
        scroll.addView(page);
        root.addView(scroll);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton back = button("‹", PANEL, WHITE, 46);
        back.setMinWidth(dp(52));
        back.setOnClickListener(v -> showDashboard());
        top.addView(back);
        TextView title = text("설정", 26, WHITE, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
        titleParams.leftMargin = dp(14);
        top.addView(title, titleParams);
        page.addView(top);
        TextView hint = text("항목을 눌러 원하는 값으로 바꾸세요.", 14, MUTED, false);
        hint.setPadding(dp(2), dp(8), 0, dp(14));
        page.addView(hint);

        addSettingRow(page, "움직임이 없을 때 화면 끄기", duration(AppPrefs.idleMs(this)), this::chooseIdleTime);
        addSettingRow(page, "사진 전환 간격", duration(AppPrefs.slideMs(this)), this::chooseSlideInterval);
        String camera = AppPrefs.cameraId(this);
        String cameraValue = "AUTO".equals(camera) ? "자동 · 카메라 목록 순서" : "카메라 ID " + camera;
        addSettingRow(page, "모션 감지 카메라", cameraValue, this::chooseCamera);
        addSettingRow(page, "빠른 실행 버튼 개수", AppPrefs.tileCount(this) + "개", this::chooseTileCount);
        addSettingRow(page, "화면 끄기 권한", isAdminActive() ? "허용됨" : "설정 필요", this::requestAdmin);
        addSettingRow(page, "전자액자 사진 관리", "사진 선택 또는 전체 삭제", this::showPhotoOptions);
        if (isSideloadBuild()) {
            addSettingRow(page, "잠금화면에서 액자 열기", "전체 화면 알림 권한 설정", this::requestFullScreenIntentAccess);
        }
        addSettingRow(page, "개인정보 처리 안내", "카메라 영상은 저장하지 않습니다", () ->
            startActivity(new Intent(this, PrivacyPolicyActivity.class)));

        setContentView(root);
        configureSystemBars(false);
    }

    private void addSettingRow(LinearLayout page, String title, String value, Runnable action) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(16));
        card.setCardBackgroundColor(PANEL);
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(0xff27374a);
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 16, WHITE, true));
        TextView summary = text(value, 13, MUTED, false);
        summary.setPadding(0, dp(4), 0, 0);
        labels.addView(summary);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView arrow = text("›", 27, MUTED, false);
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
        else showDashboard();
    }

    @Override public void onBackPressed() {
        if (frameMode || settingsMode) {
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
        else ensureAdmin();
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
            else ensureAdmin();
        }
    }

    private void ensureAdmin() {
        if (isAdminActive()) { startMonitorService(); return; }
        new AlertDialog.Builder(this).setTitle("화면 자동 끄기 권한")
            .setMessage("선택한 시간 동안 움직임이 없으면 화면을 끄기 위해 필요합니다.")
            .setPositiveButton("권한 설정", (d, w) -> requestAdminForStart())
            .setNegativeButton("취소", null).show();
    }

    private void requestAdmin() {
        if (isAdminActive()) { toast("화면 끄기 권한이 켜져 있습니다."); return; }
        startAfterAdmin = false;
        launchAdminRequest();
    }

    private void requestAdminForStart() {
        startAfterAdmin = true;
        launchAdminRequest();
    }

    private void launchAdminRequest() {
        Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
        intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,
            new ComponentName(this, ScreenAdminReceiver.class));
        intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "선택한 시간 동안 움직임이 없으면 화면을 끄는 데만 사용합니다.");
        startActivityForResult(intent, ADMIN_REQUEST);
    }

    private boolean isAdminActive() {
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isAdminActive(new ComponentName(this, ScreenAdminReceiver.class));
    }

    private void startMonitorService() {
        lastServiceMessage = null;
        AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, true).apply();
        Intent intent = new Intent(this, MotionMonitorService.class)
            .setAction(MotionMonitorService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
            toast("모션 감지를 시작했습니다.");
        } catch (Exception e) {
            AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
            toast("카메라 서비스를 시작하지 못했습니다. 권한을 확인하세요.");
        }
        showDashboard();
    }

    private void stopMonitor() {
        AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
        stopService(new Intent(this, MotionMonitorService.class));
        toast("모션 감지를 중지했습니다.");
        showDashboard();
    }

    private void pingService() {
        if (!AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false)) return;
        try { startService(new Intent(this, MotionMonitorService.class).setAction(ACTION_TOUCH)); }
        catch (Exception ignored) { }
    }

    private void refreshStatus() {
        if (statusView == null) return;
        if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false) && lastServiceMessage != null)
            statusView.setText(lastServiceMessage);
        else if (AppPrefs.get(this).getBoolean(AppPrefs.KEY_MONITOR, false))
            statusView.setText("감지 중 · " + duration(AppPrefs.idleMs(this)) + " 동안 정지하면 화면 끄기");
        else statusView.setText("대기 중 · 카메라 움직임 감지");
    }

    private MaterialButton button(String label, int background, int foreground, int height) {
        MaterialButton button = new MaterialButton(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(foreground);
        button.setCornerRadius(dp(18));
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(background));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(dp(height));
        button.setMinimumHeight(dp(height));
        return button;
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
