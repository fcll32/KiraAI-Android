package top.kira.host;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.PowerManager;
import android.util.SparseArray;
import org.json.JSONObject;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Native shell tools. The activity owns the selected page and every business action. */
public final class ShellDrawer extends FrameLayout {
    public interface Listener {
        void onAction(int action);
        void onOpenChanged(boolean open);
    }

    private static final int INK = ShellTheme.INK;
    private static final int MUTED = ShellTheme.MUTED;
    private static final int WIDTH_DP = 280;
    private final Listener listener;
    private final View scrim;
    private final LinearLayout panel;
    private final View closeButton;
    private ValueAnimator animator;
    private float progress;
    private int panelWidth;
    private boolean opened;
    private boolean disposed;
    private Runnable afterClose;
    private final java.util.ArrayList<View> rows = new java.util.ArrayList<>();
    private final SparseArray<StatusDot> statusDots = new SparseArray<>();
    private final SparseArray<View> statusRows = new SparseArray<>();
    private final SparseArray<String> titles = new SparseArray<>();

    public ShellDrawer(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setVisibility(GONE);
        setFocusableInTouchMode(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setAccessibilityPaneTitle("菜单");
        setClipChildren(false);

        scrim = new View(context);
        scrim.setBackgroundColor(INK);
        scrim.setAlpha(0f);
        scrim.setContentDescription("关闭菜单");
        scrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrim.setOnClickListener(view -> close());
        addView(scrim, new LayoutParams(-1, -1));

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setPadding(dp(12), dp(6), dp(12), dp(4));
        // 雾紫底色延伸到屏幕边缘。
        panel.setBackground(new ShellGlass(context, 22, 0xFFF8F9FF, 0xFFECF0FC).openLeft());
        panel.setClipToOutline(true);
        ShellTheme.lift(panel, 16);
        addView(panel, new LayoutParams(dp(WIDTH_DP), -1, Gravity.LEFT));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(6), 0, 0, 0);
        header.addView(ShellIcons.view(context, ShellIcons.CORE), new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView brand = text("KiraAI", 17, INK);
        brand.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        brand.setAccessibilityHeading(true);
        brand.setPadding(dp(10), 0, 0, 0);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        closeButton = ShellIcons.view(context, ShellIcons.CLOSE);
        closeButton.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        closeButton.setContentDescription("关闭菜单");
        closeButton.setFocusable(true);
        closeButton.setOnClickListener(view -> close());
        closeButton.setBackground(ripple(24));
        ShellDialogs.pressFeedback(closeButton);
        header.addView(closeButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout tools = new LinearLayout(context);
        tools.setOrientation(LinearLayout.VERTICAL);
        section(tools, "面板工具", ShellTheme.ACCENT);
        tools.addView(action("KiraAI 首次默认令牌", 0, false));
        tools.addView(action("SnowLuma 初始密码", 1, false));
        tools.addView(action("刷新 KiraAI 面板", 2, false));
        tools.addView(action("刷新 SnowLuma 面板", 12, false));
        section(tools, "更新与备份", ShellTheme.APRICOT_INK);
        tools.addView(action("KiraAI 备份管理", 3, false));
        tools.addView(action("修复 SnowLuma", 4, false));
        tools.addView(action("卸载本机 SnowLuma", 13, false));
        tools.addView(action("更新 APK", 5, false));
        section(tools, "日志与设置", ShellTheme.MINT_INK);
        tools.addView(action("环境安装日志", 6, false));
        tools.addView(action("SnowLuma 日志", 8, false));
        tools.addView(action("后台与电池设置", 9, false));
        tools.addView(action("环境变量", 11, false));
        tools.addView(action("新手引导", 14, false));
        scroll.addView(tools, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        View divider = new View(context);
        divider.setBackgroundColor(ShellTheme.LINE);
        panel.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        panel.addView(action("关于", 10, true));
        applyProgress(0f);
    }

    public void open() { setOpen(true, true); }
    public void close() { setOpen(false, true); }
    public boolean isOpen() { return opened; }

    public void dispose() {
        if (disposed) return;
        cancelAnimation();
        boolean wasOpen = opened;
        opened = false;
        disposed = true;
        applyProgress(0f);
        setVisibility(GONE);
        if (wasOpen) listener.onOpenChanged(false);
    }

    private void setOpen(boolean value, boolean animate) {
        if (disposed || (opened == value && animate)) return;
        cancelAnimation();
        boolean changed = opened != value;
        opened = value;
        if (value) setVisibility(VISIBLE);
        if (changed) listener.onOpenChanged(value);
        if (value) {
            for (int i=0; i<rows.size(); i++) ShellTheme.reveal(rows.get(i), i);
            closeButton.requestFocus();
            panel.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        }
        float target = value ? 1f : 0f;
        if (!animate || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled() || progress == target) {
            applyProgress(target);
            if (!value) { setVisibility(GONE); completeClose(); }
            return;
        }
        ValueAnimator next = ValueAnimator.ofFloat(progress, target);
        animator = next;
        next.setDuration(Math.max(1L, Math.round((value ? ShellTheme.PANEL : ShellTheme.CLOSE) * Math.abs(target - progress))));
        next.setInterpolator(value ? ShellTheme.ENTER : ShellTheme.EXIT);
        next.addUpdateListener(animation -> applyProgress((float) animation.getAnimatedValue()));
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                applyProgress(opened ? 1f : 0f);
                if (!opened) { setVisibility(GONE); completeClose(); }
            }
        });
        next.start();
    }

