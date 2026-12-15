package bi.redecanais.app.core;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/**
 * Lightweight, high-contrast virtual mouse pointer overlay for Smart TV / Android TV remotes.
 * Never intercepts physical touch events so phones & tablets work 100% natively.
 */
public class CursorOverlayView extends View {

    private float cursorX = -1f;
    private float cursorY = -1f;
    private boolean cursorVisible = false;
    private boolean clicking = false;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pointerPath = new Path();
    private final float density;

    public CursorOverlayView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.WHITE);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(Color.BLACK);
        strokePaint.setStrokeWidth(2.4f * density);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(Color.argb(110, 0, 0, 0));

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(Color.parseColor("#FF2E2E"));
        ringPaint.setStrokeWidth(3f * density);

        setClickable(false);
        setFocusable(false);
    }

    public void setCursorVisible(boolean visible) {
        this.cursorVisible = visible;
        if (visible && (cursorX < 0 || cursorY < 0)) {
            cursorX = getWidth() > 0 ? getWidth() / 2f : 400f;
            cursorY = getHeight() > 0 ? getHeight() / 2f : 240f;
        }
        invalidate();
    }

    public boolean isCursorVisible() {
        return cursorVisible;
    }

    public float getCursorX() {
        return cursorX;
    }

    public float getCursorY() {
        return cursorY;
    }

    public void setCursorPosition(float x, float y) {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            cursorX = Math.max(4f, Math.min(w - 4f, x));
            cursorY = Math.max(4f, Math.min(h - 4f, y));
        } else {
            cursorX = x;
            cursorY = y;
        }
        invalidate();
    }

    public void moveBy(float dx, float dy) {
        if (cursorX < 0 || cursorY < 0) {
            cursorX = getWidth() / 2f;
            cursorY = getHeight() / 2f;
        }
        setCursorPosition(cursorX + dx, cursorY + dy);
    }

    public void showClickPulse() {
        clicking = true;
        invalidate();
        postDelayed(new Runnable() {
            @Override
            public void run() {
                clicking = false;
                invalidate();
            }
        }, 180);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (cursorX < 0 || cursorY < 0) {
            cursorX = w / 2f;
            cursorY = h / 2f;
        } else {
            cursorX = Math.max(4f, Math.min(w - 4f, cursorX));
            cursorY = Math.max(4f, Math.min(h - 4f, cursorY));
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!cursorVisible) return;

        float s = density;
        if (clicking) {
            canvas.drawCircle(cursorX, cursorY, 18f * s, ringPaint);
        }

        // Soft drop shadow
        pointerPath.reset();
        buildPointerPath(cursorX + 2.5f * s, cursorY + 3f * s, s);
        canvas.drawPath(pointerPath, shadowPaint);

        // Crisp white pointer with dark border
        pointerPath.reset();
        buildPointerPath(cursorX, cursorY, s);
        canvas.drawPath(pointerPath, fillPaint);
        canvas.drawPath(pointerPath, strokePaint);
    }

    private void buildPointerPath(float x, float y, float s) {
        pointerPath.moveTo(x, y);
        pointerPath.lineTo(x, y + 26f * s);
        pointerPath.lineTo(x + 7f * s, y + 19.5f * s);
        pointerPath.lineTo(x + 12f * s, y + 29f * s);
        pointerPath.lineTo(x + 16.5f * s, y + 26.8f * s);
        pointerPath.lineTo(x + 11.5f * s, y + 17.5f * s);
        pointerPath.lineTo(x + 20f * s, y + 17.5f * s);
        pointerPath.close();
    }
}
