package top.kira.host;

import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.ProgressBar;

/** Shared presentation tokens; component state stays with its existing owners. */
final class ShellTheme {
    static final int PAGE = 0xFFEFEFF9, SURFACE = 0xFFFDFDFF, INK = 0xFF353650;
    static final int MUTED = 0xFF5D617D, LINE = 0xFFDBDFF1, SOFT = 0xFFEFF3FC;
    static final int ACCENT = 0xFF544B9E, SKY_INK = 0xFF356593, NIGHT = 0xFF2F304B;
    static final int PEARL_END = 0xFFEFF3FF, PRIMARY = 0xFF655CB6;
    static final int LAVENDER_SOFT = 0xFFEBE8FD, SKY_SOFT = 0xFFE3F1FE, DISABLED = 0xFF969BB4;
    static final int CORAL_INK = 0xFF9F4064, CORAL_SOFT = 0xFFFFE6EB, BLOOM_CORAL = 0xFFFFA6B2;
    static final int MINT_INK = 0xFF196D61, MINT_SOFT = 0xFFDCF6EF, BLOOM_MINT = 0xFF76DCC4;
    static final int APRICOT_INK = 0xFF8B5319, APRICOT_SOFT = 0xFFFFEFD8, BLOOM_APRICOT = 0xFFFFC375;
    static final int PRIMARY_END = 0xFF486EB4;
    /** Jelly blooms and the lavender cast of every floating shadow. */
    static final int BLOOM_LAVENDER = 0xFFACA4F7, BLOOM_SKY = 0xFF80C3F7, SHADE = 0xFF64699C, GLOW = 0xFF8589DF;
    /** 夜间外观：与注入面板样式（shell-theme.css 的 :root.dark）同一套色值，标题栏、底栏和系统栏跟随 KiraAI 面板切换。 */
    static final int NIGHT_PAGE = 0xFF23253B, NIGHT_SURFACE = 0xFF2D3049, NIGHT_RAISED = 0xFF373B56;
    static final int NIGHT_INK = 0xFFF5F6FF, NIGHT_MUTED = 0xFFBEC6E3, NIGHT_LINE = 0xFF494F70;
    /** 日间系统栏底色（与 HostTheme 一致），夜间渐变的起点。 */
    static final int DAY_STATUS = 0xFFDBDFF5, DAY_NAVIGATION = 0xFFDADFF5;
    static final PathInterpolator ENTER = new PathInterpolator(.22f, 1f, .36f, 1f);
    static final PathInterpolator EXIT = new PathInterpolator(.4f, 0f, 1f, 1f);
    static final PathInterpolator BOTH = new PathInterpolator(.4f, 0f, .2f, 1f);
    /** Settles a little past the target and eases back, like set jelly. */
    static final PathInterpolator JELLY = new PathInterpolator(.3f, 1.42f, .5f, 1f);
    static final long PANEL = 400, CLOSE = 300, ITEM = 220, STAGGER = 40, FLIP = 600;
    static int dp(Context context, float size) { return Math.round(size * context.getResources().getDisplayMetrics().density); }
    static GradientDrawable surface(Context context, int color, int radius, int border) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(context, radius));
        if (border != Color.TRANSPARENT) shape.setStroke(dp(context, 1), border);
        return shape;
    }
    static GradientDrawable gradient(Context context, int first, int second, int radius, int border) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{first,second});
        shape.setCornerRadius(dp(context,radius));
        if (border != Color.TRANSPARENT) shape.setStroke(dp(context,1),border);
        return shape;
    }
    /** Milky card that picks up the backdrop's blush. Fills stay opaque: an elevated see-through body would show its own shadow as a dark inner ring. */
    static ShellGlass glass(Context context, int radius) { return new ShellGlass(context, radius, 0xFFFEFEFF, 0xFFF1F5FF); }
    /** Whiter sheet for layered decks, bars and floating rails. */
    static ShellGlass frost(Context context, int radius) { return new ShellGlass(context, radius, 0xFFFFFFFF, 0xFFF4F6FF); }
    /** Night counterpart of frost: the panel's raised dark surface with a hairline, no gloss. */
    static ShellGlass nightFrost(Context context, int radius) { return new ShellGlass(context, radius, NIGHT_RAISED, NIGHT_SURFACE).edge(NIGHT_LINE).gloss(0); }
    static int blend(int from, int to, float fraction) {
        return Color.argb(Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * fraction),
            Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction),
            Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction),
            Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction));
    }
    /** Tinted elevation: a soft lavender halo instead of the default grey. */
    static void lift(View view, float height) {
        view.setElevation(dp(view.getContext(), height));
        view.setOutlineAmbientShadowColor(SHADE); view.setOutlineSpotShadowColor(SHADE);
    }
    static int tint(int accent) {
        return Color.rgb((Color.red(accent) + 255 * 9) / 10, (Color.green(accent) + 255 * 9) / 10, (Color.blue(accent) + 255 * 9) / 10);
    }
    static void textButton(Button button) {
        Context context = button.getContext();
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x18544B9E), null,
            surface(context, Color.WHITE, 12, Color.TRANSPARENT)));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
            new int[]{DISABLED, ACCENT}));
        button.setPadding(dp(context, 6), dp(context, 4), dp(context, 6), dp(context, 4));
        ShellDialogs.pressFeedback(button);
    }
    static void button(Button button, int accent, boolean primary) {
        Context context = button.getContext(); button.setAllCaps(false); button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinWidth(0); button.setMinimumWidth(0);
        button.setMinHeight(dp(context, 48)); button.setMinimumHeight(dp(context, 48));
        button.setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6));
        button.setBackgroundTintList(null);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, surface(context, 0xFFEAEAF6, 16, 0xFFF5F6FC));
        // 主操作沿雾紫过渡到蓝色，其他显式指定的强调色（如危险操作）保持原样。
        int start = accent == ACCENT ? PRIMARY : accent;
        int end = accent == ACCENT ? PRIMARY_END : accent;
        states.addState(new int[]{}, primary
            ? new ShellGlass(context, 16, start, end).diagonal().edge(0x33FFFFFF).gloss(0)
            : new ShellGlass(context, 16, 0xFFFFFFFF, 0xFFF4F6FF).edge(LINE).gloss(0));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x35FFFFFF : 0x14544B9E), states, null));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}}, new int[]{DISABLED, primary ? Color.WHITE : INK}));
        // 可用时浮起并带同色光晕，按下贴近表面，停用时落回平面；阴影只跟随真实可用状态。
        float rest = dp(context, primary ? 5 : 1.5f), pressed = dp(context, primary ? 1.5f : .5f);
        StateListAnimator lift = new StateListAnimator();
        lift.addState(new int[]{-android.R.attr.state_enabled}, ObjectAnimator.ofFloat(button, View.TRANSLATION_Z, 0f).setDuration(0));
        lift.addState(new int[]{android.R.attr.state_pressed}, ObjectAnimator.ofFloat(button, View.TRANSLATION_Z, pressed).setDuration(80));
        lift.addState(new int[]{}, ObjectAnimator.ofFloat(button, View.TRANSLATION_Z, rest).setDuration(160));
        button.setElevation(0); button.setStateListAnimator(lift);
        int halo = primary ? (accent == ACCENT ? GLOW : accent) : SHADE;
        button.setOutlineAmbientShadowColor(halo); button.setOutlineSpotShadowColor(halo);
        button.refreshDrawableState();
        button.getBackground().setState(button.getDrawableState());
        button.jumpDrawablesToCurrentState();
        ShellDialogs.pressFeedback(button);
    }
    /** Rounded track with a solid violet fill; the determinate bar keeps the platform clip behaviour. */
    static void progress(ProgressBar bar) {
        Context context = bar.getContext();
        GradientDrawable track = surface(context, 0x4D9FAAE0, 8, Color.TRANSPARENT);
        GradientDrawable value = surface(context, PRIMARY, 8, Color.TRANSPARENT);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{track, new ClipDrawable(value, Gravity.START, ClipDrawable.HORIZONTAL)});
        layers.setId(0, android.R.id.background); layers.setId(1, android.R.id.progress);
        bar.setProgressTintList(null); bar.setProgressBackgroundTintList(null);
        bar.setProgressDrawable(layers);
        bar.setIndeterminateTintList(ColorStateList.valueOf(PRIMARY));
    }
    static void reveal(View view, int index) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(0f); view.setTranslationY(dp(view.getContext(), 10));
        view.animate().alpha(1f).translationY(0).setStartDelay(index * STAGGER).setDuration(ITEM).setInterpolator(ENTER).start();
    }
}