    private void completeClose() {
        Runnable action = afterClose; afterClose = null;
        if (action != null && !disposed) action.run();
    }

    private void cancelAnimation() {
        if (animator == null) return;
        animator.removeAllUpdateListeners();
        animator.removeAllListeners();
        animator.cancel();
        animator = null;
    }

    private void applyProgress(float value) {
        progress = Math.max(0f, Math.min(1f, value));
        panel.setTranslationX(-panelWidth * (1f - progress));
        scrim.setAlpha(0.35f * progress);
        if (getParent() instanceof android.view.ViewGroup) {
            android.view.ViewGroup host=(android.view.ViewGroup)getParent();
            int contentIndex=host.indexOfChild(this)-1;
            if (contentIndex>=0) {
                View content=host.getChildAt(contentIndex);
                content.setScaleX(1f-.04f*progress); content.setScaleY(1f-.04f*progress);
            }
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED)
            width = getResources().getDisplayMetrics().widthPixels;
        panelWidth = Math.max(0, Math.min(dp(WIDTH_DP), width - dp(32)));
        ((LayoutParams) panel.getLayoutParams()).width = panelWidth;
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        applyProgress(progress);
    }

    @Override protected void onDetachedFromWindow() {
        cancelAnimation();
        applyProgress(opened ? 1f : 0f);
        if (!opened) setVisibility(GONE);
        super.onDetachedFromWindow();
    }

    private void section(LinearLayout parent, String title, int color) {
        TextView heading = text(title, 11, color);
        heading.setPadding(dp(10), dp(6), dp(10), dp(2));
        heading.setLetterSpacing(0);
        heading.setAccessibilityHeading(true);
        parent.addView(heading, new LinearLayout.LayoutParams(-1, -2));
    }

    private View action(String title, int index, boolean about) {
        ActionRow row = new ActionRow(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(4), dp(10), dp(4));
        row.setMinimumHeight(dp(48));
        row.setBackground(ripple(12));
        rows.add(row);
        ShellDialogs.pressFeedback(row);
        row.setContentDescription(about ? title + "，版本 " + BuildConfig.VERSION_NAME : title);
        row.addView(ShellIcons.view(getContext(), ShellIcons.actionKind(index)),
            new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView label = text(title, 14, INK);
        label.setPadding(dp(10), 0, dp(6), 0);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        statusRows.put(index, row);
        titles.put(index, title);
        if (about) {
            TextView version = text("v" + BuildConfig.VERSION_NAME, 12, MUTED);
            version.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(version);
        } else if (index != 5 && index != 13 && index != 14) {
            StatusDot status = new StatusDot(getContext());
            status.setTag("status-dot-" + index);
            statusDots.put(index, status);
            row.addView(status, new LinearLayout.LayoutParams(dp(12), dp(16)));
        }
        row.setOnClickListener(view -> {
            if (!opened || disposed) return;
            afterClose = () -> listener.onAction(index);
            setOpen(false, true);
        });
        return row;
    }

    private TextView text(String value, int size, int color) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        return text;
    }

