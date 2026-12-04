package com.bookwormdroid;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import bw.engine.Engine;

/**
 * Draws the engine's software surface and forwards touch input, running the game loop on its own
 * render thread. All game logic lives in {@link Engine}; this class is only the Android view.
 */
public final class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    private final Engine engine;
    private final Bitmap frame;
    private final Paint paint = new Paint();
    private final Rect dst = new Rect();
    private Thread thread;
    private volatile boolean running;

    public GameView(Context context, Engine engine) {
        super(context);
        this.engine = engine;
        this.frame = Bitmap.createBitmap(engine.width, engine.height, Bitmap.Config.ARGB_8888);
        getHolder().addCallback(this);
        setFocusable(true);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        running = true;
        thread = new Thread(this, "bookworm-render");
        thread.start();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        dst.set(0, 0, width, height);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        running = false;
        try {
            if (thread != null) thread.join(1000);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void run() {
        long tickNanos = 1_000_000_000L / bw.engine.GameLoop.UPDATES_PER_SECOND;
        long next = System.nanoTime();
        while (running) {
            long now = System.nanoTime();
            if (now < next) {
                try { Thread.sleep((next - now) / 1_000_000L); } catch (InterruptedException e) { break; }
                continue;
            }
            engine.tick();
            render();
            next += tickNanos;
            if (next < now) next = now + tickNanos;
        }
    }

    private void render() {
        SurfaceHolder holder = getHolder();
        Canvas canvas = holder.lockCanvas();
        if (canvas == null) return;
        try {
            frame.setPixels(engine.surface.px, 0, engine.width, 0, 0, engine.width, engine.height);
            if (dst.isEmpty()) dst.set(0, 0, canvas.getWidth(), canvas.getHeight());
            canvas.drawBitmap(frame, null, dst, paint);
        } finally {
            holder.unlockCanvasAndPost(canvas);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float sx = engine.width / (float) Math.max(1, getWidth());
        float sy = engine.height / (float) Math.max(1, getHeight());
        int x = (int) (e.getX() * sx), y = (int) (e.getY() * sy);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                engine.mouseMove(x, y);
                engine.mouseDown(x, y);
                break;
            case MotionEvent.ACTION_MOVE:
                engine.mouseMove(x, y);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                engine.mouseUp(x, y);
                break;
            default:
                break;
        }
        return true;
    }
}
