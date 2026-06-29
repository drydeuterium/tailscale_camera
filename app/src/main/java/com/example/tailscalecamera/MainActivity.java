package com.example.tailscalecamera;

import android.Manifest;
import android.content.Context;
import android.content.res.Configuration;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Range;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.TextureView;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends ComponentActivity {
    private static final int CAMERA_PERMISSION_REQUEST = 1001;
    private static final int STREAM_PORT = 8080;
    private static final int STREAM_WIDTH = 640;
    private static final int STREAM_HEIGHT = 480;
    private static final int JPEG_QUALITY = 58;
    private static final int STREAM_FPS = 8;
    private static final List<String> SUPPORTED_BACK_CAMERA_IDS =
            java.util.Arrays.asList("2", "3", "0");

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextureView previewView;
    private TextView statusText;
    private TextView addressText;
    private Button streamButton;
    private Button cameraButton;
    private Button lensButton;
    private Button orientationButton;

    private MjpegServer server;
    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private final List<CameraOption> backCameraOptions = new ArrayList<>();
    private final List<CameraOption> frontCameraOptions = new ArrayList<>();
    private boolean usingFrontCamera;
    private int selectedBackCameraIndex;
    private volatile int manualRotationDegrees;
    private volatile int activeSensorOrientation;
    private long lastFrameEncodedAtMs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        configureSystemBars();
        startCameraThread();
        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);

        server = new MjpegServer(STREAM_PORT, message -> runOnUiThread(() -> setStatus(message)));
        setContentView(buildLayout());
        updateAddresses();

        if (hasCameraPermission()) {
            startServer();
            initializeCamera();
        } else {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST);
            setStatus("カメラ権限を許可してください");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        closeCamera();
        stopCameraThread();
        server.shutdown();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NonNull String[] permissions,
            @NonNull int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startServer();
            initializeCamera();
        } else {
            setStatus("カメラ権限がないため配信できません");
        }
    }

    private LinearLayout buildLayout() {
        boolean darkMode = isDarkMode();
        int backgroundColor = darkMode ? Color.rgb(21, 23, 26) : Color.rgb(247, 248, 250);
        int titleColor = darkMode ? Color.rgb(246, 247, 248) : Color.rgb(24, 31, 36);
        int statusColor = darkMode ? Color.rgb(198, 205, 211) : Color.rgb(68, 79, 88);
        int bodyColor = darkMode ? Color.rgb(224, 228, 232) : Color.rgb(40, 51, 57);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(backgroundColor);
        root.setPadding(dp(20), dp(28), dp(20), dp(18));
        applySafeAreaPadding(root);

        TextView title = new TextView(this);
        title.setText("Tailscale Camera");
        title.setGravity(Gravity.CENTER);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(titleColor);
        root.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        statusText = new TextView(this);
        statusText.setTextSize(15);
        statusText.setGravity(Gravity.CENTER);
        statusText.setTextColor(statusColor);
        statusText.setPadding(0, dp(8), 0, dp(8));
        root.addView(statusText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        previewView = new TextureView(this);
        previewView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int width, int height) {
                initializeCamera();
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int width, int height) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
                closeCamera();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {
            }
        });
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f);
        previewParams.setMargins(0, dp(8), 0, dp(10));
        root.addView(previewView, previewParams);

        addressText = new TextView(this);
        addressText.setTextSize(13);
        addressText.setTextColor(bodyColor);
        addressText.setPadding(0, dp(6), 0, dp(10));
        addressText.setSingleLine(false);
        root.addView(addressText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);

        streamButton = new Button(this);
        streamButton.setAllCaps(false);
        streamButton.setText("配信停止");
        streamButton.setOnClickListener(view -> toggleServer());
        actions.addView(streamButton, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f));

        cameraButton = new Button(this);
        cameraButton.setAllCaps(false);
        cameraButton.setText("カメラ切替");
        cameraButton.setOnClickListener(view -> switchCamera());
        LinearLayout.LayoutParams cameraParams = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f);
        cameraParams.setMargins(dp(10), 0, 0, 0);
        actions.addView(cameraButton, cameraParams);

        root.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        lensButton = new Button(this);
        lensButton.setAllCaps(false);
        lensButton.setTextSize(14);
        lensButton.setOnClickListener(view -> switchBackLens());
        LinearLayout.LayoutParams lensParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lensParams.setMargins(0, dp(8), 0, 0);
        root.addView(lensButton, lensParams);

        orientationButton = new Button(this);
        orientationButton.setAllCaps(false);
        orientationButton.setTextSize(14);
        orientationButton.setOnClickListener(view -> rotateStreamOrientation());
        LinearLayout.LayoutParams orientationParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        orientationParams.setMargins(0, dp(8), 0, 0);
        root.addView(orientationButton, orientationParams);

        setStatus("起動中です");
        updateLensButton();
        updateOrientationButton();
        return root;
    }

    private void configureSystemBars() {
        boolean darkMode = isDarkMode();
        int color = darkMode ? Color.rgb(21, 23, 26) : Color.rgb(247, 248, 250);
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int flags = getWindow().getDecorView().getSystemUiVisibility();
            if (darkMode) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void applySafeAreaPadding(LinearLayout root) {
        int horizontal = dp(20);
        int topBase = dp(28);
        int bottomBase = dp(18);

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int topInset;
            int bottomInset;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                topInset = bars.top;
                bottomInset = bars.bottom;
            } else {
                topInset = insets.getSystemWindowInsetTop();
                bottomInset = insets.getSystemWindowInsetBottom();
            }

            view.setPadding(horizontal, topBase + topInset, horizontal, bottomBase + bottomInset);
            return insets;
        });
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                view.requestApplyInsets();
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
            }
        });
    }

    private boolean isDarkMode() {
        int nightMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMode == Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void startCameraThread() {
        cameraThread = new HandlerThread("Camera2Thread");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private void stopCameraThread() {
        if (cameraThread == null) {
            return;
        }
        cameraThread.quitSafely();
        try {
            cameraThread.join(1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        cameraThread = null;
        cameraHandler = null;
    }

    private void closeCamera() {
        try {
            if (captureSession != null) {
                captureSession.close();
                captureSession = null;
            }
            if (cameraDevice != null) {
                cameraDevice.close();
                cameraDevice = null;
            }
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
        } catch (RuntimeException ignored) {
        }
    }

    private void initializeCamera() {
        if (!hasCameraPermission() || previewView == null || !previewView.isAvailable()) {
            return;
        }

        loadCameraOptions();
        openSelectedCamera();
    }

    private void openSelectedCamera() {
        CameraOption option = selectedCameraOption();
        if (option == null) {
            setStatus("利用できるカメラが見つかりません");
            return;
        }

        closeCamera();
        activeSensorOrientation = option.sensorOrientation;
        updateLensButton();

        try {
            cameraManager.openCamera(option.cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice openedCamera) {
                    cameraDevice = openedCamera;
                    createCameraSession();
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice disconnectedCamera) {
                    disconnectedCamera.close();
                    if (cameraDevice == disconnectedCamera) {
                        cameraDevice = null;
                    }
                    setStatus("カメラ接続が切れました");
                }

                @Override
                public void onError(@NonNull CameraDevice errorCamera, int error) {
                    errorCamera.close();
                    if (cameraDevice == errorCamera) {
                        cameraDevice = null;
                    }
                    setStatus("カメラを開始できません: ID " + option.cameraId + " error " + error);
                }
            }, cameraHandler);
        } catch (CameraAccessException | RuntimeException e) {
            setStatus("カメラを開始できません: ID " + option.cameraId + " " + e.getMessage());
        }
    }

    private void createCameraSession() {
        if (cameraDevice == null || previewView == null || !previewView.isAvailable()) {
            return;
        }

        try {
            SurfaceTexture texture = previewView.getSurfaceTexture();
            if (texture == null) {
                return;
            }
            texture.setDefaultBufferSize(STREAM_WIDTH, STREAM_HEIGHT);
            Surface previewSurface = new Surface(texture);

            CaptureRequest.Builder requestBuilder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            requestBuilder.addTarget(previewSurface);
            requestBuilder.set(CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            requestBuilder.set(CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_ON);
            requestBuilder.set(CaptureRequest.JPEG_QUALITY, (byte) JPEG_QUALITY);
            requestBuilder.set(CaptureRequest.JPEG_ORIENTATION,
                    normalizeRotation(activeSensorOrientation + manualRotationDegrees));
            Range<Integer> fpsRange = selectFpsRange();
            if (fpsRange != null) {
                requestBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange);
            }

            List<Surface> sessionSurfaces = new ArrayList<>();
            sessionSurfaces.add(previewSurface);
            if (server.isRunning()) {
                imageReader = ImageReader.newInstance(
                        STREAM_WIDTH,
                        STREAM_HEIGHT,
                        ImageFormat.JPEG,
                        1);
                imageReader.setOnImageAvailableListener(reader -> {
                    Image image = null;
                    try {
                        image = reader.acquireLatestImage();
                        if (image == null || !server.isRunning()) {
                            return;
                        }

                        long now = SystemClock.elapsedRealtime();
                        if (now - lastFrameEncodedAtMs < 1000L / STREAM_FPS) {
                            return;
                        }
                        lastFrameEncodedAtMs = now;

                        byte[] jpeg = new byte[image.getPlanes()[0].getBuffer().remaining()];
                        image.getPlanes()[0].getBuffer().get(jpeg);
                        server.updateFrame(jpeg);
                    } finally {
                        if (image != null) {
                            image.close();
                        }
                    }
                }, cameraHandler);

                Surface imageSurface = imageReader.getSurface();
                requestBuilder.addTarget(imageSurface);
                sessionSurfaces.add(imageSurface);
            }

            cameraDevice.createCaptureSession(
                    sessionSurfaces,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(@NonNull CameraCaptureSession session) {
                            captureSession = session;
                            try {
                                session.setRepeatingRequest(requestBuilder.build(), null, cameraHandler);
                                setStatus(server.isRunning() ? "カメラ映像を配信中です" : "配信停止中です");
                            } catch (CameraAccessException | RuntimeException e) {
                                setStatus("配信を開始できません: " + e.getMessage());
                            }
                        }

                        @Override
                        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                            setStatus("カメラセッションを開始できません");
                        }
                    },
                    cameraHandler);
        } catch (CameraAccessException | RuntimeException e) {
            setStatus("カメラを開始できません: " + e.getMessage());
        }
    }

    private CameraOption selectedCameraOption() {
        if (usingFrontCamera) {
            return frontCameraOptions.isEmpty() ? null : frontCameraOptions.get(0);
        }
        if (backCameraOptions.isEmpty()) {
            return null;
        }
        int safeIndex = Math.max(0, Math.min(selectedBackCameraIndex, backCameraOptions.size() - 1));
        return backCameraOptions.get(safeIndex);
    }

    private void loadCameraOptions() {
        backCameraOptions.clear();
        frontCameraOptions.clear();
        try {
            List<String> cameraIds = new ArrayList<>();
            Collections.addAll(cameraIds, cameraManager.getCameraIdList());
            for (int id = 0; id <= 9; id++) {
                String cameraId = String.valueOf(id);
                if (!cameraIds.contains(cameraId)) {
                    cameraIds.add(cameraId);
                }
            }

            for (String cameraId : cameraIds) {
                addCameraOption(cameraId);
            }
        } catch (CameraAccessException | RuntimeException ignored) {
        }

        Collections.sort(backCameraOptions, Comparator
                .comparingDouble((CameraOption option) -> option.focalLength)
                .thenComparing(option -> option.displayId()));
        Collections.sort(frontCameraOptions, Comparator
                .comparing(option -> option.displayId()));
        if (selectedBackCameraIndex >= backCameraOptions.size()) {
            selectedBackCameraIndex = 0;
        }
    }

    private void addCameraOption(String cameraId) {
        CameraCharacteristics characteristics;
        try {
            characteristics = cameraManager.getCameraCharacteristics(cameraId);
        } catch (CameraAccessException | RuntimeException e) {
            return;
        }

        Integer lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING);
        if (lensFacing == null) {
            return;
        }

        CameraOption option = new CameraOption(
                cameraId,
                lensFacing,
                readFocalLength(characteristics),
                readSensorOrientation(characteristics));
        if (lensFacing == CameraCharacteristics.LENS_FACING_BACK
                && SUPPORTED_BACK_CAMERA_IDS.contains(cameraId)) {
            backCameraOptions.add(option);
        } else if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            frontCameraOptions.add(option);
        }
    }

    private int readSensorOrientation(CameraCharacteristics characteristics) {
        Integer orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
        return orientation == null ? 0 : orientation;
    }

    private float readFocalLength(CameraCharacteristics characteristics) {
        float[] focalLengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        if (focalLengths == null || focalLengths.length == 0) {
            return Float.MAX_VALUE;
        }

        float focalLength = focalLengths[0];
        for (float value : focalLengths) {
            focalLength = Math.min(focalLength, value);
        }
        return focalLength;
    }

    private Range<Integer> selectFpsRange() {
        CameraOption option = selectedCameraOption();
        if (option == null) {
            return null;
        }

        try {
            CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(option.cameraId);
            Range<Integer>[] ranges = characteristics.get(
                    CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (ranges == null || ranges.length == 0) {
                return null;
            }

            Range<Integer> best = null;
            for (Range<Integer> range : ranges) {
                if (range.getLower() <= STREAM_FPS && STREAM_FPS <= range.getUpper()) {
                    if (best == null
                            || range.getUpper() < best.getUpper()
                            || (range.getUpper().equals(best.getUpper())
                            && range.getLower() < best.getLower())) {
                        best = range;
                    }
                }
            }

            if (best != null) {
                return best;
            }

            for (Range<Integer> range : ranges) {
                if (best == null || range.getUpper() < best.getUpper()) {
                    best = range;
                }
            }
            return best;
        } catch (CameraAccessException | RuntimeException e) {
            return null;
        }
    }

    private int normalizeRotation(int degrees) {
        int normalized = degrees % 360;
        return normalized < 0 ? normalized + 360 : normalized;
    }

    private void startServer() {
        try {
            server.start();
            updateStreamButton();
            updateAddresses();
        } catch (IOException e) {
            setStatus("8080番ポートで配信を開始できません: " + e.getMessage());
            updateStreamButton();
        }
    }

    private void toggleServer() {
        if (server.isRunning()) {
            server.stop();
        } else {
            startServer();
        }
        openSelectedCamera();
        updateStreamButton();
    }

    private void switchCamera() {
        usingFrontCamera = !usingFrontCamera;
        openSelectedCamera();
    }

    private void switchBackLens() {
        usingFrontCamera = false;
        if (backCameraOptions.size() > 1) {
            selectedBackCameraIndex = (selectedBackCameraIndex + 1) % backCameraOptions.size();
        }
        openSelectedCamera();
        setStatus("背面レンズを" + backLensLabel() + "にしました");
    }

    private void rotateStreamOrientation() {
        manualRotationDegrees = (manualRotationDegrees + 90) % 360;
        updateOrientationButton();
        openSelectedCamera();
        setStatus("配信の向きを" + orientationLabel() + "にしました");
    }

    private void updateStreamButton() {
        streamButton.setText(server.isRunning() ? "配信停止" : "配信開始");
    }

    private void updateLensButton() {
        if (lensButton == null) {
            return;
        }

        if (usingFrontCamera) {
            lensButton.setText("背面レンズ: 前面カメラ中");
            return;
        }

        if (!backCameraOptions.isEmpty()) {
            lensButton.setText("背面レンズ: " + backLensLabel());
        } else {
            lensButton.setText("背面レンズ: なし");
        }
    }

    private String backLensLabel() {
        if (backCameraOptions.isEmpty()) {
            return "標準";
        }

        int safeIndex = Math.max(0, Math.min(selectedBackCameraIndex, backCameraOptions.size() - 1));
        CameraOption option = backCameraOptions.get(safeIndex);
        String label = safeIndex == 0 ? "広角候補" : "背面" + (safeIndex + 1);
        return label + " ID " + option.displayId() + " " + option.focalLengthLabel();
    }

    private void updateOrientationButton() {
        if (orientationButton != null) {
            orientationButton.setText("向き: " + orientationLabel());
        }
    }

    private String orientationLabel() {
        switch (manualRotationDegrees) {
            case 90:
                return "右横";
            case 180:
                return "逆さ";
            case 270:
                return "左横";
            case 0:
            default:
                return "縦";
        }
    }

    private void setStatus(String message) {
        statusText.setText(message);
        updateStreamButton();
    }

    private void updateAddresses() {
        List<String> addresses = findDeviceUrls();
        if (addresses.isEmpty()) {
            addressText.setText("Tailscale接続後、ここに視聴用URLが表示されます");
            return;
        }

        String tailscaleUrl = null;
        for (String address : addresses) {
            if (address.startsWith("http://100.")) {
                tailscaleUrl = address;
                break;
            }
        }

        List<String> localUrls = new ArrayList<>();
        for (String address : addresses) {
            if (!address.startsWith("http://100.")) {
                localUrls.add(address);
            }
        }

        List<String> lines = new ArrayList<>();
        if (tailscaleUrl != null) {
            lines.add("Tailscale URL: " + tailscaleUrl);
        }
        if (!localUrls.isEmpty()) {
            lines.add("端末内URL: " + TextUtils.join(" / ", localUrls));
        }
        addressText.setText(TextUtils.join("\n", lines));
    }

    private List<String> findDeviceUrls() {
        List<String> urls = new ArrayList<>();
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface networkInterface : interfaces) {
                if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }

                for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        urls.add("http://" + Uri.encode(address.getHostAddress()) + ":" + STREAM_PORT + "/");
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return urls;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class CameraOption {
        final String cameraId;
        final int lensFacing;
        final float focalLength;
        final int sensorOrientation;

        CameraOption(String cameraId, int lensFacing, float focalLength, int sensorOrientation) {
            this.cameraId = cameraId;
            this.lensFacing = lensFacing;
            this.focalLength = focalLength;
            this.sensorOrientation = sensorOrientation;
        }

        String displayId() {
            return cameraId;
        }

        String focalLengthLabel() {
            if (focalLength == Float.MAX_VALUE) {
                return "";
            }
            return "(" + String.format(Locale.US, "%.1f", focalLength) + "mm)";
        }
    }
}
