package com.minho.tossfacewake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;

public final class MotionMonitorService extends Service {
    public static final String ACTION_START = "com.minho.tossfacewake.START_MOTION";
    private static final String CHANNEL = "motion_monitor";
    private static final String WAKE_CHANNEL = "motion_wake";
    private static final int NOTIFICATION_ID = 45;
    private static final int WAKE_NOTIFICATION_ID = 46;
    private static final int GRID_W = 64;
    private static final int GRID_H = 48;
    private static final long WAKE_MIN_INTERVAL_MS = 3000L;

    private HandlerThread thread;
    private Handler worker;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private PowerManager power;
    private PowerManager.WakeLock cpuLock;
    private final MotionSampler sampler = new MotionSampler();
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            boolean nowOn = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
            Handler w = worker;
            if (w != null) w.post(() -> setScreenState(nowOn));
        }
    };

    private ArrayList<String> cameraIds = new ArrayList<>();
    private int cameraIndex;
    private String activeId;
    private volatile long lastWake;
    private volatile boolean screenOn;
    private volatile boolean opening;
    private volatile boolean stopping;
    private boolean receiverRegistered;

    @Override public void onCreate() {
        super.onCreate();
        power = (PowerManager) getSystemService(POWER_SERVICE);
        makeChannel();
        startForegroundCompat();
        thread = new HandlerThread("TossMotionCamera");
        thread.start();
        worker = new Handler(thread.getLooper());
        screenOn = power.isInteractive();
        cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TossPanel:motion");
        cpuLock.setReferenceCounted(false);
        registerScreenReceiver();
        if (!screenOn) worker.post(this::startCamera);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if ("com.minho.tossfacewake.STOP".equals(action)) {
            stopSelf();
        } else {
            // Mode may have changed while running: re-evaluate camera use.
            Handler w = worker;
            if (w != null) w.post(() -> {
                if (isAlwaysMode()) stopCamera();
                else if (!screenOn) startCamera();
            });
        }
        // Camera foreground services must be started while the app is visible. Do not
        // let Android restart this service later in the background without user action.
        return START_NOT_STICKY;
    }

    private boolean isAlwaysMode() {
        return AppPrefs.alwaysOn(this);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void registerScreenReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenReceiver, filter);
        receiverRegistered = true;
    }

    // Runs on the worker thread. Camera is used only while the screen is off
    // (and never in always-on mode).
    private void setScreenState(boolean nowOn) {
        if (stopping) return;
        screenOn = nowOn;
        if (isAlwaysMode()) return;
        if (nowOn) {
            stopCamera();
        } else {
            startCamera();
        }
    }

    private void startForegroundCompat() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, MotionMonitorService.class)
            .setAction("com.minho.tossfacewake.STOP");
        PendingIntent stopPending = PendingIntent.getService(this, 1, stop,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Toss Smart Panel")
            .setContentText(isAlwaysMode() ? "항상 켜짐 · 전자액자 표시 중" : "화면이 꺼지면 움직임을 감지합니다")
            .setContentIntent(pending)
            .addAction(android.R.drawable.ic_media_pause, "감지 중지", stopPending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build();
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
        else startForeground(NOTIFICATION_ID, notification);
    }

    private void makeChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                "모션 감지 카메라", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("화면이 꺼지면 움직임을 감지해 다시 켭니다.");
            NotificationChannel wake = new NotificationChannel(WAKE_CHANNEL,
                "움직임 감지 화면 켜기", NotificationManager.IMPORTANCE_HIGH);
            wake.setDescription("움직임이 감지되면 전자액자를 표시합니다.");
            wake.setSound(null, null);
            wake.enableVibration(false);
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            manager.createNotificationChannel(channel);
            manager.createNotificationChannel(wake);
        }
    }

    private void startCamera() {
        if (stopping || camera != null) return;
        if (isAlwaysMode()) {
            report("항상 켜짐 모드 · 카메라 사용 안 함");
            return;
        }
        if (!cpuLock.isHeld()) { try { cpuLock.acquire(); } catch (Exception ignored) { } }
        // Fresh session: drop stale reference/warmup state from the previous session,
        // otherwise the first frames are compared against an old reference frame.
        sampler.reset();
        findAndOpenFrontCamera();
    }

    private void stopCamera() {
        if (cpuLock.isHeld()) { try { cpuLock.release(); } catch (Exception ignored) { } }
        closeCamera();
        report(isAlwaysMode() ? "항상 켜짐 모드 · 카메라 사용 안 함" : "화면이 켜져 카메라 대기");
    }

    private void closeCamera() {
        if (session != null) { try { session.close(); } catch (Exception ignored) { } }
        if (camera != null) { try { camera.close(); } catch (Exception ignored) { } }
        if (reader != null) { try { reader.close(); } catch (Exception ignored) { } }
        session = null;
        camera = null;
        reader = null;
        activeId = null;
        opening = false;
    }

    private void findAndOpenFrontCamera() {
        if (stopping) return;
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            report("카메라 권한이 필요합니다.");
            stopSelf();
            return;
        }
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            ArrayList<String> all = new ArrayList<>();
            Collections.addAll(all, manager.getCameraIdList());
            cameraIds.clear();
            String preferred = AppPrefs.cameraId(this);
            if (!"AUTO".equals(preferred) && all.remove(preferred)) cameraIds.add(preferred);
            // Front cameras first so detection watches the room, not a rear camera.
            for (String id : all) if (isFrontCamera(manager, id)) cameraIds.add(id);
            for (String id : all) if (!cameraIds.contains(id)) cameraIds.add(id);
        } catch (Exception e) {
            report("카메라 목록을 읽지 못했습니다.");
            return;
        }
        if (cameraIds.isEmpty()) {
            report("사용 가능한 카메라가 없습니다. 권한과 기기 카메라 상태를 확인하세요.");
            return;
        }
        cameraIndex = 0;
        openNextCamera();
    }

    private boolean isFrontCamera(CameraManager manager, String id) {
        try {
            Integer facing = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING);
            return facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
        } catch (Exception e) {
            return false;
        }
    }

    private void openNextCamera() {
        if (stopping || opening) return;
        if (cameraIndex >= cameraIds.size()) {
            report("카메라를 열지 못했습니다.");
            return;
        }
        String id = cameraIds.get(cameraIndex);
        opening = true;
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            manager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(@NonNull CameraDevice device) {
                    opening = false;
                    if (stopping) { device.close(); return; }
                    camera = device;
                    activeId = id;
                    configureCamera(device, id);
                }
                @Override public void onDisconnected(@NonNull CameraDevice device) {
                    device.close();
                    camera = null;
                    opening = false;
                    tryOtherCamera();
                }
                @Override public void onError(@NonNull CameraDevice device, int error) {
                    device.close();
                    camera = null;
                    opening = false;
                    tryOtherCamera();
                }
            }, worker);
        } catch (Exception e) {
            opening = false;
            tryOtherCamera();
        }
    }

    private void tryOtherCamera() {
        if (camera != null) {
            try { camera.close(); } catch (Exception ignored) { }
            camera = null;
        }
        cameraIndex++;
        if (worker != null) worker.postDelayed(this::openNextCamera, 80L);
    }

    private void configureCamera(CameraDevice device, String id) {
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
            StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) { report("카메라 영상 구성을 읽지 못했습니다."); tryOtherCamera(); return; }
            Size size = selectSize(map.getOutputSizes(ImageFormat.YUV_420_888));
            if (size == null) { report("모션 감지 해상도를 찾지 못했습니다."); tryOtherCamera(); return; }
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::analyze, worker);
            CaptureRequest.Builder request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(reader.getSurface());
            request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            request.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            Range<Integer> fps = selectFps(characteristics);
            if (fps != null) request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps);
            // FAST denoise keeps sensor noise from being mistaken for movement.
            try { request.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST); }
            catch (Exception ignored) { }
            // Stabilization and face-detection stats can smooth/delay frames; disable them
            // so small distant movements are not cancelled or delayed by the HAL.
            try { request.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF); }
            catch (Exception ignored) { }
            try { request.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF); }
            catch (Exception ignored) { }
            try { request.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF); }
            catch (Exception ignored) { }
            // Fixed focus avoids AF hunting blur when a small/distant object moves.
            try {
                int[] afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                if (afModes != null) {
                    for (int mode : afModes) {
                        if (mode == CaptureRequest.CONTROL_AF_MODE_OFF) {
                            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
                            request.set(CaptureRequest.LENS_FOCUS_DISTANCE, 0.0f);
                            break;
                        }
                    }
                }
            } catch (Exception ignored) { }
            device.createCaptureSession(Collections.singletonList(reader.getSurface()),
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(@NonNull CameraCaptureSession configured) {
                        if (stopping) { configured.close(); return; }
                        session = configured;
                        try {
                            configured.setRepeatingRequest(request.build(), null, worker);
                            report("화면이 꺼져 움직임 감지 중 · 카메라 ID " + id);
                        } catch (Exception e) {
                            report("카메라 영상을 시작하지 못했습니다.");
                            tryOtherCamera();
                        }
                    }
                    @Override public void onConfigureFailed(@NonNull CameraCaptureSession failed) {
                        failed.close();
                        report("카메라 영상 구성을 실패했습니다.");
                        tryOtherCamera();
                    }
                }, worker);
        } catch (Exception e) {
            report("카메라를 시작하지 못했습니다.");
        }
    }

    private Size selectSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        // Prefer a small frame (≈320×240) for fast motion detection; fall back to the
        // smallest available size when the camera does not expose low resolutions.
        Size best = null;
        long bestDelta = Long.MAX_VALUE;
        Size smallest = null;
        long smallestArea = Long.MAX_VALUE;
        for (Size size : sizes) {
            long area = (long) size.getWidth() * size.getHeight();
            if (area < smallestArea) { smallestArea = area; smallest = size; }
            if (size.getWidth() < 160 || size.getHeight() < 120 || area > 320L * 240L) continue;
            long delta = Math.abs(area - 320L * 240L);
            if (delta < bestDelta) { best = size; bestDelta = delta; }
        }
        return best == null ? smallest : best;
    }

    private Range<Integer> selectFps(CameraCharacteristics characteristics) {
        Range<Integer>[] ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (ranges == null) return null;
        // Prefer the range with the highest guaranteed minimum FPS (e.g. fixed 30 or
        // 15-30) so the HAL cannot drop to single-digit FPS in dim light and delay
        // detection; break ties by closeness to 30 FPS.
        Range<Integer> best = null;
        for (Range<Integer> range : ranges) {
            if (range.getLower() > 30) continue;
            if (best == null) { best = range; continue; }
            int cmp = range.getLower().compareTo(best.getLower());
            if (cmp > 0) { best = range; continue; }
            if (cmp == 0 && Math.abs(range.getUpper() - 30) < Math.abs(best.getUpper() - 30)) best = range;
        }
        return best;
    }

    private void analyze(ImageReader source) {
        Image image = source.acquireLatestImage();
        if (image == null) return;
        try {
            if (sampler.detect(image)) onMotion();
        } catch (Exception ignored) {
        } finally {
            image.close();
        }
    }

    private void onMotion() {
        // The camera runs only while the screen is off, so motion here means "wake up".
        long now = SystemClock.elapsedRealtime();
        if (screenOn) return;
        if (now - lastWake < WAKE_MIN_INTERVAL_MS) return;
        lastWake = now;
        Log.i("TossMotion", sampler.lastStats);
        wakeAndShowFrame();
        report("움직임 감지 · 화면 켜기");
    }

    @SuppressWarnings("deprecation")
    private void wakeAndShowFrame() {
        boolean fullScreenAllowed = canUseMotionFullScreenWake();
        if (!fullScreenAllowed) {
            // No full-screen intent access: turn the display on directly so the top
            // activity (normally the frame) becomes visible, with a tap-to-open notification.
            try {
                PowerManager.WakeLock lock = power.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP
                        | PowerManager.ON_AFTER_RELEASE, "TossPanel:motion-wake");
                lock.acquire(8000L);
            } catch (Exception ignored) { }
        }
        Intent intent = new Intent(this, MainActivity.class)
            .setAction(MainActivity.ACTION_FRAME_WAKE)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent frame = PendingIntent.getActivity(this, WAKE_NOTIFICATION_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder wakeBuilder = new NotificationCompat.Builder(this, WAKE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("움직임을 감지했어요")
            .setContentText(fullScreenAllowed ? "전자액자를 표시합니다." : "눌러서 전자액자를 표시하세요.")
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(frame)
            .setAutoCancel(true)
            .setOngoing(false);
        if (fullScreenAllowed) wakeBuilder.setFullScreenIntent(frame, true);
        Notification wake = wakeBuilder.build();
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.notify(WAKE_NOTIFICATION_ID, wake);
    }

    private boolean canUseMotionFullScreenWake() {
        if (!"sideload".equals(BuildConfig.FLAVOR)) return false;
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return manager != null && manager.canUseFullScreenIntent();
    }

    private void report(String message) {
        Intent intent = new Intent(MainActivity.ACTION_STATUS);
        intent.setPackage(getPackageName());
        intent.putExtra("message", message);
        sendBroadcast(intent);
    }

    @Override public void onDestroy() {
        stopping = true;
        AppPrefs.get(this).edit().putBoolean(AppPrefs.KEY_MONITOR, false).apply();
        if (worker != null) worker.removeCallbacksAndMessages(null);
        closeCamera();
        if (cpuLock != null && cpuLock.isHeld()) { try { cpuLock.release(); } catch (Exception ignored) { } }
        if (receiverRegistered) { try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { } }
        if (thread != null) thread.quitSafely();
        try { stopForeground(true); } catch (Exception ignored) { }
        report("모션 감지 중지");
        super.onDestroy();
    }

    private static final class MotionSampler {
        private final int[] previous = new int[GRID_W * GRID_H];
        private final int[] reference = new int[GRID_W * GRID_H];
        private final int[] current = new int[GRID_W * GRID_H];
        private final boolean[] changedFastMap = new boolean[GRID_W * GRID_H];
        private final boolean[] changedSlowMap = new boolean[GRID_W * GRID_H];
        private final boolean[] visited = new boolean[GRID_W * GRID_H];
        private final int[] stack = new int[GRID_W * GRID_H];
        private final int[] residualFast = new int[GRID_W * GRID_H];
        private final int[] residualSlow = new int[GRID_W * GRID_H];
        private final int[] histFast = new int[512];
        private final int[] histSlow = new int[512];
        String lastStats = "";

        void reset() {
            ready = false;
            warmedUp = false;
            streak = 0;
            stableStreak = 0;
            framesSinceRef = 0;
            frameCount = 0;
            firstFrameAt = 0;
            lastStats = "";
        }
        private boolean ready;
        private boolean warmedUp;
        private int streak;
        private int stableStreak;
        private int framesSinceRef;
        private int frameCount;
        private long firstFrameAt;

        boolean detect(Image image) {
            long now = SystemClock.elapsedRealtime();
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer().duplicate();
            int width = image.getWidth();
            int height = image.getHeight();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();
            int limit = buffer.limit();
            int index = 0;
            for (int gy = 0; gy < GRID_H; gy++) {
                int y0 = gy * height / GRID_H;
                int y1 = Math.max(y0 + 1, (gy + 1) * height / GRID_H);
                int stepY = (y1 - y0 >= 8) ? 2 : 1;
                for (int gx = 0; gx < GRID_W; gx++) {
                    int x0 = gx * width / GRID_W;
                    int x1 = Math.max(x0 + 1, (gx + 1) * width / GRID_W);
                    int stepX = (x1 - x0 >= 8) ? 2 : 1;
                    int sum = 0;
                    int count = 0;
                    for (int y = y0; y < y1; y += stepY) {
                        int rowOffset = y * rowStride;
                        for (int x = x0; x < x1; x += stepX) {
                            int offset = rowOffset + x * pixelStride;
                            if (offset >= 0 && offset < limit) {
                                sum += buffer.get(offset) & 0xff;
                                count++;
                            }
                        }
                    }
                    current[index++] = count == 0 ? 0 : sum / count;
                }
            }
            if (!ready) {
                System.arraycopy(current, 0, previous, 0, current.length);
                System.arraycopy(current, 0, reference, 0, current.length);
                ready = true;
                firstFrameAt = now;
                return false;
            }
            frameCount++;
            long sumFast = 0;
            long sumSlow = 0;
            long sumCurrent = 0;
            for (int i = 0; i < current.length; i++) {
                sumFast += current[i] - previous[i];
                sumSlow += current[i] - reference[i];
                sumCurrent += current[i];
            }
            int meanFast = (int) (sumFast / current.length);
            int meanSlow = (int) (sumSlow / current.length);
            for (int v = 0; v < histFast.length; v++) {
                histFast[v] = 0;
                histSlow[v] = 0;
            }
            for (int i = 0; i < current.length; i++) {
                int rf = Math.abs((current[i] - previous[i]) - meanFast);
                int rs = Math.abs((current[i] - reference[i]) - meanSlow);
                residualFast[i] = rf;
                residualSlow[i] = rs;
                histFast[Math.min(rf, histFast.length - 1)]++;
                histSlow[Math.min(rs, histSlow.length - 1)]++;
            }
            // Noise-adaptive thresholds: median residual estimates the noise floor,
            // so dark/noisy scenes raise the bar instead of false-triggering.
            int deltaFast = adaptiveDelta(histFast);
            int deltaSlow = adaptiveDelta(histSlow);
            int changedFast = 0;
            int changedSlow = 0;
            for (int i = 0; i < current.length; i++) {
                changedFastMap[i] = residualFast[i] >= deltaFast;
                if (changedFastMap[i]) changedFast++;
                changedSlowMap[i] = residualSlow[i] >= deltaSlow;
                if (changedSlowMap[i]) changedSlow++;
            }
            double fastRatio = (double) changedFast / current.length;
            double slowRatio = (double) changedSlow / current.length;
            // Real movement forms a contiguous cluster; sensor noise is scattered.
            int largestFast = largestCluster(changedFastMap);
            int largestSlow = largestCluster(changedSlowMap);
            // The slow (vs-reference) path alone is drift/AE-prone, so require
            // some frame-to-frame corroboration before it can trigger.
            boolean motion = fastRatio >= 0.030
                || (largestFast >= 10 && fastRatio >= 0.005)
                || (largestSlow >= 12 && slowRatio >= 0.008 && largestFast >= 3);
            lastStats = "f=" + changedFast + " s=" + changedSlow
                + " lf=" + largestFast + " ls=" + largestSlow
                + " th=" + deltaFast + "/" + deltaSlow
                + " avg=" + (sumCurrent / current.length) + " warm=" + warmedUp;
            // AE settles over the first frames; brightness ramps look like clustered
            // change, so do not trigger until the scene is stable (or 2s elapsed).
            if (!warmedUp) {
                if (!motion) stableStreak++;
                else stableStreak = 0;
                if (stableStreak >= 10 || now - firstFrameAt >= 5000L) {
                    warmedUp = true;
                    stableStreak = 0;
                    streak = 0;
                }
                System.arraycopy(current, 0, previous, 0, current.length);
                System.arraycopy(current, 0, reference, 0, current.length);
                framesSinceRef = 0;
                return false;
            }
            boolean triggered = false;
            if (motion) {
                if (++streak >= 3) {
                    triggered = true;
                    streak = 0;
                }
            } else {
                streak = 0;
            }
            System.arraycopy(current, 0, previous, 0, current.length);
            framesSinceRef++;
            if (!motion && framesSinceRef >= 40) {
                System.arraycopy(current, 0, reference, 0, current.length);
                framesSinceRef = 0;
            } else if (framesSinceRef >= 90) {
                System.arraycopy(current, 0, reference, 0, current.length);
                framesSinceRef = 0;
            }
            return triggered;
        }

        private int adaptiveDelta(int[] hist) {
            int need = (GRID_W * GRID_H + 1) / 2;
            int cum = 0;
            int median = 0;
            for (int v = 0; v < hist.length; v++) {
                cum += hist[v];
                if (cum >= need) {
                    median = v;
                    break;
                }
            }
            // ~3 sigma of the noise floor, with a floor of 11 in clean scenes.
            return Math.max(11, Math.round(median * 4.45f));
        }

        private int largestCluster(boolean[] map) {
            for (int i = 0; i < visited.length; i++) visited[i] = false;
            int best = 0;
            for (int i = 0; i < map.length; i++) {
                if (!map[i] || visited[i]) continue;
                int size = 0;
                int sp = 0;
                stack[sp++] = i;
                visited[i] = true;
                while (sp > 0) {
                    int cell = stack[--sp];
                    size++;
                    int x = cell % GRID_W;
                    int y = cell / GRID_W;
                    if (x > 0 && map[cell - 1] && !visited[cell - 1]) {
                        visited[cell - 1] = true;
                        stack[sp++] = cell - 1;
                    }
                    if (x < GRID_W - 1 && map[cell + 1] && !visited[cell + 1]) {
                        visited[cell + 1] = true;
                        stack[sp++] = cell + 1;
                    }
                    if (y > 0 && map[cell - GRID_W] && !visited[cell - GRID_W]) {
                        visited[cell - GRID_W] = true;
                        stack[sp++] = cell - GRID_W;
                    }
                    if (y < GRID_H - 1 && map[cell + GRID_W] && !visited[cell + GRID_W]) {
                        visited[cell + GRID_W] = true;
                        stack[sp++] = cell + GRID_W;
                    }
                }
                if (size > best) best = size;
            }
            return best;
        }
    }
}
