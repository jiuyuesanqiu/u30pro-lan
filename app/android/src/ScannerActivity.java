package org.u30lan.client;

import android.app.Activity;
import android.content.Intent;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Decode camera pixels locally; images are neither stored nor sent to other apps. */
@SuppressWarnings("deprecation")
public final class ScannerActivity extends Activity implements SurfaceHolder.Callback {
    private Camera camera;
    private final AtomicBoolean scanning = new AtomicBoolean();
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private SurfaceView surface;
    private TextView title;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        FrameLayout view = new FrameLayout(this);
        surface = new SurfaceView(this);
        view.addView(surface);
        surface.getHolder().addCallback(this);
        title = new TextView(this);
        title.setText("扫描 U30 Pro 配对二维码");
        title.setGravity(Gravity.CENTER);
        title.setTextSize(18);
        title.setPadding(20,140,20,60);
        title.setBackgroundColor(0xa0000000);
        title.setTextColor(0xffffffff);
        view.addView(title, new FrameLayout.LayoutParams(-1,-2));
        Button back = new Button(this);
        back.setText("取消");
        back.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = 150;
        view.addView(back,lp);
        setContentView(view);
    }
    private void start(SurfaceHolder holder) {
        if (camera != null || !holder.getSurface().isValid()) return;
        try {
            camera = Camera.open();
            Camera.Parameters p = camera.getParameters();
            p.setPreviewFormat(ImageFormat.NV21);
            if (p.getSupportedFocusModes().contains("continuous-picture"))
                p.setFocusMode("continuous-picture");
            camera.setParameters(p);
            Camera.Size size = camera.getParameters().getPreviewSize();
            camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback((data, current) -> {
                if (data == null || !scanning.compareAndSet(false,true)) return;
                decoder.execute(() -> {
                    try {
                        LuminanceSource source = new PlanarYUVLuminanceSource(data,size.width,size.height,0,0,size.width,size.height,false);
                        String code = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
                        if (!code.startsWith("u30lan:1:")) throw new IllegalArgumentException();
                        new Protocol.Pairing(code).discardToken();
                        runOnUiThread(() -> {
                            if (camera == current) {
                                setResult(RESULT_OK,new Intent().putExtra("pair",code));
                                finish();
                            }
                        });
                    } catch (IllegalArgumentException bad) {
                        runOnUiThread(() -> title.setText("请扫描 U30 Pro 生成的配对二维码"));
                    } catch (ReaderException ignored) {
                        // Try another preview frame.
                    } finally { scanning.set(false); }
                });
            });
            camera.startPreview();
        } catch (Exception failed) {
            Toast.makeText(this,"相机不可用，请粘贴配对码",Toast.LENGTH_LONG).show();
            finish();
        }
    }
    private void stop() {
        if (camera == null) return;
        camera.setPreviewCallback(null);
        camera.release();
        camera = null;
    }
    @Override public void surfaceCreated(SurfaceHolder holder) { start(holder); }
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) { stop(); }
    @Override public void onResume() { super.onResume(); start(surface.getHolder()); }
    @Override public void onPause() { stop(); super.onPause(); }
    @Override public void onDestroy() { decoder.shutdown(); super.onDestroy(); }
}
