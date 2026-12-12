package top.kira.host;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.view.Gravity;
import java.util.ArrayList;

/** Keeps page instances separate and confines every transition to the actual content viewport. */
final class PanelWorkspace extends FrameLayout {
    private final ArrayList<View> pages = new ArrayList<>();
    private AnimatorSet transition;
    private int selected = -1;
    private boolean disposed;
    private final PanelProgress loading;

    PanelWorkspace(Context context) {
        super(context);
        loading = new PanelProgress(context);
        int inset = ShellTheme.dp(context, 14);
        LayoutParams params = new LayoutParams(-1, ShellTheme.dp(context, 60), Gravity.BOTTOM);
        params.setMargins(inset, 0, inset, inset);
        ShellTheme.lift(loading, 4);
        // Do not let a tap on the strip hit an action underneath it.
        loading.setClickable(true);
        addView(loading, params);
    }

    void addPage(View page) {
        pages.add(page);
        addView(page, new LayoutParams(-1, -1));
        page.setVisibility(INVISIBLE);
        page.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    void showPage(int index, boolean animate) {
        if (disposed || index < 0 || index >= pages.size()) return;
        if (index == selected) return;
        int previous = selected;
        finishTransition();
        if (previous < 0 || !animate || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
            selected = index;
            settle();
            return;
        }
        slide(previous, index);
    }

    private void slide(int previous, int index) {
        selected = index;
        View next = pages.get(index);
        next.setVisibility(VISIBLE);
        next.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        next.bringToFront();
        loading.bringToFront();
        View old = pages.get(previous);
        old.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        float offset = Math.min(getWidth() * .08f, 24 * getResources().getDisplayMetrics().density) * (index > previous ? 1 : -1);
        next.setAlpha(0f); next.setTranslationX(offset);
        AnimatorSet motion = new AnimatorSet();
        transition = motion;
        motion.playTogether(ObjectAnimator.ofFloat(old, View.ALPHA, 0f),
            ObjectAnimator.ofFloat(old, View.TRANSLATION_X, -offset * .5f),
            ObjectAnimator.ofFloat(next, View.ALPHA, 1f), ObjectAnimator.ofFloat(next, View.TRANSLATION_X, 0f));
        motion.setDuration(ShellTheme.PANEL);
        motion.setInterpolator(ShellTheme.ENTER);
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (transition != motion) return;
                transition = null;
                settle();
            }
        });
        motion.start();
    }

    void beginNavigation(int index) {
        if (disposed) return;
        loading.bringToFront();
        loading.begin(index);
    }
    void documentProgress(int percent) { loading.progress(percent); }
    void documentFinished() { loading.finish(); }
    void cancelLoading() { loading.reset(); }
    void setNight(float value) { loading.setNight(value); }

    private void settle() {
        for (int i = 0; i < pages.size(); i++) {
            View page = pages.get(i);
            page.setAlpha(1f); page.setTranslationX(0f);
            page.setVisibility(i == selected ? VISIBLE : INVISIBLE);
            page.setImportantForAccessibility(i == selected ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    void finishTransition() {
        if (transition != null) {
            AnimatorSet previous = transition; transition = null;
            previous.removeAllListeners(); previous.cancel();
        }
        settle();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) { return transition != null || super.onInterceptTouchEvent(event); }
    @Override protected void onDetachedFromWindow() { finishTransition();cancelLoading();super.onDetachedFromWindow(); }
    void dispose() { disposed = true;finishTransition();cancelLoading(); }
}
