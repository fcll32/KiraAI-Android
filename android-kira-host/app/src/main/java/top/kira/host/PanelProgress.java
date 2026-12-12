package top.kira.host;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** A transient loading strip above the dock. Only WebView supplies the determinate value. */
final class PanelProgress extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint number = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final String[] percentages = new String[101];
    private LinearGradient fill;
    private ValueAnimator sweep, advance;
    private int target;
    private float visual, phase, night;
    private String name;
    private CharSequence fitted = "";
    private boolean pending;
    private final Runnable reveal = this::revealIfPending;

    PanelProgress(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextSize(Math.min(16 * density, 13 * getResources().getDisplayMetrics().scaledDensity));
        number.set(label);
        number.setTextAlign(Paint.Align.RIGHT);
        number.setFontFeatureSettings("tnum");
        for (int i = 0; i <= 100; i++) percentages[i] = i + "%";
        setVisibility(GONE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    void begin(int index) {
        reset();
        pending = true;
        name = index == 1 ? "KiraAI" : "SnowLuma";
        fitLabel();
        // Fast loads only animate the tab. Don't flash a temporary overlay.
        postDelayed(reveal, 160);
    }

    private void revealIfPending() {
        if (!pending || !isAttachedToWindow()) return;
        setVisibility(VISIBLE);
        setContentDescription("正在加载 " + name);
        if (!ValueAnimator.areAnimatorsEnabled()) { invalidate(); return; }
        setAlpha(0);
        setTranslationY(6 * density);
        animate().alpha(1).translationY(0).setDuration(150).setInterpolator(ShellTheme.ENTER).start();
        sweep = ValueAnimator.ofFloat(0, 1);
        sweep.setDuration(1450);
        sweep.setRepeatCount(ValueAnimator.INFINITE);
        sweep.setInterpolator(new LinearInterpolator());
        sweep.addUpdateListener(frame -> { phase = frame.getAnimatedFraction(); invalidate(); });
        sweep.start();
    }

    void progress(int percent) {
        if (!pending || percent <= target || target == 99) return;
        // A progress callback of 100 can precede onPageFinished. Only the latter completes the strip.
        target = Math.min(99, percent);
        moveTo(target);
    }

    void finish() {
        if (!pending) return;
        pending = false;
        removeCallbacks(reveal);
        if (getVisibility() != VISIBLE || !ValueAnimator.areAnimatorsEnabled()) { reset(); return; }
        animate().cancel();
        setAlpha(1);
        setTranslationY(0);
        fitLabel();
        setContentDescription(name + " 已就绪");
        moveTo(100);
        animate().setStartDelay(130).setDuration(155).alpha(0).translationY(4 * density)
            .setInterpolator(ShellTheme.EXIT).withEndAction(this::reset).start();
    }

    private void moveTo(int value) {
        if (advance != null) { advance.cancel(); advance = null; }
        if (!ValueAnimator.areAnimatorsEnabled() || getVisibility() != VISIBLE) {
            visual = value;
            invalidate();
            return;
        }
        advance = ValueAnimator.ofFloat(visual, value);
        advance.setDuration(130);
        advance.setInterpolator(ShellTheme.ENTER);
        advance.addUpdateListener(frame -> { visual = (float) frame.getAnimatedValue(); invalidate(); });
        advance.start();
    }

    void reset() {
        pending = false;
        removeCallbacks(reveal);
        animate().cancel();
        animate().setStartDelay(0);
        if (sweep != null) { sweep.cancel(); sweep = null; }
        if (advance != null) { advance.cancel(); advance = null; }
        target = 0;
        visual = phase = 0;
        setVisibility(GONE);
        setTranslationY(0);
        setAlpha(1);
    }
    void setNight(float value) { night = value; invalidate(); }
    @Override protected void onDetachedFromWindow() { reset(); super.onDetachedFromWindow(); }
    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        fill = new LinearGradient(0, 0, w, 0, new int[]{ShellTheme.PRIMARY, 0xFF9580DA, 0xFF60A8ED, 0xFF36B7AA},
            null, Shader.TileMode.CLAMP);
        fitLabel();
    }

    private void fitLabel() {
        float room = Math.max(0, getWidth() - 48*density - number.measureText("100%"));
        fitted = TextUtils.ellipsize(pending ? "正在加载 " + name : name + " 已就绪", label, room, TextUtils.TruncateAt.END);
    }

    @Override protected void onDraw(Canvas canvas) {
        float left = 16*density, right = getWidth() - left;
        float y = getHeight() - 15*density, r = 2.5f*density;
        if (right <= left) return;
        paint.setColor(ShellTheme.blend(ShellTheme.SURFACE, ShellTheme.NIGHT_RAISED, night));
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), left, left, paint);
        label.setColor(ShellTheme.blend(ShellTheme.INK, ShellTheme.NIGHT_INK, night));
        number.setColor(ShellTheme.blend(ShellTheme.ACCENT, 0xFFC0DFFF, night));
        float baseline = 20*density - (label.ascent() + label.descent()) / 2;
        canvas.drawText(fitted, 0, fitted.length(), left, baseline, label);
        if (target > 0 || !pending) canvas.drawText(percentages[Math.round(visual)], right, baseline, number);
        paint.setColor(ShellTheme.blend(0xFFE7EAF8, ShellTheme.NIGHT_LINE, night));
        canvas.drawRoundRect(left, y-r, right, y+r, r, r, paint);
        float end = left + (right-left)*visual/100f;
        if (target > 0 || !pending) {
            paint.setShader(fill);
            canvas.drawRoundRect(left, y-r, end, y+r, r, r, paint);
            paint.setShader(null);
            paint.setColor(0xFF4D94D3);
            canvas.drawCircle(end, y, r*1.4f, paint);
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(end, y, r*.68f, paint);
        }
        if (pending && sweep != null) {
            // A soft moving highlight provides activity feedback even while the byte count stalls.
            float width = target == 0 ? right - left : end - left;
            float head = left + (width + 22*density) * phase;
            int save = canvas.save();
            canvas.clipRect(left, y-r, left+width, y+r);
            paint.setColor(target == 0 ? ShellTheme.PRIMARY : 0x70FFFFFF);
            canvas.drawRoundRect(head-22*density, y-r, head, y+r, r, r, paint);
            canvas.restoreToCount(save);
        }
    }
}
