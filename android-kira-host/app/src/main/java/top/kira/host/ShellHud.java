package top.kira.host;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.StatFs;
import android.os.SystemClock;
import android.text.TextUtils;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

/** In-app status strip. Only the existing host can execute component commands. */
final class ShellHud extends LinearLayout {
    private static final int INK = 0xFF202840, MUTED = 0xFF55617A, BLUE = 0xFF4054BC;
    private static final int SKY = 0xFF338CF0, IRIS = 0xFF8759ED;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final LinearLayout strip, commands, services, activity;
    private final TextView[] labels = new TextView[2];
    private final StatusIcon[] icons = new StatusIcon[2];
    private final View arrow;
    private final TextView message, transfer, memory, storage;
    private final Meter memoryBar, storageBar, download, overall;
    private final Button power;
    private final ArrayList<Runnable> controls = new ArrayList<>();
    private long nextSample;
    private boolean sampling;
    private boolean expanded;

    ShellHud(Context context, Button toggle, Runnable device) {
        super(context);
        setOrientation(VERTICAL);
        setClipToPadding(false);
        setClipChildren(false);
        setWillNotDraw(false);
        setGravity(Gravity.CENTER_HORIZONTAL);
        strip = row(this);
        strip.setMinimumHeight(dp(54));
        strip.setPadding(dp(12), dp(7), dp(12), dp(7));
        strip.setBackground(new ShellGlass(context, 30, 0xFF20253F, 0xFF0C1021)
            .diagonal().gloss(10).edge(0xFF495072));
        ShellTheme.lift(strip, 5);
        strip.setFocusable(true);
        strip.setTooltipText("展开或收起设备资源和组件操作");
        strip.setOnClickListener(v -> setExpanded(!expanded));
        ShellDialogs.pressFeedback(strip);
        arrow = new ShellAccordion.Chevron(context, 0xFFD8DFFF);
        LayoutParams chevron = new LayoutParams(dp(13), dp(13));
        chevron.rightMargin = dp(3);
        strip.addView(arrow, chevron);

        // Progress and errors stay above controls, including on short screens.
        activity = glass(this);
        message = label(activity, "", 13, INK);
        overall = meter(activity, IRIS, SKY);
        transfer = label(activity, "", 12, MUTED);
        transfer.setPadding(0, dp(8), 0, 0);
        download = meter(activity, SKY, 0xFF32BEBD);
        activity.setVisibility(GONE);

        // This wrapper clips the glass panel as its measured height changes, without scaling text.
        LinearLayout reveal = new LinearLayout(context);
        reveal.setOrientation(VERTICAL);
        addView(reveal, new LayoutParams(-1, -2));
        commands = glass(reveal);
        commands.setVisibility(GONE);
        LinearLayout resources = row(commands);
        resources.setMinimumHeight(dp(56));
        resources.setFocusable(true);
        resources.setTooltipText("查看设备详情");
        resources.setOnClickListener(v -> device.run());
        ShellDialogs.pressFeedback(resources);
        LinearLayout ram = column(resources);
        memory = resource(ram, "系统内存", 0xFF1766B7);
        memoryBar = meter(ram, SKY, 0xFF4CBBD9);
        LinearLayout disk = column(resources);
        disk.setPadding(dp(16), 0, 0, 0);
        storage = resource(disk, "设备存储", 0xFF6943BF);
        storageBar = meter(disk, IRIS, 0xFF718CF6);
        View more = new ShellAccordion.Chevron(context, MUTED);
        more.setRotation(-90);
        LayoutParams end = new LayoutParams(dp(11), dp(11));
        end.leftMargin = dp(12);
        resources.addView(more, end);
        divider(commands);
        services = new LinearLayout(context);
        services.setOrientation(VERTICAL);
        commands.addView(services, new LayoutParams(-1, -2));
        power = mirror(row(commands), toggle, null, true);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // Keep the resting capsule compact even on tablets. Leave the whole width for large text.
        int cap = dp(272 * Math.max(1, getResources().getConfiguration().fontScale));
        strip.getLayoutParams().width = expanded ? LayoutParams.MATCH_PARENT : Math.min(cap, MeasureSpec.getSize(widthSpec));
        super.onMeasure(widthSpec, heightSpec);
    }