    private RippleDrawable ripple(int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x1A6966B8), null,
            ShellTheme.surface(getContext(), Color.WHITE, radius, Color.TRANSPARENT));
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class ActionRow extends LinearLayout {
        ActionRow(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(Button.class.getName());
        }
    }

    /** 右侧仅点亮有状态的入口，未运行时仍向读屏提供状态说明。 */
    public void setRuntimeStatus(JSONObject value,boolean live) {
        if(value==null)value=new JSONObject();
        JSONObject kira=RuntimeStatus.component(value,"kira"),snowluma=RuntimeStatus.component(value,"snowluma");
        int core=componentDot(kira,live),bridge=componentDot(snowluma,live);
        String coreLabel="KiraAI："+RuntimeStatus.phase(live || "error".equals(kira.optString("state")) ? kira.optString("state","stopped") : "stopped");
        String bridgeLabel="SnowLuma："+RuntimeStatus.snowlumaPhase(snowluma);
        for(int i=0;i<2;i++) {
            String component=i==0?"kira":"snowluma";
            JSONObject history=RuntimeStatus.readJson(new java.io.File(RuntimeStatus.directory(getContext()),"initial-"+component+"-token.json"));
            boolean recorded="recorded".equals(history.optString("state"));
            setDot(i,recorded?2:0,recorded?"已记录首次默认令牌":"首次默认令牌未记录");
        }
        setDot(3,core,coreLabel);setDot(4,bridge,bridgeLabel);
        setPanelDot(2,kira,live,core,coreLabel);setPanelDot(12,snowluma,live,bridge,bridgeLabel);
        setDot(5,0,"当前应用版本 "+BuildConfig.VERSION_NAME);
        boolean environmentLog=RuntimeStatus.componentLog(getContext(),value,"environment").isFile();
        boolean snowlumaLog=RuntimeStatus.componentLog(getContext(),value,"snowluma").isFile();
        setDot(6,environmentLog?2:0,environmentLog?"已有安装日志":"安装日志尚未生成");
        setDot(8,snowlumaLog?2:0,snowlumaLog?"已有 SnowLuma 日志":"SnowLuma 日志尚未生成");
        PowerManager power=getContext().getSystemService(PowerManager.class);
        boolean allowed=power!=null&&power.isIgnoringBatteryOptimizations(getContext().getPackageName());
        setDot(9,allowed?2:0,allowed?"已允许忽略电池优化":"仍受系统电池优化限制");
        boolean custom=new java.io.File(RuntimeStatus.directory(getContext()),"environment.json").isFile();
        setDot(11,custom?2:0,custom?"已有自定义环境变量":"正在使用默认环境变量");
    }

    private static int componentDot(JSONObject component,boolean live) {
        String state=component.optString("state","stopped");
        if("error".equals(state))return -1;
        if(!live || "stopped".equals(state))return 0;
        return "ready".equals(state)||"running".equals(state)?2:1;
    }

    private void setPanelDot(int action, JSONObject component, boolean live, int lifecycleDot, String lifecycleLabel) {
        View row = statusRows.get(action);
        if (!live || !"ready".equals(component.optString("state"))) {
            row.setEnabled(true);
            setDot(action, lifecycleDot, lifecycleLabel);
            return;
        }
        String health = RuntimeStatus.panelHealth(getContext(), component);
        boolean available = RuntimeStatus.panelAvailable(getContext(), component, live);
        row.setEnabled(available);
        int dot = "reachable".equals(health) ? 2 : "unreachable".equals(health) ? -1 : 1;
        setDot(action, dot, RuntimeStatus.panelHealthLabel(health));
    }

    private void setDot(int action,int state,String description) {
        StatusDot dot=statusDots.get(action);
        if (dot!=null) dot.update(state);
        View row=statusRows.get(action);String content=titles.get(action)+"，"+description;
        if(!content.contentEquals(row.getContentDescription()==null?"":row.getContentDescription()))row.setContentDescription(content);
    }
    private final class StatusDot extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private int state=Integer.MIN_VALUE;
        StatusDot(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);setAlpha(0f);}
        void update(int value){if(state==value)return;state=value;setAlpha(state==0 ? 0f : state==1 ? .7f : 1f);invalidate();}
        @Override protected void onDraw(Canvas canvas) {
            float x=getWidth()/2f,y=getHeight()/2f;
            paint.setStyle(Paint.Style.FILL);paint.setColor(state==-1 ? 0xFFAE592C : state==2 ? ShellTheme.MINT_INK : ShellTheme.SKY_INK);canvas.drawCircle(x,y,dp(3.5f),paint);
            paint.setColor(Color.WHITE);
            canvas.drawCircle(x,y,dp(state==2?1.5f:2.2f),paint);paint.setAlpha(255);
            if(state==-1){paint.setStyle(Paint.Style.STROKE);paint.setColor(0xFFAE592C);paint.setStrokeWidth(dp(.8f));canvas.drawCircle(x,y,dp(5.3f),paint);}
        }
    }
}
