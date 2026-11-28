package com.cloudgenshin.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * Full-screen transparent SurfaceView used to punch a persistent hole in the
 * host window. SurfaceFlinger keeps the hole valid continuously (unlike the
 * one-frame gap produced by toggling the window PixelFormat), so the Amlogic
 * hardware video plane behind the window can show through. The SurfaceView's
 * own surface is cleared to fully transparent and never painted opaque.
 */
public class HoleSurfaceView extends SurfaceView implements SurfaceHolder.Callback {

    public HoleSurfaceView(Context context) {
        super(context);
        SurfaceHolder holder = getHolder();
        holder.setFormat(PixelFormat.TRANSLUCENT);
        holder.addCallback(this);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setClickable(false);
        setVisibility(GONE);
    }

    private void logSurface(String event, int format, int width, int height) {
        InputLogger logger = InputLogger.get();
        if (logger != null) {
            logger.logEvent("SURFACE hole " + event + " format=0x"
                    + Integer.toHexString(format) + " size=" + width + "x" + height
                    + " visibility=" + getVisibility());
        }
    }

    private void clearTransparent() {
        SurfaceHolder holder = getHolder();
        Canvas canvas = null;
        try {
            canvas = holder.lockCanvas();
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        } catch (Exception ignored) {
        } finally {
            if (canvas != null) {
                try {
                    holder.unlockCanvasAndPost(canvas);
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        logSurface("created", 0, getWidth(), getHeight());
        clearTransparent();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        logSurface("changed", format, width, height);
        clearTransparent();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        logSurface("destroyed", 0, getWidth(), getHeight());
    }
}