    void addService(int index, TextView description, Button start, Button stop,
                    Button restart, Button panel, Button qq, Runnable remote) {
        boolean core = index == 0;
        String title = core ? "KiraAI" : "SnowLuma";
        LinearLayout summary = new LinearLayout(getContext());
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        StatusIcon icon = icons[index] = new StatusIcon(getContext(), core ? ShellIcons.CORE : ShellIcons.BRIDGE);
        if (!core) {
            View split = new View(getContext());
            split.setBackgroundColor(0x33C8D9FF);
            LayoutParams line = new LayoutParams(dp(1), dp(22));
            line.rightMargin = dp(12);
            summary.addView(split, line);
        }
        int size = dp(31);
        summary.addView(icon, new LayoutParams(size, size));
        LinearLayout info = new LinearLayout(getContext());
        info.setOrientation(VERTICAL);
        info.setPadding(dp(7), 0, dp(2), 0);
        summary.addView(info, new LayoutParams(0, -2, 1));
        TextView name = label(info, title, 13, Color.WHITE);
        name.setTypeface(MEDIUM);
        name.setMaxLines(1);
        name.setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        name.setLayoutParams(new LayoutParams(-1, -2));
        labels[index] = label(info, "", 11, 0xFFCBD2EA);
        strip.addView(summary, index, new LayoutParams(0, -2, core ? .84f : 1.16f));

        LinearLayout service = new LinearLayout(getContext());
        service.setOrientation(VERTICAL);
        services.addView(service, index, new LayoutParams(-1, -2));
        LinearLayout header = row(service);
        label(header, title, 15, INK).setTypeface(MEDIUM);
        header.addView(new View(getContext()), new LayoutParams(0, 1, 1));
        mirror(header, panel, "打开面板 ↗", false);
        TextView note = label(service, "", 12, MUTED);
        LinearLayout actions = row(service);
        actions.setBackground(ShellTheme.surface(getContext(), 0x8CE9EFFF, 14, Color.TRANSPARENT));
        ((LayoutParams) actions.getLayoutParams()).topMargin = dp(7);
        ((LayoutParams) actions.getLayoutParams()).bottomMargin = dp(6);
        mirror(actions, start, null, true);
        mirror(actions, stop, null, true);
        mirror(actions, restart, null, true);
        if (!core) {
            LinearLayout extra = row(service);
            mirror(extra, qq, "QQ 画面", true);
            button(extra, "远程连接", remote, true);
        }
        divider(service);

        controls.add(() -> update(note, description.getText()));
    }

    void updateService(int index, String phase, boolean active, boolean warning, String health) {
        boolean verified = "reachable".equals(health);
        if (health != null) phase = switch (health) {
            case "reachable" -> "在线";
            case "unreachable" -> "连接异常";
            case "expired" -> "检测过期";
            default -> "待确认";
        };
        int color = warning ? 0xFFFFBA7C : verified ? 0xFF62E0B2 : active ? 0xFF9DBFFF : 0xFFB4BCD0;
        TextView status = labels[index];
        update(status, phase);
        if (status.getCurrentTextColor() != color) status.setTextColor(color);
        icons[index].setColor(color);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (icons[0] == null || icons[1] == null) return;
        int width = strip.getWidth(), height = strip.getHeight();
        // The halo follows the two component states, including mixed ready / failed states.
        for (int i = 0; i < 2; i++) {
            Paint glow = icons[i].glow;
            int save = canvas.save();
            canvas.translate(strip.getLeft() + width * (.23f + i * .5f), height * .5f);
            canvas.scale(width * .30f, height * .68f);
            canvas.drawCircle(0, 0, 1, glow);
            canvas.restoreToCount(save);
        }
    }

    boolean collapse() {
        if (!expanded) return false;
        setExpanded(false);
        return true;
    }

