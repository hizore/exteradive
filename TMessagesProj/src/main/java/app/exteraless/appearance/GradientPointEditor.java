package app.exteraless.appearance;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.Components.LayoutHelper;

/** The preview uses the same normalized coordinate system and renderer as the finished screen. */
final class GradientPointEditor extends FrameLayout {
    interface Listener {
        void select(int index);
        void move(int index, int x, int y);
        void dragging(boolean dragging);
    }

    private final ProfileBackdrop backdrop = new ProfileBackdrop();
    private final Handle[] handles = new Handle[GradientStops.MAX];
    private final Listener listener;
    private final int base, ink;
    private final int target = dp(48), inset = target / 2;
    private GradientStops points, display;
    private int selected = -1;

    GradientPointEditor(Context context, int base, int ink, Listener listener) {
        super(context);
        this.listener = listener;
        this.base = base;
        this.ink = ink;
        setWillNotDraw(false);
        backdrop.setCornerRadius(dp(18));
        backdrop.setPointInset(inset);
        for (int i = 0; i < handles.length; i++) {
            handles[i] = new Handle(context, i);
            addView(handles[i], LayoutHelper.createFrame(48, 48, Gravity.TOP | Gravity.LEFT));
        }
    }

    void set(GradientStops points, GradientStops display, int selected) {
        this.points = points;
        this.display = display;
        for (int i = 0; i < handles.length; i++) {
            Handle h = handles[i];
            h.setVisibility(i < points.size() ? VISIBLE : GONE);
            if (i < points.size()) h.update(points.get(i).color(), selected == i);
        }
        if (this.selected != selected) handles[selected].bringToFront();
        this.selected = selected;
        positionHandles();
        invalidate();
    }

    private void positionHandles() {
        if (points == null) return;
        for (int i = 0; i < points.size(); i++) {
            GradientStops.Point p = points.get(i);
            handles[i].setTranslationX(p.x() * (getWidth() - target) / (float) GradientStops.SCALE);
            handles[i].setTranslationY(p.y() * (getHeight() - target) / (float) GradientStops.SCALE);
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        backdrop.setBounds(0, 0, w, h);
        positionHandles();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (display != null) {
            backdrop.setCustomPalette(base, display, ink);
            backdrop.draw(canvas);
        }
    }

    private final class Handle extends TextView {
        final int index;
        final GradientDrawable disc = new GradientDrawable();
        int color;
        int originX, originY;
        float downX, downY;
        boolean moved;

        Handle(Context context, int index) {
            super(context);
            this.index = index;
            setText(String.valueOf(index + 1));
            setGravity(Gravity.CENTER);
            setIncludeFontPadding(false);
            setTypeface(AndroidUtilities.bold());
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            setFocusable(true);
            setContentDescription(formatString(R.string.OEGradientPoint, index + 1));
            disc.setShape(GradientDrawable.OVAL);
            setBackground(new InsetDrawable(disc, dp(8)));
            setOnClickListener(v -> listener.select(index));
        }

        void update(int argb, boolean active) {
            if (color == argb && isSelected() == active) return;
            color = argb;
            setSelected(active);
            int contrast = ColorUtils.calculateLuminance(color) > .179 ? Color.BLACK : Color.WHITE;
            disc.setColor(color);
            disc.setStroke(dp(active ? 3 : 1), contrast);
            setTextColor(contrast);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    listener.dragging(true);
                    listener.select(index);
                    downX = e.getRawX(); downY = e.getRawY();
                    originX = points.get(index).x(); originY = points.get(index).y();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!moved && Math.hypot(dx, dy) <= ViewConfiguration.get(getContext()).getScaledTouchSlop()) return true;
                    moved = true;
                    listener.move(index, originX + Math.round(dx * GradientStops.SCALE / Math.max(1, GradientPointEditor.this.getWidth() - target)),
                            originY + Math.round(dy * GradientStops.SCALE / Math.max(1, GradientPointEditor.this.getHeight() - target)));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    getParent().requestDisallowInterceptTouchEvent(false);
                    listener.dragging(false);
                    if (!moved && e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                    return true;
            }
            return super.onTouchEvent(e);
        }

        @Override public boolean onKeyDown(int key, KeyEvent event) {
            int dx = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
            int dy = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            if (dx == 0 && dy == 0) return super.onKeyDown(key, event);
            listener.select(index);
            GradientStops.Point p = points.get(index);
            listener.move(index, p.x() + dx * 25, p.y() + dy * 25);
            return true;
        }
    }
}
