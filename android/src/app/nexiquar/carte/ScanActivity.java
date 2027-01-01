package app.nexiquar.carte;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Scansione barcode/QR con Camera2 + ZXing. Restituisce value/format come result. */
public class ScanActivity extends Activity {
    private TextureView preview;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler bg;
    private volatile boolean busy;
    private volatile boolean done;
    private final MultiFormatReader decoder = new MultiFormatReader();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Arrays.asList(
                BarcodeFormat.CODE_128, BarcodeFormat.EAN_13,
                BarcodeFormat.QR_CODE, BarcodeFormat.CODE_39));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        decoder.setHints(hints);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF120A24);
        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView hint = new TextView(this);
        hint.setText("Inquadra il codice a barre o il QR della carta");
        hint.setTextColor(0xFFFFFFFF);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(32, 48, 32, 16);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hp.gravity = Gravity.TOP;
        root.addView(hint, hp);

        Button cancel = new Button(this);
        cancel.setText("Annulla");
        cancel.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        cp.bottomMargin = 64;
        root.addView(cancel, cp);
        setContentView(root);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 7);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 7 && (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED)) {
            Toast.makeText(this, "Permesso fotocamera negato: inserisci il codice a mano",
                    Toast.LENGTH_LONG).show();
            finish();
        } else if (preview.isAvailable()) {
            openCamera();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        thread = new HandlerThread("nexicarte-scan");
        thread.start();
        bg = new Handler(thread.getLooper());
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (preview.isAvailable()) openCamera();
            else preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { openCamera(); }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
            });
        }
    }

    @Override
    protected void onPause() {
        closeCamera();
        if (thread != null) thread.quitSafely();
        super.onPause();
    }

    private void openCamera() {
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            String id = null;
            for (String cid : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(cid)
                        .get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) { id = cid; break; }
                if (id == null) id = cid;
            }
            if (id == null) { fail("Nessuna fotocamera disponibile"); return; }
            reader = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::onFrame, bg);
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cam) { camera = cam; startPreview(); }
                @Override public void onDisconnected(CameraDevice cam) { cam.close(); }
                @Override public void onError(CameraDevice cam, int error) {
                    cam.close(); fail("Errore fotocamera (" + error + ")");
                }
            }, bg);
        } catch (Exception e) {
            fail("Impossibile aprire la fotocamera");
        }
    }

    private void startPreview() {
        try {
            SurfaceTexture st = preview.getSurfaceTexture();
            st.setDefaultBufferSize(1280, 720);
            Surface surface = new Surface(st);
            List<Surface> targets = Arrays.asList(surface, reader.getSurface());
            camera.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    try {
                        CaptureRequest.Builder b = camera.createCaptureRequest(
                                CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(surface);
                        b.addTarget(reader.getSurface());
                        b.set(CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        s.setRepeatingRequest(b.build(), null, bg);
                    } catch (Exception e) { fail("Anteprima non avviata"); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    fail("Configurazione fotocamera fallita");
                }
            }, bg);
        } catch (Exception e) {
            fail("Anteprima non avviata");
        }
    }

    private void onFrame(ImageReader r) {
        Image image = null;
        try {
            image = r.acquireLatestImage();
            if (image == null || busy || done) return;
            busy = true;
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int w = image.getWidth(), h = image.getHeight();
            int rowStride = plane.getRowStride();
            byte[] yuv = new byte[rowStride * h];
            buf.get(yuv, 0, Math.min(yuv.length, buf.remaining()));
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                    yuv, rowStride, h, 0, 0, w, h, false);
            try {
                Result result = decoder.decodeWithState(
                        new BinaryBitmap(new HybridBinarizer(source)));
                done = true;
                Intent data = new Intent();
                data.putExtra("value", result.getText());
                data.putExtra("format", result.getBarcodeFormat().name());
                runOnUiThread(() -> { setResult(RESULT_OK, data); finish(); });
            } catch (Exception notFound) {
                decoder.reset();
            }
        } catch (Exception ignored) {
            // frame scartato, si riprova col prossimo
        } finally {
            if (image != null) image.close();
            busy = false;
        }
    }

    private void closeCamera() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (camera != null) camera.close(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        session = null; camera = null; reader = null;
    }

    private void fail(String msg) {
        runOnUiThread(() -> {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            finish();
        });
    }
}