    private void setExpanded(boolean open) {
        TransitionManager.endTransitions(this);
        boolean animate = isShown() && isLaidOut() && ValueAnimator.areAnimatorsEnabled();
        long duration = open ? ShellTheme.PANEL : ShellTheme.CLOSE;
        if (animate) {
            TransitionSet motion = new TransitionSet().addTransition(new ChangeBounds()).addTransition(new Fade());
            motion.setDuration(duration).setInterpolator(ShellTheme.ENTER);
            TransitionManager.beginDelayedTransition(this, motion);
        }
        expanded = open;
        commands.setVisibility(open ? VISIBLE : GONE);
        if (open) sampleDevice();
        arrow.animate().cancel();
        if (animate) arrow.animate().rotation(open ? 180 : 0).setDuration(duration).setInterpolator(ShellTheme.JELLY).start();
        else arrow.setRotation(open ? 180 : 0);
        describeStrip();
    }

    @Override protected void onDetachedFromWindow() {
        TransitionManager.endTransitions(this);
        arrow.animate().cancel();
        super.onDetachedFromWindow();
    }

    private void describeStrip() {
        String text = "KiraAI，" + labels[0].getText() + "，SnowLuma，" + labels[1].getText()
            + (expanded ? "，收起设备资源和组件操作" : "，展开设备资源和组件操作");
        if (!TextUtils.equals(strip.getContentDescription(), text)) strip.setContentDescription(text);
    }

    void refresh(boolean live, CharSequence detail, int percent, boolean transferring, RuntimeStatus.Transfer progress) {
        for (Runnable sync : controls) sync.run();
        describeStrip();
        int tint = !power.isEnabled() ? ShellTheme.DISABLED : live ? ShellTheme.CORAL_INK : BLUE;
        if (power.getCurrentTextColor() != tint) {
            power.setTextColor(tint);
            power.setBackground(ShellTheme.surface(getContext(),
                live ? Color.TRANSPARENT : 0xFFE2E9FF, 16, Color.TRANSPARENT));
        }
        activity.setVisibility(detail != null || transferring ? VISIBLE : GONE);
        message.setVisibility(detail == null ? GONE : VISIBLE);
        if (detail != null) update(message, percent < 0 ? detail : detail + "  " + percent + "%");
        overall.setVisibility(percent < 0 ? GONE : VISIBLE);
        overall.set(percent);
        transfer.setVisibility(transferring ? VISIBLE : GONE);
        download.setVisibility(transferring && progress.percent >= 0 ? VISIBLE : GONE);
        if (transferring) {
            update(transfer, progress.text);
            download.set(progress.percent);
        }
        if (expanded) sampleDevice();
    }
    // Sample only while the HUD is visible. No timer or separate service survives the page.
    private void sampleDevice() {
        long now = SystemClock.elapsedRealtime();
        if (!isShown() || sampling || now < nextSample) return;
        sampling = true;
        nextSample = now + 10000;
        Context app = getContext().getApplicationContext();
        CompletableFuture.supplyAsync(() -> {
            ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
            app.getSystemService(ActivityManager.class).getMemoryInfo(mem);
            StatFs fs = new StatFs(app.getFilesDir().getPath());
            return new int[]{used(mem.availMem, mem.totalMem), used(fs.getAvailableBytes(), fs.getTotalBytes())};
        }).whenCompleteAsync((values, failure) -> {
            sampling = false;
            if (!isAttachedToWindow()) return;
            int ram = failure == null ? values[0] : -1, disk = failure == null ? values[1] : -1;
            update(memory, ram < 0 ? "—" : ram + "%");
            update(storage, disk < 0 ? "—" : disk + "%");
            memoryBar.set(ram);
            storageBar.set(disk);
        }, app.getMainExecutor());
    }

    private static int used(long free, long total) {
        return total > 0 && free >= 0 && free <= total ? Math.round((total - free) * 100f / total) : -1;
    }

    private static void update(TextView label, CharSequence text) {
        if (!TextUtils.equals(label.getText(), text)) label.setText(text);
    }

    private int dp(float v) { return ShellTheme.dp(getContext(), v); }

