package com.minho.tossfacewake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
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
    private static final int GRID_W = 80;
    private static final int GRID_H = 60;

    private HandlerThread thread;
    private Handler worker;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private PowerManager power;
    private PowerManager.WakeLock cpuLock;
    private final MotionSampler sampler = new MotionSampler();
    private final Runnable timer = new Runnable() {
        @Override public void run() {
            checkInactivity();
            if (worker != null) worker.postDelayed(this, 1000L);
        }
    };
    private ArrayList<String> cameraIds = new ArrayList<>();
    private int cameraIndex;
    private String activeId;
    private long lastMotion;
    private long lastWake;
    private boolean idleActionSent;
    private boolean opening;
    private boolean stopping;

    @Override public void onCreate() {
        super.onCreate();
        power = (PowerManager) getSystemService(POWER_SERVICE);
        makeChannel();
        startForegroundCompat();
        thread = new HandlerThread("TossMotionCamera");
        thread.start();
        worker = new Handler(thread.getLooper());
        lastMotion = SystemClock.elapsedRealtime();
        cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TossPanel:motion");
        cpuLock.setReferenceCounted(false);
        try { cpuLock.acquire(); } catch (Exception ignored) { }
        worker.post(this::findAndOpenFrontCamera);
        worker.postDelayed(timer, 1000L);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (MainActivity.ACTION_TOUCH.equals(action)) {
            lastMotion = SystemClock.elapsedRealtime();
            idleActionSent = false;
        } else if ("com.minho.tossfacewake.STOP".equals(action)) {
            stopSelf();
        }
        // Camera foreground services must be started while the app is visible. Do not
        // let Android restart this service later in the background without user action.
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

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
            .setContentTitle("토스 스마트 패널")
            .setContentText("전면 카메라로 움직임 감지 중")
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
            channel.setDescription("화면이 꺼져도 모션 감지를 유지합니다.");
            NotificationChannel wake = new NotificationChannel(WAKE_CHANNEL,
                "움직임 감지 화면 켜기", NotificationManager.IMPORTANCE_HIGH);
            wake.setDescription("움직임이 감지되면 사진 액자를 표시합니다.");
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            manager.createNotificationChannel(channel);
            manager.createNotificationChannel(wake);
        }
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
            cameraIds.clear();
            for (String id : manager.getCameraIdList()) {
                Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT) cameraIds.add(id);
            }
            String preferred = AppPrefs.cameraId(this);
            if (!"AUTO".equals(preferred) && cameraIds.remove(preferred)) cameraIds.add(0, preferred);
        } catch (Exception e) {
            report("전면 카메라 목록을 읽지 못했습니다.");
            return;
        }
        if (cameraIds.isEmpty()) {
            report("전면 카메라를 찾지 못했습니다.");
            return;
        }
        cameraIndex = 0;
        openNextCamera();
    }

    private void openNextCamera() {
        if (stopping || opening) return;
        if (cameraIndex >= cameraIds.size()) {
            report("전면 카메라를 열지 못했습니다.");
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
        if (worker != null) worker.postDelayed(this::openNextCamera, 300L);
    }

    private void configureCamera(CameraDevice device, String id) {
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
            StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) { report("카메라 영상 구성을 읽지 못했습니다."); return; }
            Size size = selectSize(map.getOutputSizes(ImageFormat.YUV_420_888));
            if (size == null) { report("모션 감지 해상도를 찾지 못했습니다."); return; }
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 3);
            reader.setOnImageAvailableListener(this::analyze, worker);
            CaptureRequest.Builder request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(reader.getSurface());
            request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            request.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            Range<Integer> fps = selectFps(characteristics);
            if (fps != null) request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps);
            device.createCaptureSession(Collections.singletonList(reader.getSurface()),
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(@NonNull CameraCaptureSession configured) {
                        if (stopping) { configured.close(); return; }
                        session = configured;
                        try {
                            configured.setRepeatingRequest(request.build(), null, worker);
                            report("감지 중 · 전면 카메라 " + id);
                        } catch (Exception e) { report("카메라 영상을 시작하지 못했습니다."); }
                    }
                    @Override public void onConfigureFailed(@NonNull CameraCaptureSession failed) {
                        failed.close();
                        report("카메라 영상 구성을 실패했습니다.");
                    }
                }, worker);
        } catch (Exception e) {
            report("카메라를 시작하지 못했습니다.");
        }
    }

    private Size selectSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        Size best = null;
        long bestDelta = Long.MAX_VALUE;
        for (Size size : sizes) {
            long area = (long) size.getWidth() * size.getHeight();
            if (size.getWidth() < 160 || size.getHeight() < 120 || area > 640L * 480L) continue;
            long delta = Math.abs(area - 320L * 240L);
            if (delta < bestDelta) { best = size; bestDelta = delta; }
        }
        return best == null ? sizes[0] : best;
    }

    private Range<Integer> selectFps(CameraCharacteristics characteristics) {
        Range<Integer>[] ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (ranges == null) return null;
        Range<Integer> best = null;
        for (Range<Integer> range : ranges)
            if (range.getUpper() <= 15 && (best == null || range.getUpper() > best.getUpper())) best = range;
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
        long now = SystemClock.elapsedRealtime();
        lastMotion = now;
        if (idleActionSent || !power.isInteractive()) {
            idleActionSent = false;
            if (now - lastWake > 3000L) {
                lastWake = now;
                wakeAndShowFrame();
            }
        }
        report("움직임 감지 · 전면 카메라 " + activeId);
    }

    private void checkInactivity() {
        if (stopping || idleActionSent) return;
        if (SystemClock.elapsedRealtime() - lastMotion < AppPrefs.idleMs(this)) return;
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        ComponentName admin = new ComponentName(this, ScreenAdminReceiver.class);
        if (dpm != null && dpm.isAdminActive(admin) && power.isInteractive()) {
            idleActionSent = true;
            report("움직임이 없어 화면을 끕니다.");
            try { dpm.lockNow(); } catch (Exception e) { report("화면을 끄지 못했습니다."); }
        }
    }

    @SuppressWarnings("deprecation")
    private void wakeAndShowFrame() {
        try {
            PowerManager.WakeLock lock = power.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP
                    | PowerManager.ON_AFTER_RELEASE, "TossPanel:motion-wake");
            lock.acquire(8000L);
        } catch (Exception ignored) { }
        Intent intent = new Intent(this, MainActivity.class)
            .setAction(MainActivity.ACTION_FRAME_WAKE)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent frame = PendingIntent.getActivity(this, WAKE_NOTIFICATION_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder wakeBuilder = new NotificationCompat.Builder(this, WAKE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("움직임을 감지했어요")
            .setContentText(canUseMotionFullScreenWake()
                ? "사진 액자를 표시합니다."
                : "눌러서 사진 액자를 표시합니다.")
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(frame)
            .setAutoCancel(true)
            .setOngoing(false);
        if (canUseMotionFullScreenWake()) wakeBuilder.setFullScreenIntent(frame, true);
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
        if (session != null) { try { session.close(); } catch (Exception ignored) { } }
        if (camera != null) { try { camera.close(); } catch (Exception ignored) { } }
        if (reader != null) { try { reader.close(); } catch (Exception ignored) { } }
        if (cpuLock != null && cpuLock.isHeld()) { try { cpuLock.release(); } catch (Exception ignored) { } }
        if (thread != null) thread.quitSafely();
        try { stopForeground(true); } catch (Exception ignored) { }
        report("모션 감지 중지");
        super.onDestroy();
    }

    private static final class MotionSampler {
        private byte[] previous = new byte[GRID_W * GRID_H];
        private boolean ready;
        private int streak;

        boolean detect(Image image) {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer().duplicate();
            int width = image.getWidth();
            int height = image.getHeight();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();
            byte[] current = new byte[GRID_W * GRID_H];
            long meanDelta = 0;
            int samples = 0;
            int index = 0;
            for (int gy = 0; gy < GRID_H; gy++) {
                int y = gy * height / GRID_H;
                for (int gx = 0; gx < GRID_W; gx++) {
                    int x = gx * width / GRID_W;
                    int offset = y * rowStride + x * pixelStride;
                    if (offset >= 0 && offset < buffer.limit()) {
                        byte value = buffer.get(offset);
                        current[index] = value;
                        if (ready) {
                            meanDelta += (value & 0xff) - (previous[index] & 0xff);
                            samples++;
                        }
                    }
                    index++;
                }
            }
            if (!ready || samples == 0) {
                previous = current;
                ready = true;
                return false;
            }
            int global = (int) (meanDelta / samples);
            int changed = 0;
            long total = 0;
            for (int i = 0; i < current.length; i++) {
                int delta = (current[i] & 0xff) - (previous[i] & 0xff);
                int residual = Math.abs(delta - global);
                total += residual;
                if (residual >= 20) changed++;
            }
            previous = current;
            double ratio = (double) changed / current.length;
            double average = (double) total / current.length;
            if (ratio >= 0.035 && average >= 7.0) streak++;
            else streak = 0;
            if (streak >= 2) {
                streak = 0;
                return true;
            }
            return false;
        }
    }
}
