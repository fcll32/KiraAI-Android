package top.kira.host;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Typeface;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** A real card deck: reachable title rails when stacked, separate action cards when spread. */
final class ShellAccordion extends LinearLayout {
    private final ArrayList<LinearLayout> cards = new ArrayList<>();
    private final ArrayList<LinearLayout> headers = new ArrayList<>();
    private final ArrayList<View> bodies = new ArrayList<>();
    private final ArrayList<TextView> summaries = new ArrayList<>();
    private final ArrayList<View> arrows = new ArrayList<>();
    private final ArrayList<String> titles = new ArrayList<>();
    private ViewGroup transitionScene;
    private boolean spread;
    private int expanded = -1;

    ShellAccordion(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
    }

    void addItem(int iconKind, String title, String summary, View body) {
        Context context = getContext();
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(VERTICAL);
        card.setClipToOutline(true);
        card.setBackground(ShellTheme.frost(context, 17).tint(ShellIcons.highlight(iconKind)));
        card.setOutlineAmbientShadowColor(ShellTheme.SHADE); card.setOutlineSpotShadowColor(ShellTheme.SHADE);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        View marker = ShellIcons.view(context, iconKind);
        header.addView(marker, new LayoutParams(dp(32), dp(32)));
        LinearLayout copy = new LinearLayout(context); copy.setOrientation(VERTICAL);
        TextView heading = ShellCards.text(context, title, 14, ShellTheme.INK);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        copy.addView(heading, new LayoutParams(-1, -2));
        TextView note = ShellCards.text(context, summary, 12, ShellTheme.MUTED);
        LayoutParams noteParams = new LayoutParams(-1, -2); noteParams.topMargin = dp(3);
        copy.addView(note, noteParams);
        LayoutParams copyParams = new LayoutParams(0, -2, 1); copyParams.leftMargin = dp(10);
        header.addView(copy, copyParams);
        View arrow = new Chevron(context, ShellIcons.ink(iconKind));
        arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams arrowParams = new LayoutParams(dp(13), dp(13));
        arrowParams.leftMargin = dp(8);
        header.addView(arrow, arrowParams);
        card.addView(header, new LayoutParams(-1, -2));
        body.setVisibility(GONE);
        card.addView(body, new LayoutParams(-1, -2));
        final int index = bodies.size();
        cards.add(card); headers.add(header); bodies.add(body); summaries.add(note);
        arrows.add(arrow); titles.add(title);
        header.setFocusable(true);
        header.setOnClickListener(view -> toggle(index));
        ShellDialogs.pressFeedback(header);
        // 卡片露出的整条标题都能点；编号、文字和箭头仅装饰，不截获触摸或重复读屏。
        header.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        copy.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        marker.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(card, new LayoutParams(-1, -2));
        applyState(false);
    }

    boolean isSpread() { return spread; }
    int getExpandedItem() { return expanded; }

    /** Safe explicit entry point for parent navigation and instrumentation. */
    void collapse() {
        if (!spread) return;
        beginMotion(); spread = false; expanded = -1; applyState(ValueAnimator.areAnimatorsEnabled());
    }

    private void toggle(int index) {
        beginMotion();
        // 点任何露出的卡片先摊开整叠；再次点当前卡片沿原路收回，其他标题切换操作内容。
        if (spread && expanded == index) { spread = false; expanded = -1; }
        else { spread = true; expanded = index; }
        applyState(ValueAnimator.areAnimatorsEnabled());
    }

    private void beginMotion() {
        ViewGroup scene = getParent() instanceof ViewGroup ? (ViewGroup)getParent() : this;
        if (transitionScene != null) TransitionManager.endTransitions(transitionScene);
        TransitionManager.endTransitions(scene);
        transitionScene = scene;
        if (!ValueAnimator.areAnimatorsEnabled() || !isLaidOut()) return;
        // 原生测量后的边界过渡负责摊开与让位，文字不缩放，父布局高度同步变化。
        TransitionSet motion = new TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER);
        motion.addTransition(new ChangeBounds()).addTransition(new Fade().setDuration(ShellTheme.ITEM));
        motion.setDuration(ShellTheme.PANEL).setInterpolator(ShellTheme.ENTER);
        TransitionManager.beginDelayedTransition(scene, motion);
    }

    private void applyState(boolean animate) {
        int count = cards.size();
        for (int i = 0; i < count; i++) {
            LinearLayout card = cards.get(i), header = headers.get(i);
            boolean open = spread && expanded == i;
            LayoutParams params = (LayoutParams)card.getLayoutParams();
            // 只叠住上一张底部的留白，末张没有重叠，所有标题均保留 48dp 点击区域。
            int overlap = spread ? 0 : dp(14);
            int tail = i == count - 1 ? 0 : overlap;
            int inset = spread ? 0 : (count - i - 1) * dp(5);
            params.leftMargin = inset; params.rightMargin = inset;
            params.topMargin = i == 0 ? dp(2) : spread ? dp(6) : -overlap;
            params.bottomMargin = i == count - 1 ? dp(3) : 0;
            card.setLayoutParams(params);
            card.setElevation(dp(spread ? 2 : 2 + i));
            header.setMinimumHeight(dp(48) + tail);
            header.setPadding(dp(12), dp(8), dp(16), dp(8) + tail);
            summaries.get(i).setVisibility(spread ? VISIBLE : GONE);
            bodies.get(i).setVisibility(open ? VISIBLE : GONE);
            header.setSelected(open);
            header.setContentDescription(titles.get(i) + (open ? "，收起叠卡" : spread ? "，查看操作" : "，展开叠卡"));
            View arrow = arrows.get(i); arrow.animate().cancel();
            if (animate) arrow.animate().rotation(open ? 180 : 0).setDuration(ShellTheme.PANEL).setInterpolator(ShellTheme.ENTER).start();
            else arrow.setRotation(open ? 180 : 0);
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (transitionScene != null) TransitionManager.endTransitions(transitionScene);
        transitionScene = null;
        for (View arrow : arrows) arrow.animate().cancel();
        super.onDetachedFromWindow();
    }

    private int dp(int value) { return ShellTheme.dp(getContext(), value); }

    /** Decorative round-capped chevron; the header owns the touch target and the spoken label. */
    static final class Chevron extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        Chevron(Context context, int color) {
            super(context);
            paint.setStyle(android.graphics.Paint.Style.STROKE); paint.setColor(color);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND); paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            float w = getWidth(), h = getHeight(), stroke = Math.max(1f, w * .17f);
            paint.setStrokeWidth(stroke);
            path.reset(); path.moveTo(stroke, h * .34f); path.lineTo(w / 2f, h * .70f); path.lineTo(w - stroke, h * .34f);
            canvas.drawPath(path, paint);
        }
    }
}