    private LinearLayout glass(LinearLayout parent) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        card.setPadding(dp(16), dp(8), dp(16), dp(8));
        card.setBackground(new ShellGlass(getContext(), 25, 0xF7FFFFFF, 0xCAF6F8FF)
            .diagonal().edge(0xEFFFFFFF));
        LayoutParams params = new LayoutParams(-1, -2);
        params.topMargin = dp(12);
        parent.addView(card, params);
        return card;
    }

    private void divider(LinearLayout parent) {
        View line = new View(getContext());
        line.setBackgroundColor(0x235575BD);
        parent.addView(line, new LayoutParams(-1, 1));
    }

    private LinearLayout column(LinearLayout parent) {
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        parent.addView(column, new LayoutParams(0, -2, 1));
        return column;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LayoutParams(-1, -2));
        return row;
    }

    private TextView label(LinearLayout parent, String value, int size, int color) {
        TextView text = ShellCards.text(getContext(), value, size, color);
        text.setIncludeFontPadding(false);
        parent.addView(text, new LayoutParams(-2, -2));
        return text;
    }

    private TextView resource(LinearLayout parent, String label, int color) {
        LinearLayout row = row(parent);
        row.setPadding(0, dp(6), 0, 0);
        label(row, label, 12, MUTED).setLayoutParams(new LayoutParams(0, -2, 1));
        TextView number = label(row, "—", 13, color);
        number.setTypeface(MEDIUM);
        number.setFontFeatureSettings("tnum");
        return number;
    }

    private Meter meter(LinearLayout parent, int first, int last) {
        Meter bar = new Meter(getContext(), first, last);
        LayoutParams params = new LayoutParams(-1, dp(5));
        params.topMargin = dp(7);
        params.bottomMargin = dp(5);
        parent.addView(bar, params);
        return bar;
    }

    private Button mirror(LinearLayout parent, Button source, String title, boolean equal) {
        Button copy = button(parent, title, () -> { if (source.isEnabled()) source.performClick(); }, equal);
        controls.add(() -> {
            if (title == null) update(copy, source.getText());
            copy.setEnabled(source.isEnabled());
            if (title != null) {
                CharSequence hint = source.getContentDescription() == null ? source.getText() : source.getContentDescription();
                if (!TextUtils.equals(copy.getContentDescription(), hint)) copy.setContentDescription(hint);
            }
        });
        return copy;
    }

    private Button button(LinearLayout parent, String title, Runnable action, boolean equal) {
        Button b = new Button(getContext());
        ShellTheme.textButton(b);
        b.setText(title);
        b.setTypeface(MEDIUM);
        b.setPadding(dp(3), dp(2), dp(3), dp(2));
        b.setOnClickListener(v -> action.run());
        parent.addView(b, equal ? new LayoutParams(0, -2, 1) : new LayoutParams(-2, -2));
        return b;
    }

    private final class StatusIcon extends View {
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int kind;
        StatusIcon(Context context, int kind) {
            super(context);
            this.kind = kind;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }
        void setColor(int color) {
            if (paint.getColor() == color) return;
            paint.setColor(color);
            glow.setAlpha(95);
            glow.setShader(new android.graphics.RadialGradient(0, 0, 1,
                new int[]{color, color, color & 0x00FFFFFF}, new float[]{0, .58f, 1}, Shader.TileMode.CLAMP));
            ShellHud.this.invalidate();
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            float s = getWidth();
            paint.setStrokeWidth(s * .056f);
            canvas.drawArc(s * .05f, s * .05f, s * .95f, s * .95f, -68, 316, false, paint);
            ShellIcons.draw(canvas, kind, s * .13f, s * .13f, s * .74f);
        }
    }

    private static final class Meter extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int first, last;
        private int percent = -1;
        Meter(Context context, int first, int last) {
            super(context);
            this.first = first;
            this.last = last;
            track.setColor(0xFFE0E5F1);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void set(int percent) {
            if (this.percent == percent) return;
            this.percent = percent;
            invalidate();
        }
        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            fill.setShader(new LinearGradient(0, 0, w, 0, first, last, Shader.TileMode.CLAMP));
        }
        @Override protected void onDraw(Canvas canvas) {
            float h = getHeight(), w = getWidth();
            canvas.drawRoundRect(0, 0, w, h, h / 2, h / 2, track);
            if (percent > 0) canvas.drawRoundRect(0, 0, w * percent / 100f, h, h / 2, h / 2, fill);
        }
    }
}
