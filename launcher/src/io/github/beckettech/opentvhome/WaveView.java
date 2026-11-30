/*
 * Adapted from XMB Home by amachador, https://github.com/amachador/xmb-home (app/src/main/java/com/oso/xmbhome/WaveView.java),
 * MIT License, Copyright (c) 2026 amachador. Full licence text: THIRD_PARTY/xmb-home-LICENSE.txt. Changed: package name; refreshSky honours Sky.fixedRgb; Calendar instead of java.time (API 25); can be stopped for a still background; sleeps between frames instead of waking every vsync; 12 fps at quarter resolution with a coarser edge.
 */
package io.github.beckettech.opentvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.Choreographer;
import android.view.View;


/**
 * The background: the month colour at the hour's brightness, plus the waves: two smooth
 * translucent sheets, each a single long trough filled down to the bottom, drifting slowly in
 * opposite directions so they overlap into three tones and now and then cross. Redraws at 12 fps
 * only while started; the colour is recomputed once a minute.
 *
 * Drawn at quarter resolution into its own GPU layer and scaled up 4x: the soft shapes don't need
 * full resolution, the per-frame cost (two gradients, two wave paths that change every frame and are
 * rasterised on the CPU) scales with the layer's pixels, and frames where only the menu changes reuse the layer.
 */
final class WaveView extends View implements Choreographer.FrameCallback {
    private static final long FRAME_NS = 83_333_333L;   // 12 fps: the waves drift slowly, and fewer frames cut every per-frame cost
    private static final int S = 4;   // layer scale: drawn at 1/S resolution
    private static final float STEP = 24;   // edge point spacing (dp): a 1630 dp trough is still smooth
    private static final double K = Math.PI * 2 / 1630;   // one trough is ~1.7 screen widths (dp)

    private final float dp;
    private final Paint bg = new Paint(), fill = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path(), edge = new Path();
    private final Sheet[] sheets = {
            new Sheet(330, 40, .17, .6, 12, .10f, .16f, .45f, .10f),
            new Sheet(382, 36, -.11, 2.9, -16, .12f, .24f, .60f, .08f)};
    private int colour = -1;
    private float brightness = -1;
    private boolean running;
    private long lastFrameNs;
    private double seconds;
    private java.util.function.DoubleConsumer onTick;

    /** Called on every 12 fps tick with the running time, so other slow animations can share it. */
    void setOnTick(java.util.function.DoubleConsumer tick) { onTick = tick; }

    private static final class Sheet {
        final float base, amp, tilt, topAlpha, bottomAlpha, liftToWhite, rimAlpha;
        final double speed, phase;   // radians per second (sign = direction), starting phase
        LinearGradient shader;

        Sheet(float base, float amp, double speed, double phase, float tilt,
              float topAlpha, float bottomAlpha, float lift, float rimAlpha) {
            this.base = base; this.amp = amp; this.speed = speed; this.phase = phase; this.tilt = tilt;
            this.topAlpha = topAlpha; this.bottomAlpha = bottomAlpha; this.liftToWhite = lift; this.rimAlpha = rimAlpha;
        }

        /** Edge height in dp at x dp across a screen wDp wide. */
        float y(float x, float wDp, double t) {
            return (float) (base + tilt * (x / wDp - .5f) * 2 + amp * Math.sin(x * K + t * speed + phase));
        }
    }

    WaveView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density / S;
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(1 * dp);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setPivotX(0);
        setPivotY(0);
        setScaleX(S);
        setScaleY(S);
        refreshSky();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension((MeasureSpec.getSize(wSpec) + S - 1) / S, (MeasureSpec.getSize(hSpec) + S - 1) / S);
    }

    /** Called on start and every minute (TIME_TICK). */
    void refreshSky() {
        java.util.Calendar now = Sky.now();
        int c = Sky.fixedRgb >= 0 ? Sky.fixedRgb : Sky.colour(now);
        float b = Sky.fixedRgb >= 0 ? Sky.FIXED_BRIGHTNESS : Sky.brightness(now);
        if (c == colour && b == brightness && getWidth() > 0 && bg.getShader() != null) return;
        colour = c;
        brightness = b;
        buildShaders();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        buildShaders();
    }

    private void buildShaders() {
        int w = getWidth(), h = getHeight();
        if (w == 0) return;
        int lit = Sky.scale(colour, brightness);
        // CSS 170deg: top-left-ish to bottom-right-ish, darker at the top so the clock stays readable.
        bg.setShader(new LinearGradient(w * 0.54f, 0, w * 0.44f, h,
                new int[] {0xFF000000 | Sky.scale(lit, .45f), 0xFF000000 | Sky.scale(lit, .8f), 0xFF000000 | lit},
                new float[] {0, .6f, 1}, Shader.TileMode.CLAMP));
        for (Sheet s : sheets) {
            int rgb = Sky.lift(colour, s.liftToWhite);
            float top = (s.base - s.amp - Math.abs(s.tilt)) * dp;
            s.shader = new LinearGradient(0, top, 0, h, alpha(rgb, s.topAlpha), alpha(rgb, s.bottomAlpha), Shader.TileMode.CLAMP);
        }
    }

    private static int alpha(int rgb, float a) {
        return (Math.round(a * 255) << 24) | rgb;
    }

    /** Safe to call any number of times: drops any pending callback first, so there is only ever one loop. */
    void start() {
        Choreographer ch = Choreographer.getInstance();
        ch.removeFrameCallback(this);
        if (!running) lastFrameNs = 0;
        running = true;
        ch.postFrameCallback(this);
        invalidate();
    }

    void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        if (lastFrameNs == 0 || frameTimeNanos - lastFrameNs >= FRAME_NS - 8_000_000L) {   // slack: the first vsync after the 70 ms sleep counts: 83 ms at 60 Hz, 80 ms at 50 Hz, 100 ms at 30 Hz
            if (lastFrameNs != 0) seconds += (frameTimeNanos - lastFrameNs) / 1e9;
            lastFrameNs = frameTimeNanos;
            invalidate();
            if (onTick != null) onTick.accept(seconds);
            Choreographer.getInstance().postFrameCallbackDelayed(this, 70);   // sleep through the in-between vsyncs: ~12 wakes a second
            return;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        canvas.drawRect(0, 0, w, h, bg);
        float wDp = w / dp;
        for (Sheet s : sheets) {
            edge.rewind();
            for (float x = 0; x <= wDp + STEP; x += STEP) {
                float y = s.y(x, wDp, seconds) * dp;
                if (x == 0) edge.moveTo(0, y); else edge.lineTo(x * dp, y);
            }
            path.set(edge);   // the sheet: the edge, filled down to the bottom
            path.lineTo(w, h);
            path.lineTo(0, h);
            path.close();
            fill.setShader(s.shader);
            canvas.drawPath(path, fill);
            rim.setColor(alpha(0xFFFFFF, s.rimAlpha));
            canvas.drawPath(edge, rim);
        }
    }
}
