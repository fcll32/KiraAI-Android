package top.kira.host;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.view.WindowInsetsController;
import android.animation.ValueAnimator;
import android.webkit.JavascriptInterface;
import android.text.InputType;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final String PANEL = "http://127.0.0.1:5267/";
    private static final String SNOWLUMA_PANEL = "http://127.0.0.1:6099/";
    private static final int CHOOSE_UPLOAD = 41;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private RuntimeMonitor monitor;
    private SharedPreferences preferences;
    private ShellOnboarding onboarding;
    private LinearLayout stageColumn, homeColumn, homeHeading, stylePicker;
    private TextView homeTitle;
    private Button classicChoice, hudChoice;
    private ShellHud hud;
    private ShellBackdrop backdrop;
    private static final String HUD_HOME = "hud_home";
    private Set<String> selectedComponents;
    private WebView web;
    private final WebView[] panelViews = new WebView[2];
    private final PanelDownloads[] panelDownloads = new PanelDownloads[2];
    private final boolean[] panelsLoaded = new boolean[2], panelLoading = new boolean[2];
    private final String[] panelRunIds = new String[2];
    private final String[] panelHealth = {"unknown", "unknown"};
    private int pendingPanel = -1;
    private final Runnable loadTimeout = () -> {
        if (pendingPanel < 0) return;
        int index = pendingPanel;
        panelFailed(index);
        panelViews[index].stopLoading();
    };
    private PanelWorkspace workspace;
    private LinearLayout header, dock, branding;
    private TextView brand, caption, localIndicator;
    private boolean compactChrome;
    private ScrollView environment;
    private TextView title, detail, overallText, transferText, transferDetail;
    private TextView workspaceState;
    private LinearLayout environmentCard, progressSection;
    private FrameLayout environmentFaces;
    private Button environmentFlip;
    private final TextView[] environmentComponents = new TextView[2];
    private ShellNavigation navigation;
    private ShellDrawer drawer;
    private Button menuButton;
    private final int[] badgeStyles = {-1,-1};
    private final TextView[] componentBadge = new TextView[2];
    private final ArrayList<FrameLayout> componentCards = new ArrayList<>();
    private ProgressBar overallBar, transferBar;
    private Button toggle, prepareStart, qqScreen, repairBridge;
    private final Button[] preparationPanels = new Button[2];
    private final TextView[] componentStatus = new TextView[2];
    private final Button[] componentStart = new Button[2], componentStop = new Button[2], componentRestart = new Button[2], panelButtons = new Button[2];
    private boolean showingEnvironment = true;
    private String selectedPanel;
    /** KiraAI 面板自己的日间/夜间；显示该面板时，标题栏、底栏和系统栏跟着渐变（night：0 日间，1 夜间）。 */
    private boolean panelDark;
    private float night, nightTarget;
    private ValueAnimator nightAnimator;
    private FrameLayout screenFrame;
    private View nightVeil;
    private ShellGlass menuNight;
    private ValueCallback<Uri[]> upload;
    private ApkUpdater updater;
    private KiraBackupManager backups;
    private Toast notice;
    private String noticeText;
    private long nextNoticeAt;
    private static final int INK = ShellTheme.INK;
    private static final int MUTED = ShellTheme.MUTED;
    private static final int BLUE = ShellTheme.ACCENT;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        preferences = getSharedPreferences("linux_host", Context.MODE_PRIVATE);
        selectedComponents = ComponentSelection.load(this);
        updater = new ApkUpdater(this);
        updater.cleanStaleDownloads();
        backups = new KiraBackupManager(this, this::confirmKiraBackup, () -> invoke("kira", "restore"));
        buildLayout();
        monitor = new RuntimeMonitor(this, handler, snapshot -> renderStatus(snapshot.status, snapshot.live));
        RuntimeStatus.Snapshot current = monitor.current();
        renderStatus(current.status, current.live);
        // 首次启动先看新手开始页；环境准备照常在下面自动开始，引导页关掉后就能看到进度。
        if (onboarding.firstRun()) onboarding.show();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 11);
        if (!RuntimeStatus.automaticStartPaused(this)) {
            if (!current.live && canStartSelected(current.status)) sendComponentCommand("all", "start", true);
        }
    }

    /** 引导之后光标要搭出来的主界面：顶栏三块、首页每一块、底栏。看不见的由 ShellOnboarding 跳过。 */
    private java.util.List<View> buildTargets() {
        java.util.List<View> targets=new java.util.ArrayList<>();
        targets.add(menuButton); targets.add(branding); targets.add(hudChoice.isSelected() ? stylePicker : localIndicator);
        if (showingEnvironment) {
            if (!hudChoice.isSelected()) targets.add(homeHeading);
            LinearLayout visible = hudChoice.isSelected() ? hud : stageColumn;
            for (int i = 0; i < visible.getChildCount(); i++) targets.add(visible.getChildAt(i));
        }
        targets.add(navigation);
        return targets;
    }

    private void buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.TRANSPARENT);
        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(8), dp(20), dp(4));
        header.setBackgroundColor(Color.TRANSPARENT); header.setClipToPadding(false);
        menuButton = iconButton(ShellIcons.MENU,"打开菜单", view -> { if (drawer.isOpen()) drawer.close(); else drawer.open(); });
        menuButton.setTextSize(22); menuButton.setGravity(Gravity.CENTER);
        menuButton.setPadding(0,0,0,0); menuButton.setTextColor(INK);
        menuButton.setContentDescription("打开菜单"); menuButton.setTooltipText("菜单");
        menuNight = ShellTheme.nightFrost(this, 15); menuNight.setAlpha(0);
        menuButton.setBackground(new LayerDrawable(new Drawable[]{ShellTheme.frost(this, 15), menuNight})); ShellTheme.lift(menuButton, 3);
        header.addView(menuButton,new LinearLayout.LayoutParams(dp(44),dp(44)));
        branding = new LinearLayout(this); branding.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(0,-2,1); brandParams.leftMargin = dp(14);
        header.addView(branding,brandParams);
        brand = label(branding,"KiraAI",16); brand.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); brand.setPadding(0,0,0,0);
        caption = label(branding,"本机组件管理",11); caption.setTextColor(MUTED); caption.setPadding(0,dp(2),0,0);
        localIndicator = new TextView(this); updateText(localIndicator, "● 未运行"); localIndicator.setTextSize(11);
        localIndicator.setTextColor(ShellTheme.INK); localIndicator.setPadding(dp(10),dp(7),dp(10),dp(7));
        localIndicator.setBackground(ShellTheme.surface(this,0xFFF5F6FF,18,0xFFFFFFFF));
        header.addView(localIndicator); root.addView(header,new LinearLayout.LayoutParams(-1,-2));

        workspace = new PanelWorkspace(this); root.addView(workspace,new LinearLayout.LayoutParams(-1,0,1));
        for (int index=0;index<2;index++) {
            panelViews[index]=new WebView(this); panelViews[index].setBackgroundColor(ShellTheme.PAGE);
            panelDownloads[index]=new PanelDownloads(this,panelViews[index],43+index); configureWebView(index);
        }
        web=panelViews[0];
        environment=new ScrollView(this); environment.setClipToPadding(false); environment.setVerticalScrollBarEnabled(false);
        homeColumn = new LinearLayout(this);
        homeColumn.setOrientation(LinearLayout.VERTICAL);
        homeColumn.setPadding(dp(20), dp(8), dp(20), dp(22));
        homeColumn.setClipChildren(false);
        homeColumn.setClipToPadding(false);
        LinearLayout heading = homeHeading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        homeTitle = ShellCards.text(this, "", getResources().getConfiguration().screenWidthDp < 360 ? 19 : 22, INK);
        homeTitle.setAccessibilityHeading(true);
        homeTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.addView(homeTitle, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout picker = stylePicker = new LinearLayout(this);
        picker.setBackground(new ShellGlass(this, 24, 0xAAFFFFFF, 0x88F0F3FF));
        picker.setPadding(dp(3), 0, dp(3), 0);
        classicChoice = homeChoice(picker, "经典", false);
        hudChoice = homeChoice(picker, "HUD", true);
        heading.addView(picker);
        homeColumn.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout preparation = new LinearLayout(this);
        preparation.setOrientation(LinearLayout.VERTICAL);
        stageColumn = preparation;
        preparation.setClipToPadding(false);
        preparation.setClipChildren(false);
        TextView pageLede=ShellCards.text(this,"在手机上运行 KiraAI 与 SnowLuma。",13,ShellTheme.MUTED);
        pageLede.setLineSpacing(dp(3),1f); LinearLayout.LayoutParams ledeParams=new LinearLayout.LayoutParams(-1,-2); ledeParams.topMargin=dp(4); preparation.addView(pageLede,ledeParams);
        TextView guideLink=ShellCards.text(this,"菜单里可管理令牌、备份、更新和日志  ›",12,ShellTheme.ACCENT);
        LinearLayout.LayoutParams guideParams=new LinearLayout.LayoutParams(-1,-2); preparation.addView(guideLink,guideParams);
        guideLink.setMinHeight(dp(44)); guideLink.setGravity(Gravity.CENTER_VERTICAL);
        guideLink.setOnClickListener(view -> drawer.open()); ShellDialogs.pressFeedback(guideLink);
        LinearLayout hero=buildConnectionHero();
        LinearLayout.LayoutParams heroParams=new LinearLayout.LayoutParams(-1,-2); heroParams.topMargin=dp(6); preparation.addView(hero,heroParams);
        TextView setupHeading=ShellCards.text(this,"连接准备",17,ShellTheme.INK); setupHeading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        LinearLayout.LayoutParams setupHeadingParams=new LinearLayout.LayoutParams(-1,-2); setupHeadingParams.topMargin=dp(16); setupHeadingParams.bottomMargin=dp(8); preparation.addView(setupHeading,setupHeadingParams);
        preparation.addView(buildSetupDeck(),new LinearLayout.LayoutParams(-1,-2));
        TextView moreHeading=ShellCards.text(this,"更多功能",17,ShellTheme.INK); moreHeading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        LinearLayout.LayoutParams moreHeadingParams=new LinearLayout.LayoutParams(-1,-2); moreHeadingParams.topMargin=dp(16); moreHeadingParams.bottomMargin=dp(8); preparation.addView(moreHeading,moreHeadingParams);
        preparation.addView(buildFeatureStack(),new LinearLayout.LayoutParams(-1,-2));
        TextView componentHeading=ShellCards.text(this,"运行组件",17,ShellTheme.INK); componentHeading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        LinearLayout.LayoutParams componentHeadingParams=new LinearLayout.LayoutParams(-1,-2); componentHeadingParams.topMargin=dp(16); componentHeadingParams.bottomMargin=dp(8); preparation.addView(componentHeading,componentHeadingParams);
        addComponent(preparation,"kira","KiraAI",0); addComponent(preparation,"snowluma","SnowLuma",1);
        TextView footnote=ShellCards.text(this,"可单独启动或停止每个组件。",12,ShellTheme.MUTED);
        LinearLayout.LayoutParams footParams=new LinearLayout.LayoutParams(-1,-2); footParams.topMargin=dp(6); preparation.addView(footnote,footParams);
        homeColumn.addView(preparation, new LinearLayout.LayoutParams(-1, -2));
        environment.addView(homeColumn);
        backdrop = new ShellBackdrop(this);
        workspace.addPage(environment); workspace.addPage(panelViews[0]); workspace.addPage(panelViews[1]); workspace.showPage(0,false);
        dock=new LinearLayout(this); dock.setGravity(Gravity.CENTER); dock.setPadding(dp(20),dp(8),dp(20),dp(12));
        dock.setBackgroundColor(Color.TRANSPARENT); dock.setClipToPadding(false);
        navigation=new ShellNavigation(this,index -> {
            if (index==0) showEnvironment(); else if (index==1 || index==2) showPanel(index==1 ? "kira" : "snowluma");
        });
        dock.addView(navigation,new LinearLayout.LayoutParams(-1,dp(68))); root.addView(dock,new LinearLayout.LayoutParams(-1,-2));
        setHomeStyle(preferences.getBoolean(HUD_HOME, true));
        FrameLayout screen=new FrameLayout(this); screen.setFitsSystemWindows(true); screenFrame=screen;
        // 底色只在系统栏后面露出来（Android 15 起系统栏透明），夜间时跟着变深。
        screen.setBackgroundColor(ShellTheme.DAY_STATUS);
        screen.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        nightVeil=new View(this); nightVeil.setBackgroundColor(ShellTheme.NIGHT_PAGE); nightVeil.setAlpha(0f);
        nightVeil.setVisibility(View.INVISIBLE); nightVeil.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        screen.addView(nightVeil,new FrameLayout.LayoutParams(-1,-1));
        screen.addView(root,new FrameLayout.LayoutParams(-1,-1));
        drawer=new ShellDrawer(this,new ShellDrawer.Listener() {
            @Override public void onAction(int action) { menuAction(action); }
            @Override public void onOpenChanged(boolean open) {
                root.setImportantForAccessibility(open ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                menuButton.setSelected(open); menuButton.setContentDescription(open ? "关闭菜单" : "打开菜单");
                if (open) render();
                else menuButton.requestFocus();
            }
        });
        screen.addView(drawer,new FrameLayout.LayoutParams(-1,-1)); setContentView(screen);
        onboarding=new ShellOnboarding(this,screen,preferences,this::batterySettings,this::buildTargets,root,drawer);
    }

    private Button homeChoice(LinearLayout picker, String text, boolean useHud) {
        Button choice = new Button(this);
        ShellTheme.textButton(choice);
        choice.setText(text);
        choice.setContentDescription(text + " 首页");
        choice.setMinHeight(dp(48));
        choice.setMinimumHeight(dp(48));
        choice.setPadding(dp(8), 0, dp(8), 0);
        choice.setOnClickListener(v -> {
            if (choice.isSelected()) return;
            setHomeStyle(useHud);
            preferences.edit().putBoolean(HUD_HOME, useHud).apply();
            render();
            ShellTheme.reveal(useHud ? hud : stageColumn, 0);
        });
        picker.addView(choice, new LinearLayout.LayoutParams(dp(58), -2));
        return choice;
    }

    private void setHomeStyle(boolean useHud) {
        if (useHud && hud == null) {
            hud = new ShellHud(this, toggle, this::showDeviceStatus);
            for (int i = 0; i < 2; i++)
                hud.addService(i, componentStatus[i], componentStart[i], componentStop[i],
                    componentRestart[i], panelButtons[i], qqScreen, this::showRemoteSnowLuma);
            homeColumn.addView(hud, new LinearLayout.LayoutParams(-1, -2));
        }
        for (Button choice : new Button[]{classicChoice, hudChoice}) {
            boolean selected = useHud == (choice == hudChoice);
            choice.setSelected(selected);
            choice.setTextColor(selected ? BLUE : MUTED);
            choice.setBackground(selected ? new android.graphics.drawable.InsetDrawable(
                ShellTheme.frost(this, 21), 0, dp(3), 0, dp(3)) : null);
            ShellTheme.lift(choice, selected ? 2 : 0);
        }
        backdrop.setHud(useHud);
        navigation.setHud(useHud);
        setDockHeight(compactChrome);
        // HUD keeps a single header. Move the same selector so its focus and selected state stay in sync.
        LinearLayout parent = useHud ? header : homeHeading;
        if (stylePicker.getParent() != parent) {
            ((LinearLayout) stylePicker.getParent()).removeView(stylePicker);
            parent.addView(stylePicker);
        }
        homeTitle.setText("KiraAI 手机版");
        homeHeading.setVisibility(useHud ? View.GONE : View.VISIBLE);
        localIndicator.setVisibility(useHud || compactChrome ? View.GONE : View.VISIBLE);
        stylePicker.setVisibility(compactChrome ? View.GONE : View.VISIBLE);
        homeColumn.setPadding(dp(useHud ? 16 : 20), dp(useHud ? 16 : 8), dp(useHud ? 16 : 20), dp(22));
        stageColumn.setVisibility(useHud ? View.GONE : View.VISIBLE);
        if (hud != null) hud.setVisibility(useHud ? View.VISIBLE : View.GONE);
        environment.scrollTo(0, 0);
    }

    /** 双面同时测量；真实进度与操作区保持原位，翻面时不随文字或下载状态伸缩。 */
    private LinearLayout buildConnectionHero() {
        environmentCard = new LinearLayout(this);
        environmentCard.setOrientation(LinearLayout.VERTICAL);
        environmentCard.setPadding(dp(16),dp(12),dp(16),dp(4));
        environmentCard.setBackground(ShellTheme.glass(this,21).tint(ShellTheme.BLOOM_LAVENDER));
        ShellTheme.lift(environmentCard,5);
        // 按钮的同色光晕要落进卡片留白里，不被内边距和子行边界切成直边。
        environmentCard.setClipToPadding(false); environmentCard.setClipChildren(false);
        environmentFaces = flipFrame();
        LinearLayout front = new LinearLayout(this);
        front.setOrientation(LinearLayout.HORIZONTAL);
        front.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        workspaceState = ShellCards.text(this,"未运行",11,BLUE);
        copy.addView(workspaceState);
        title = ShellCards.text(this,"等待启动",18,INK);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(0,dp(3),0,dp(3));
        copy.addView(title);
        detail = ShellCards.text(this,"准备本机环境与运行组件。",12,MUTED);
        detail.setMaxLines(2); detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(detail);
        front.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        front.addView(ShellIcons.view(this,ShellIcons.HERO),new LinearLayout.LayoutParams(dp(68),dp(68)));
        LinearLayout back = new LinearLayout(this);
        back.setOrientation(LinearLayout.VERTICAL);
        back.setVisibility(View.INVISIBLE);
        TextView backTitle=ShellCards.text(this,"本机运行概览 · Android "+Build.VERSION.RELEASE,13,INK);
        backTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        back.addView(backTitle);
        for(int i=0;i<2;i++) {
            LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8),dp(2),dp(8),dp(2));
            row.setBackground(ShellTheme.surface(this,i==0?ShellTheme.CORAL_SOFT:ShellTheme.SKY_SOFT,16,Color.TRANSPARENT));
            row.addView(ShellIcons.view(this,i==0?ShellIcons.CORE:ShellIcons.BRIDGE),new LinearLayout.LayoutParams(dp(26),dp(26)));
            TextView name=ShellCards.text(this,i==0?"KiraAI":"SnowLuma",13,INK);
            LinearLayout.LayoutParams nameParams=new LinearLayout.LayoutParams(0,-2,1); nameParams.leftMargin=dp(8);row.addView(name,nameParams);
            environmentComponents[i]=ShellCards.text(this,"已停止",11,i==0 ? ShellTheme.CORAL_INK : ShellTheme.SKY_INK);
            environmentComponents[i].setSingleLine(true); row.addView(environmentComponents[i],new LinearLayout.LayoutParams(-2,-2));
            LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2); rowParams.topMargin=dp(4); back.addView(row,rowParams);
        }
        environmentFaces.addView(front,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL));
        environmentFaces.addView(back,new FrameLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams facesParams=new LinearLayout.LayoutParams(-1,-2);
        facesParams.bottomMargin=dp(10);
        environmentCard.addView(environmentFaces,facesParams);
        componentCards.add(environmentFaces);

        // 空闲时整段收起。准备过程中保留两行传输信息的位置，避免切换下载任务时按钮跳动。
        progressSection=new LinearLayout(this);
        progressSection.setOrientation(LinearLayout.VERTICAL);
        environmentCard.addView(progressSection,new LinearLayout.LayoutParams(-1,-2));
        overallText=progressLine();
        overallBar=bar(progressSection);
        transferText=progressLine();
        transferDetail=progressLine();
        transferBar=bar(progressSection);
        toggle=button("启动全部",view->toggleRuntime());styleButton(toggle,true);
        environmentCard.addView(toggle,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout links=new LinearLayout(this);
        environmentFlip=addToolbar(links,"运行概览  ↻",view->flipComponentCard(environmentFaces));
        addToolbar(links,"设备详情  ›",view->showDeviceStatus());
        environmentCard.addView(links,new LinearLayout.LayoutParams(-1,-2));
        return environmentCard;
    }

    private ShellAccordion buildSetupDeck() {
        ShellAccordion steps = new ShellAccordion(this);
        LinearLayout environment = ShellCards.column(this,16);
        dialogCopy(environment,"查看安装状态，或调整下次启动使用的环境变量。",12,MUTED,0,10);
        addInlineAction(environment,"查看设备状态",this::showDeviceStatus);
        addInlineAction(environment,"编辑环境变量",this::editEnvironment);
        steps.addItem(ShellIcons.ENVIRONMENT,"准备运行环境","安装状态与自定义变量",environment);
        LinearLayout start = ShellCards.column(this,16);
        dialogCopy(start,"启动本机环境，并依次准备 KiraAI 与 SnowLuma。各组件也可在下方单独启停。",12,MUTED,0,10);
        prepareStart = addInlineAction(start,"启动全部",this::startRuntime);
        steps.addItem(ShellIcons.CORE,"启动运行组件","KiraAI 与 SnowLuma 独立管理",start);
        LinearLayout panels = ShellCards.column(this,16);
        dialogCopy(panels,"组件就绪后，进入各自的官方管理面板。",12,MUTED,0,10);
        preparationPanels[0] = addInlineAction(panels,"打开 KiraAI 面板",() -> showPanel("kira"));
        preparationPanels[1] = addInlineAction(panels,"打开 SnowLuma 面板",() -> showPanel("snowluma"));
        steps.addItem(ShellIcons.CONNECT,"打开官方面板","账号、模型与业务配置",panels);
        return steps;
    }

    private ShellAccordion buildFeatureStack() {
        ShellAccordion features = new ShellAccordion(this);
        LinearLayout device = ShellCards.column(this,16);
        dialogCopy(device,"查看手机、共享环境和两个组件的完整运行状态。",12,MUTED,0,10);
        addInlineAction(device,"查看设备状态",this::showDeviceStatus);
        features.addItem(ShellIcons.DEVICE,"设备状态","手机与组件运行详情",device);
        LinearLayout battery = ShellCards.column(this,16);
        dialogCopy(battery,"检查系统电池优化，调整应用的后台运行权限。",12,MUTED,0,10);
        addInlineAction(battery,"后台与电池设置",this::batterySettings);
        features.addItem(ShellIcons.BATTERY,"后台与电池","减少后台运行中断",battery);
        LinearLayout logs = ShellCards.column(this,16);
        dialogCopy(logs,"查看系统依赖安装记录和 SnowLuma 终端日志。",12,MUTED,0,10);
        addInlineAction(logs,"环境安装日志",() -> showLog("environment"));
        addInlineAction(logs,"SnowLuma 日志",() -> showLog("snowluma"));
        features.addItem(ShellIcons.LOG,"安装与运行日志","排查安装失败与连接问题",logs);
        return features;
    }

    private Button addInlineAction(LinearLayout parent,String label,Runnable action) {
        Button button=button(label,view -> action.run());
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2); params.topMargin=dp(6);
        parent.addView(button,params);
        return button;
    }

    private void addComponent(LinearLayout parent,String id,String name,int index) {
        FrameLayout component=card(parent,index);
        LinearLayout front=(LinearLayout) component.getChildAt(0);
        LinearLayout heading=new LinearLayout(this); heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(ShellIcons.view(this,index==0?ShellIcons.CORE:ShellIcons.BRIDGE),new LinearLayout.LayoutParams(dp(38),dp(38)));
        TextView nameLabel=ShellCards.text(this,name,17,INK); nameLabel.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(0,-2,1); np.leftMargin=dp(8); heading.addView(nameLabel,np);
        componentBadge[index]=ShellCards.text(this,"",10,MUTED); componentBadge[index].setPadding(dp(9),dp(6),dp(9),dp(6)); heading.addView(componentBadge[index]);
        front.addView(heading);
        componentStatus[index]=label(front,"尚未启动",12); componentStatus[index].setTextColor(MUTED);
        componentStatus[index].setMaxLines(3);
        componentStatus[index].setEllipsize(android.text.TextUtils.TruncateAt.END);
        componentStatus[index].setPadding(dp(4),dp(6),dp(4),dp(10));
        LinearLayout actions=new LinearLayout(this);
        actions.setBackground(ShellTheme.surface(this,index==0 ? ShellTheme.CORAL_SOFT : ShellTheme.SKY_SOFT,13,Color.TRANSPARENT));
        componentStart[index]=addToolbar(actions,"启动",view -> invoke(id,"start"));
        componentStop[index]=addToolbar(actions,"停止",view -> invoke(id,"stop"));
        componentRestart[index]=addToolbar(actions,"重启",view -> invoke(id,"restart"));
        front.addView(actions,new LinearLayout.LayoutParams(-1,-2));
        panelButtons[index]=button("打开 "+name+" 面板  ↗",view -> showPanel(id));
        ShellTheme.button(panelButtons[index],index==0 ? ShellTheme.CORAL_INK : ShellTheme.SKY_INK,true);
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,-2);
        pp.topMargin=dp(8);
        front.addView(panelButtons[index],pp);
        LinearLayout links=new LinearLayout(this);
        if (index == 1) qqScreen=addToolbar(links,"QQ 画面",view -> showQqScreen());
        addToolbar(links,"组件维护  ↻",view -> flipComponentCard(component));
        front.addView(links,new LinearLayout.LayoutParams(-1,-2));

        LinearLayout back=(LinearLayout) component.getChildAt(1);
        LinearLayout backHeader=new LinearLayout(this);
        backHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView backTitle=ShellCards.text(this,name+" 维护",15,INK);
        backTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        backTitle.setPadding(dp(6),0,0,0);
        backHeader.addView(backTitle,new LinearLayout.LayoutParams(0,-2,1));
        Button returnButton=textAction("返回运行控制  ↻",view -> flipComponentCard(component));
        backHeader.addView(returnButton,new LinearLayout.LayoutParams(0,-2,1));
        back.addView(backHeader);
        if (index==0) {
            addCardAction(back,"查看完整状态",this::showDeviceStatus);
            addCardAction(back,"KiraAI 首次默认令牌",() -> showInitialToken("kira"));
            addCardAction(back,"KiraAI 备份管理",() -> backups.show());
        } else {
            addCardAction(back,"SnowLuma 初始密码",() -> showInitialToken("snowluma"));
            addCardAction(back,"使用远程 SnowLuma",this::showRemoteSnowLuma);
            addCardAction(back,"SnowLuma 日志",() -> showLog("snowluma"));
            repairBridge = addCardAction(back,"修复 SnowLuma",this::confirmSnowLumaUpdate);
        }
    }

    private TextView progressLine() {
        TextView line=ShellCards.text(this,"",11,MUTED);
        line.setSingleLine(true);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END);
        progressSection.addView(line,new LinearLayout.LayoutParams(-1,-2));
        return line;
    }

    private TextView label(LinearLayout parent,String text,int size) {
        TextView view=ShellCards.text(this,text,size,INK); view.setPadding(0,dp(5),0,dp(10));
        parent.addView(view,new LinearLayout.LayoutParams(-1,-2)); return view;
    }
    private ProgressBar bar(LinearLayout parent) {
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); bar.setMax(100); ShellDialogs.styleProgress(bar);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(6)); p.bottomMargin=dp(10); parent.addView(bar,p); return bar;
    }
    private Button iconButton(int kind,String description,View.OnClickListener action) {
        Button button=new Button(this) {
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float size=Math.min(getWidth(),getHeight())*.65f;
                ShellIcons.draw(canvas,kind,(getWidth()-size)/2,(getHeight()-size)/2,size);
            }
        };
        button.setText("");button.setOnClickListener(action);button.setContentDescription(description);styleButton(button,false);return button;
    }

    private Button button(String title,View.OnClickListener action) {
        Button button=new Button(this); button.setText(title); button.setOnClickListener(action); styleButton(button,false); return button;
    }
    private GradientDrawable surface(int top,int bottom,int radius,int edge) {
        int color=Color.alpha(top)<255 ? ShellTheme.SOFT : top;
        return ShellTheme.surface(this,color,Math.min(radius,8),Color.alpha(edge)>0 ? ShellTheme.LINE : Color.TRANSPARENT);
    }
    private FrameLayout card(LinearLayout parent,int index) {
        FrameLayout card=flipFrame();
        card.setBackground(ShellTheme.glass(this,20).tint(index==0 ? ShellTheme.BLOOM_CORAL : ShellTheme.BLOOM_SKY));
        card.setClipToOutline(true);
        ShellTheme.lift(card,4);
        LinearLayout front=new LinearLayout(this); front.setOrientation(LinearLayout.VERTICAL); front.setPadding(dp(14),dp(12),dp(14),dp(4));
        LinearLayout back=new LinearLayout(this); back.setOrientation(LinearLayout.VERTICAL); back.setPadding(dp(14),dp(12),dp(14),dp(4));
        back.setVisibility(View.INVISIBLE);
        // 卡片本身按圆角轮廓裁剪；两面不再按内边距裁剪，按钮光晕可以铺进留白。
        front.setClipToPadding(false); front.setClipChildren(false); back.setClipToPadding(false); back.setClipChildren(false);
        card.addView(front,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL));
        card.addView(back,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.bottomMargin=dp(10); parent.addView(card,p); componentCards.add(card); return card;
    }

    private FrameLayout flipFrame() {
        FrameLayout frame=new FrameLayout(this) {
            @Override public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
                return Boolean.TRUE.equals(getTag()) || super.onInterceptTouchEvent(event);
            }
            @Override public boolean onTouchEvent(android.view.MotionEvent event) {
                return Boolean.TRUE.equals(getTag()) || super.onTouchEvent(event);
            }
        };
        frame.setCameraDistance(dp(1400));
        return frame;
    }

    /** 双面始终参与测量，只切换可见性；翻面不会改变卡片高度。 */
    private void flipComponentCard(FrameLayout card) {
        if (Boolean.TRUE.equals(card.getTag())) return;
        final View front=card.getChildAt(0), back=card.getChildAt(1);
        final boolean showingBack=back.getVisibility()==View.VISIBLE;
        Runnable swap=() -> {
            front.setVisibility(showingBack ? View.VISIBLE : View.INVISIBLE);
            back.setVisibility(showingBack ? View.INVISIBLE : View.VISIBLE);
            if(card==environmentFaces) environmentFlip.setText(showingBack ? "运行概览  ↻" : "返回环境  ↻");
        };
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { swap.run(); return; }
        card.setTag(Boolean.TRUE);
        card.animate().cancel();
        // 翻到侧立时略微收小，再带一点回弹落回原位；只动变换属性，布局尺寸始终不变。
        card.animate().rotationY(showingBack ? 90f : -90f).scaleX(.94f).scaleY(.94f).setDuration(ShellTheme.FLIP/2).setInterpolator(ShellTheme.BOTH).withEndAction(() -> {
            swap.run(); card.setRotationY(showingBack ? -90f : 90f);
            card.animate().rotationY(0f).scaleX(1f).scaleY(1f).setDuration(ShellTheme.FLIP/2).setInterpolator(ShellTheme.ENTER)
                .withEndAction(() -> { card.setRotationY(0f); card.setScaleX(1f); card.setScaleY(1f); card.setTag(Boolean.FALSE); }).start();
        }).start();
    }

    private void styleButton(Button button,boolean primary) { ShellTheme.button(button,BLUE,primary); }
    private Button textAction(String title, View.OnClickListener action) {
        Button button=new Button(this);
        button.setText(title);
        button.setOnClickListener(action);
        ShellTheme.textButton(button);
        return button;
    }

    private Button addToolbar(LinearLayout parent,String title,View.OnClickListener action) {
        Button button=textAction(title,action);
        parent.addView(button,new LinearLayout.LayoutParams(0,-2,1));
        return button;
    }

    private Button addCardAction(LinearLayout parent,String label,Runnable action) {
        Button button=textAction(label,view -> action.run());
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        parent.addView(button,new LinearLayout.LayoutParams(-1,-2));
        return button;
    }

    @SuppressWarnings("deprecation") private void configureWebView(int index) {
        WebView panel = panelViews[index];
        PanelDownloads downloads = panelDownloads[index];
        WebSettings settings = panel.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        if (index == 0) panel.addJavascriptInterface(new PanelNight(), ShellWebTheme.BRIDGE);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(panel, false);
        panel.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                String current = view.getUrl();
                if (url != null && current != null && sameOrigin(Uri.parse(url), Uri.parse(current))) {
                    // A hash router can update the visible route before WebView delivers this callback.
                    if (panelLoading[index] && sameOrigin(Uri.parse(url), Uri.parse(index == 0 ? PANEL : SNOWLUMA_PANEL))) {
                        if (!completePanelLoad(index)) return;
                    }
                    downloads.installHook();
                    if (index == 0) ShellWebTheme.install(view);
                }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (local(uri)) return false;
                if (localBlob(uri.toString()) && sameOrigin(Uri.parse(uri.getSchemeSpecificPart()),
                        Uri.parse(view.getUrl() == null ? "" : view.getUrl()))) return false;
                if (request.isForMainFrame() && request.hasGesture() && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                    catch (Exception ignored) { toast("无法打开外部链接"); }
                }
                return true;
            }
            @Override public void onReceivedError(WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request.isForMainFrame() && local(request.getUrl())) panelFailed(index);
            }
            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                                      android.webkit.WebResourceResponse response) {
                if (request.isForMainFrame() && local(request.getUrl()) && response.getStatusCode() >= 500)
                    panelFailed(index);
            }
        });
        panel.setDownloadListener((url, userAgent, disposition, mime, size) -> downloads.request(url, disposition, mime));
        panel.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view,int progress) {
                if (pendingPanel == index) workspace.documentProgress(progress);
            }
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (!local(Uri.parse(view.getUrl() == null ? "" : view.getUrl()))) return false;
                if (upload != null) upload.onReceiveValue(null);
                upload = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                java.util.LinkedHashSet<String> accepted = new java.util.LinkedHashSet<>();
                for (String field : params.getAcceptTypes()) for (String part : field.split(",")) {
                    String type = part.trim().toLowerCase(java.util.Locale.ROOT);
                    if (type.startsWith(".")) type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(type.substring(1));
                    if (type != null && type.matches("[a-z0-9!#$&^_.+-]+/(?:[a-z0-9!#$&^_.+-]+|\\*)")) accepted.add(type);
                }
                if (accepted.size() == 1) intent.setType(accepted.iterator().next());
                else if (accepted.size() > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, accepted.toArray(new String[0]));
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(intent, CHOOSE_UPLOAD); }
                catch (Exception error) { upload.onReceiveValue(null); upload = null; toast("无法打开文件选择器"); }
                return true;
            }
        });
    }

    static boolean local(Uri uri) {
        return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
            && (uri.getPort() == 5267 || uri.getPort() == 6099) && uri.getUserInfo() == null;
    }

    static boolean localBlob(String url) {
        Uri uri = Uri.parse(url);
        return "blob".equals(uri.getScheme()) && local(Uri.parse(uri.getSchemeSpecificPart()));
    }

    private static boolean sameOrigin(Uri first, Uri second) {
        return local(first) && local(second) && first.getPort() == second.getPort();
    }

    private void render() {
        RuntimeStatus.Snapshot current = monitor.current();
        renderStatus(current.status, current.live);
    }

    private void renderStatus(JSONObject value,boolean live) {
        String state=value.optString("state","stopped");
        boolean stopping = "stopping".equals(state);
        updateText(title, RuntimeStatus.title(value));
        String message = live ? "在下方管理本机组件。" : "启动后将准备 Linux 和官方组件。";
        updateText(detail, value.isNull("detail") ? message : value.optString("detail"));
        int percent = RuntimeStatus.percent(value, "progress");
        boolean preparing = live && !stopping && RuntimeStatus.preparing(value);
        updateText(overallText, preparing ? (percent < 0 ? "正在准备环境" : "环境准备 · " + percent + "%")
            : live ? "共享环境已就绪" : "环境未运行");
        showProgress(overallBar, preparing ? percent : live ? 100 : 0);
        RuntimeStatus.Transfer transfer = RuntimeStatus.Transfer.from(value);
        boolean transferring = live && transfer.active;
        progressSection.setVisibility(preparing || transferring ? View.VISIBLE : View.GONE);
        if (!transferring) {
            updateText(transferText, "等待下一项依赖任务…");
            updateText(transferDetail, "");
        } else {
            String[] lines=transfer.text.split("\n",2);
            updateText(transferText, lines[0]);
            updateText(transferDetail, lines.length>1 ? lines[1] : transfer.percent>=0 ? transfer.percent+"%" : "正在处理当前任务…");
            showProgress(transferBar, transfer.percent);
        }
        transferBar.setVisibility(transferring ? View.VISIBLE : View.INVISIBLE);
        updateText(toggle, live ? "停止全部" : "启动全部");
        boolean snowlumaInstalled = snowlumaInstalled(value);
        boolean canStart = canStartSelected(snowlumaInstalled);
        toggle.setEnabled(!stopping && (live || canStart));
        prepareStart.setEnabled(!live && !stopping && canStart);
        repairBridge.setEnabled(snowlumaInstalled && RuntimeStatus.canMaintainSnowLuma(value));
        int readyCount = 0;
        int selectedCount = 0;
        boolean selectedAvailable = false;
        for (int index = 0; index < 2; index++) {
            String name = index == 0 ? "kira" : "snowluma";
            JSONObject component = RuntimeStatus.component(value, name);
            String phase = component.optString("state", "stopped");
            boolean ready = live && "ready".equals(phase);
            boolean selected = selectedComponents.contains(name);
            if (selected) selectedCount++;
            if (ready) readyCount++;
            String health = ready ? RuntimeStatus.panelHealth(this, component) : "unknown";
            panelHealth[index] = health;
            boolean available = RuntimeStatus.panelAvailable(component, ready, health);
            // 后台重启可能完整落在两次刷新之间，不能只根据 ready 判断缓存是否有效。
            boolean sameRun = matchesPanelRun(index, component);
            if (name.equals(selectedPanel)) selectedAvailable = ready && sameRun;
            if (!ready || !sameRun) invalidatePanel(index);
            if (pendingPanel == index && !available) finishPending(false);
            boolean installing = index == 1 && live && component.optBoolean("installing");
            if (index == 1) qqScreen.setEnabled(available);
            String lifecycle = index == 1 ? RuntimeStatus.snowlumaPhase(component, snowlumaInstalled)
                                          : RuntimeStatus.phase(phase);
            String panelLabel = RuntimeStatus.panelHealthLabel(health);
            updateText(componentBadge[index], ready ? panelLabel : lifecycle);
            String description = ready ? lifecycle + "，" + panelLabel : null;
            if (!android.text.TextUtils.equals(componentBadge[index].getContentDescription(), description))
                componentBadge[index].setContentDescription(description);
            updateText(environmentComponents[index], ready && !available ? panelLabel : lifecycle);
            boolean failed = "error".equals(phase);
            boolean warning = failed || (ready && !available);
            boolean observed = ready && "reachable".equals(health);
            int badgeStyle = observed ? 1 : warning ? 2 : 0;
            if (badgeStyles[index] != badgeStyle) {
                badgeStyles[index] = badgeStyle;
                componentBadge[index].setTextColor(observed ? ShellTheme.MINT_INK : warning ? ShellTheme.APRICOT_INK : MUTED);
                int badgeFill = observed ? ShellTheme.MINT_SOFT : warning ? ShellTheme.APRICOT_SOFT : ShellTheme.SOFT;
                componentBadge[index].setBackground(ShellTheme.surface(this,badgeFill,10,Color.TRANSPARENT));
            }
            String text = index == 0 ? "AI 会话与插件" : snowlumaInstalled ? "本机 · OneBot v11" : "本机可选 · 也支持远程";
            text += selected ? " · 已选择" : " · 未选择";
            String version = component.isNull("version") ? "" : component.optString("version");
            if (!version.isEmpty()) text = version + "  ·  " + text;
            String componentDetail = component.isNull("detail") ? "" : component.optString("detail");
            if (!componentDetail.isEmpty() && !(ready && "官方面板已就绪".equals(componentDetail))) text += "\n" + componentDetail;
            String error = component.isNull("error") ? "" : component.optString("error");
            if (!error.isEmpty() && !error.equals(componentDetail)) text += "\n" + error;
            String backup = component.isNull("backup") ? "" : component.optString("backup");
            if (!backup.isEmpty()) text += "\n最近备份：" + new File(backup).getName();
            updateText(componentStatus[index], text);
            boolean active = live && RuntimeStatus.active(component);
            if (hudChoice.isSelected())
                hud.updateService(index, lifecycle, active, warning, ready ? health : null);
            boolean changing = active && !"ready".equals(phase) && !"running".equals(phase);
            updateText(componentStart[index], index == 1 && !snowlumaInstalled ? "本机安装" : "启动");
            componentStart[index].setEnabled(!active && !"stopping".equals(state));
            String stopLabel = !active ? "取消选择" : installing ? "取消安装" : switch (phase) {
                case "updating" -> "取消修复";
                case "uninstalling" -> "取消卸载";
                default -> "停止";
            };
            updateText(componentStop[index], stopLabel);
            componentStop[index].setEnabled((active || selected) && !"stopping".equals(phase) && !"stopping".equals(state));
            componentRestart[index].setEnabled(active && !changing && !"stopping".equals(state));
            setPanelButtonStatus(panelButtons[index], ready, available, panelLabel);
            setPanelButtonStatus(preparationPanels[index], ready, available, panelLabel);
            navigation.setPanelStatus(index + 1, ready, available, health);
        }
        updateText(workspaceState, "已选择 " + selectedCount + " · 就绪 " + readyCount);
        if (hudChoice.isSelected()) {
            boolean showDetail = preparing || stopping || "error".equals(state);
            hud.refresh(live, showDetail ? detail.getText() : null,
                preparing ? percent : -1, transferring, transfer);
        }
        String indicator=RuntimeStatus.shellState(value,live);
        updateText(localIndicator, "● " + indicator);
        int indicatorColor="运行中".equals(indicator) ? ShellTheme.MINT_INK : preparing ? ShellTheme.SKY_INK : ShellTheme.MUTED;
        if (localIndicator.getCurrentTextColor() != indicatorColor) {
            localIndicator.setTextColor(indicatorColor);
            localIndicator.setBackground(ShellTheme.surface(this,ShellTheme.tint(indicatorColor),18,0xFFFFFFFF));
        }
        if (drawer.isOpen()) drawer.setRuntimeStatus(value,live);
        if (!showingEnvironment && !selectedAvailable) {
            selectedPanel = null;
            showingEnvironment = true;
        }
        syncWorkspace(true);
    }

    private static void updateText(TextView label, String text) {
        if (!android.text.TextUtils.equals(label.getText(), text)) label.setText(text);
    }

    private static void showProgress(ProgressBar bar, int percent) {
        boolean animate = bar.isShown() && !bar.isIndeterminate() && percent > bar.getProgress();
        bar.setIndeterminate(percent < 0);
        if (percent >= 0 && bar.getProgress() != percent) bar.setProgress(percent, animate);
    }

    private void setPanelButtonStatus(Button button, boolean ready, boolean available, String panelLabel) {
        button.setEnabled(available);
        CharSequence description = ready ? button.getText() + "，" + panelLabel : null;
        if (!android.text.TextUtils.equals(button.getContentDescription(), description)) button.setContentDescription(description);
    }

    private void syncWorkspace(boolean animate) {
        int index = showingEnvironment ? 0 : "snowluma".equals(selectedPanel) ? 2 : 1;
        web = panelViews[index == 2 ? 1 : 0];
        setCompactChrome(index != 0);
        workspace.showPage(index, animate);
        navigation.select(pendingPanel < 0 ? index : pendingPanel + 1, animate);
        updateNight(animate);
    }

    /** 只在显示 KiraAI 面板且面板是夜间时变深；首页和 SnowLuma 面板保持日间。 */
    private void updateNight(boolean animate) {
        float target = panelDark && !showingEnvironment && !"snowluma".equals(selectedPanel) ? 1f : 0f;
        // 状态刷新会反复调用这里；已在朝同一方向渐变时不打断。
        if (nightAnimator != null && nightTarget == target) return;
        nightTarget = target;
        if (nightAnimator != null) { nightAnimator.removeAllUpdateListeners(); nightAnimator.cancel(); nightAnimator = null; }
        if (target == night) return;
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !screenFrame.isAttachedToWindow()) { applyNight(target); return; }
        // 与官方面板的主题渐变同样 250 毫秒，四周和面板一起变色。
        ValueAnimator next = ValueAnimator.ofFloat(night, target);
        next.setDuration(250); next.setInterpolator(ShellTheme.BOTH);
        next.addUpdateListener(value -> applyNight((float) value.getAnimatedValue()));
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) { if (nightAnimator == animation) nightAnimator = null; }
        });
        nightAnimator = next; next.start();
    }

    @SuppressWarnings("deprecation") private void applyNight(float value) {
        boolean wasDark = night >= .5f;
        night = value;
        nightVeil.setAlpha(value); nightVeil.setVisibility(value > 0f ? View.VISIBLE : View.INVISIBLE);
        int status = ShellTheme.blend(ShellTheme.DAY_STATUS, ShellTheme.NIGHT_PAGE, value);
        screenFrame.setBackgroundColor(status);
        getWindow().setStatusBarColor(status);
        getWindow().setNavigationBarColor(ShellTheme.blend(ShellTheme.DAY_NAVIGATION, ShellTheme.NIGHT_PAGE, value));
        menuNight.setAlpha(Math.round(255 * value));
        brand.setTextColor(ShellTheme.blend(INK, ShellTheme.NIGHT_INK, value));
        caption.setTextColor(ShellTheme.blend(MUTED, ShellTheme.NIGHT_MUTED, value));
        navigation.setNight(value);
        workspace.setNight(value);
        // 系统栏图标在渐变过半时换色，避免浅底浅字或深底深字。
        if ((value >= .5f) != wasDark) lightSystemBars(value < .5f);
    }

    @SuppressWarnings("deprecation") private void lightSystemBars(boolean light) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            int both = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(light ? both : 0, both);
        } else {
            View decor = getWindow().getDecorView();
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            int current = decor.getSystemUiVisibility();
            decor.setSystemUiVisibility(light ? current | flags : current & ~flags);
        }
    }

    /** KiraAI 面板 WebView 唯一的原生接口：报告面板是否夜间。只接收一个布尔值，不读写任何数据。 */
    private final class PanelNight {
        @JavascriptInterface public void dark(boolean value) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || panelDark == value) return;
                panelDark = value;
                // 面板重新加载、尚未绘制时露出的底色也跟着面板主题，不会在夜间闪一下浅色。
                panelViews[0].setBackgroundColor(value ? ShellTheme.NIGHT_PAGE : ShellTheme.PAGE);
                updateNight(true);
            });
        }
    }

    private void setCompactChrome(boolean compact) {
        updateText(brand, compact && "snowluma".equals(selectedPanel) ? "SnowLuma" : "KiraAI");
        String health = panelHealth["snowluma".equals(selectedPanel) ? 1 : 0];
        boolean blocked = compact && ("unreachable".equals(health) || "expired".equals(health));
        String captionText = blocked ? RuntimeStatus.panelHealthLabel(health) + " · 暂停刷新" : "本机组件管理";
        if (!captionText.contentEquals(caption.getText())) caption.setText(captionText);
        int captionVisibility = (!compact && !hudChoice.isSelected()) || blocked ? View.VISIBLE : View.GONE;
        if (caption.getVisibility() != captionVisibility) caption.setVisibility(captionVisibility);
        if (compactChrome == compact) return;
        compactChrome = compact;
        localIndicator.setVisibility(compact || hudChoice.isSelected() ? View.GONE : View.VISIBLE);
        stylePicker.setVisibility(compact ? View.GONE : View.VISIBLE);
        header.setPadding(dp(compact ? 12 : 20), dp(compact ? 3 : 8), dp(compact ? 12 : 20), dp(compact ? 3 : 4));
        LinearLayout.LayoutParams menuParams = (LinearLayout.LayoutParams) menuButton.getLayoutParams();
        menuParams.width = dp(44); menuParams.height = dp(44); menuButton.setLayoutParams(menuParams);
        menuButton.setTextSize(compact ? 20 : 22);
        brand.setPadding(0, 0, 0, 0);
        dock.setPadding(dp(compact ? 10 : 20), dp(compact ? 3 : 8), dp(compact ? 10 : 20), dp(compact ? 3 : 12));
        setDockHeight(compact);
    }

    private void setDockHeight(boolean compact) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) navigation.getLayoutParams();
        params.height = dp(compact ? 52 : hudChoice.isSelected() ? 58 : 68);
        navigation.setLayoutParams(params);
        navigation.setCompact(compact);
    }

    private void startRuntime() {
        if (!canStartSelected(RuntimeStatus.read(this))) {
            toast("请先选择要启动的组件");
            return;
        }
        resumeAutomaticStart();
        sendComponentCommand("all", "start");
    }

    private void toggleRuntime() {
        if (RuntimeStatus.alive(this)) {
            RuntimeStatus.setManuallyStopped(this, true);
            preferences.edit().putBoolean("manually_stopped", true).apply();
            try { startService(new Intent(this, HostService.class).setAction(HostService.STOP)); }
            catch (RuntimeException error) { toast("无法提交停止操作，请重试"); }
            showEnvironment();
        } else {
            invalidatePanel(0);
            invalidatePanel(1);
            startRuntime();
        }
    }

    private boolean snowlumaInstalled(JSONObject value) {
        return RuntimeStatus.snowlumaInstalled(this, value);
    }

    private boolean canStartSelected(JSONObject value) {
        return canStartSelected(snowlumaInstalled(value));
    }

    private boolean canStartSelected(boolean installed) {
        return selectedComponents.contains("kira") || (selectedComponents.contains("snowluma") && installed);
    }

    private void resumeAutomaticStart() {
        RuntimeStatus.setManuallyStopped(this, false);
        preferences.edit().putBoolean("manually_stopped", false).apply();
    }

    private void invoke(String component, String action) {
        boolean stop = "stop".equals(action);
        boolean start = "start".equals(action) || "restart".equals(action) || "install".equals(action);
        if ("snowluma".equals(component) && ("start".equals(action) || "restart".equals(action))
                && !snowlumaInstalled(RuntimeStatus.read(this))) {
            confirmSnowLumaInstall();
            return;
        }
        if ("update".equals(action) && !allowSnowLumaMaintenance(true)) return;
        if (start || stop) {
            try { selectedComponents = ComponentSelection.persist(this, component, start); }
            catch (IOException failure) {
                toast("无法保存组件选择，请检查存储后重试");
                return;
            }
            invalidatePanel("snowluma".equals(component) ? 1 : 0);
            if (start) resumeAutomaticStart();
        }
        sendComponentCommand(component, action);
        showEnvironment();
    }

    private void sendComponentCommand(String component, String action) {
        sendComponentCommand(component, action, false);
    }

    private void sendComponentCommand(String component, String action, boolean resume) {
        Intent command = new Intent(this, HostService.class).setAction(HostService.CONTROL)
            .putExtra(HostService.COMPONENT, component).putExtra(HostService.ACTION, action)
            .putExtra(HostService.RESUME, resume);
        try {
            if ("stop".equals(action)) startService(command);
            else startForegroundService(command);
        }
        catch (RuntimeException error) { toast("无法提交组件操作，请重新打开应用后重试"); }
    }

    private void showPanel(String component) {
        queuePanelAction(component, false);
    }

    private void showEnvironment() {
        finishPending(false);
        selectedPanel = null;
        showingEnvironment = true;
        syncWorkspace(true);
    }

    private void selectPanel(int index) {
        selectedPanel = index == 0 ? "kira" : "snowluma";
        showingEnvironment = false;
        syncWorkspace(true);
    }

    private void finishPending(boolean success) {
        handler.removeCallbacks(loadTimeout);
        pendingPanel = -1;
        if (success) workspace.documentFinished();
        else workspace.cancelLoading();
    }

    private void panelFailed(int index) {
        panelsLoaded[index] = false;
        panelLoading[index] = false;
        boolean visible = !showingEnvironment && web == panelViews[index];
        if (pendingPanel != index && !visible) return;
        if (pendingPanel == index) finishPending(false);
        if (visible) {
            selectedPanel = null;
            showingEnvironment = true;
        }
        syncWorkspace(true);
        toast("面板加载失败，请重试");
    }

    private void refreshPanel(String component) {
        queuePanelAction(component, true);
    }

    private boolean completePanelLoad(int index) {
        panelLoading[index] = false;
        // 页面回调可能早于下一次定时刷新，展示前再核对一次运行实例。
        RuntimeStatus.Snapshot current = monitor.current();
        JSONObject component = RuntimeStatus.component(current.status, index == 0 ? "kira" : "snowluma");
        if (!matchesPanelRun(index, component) || !RuntimeStatus.panelAvailable(this, component, current.live)) {
            renderStatus(current.status, current.live);
            return false;
        }
        panelsLoaded[index] = true;
        if (pendingPanel == index) {
            finishPending(true);
            selectPanel(index);
        }
        return true;
    }

    private boolean matchesPanelRun(int index, JSONObject component) {
        return panelRunIds[index] == null || panelRunIds[index].equals(component.optString("run_id", ""));
    }

    private void invalidatePanel(int index) {
        if (pendingPanel == index) finishPending(false);
        panelsLoaded[index] = false;
        panelRunIds[index] = null;
        if (panelLoading[index]) {
            panelLoading[index] = false;
            panelViews[index].stopLoading();
        }
    }

    private boolean allowPanelAction(JSONObject component, boolean live, String name) {
        if (RuntimeStatus.panelAvailable(this, component, live)) return true;
        String label = "snowluma".equals(name) ? "SnowLuma" : "KiraAI";
        if (live && "ready".equals(component.optString("state"))) {
            toast(label + " · " + RuntimeStatus.panelHealthLabel(RuntimeStatus.panelHealth(this, component)));
        } else {
            toast("请等待 " + label + " 面板就绪");
        }
        return false;
    }

    private void queuePanelAction(String component, boolean reload) {
        RuntimeStatus.Snapshot current = monitor.current();
        JSONObject target = RuntimeStatus.component(current.status, component);
        if (!allowPanelAction(target, current.live, component)) return;
        int index = "snowluma".equals(component) ? 1 : 0;
        if (!matchesPanelRun(index, target)) invalidatePanel(index);
        if (pendingPanel == index) return;
        finishPending(false);
        if (panelsLoaded[index] && !reload) {
            selectPanel(index);
            return;
        }
        pendingPanel = index;
        navigation.select(index + 1, true);
        workspace.beginNavigation(index + 1);
        handler.postDelayed(loadTimeout, 30000);
        WebView panel = panelViews[index];
        if (panelLoading[index]) {
            workspace.documentProgress(panel.getProgress());
            return;
        }
        panelsLoaded[index] = false;
        panelRunIds[index] = target.optString("run_id", "");
        panelLoading[index] = true;
        String address = index == 0 ? PANEL : SNOWLUMA_PANEL;
        String url = panel.getUrl();
        if (reload && url != null && sameOrigin(Uri.parse(url), Uri.parse(address))) panel.reload();
        else panel.loadUrl(address);
    }

    private void menuAction(int which) {
        if (which == 0 || which == 1) showInitialToken(which == 0 ? "kira" : "snowluma");
        else if (which == 2) refreshPanel("kira");
        else if (which == 12) refreshPanel("snowluma");
        else if (which == 3) backups.show();
        else if (which == 4) confirmSnowLumaUpdate();
        else if (which == 13) confirmSnowLumaUninstall();
        else if (which == 14) onboarding.show();
        else if (which == 5) updater.show();
        else if (which == 9) batterySettings();
        else if (which == 10) showAbout();
        else if (which == 11) editEnvironment();
        else if (which == 6 || which == 8) showLog(which == 8 ? "snowluma" : "environment");
    }

    private TextView dialogCopy(LinearLayout parent, String text, int size, int color, int top, int bottom) {
        TextView copy = ShellCards.text(this, text, size, color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        params.bottomMargin = dp(bottom);
        parent.addView(copy, params);
        return copy;
    }

    /** Archive cards use a vertical process rail instead of a row of generic tiles. */
    private void addArchiveStep(LinearLayout parent, String number, String title, String body, boolean last) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.TOP);
        FrameLayout rail = new FrameLayout(this);
        TextView marker = ShellCards.text(this, number, 12, BLUE);
        marker.setGravity(Gravity.CENTER);
        marker.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        marker.setBackground(ShellTheme.surface(this,ShellTheme.LAVENDER_SOFT,18,Color.TRANSPARENT));
        rail.addView(marker, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        if (!last) {
            View spine = new View(this);
            spine.setBackgroundColor(ShellTheme.LINE);
            FrameLayout.LayoutParams spineParams = new FrameLayout.LayoutParams(dp(2), dp(58), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            spineParams.topMargin = dp(40);
            rail.addView(spine, spineParams);
        }
        row.addView(rail, new LinearLayout.LayoutParams(dp(52), dp(last ? 58 : 92)));
        LinearLayout copy = ShellCards.column(this, 0);
        copy.setPadding(dp(8), dp(1), 0, dp(14));
        TextView heading = dialogCopy(copy, title, 15, INK, 0, 4);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dialogCopy(copy, body, 12, MUTED, 0, 0);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addVersionTile(LinearLayout parent, String name, String version, int accent) {
        LinearLayout tile = ShellCards.column(this, 12);
        tile.setPadding(dp(14), dp(12), dp(14), dp(13));
        tile.setBackground(ShellTheme.gradient(this,ShellTheme.SURFACE,ShellTheme.PEARL_END,18,ShellTheme.LINE));
        LinearLayout ticketHead = new LinearLayout(this);
        ticketHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView eyebrow = ShellCards.text(this, "已安装组件", 10, ShellTheme.MUTED);
        eyebrow.setTypeface(Typeface.MONOSPACE);
        ticketHead.addView(eyebrow, new LinearLayout.LayoutParams(0, -2, 1));
        TextView dot = ShellCards.text(this, "●", 10, accent);
        ticketHead.addView(dot);
        tile.addView(ticketHead, new LinearLayout.LayoutParams(-1, -2));
        TextView component = dialogCopy(tile, name, 17, accent, 9, 2);
        component.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView value = dialogCopy(tile, version, 12, INK, 0, 6);
        value.setTypeface(Typeface.MONOSPACE);
        value.setTextIsSelectable(true);
        View cut = new View(this);
        cut.setBackgroundColor(ShellTheme.LINE);
        tile.addView(cut, new LinearLayout.LayoutParams(-1, dp(1)));
        TextView footer = dialogCopy(tile, "本地版本", 10, MUTED, 6, 0);
        footer.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (parent.getChildCount() > 0) params.leftMargin = dp(10);
        parent.addView(tile, params);
    }

    private LinearLayout addBatteryTip(LinearLayout parent, String title, String note) {
        LinearLayout tip = new LinearLayout(this);
        tip.setGravity(Gravity.TOP);
        tip.setPadding(dp(2), dp(15), dp(2), 0);
        TextView dot = ShellCards.text(this, "•", 17, ShellTheme.SKY_INK);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tip.addView(dot, new LinearLayout.LayoutParams(dp(18), -2));
        LinearLayout copy = ShellCards.column(this, 0);
        copy.setPadding(0, 0, 0, 0);
        TextView heading = dialogCopy(copy, title, 13, INK, 0, 4);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dialogCopy(copy, note, 12, MUTED, 0, 0);
        tip.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(tip, new LinearLayout.LayoutParams(-1, -2));
        return copy;
    }

    private void addLogToolbar(LinearLayout parent, boolean terminal) {
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView mode = ShellCards.text(this, terminal ? "LIVE TAIL" : "INSTALL TAIL", 10,
            terminal ? 0xFFD6E4FF : ShellTheme.MUTED);
        mode.setTypeface(Typeface.MONOSPACE);
        toolbar.addView(mode, new LinearLayout.LayoutParams(0, -2, 1));
        TextView range = ShellCards.text(this, terminal ? "stdout  ·  utf-8" : "last 32 KiB  ·  utf-8", 10,
            terminal ? 0xFFC6D4F5 : ShellTheme.MUTED);
        range.setTypeface(Typeface.MONOSPACE);
        toolbar.addView(range);
        parent.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
    }

    private void tintLogText(View view, int color) {
        if (view instanceof TextView) ((TextView) view).setTextColor(color);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) tintLogText(group.getChildAt(index), color);
        }
    }

    private void confirmKiraBackup() {
        LinearLayout content = ShellCards.column(this, 20);
        ShellCards.section(content, "", "先保存，再恢复运行", "备份程序、配置、插件与聊天，期间暂时停止 KiraAI，完成后恢复此前运行状态。", BLUE);
        LinearLayout process = ShellCards.column(this, 0);
        process.setPadding(dp(4), dp(3), 0, dp(3));
        addArchiveStep(process, "01", "暂停 KiraAI", "备份期间暂时停止组件，避免运行中的文件发生变化。", false);
        addArchiveStep(process, "02", "验证并保留", "新备份验证成功后，自动清理最旧的完整备份，最多保留2份。", false);
        addArchiveStep(process, "03", "继续使用官方面板", "KiraAI 程序更新请使用官方面板。", true);
        content.addView(process, new LinearLayout.LayoutParams(-1, -2));
        ShellDialogs.builder(this, ShellDialogs.Card.ARCHIVE).setTitle("新建 KiraAI 备份").setView(ShellDialogs.scroll(this, content, .42f))
            .setPositiveButton("开始备份", (dialog, which) -> invoke("kira", "backup"))
            .setNegativeButton("取消", null).show();
    }

    private boolean allowSnowLumaMaintenance(boolean repair) {
        JSONObject status = RuntimeStatus.read(this);
        if (!RuntimeStatus.canMaintainSnowLuma(status)) {
            toast("请先完成当前操作或核验停止状态");
            return false;
        }
        if (snowlumaInstalled(status)) return true;
        if (repair) confirmSnowLumaInstall();
        else toast("本机尚未安装 SnowLuma");
        return false;
    }

    private void confirmSnowLumaUpdate() {
        if (!allowSnowLumaMaintenance(true)) return;
        ShellDialogs.builder(this, ShellDialogs.Card.SNOWLUMA_UPDATE).setTitle("修复 SnowLuma")
            .setMessage("停止组件并重新校验 SnowLuma v2.4.3 和 Linux QQ。已保存的账号和配置会保留。")
            .setPositiveButton("开始修复", (dialog, button) -> invoke("snowluma", "update"))
            .setNegativeButton("取消", null).show();
    }

    private void confirmSnowLumaUninstall() {
        if (!allowSnowLumaMaintenance(false)) return;
        ShellDialogs.builder(this, ShellDialogs.Card.SNOWLUMA_UPDATE).setTitle("卸载本机 SnowLuma")
            .setMessage("移除 SnowLuma 和配套 Linux QQ 程序，保留 QQ 登录数据与 SnowLuma 配置。")
            .setPositiveButton("卸载", (dialog, button) -> submitSnowLumaUninstall())
            .setNegativeButton("取消", null).show();
    }

    private void submitSnowLumaUninstall() {
        if (!allowSnowLumaMaintenance(false)) return;
        File directory = RuntimeStatus.directory(this);
        File request = new File(directory, "snowluma-uninstall-request.json");
        try {
            String body = new JSONObject().put("schema", "snowluma-uninstall-request/v1").toString();
            RuntimeFiles.publish(request.toPath(), body.getBytes(StandardCharsets.UTF_8), false);
            selectedComponents = ComponentSelection.persist(this, "snowluma", false);
        } catch (Exception failure) {
            toast("无法提交卸载，请重试");
            return;
        }
        invoke("snowluma", "uninstall");
    }

    private void confirmSnowLumaInstall() {
        ShellDialogs.builder(this, ShellDialogs.Card.SNOWLUMA_UPDATE).setTitle("安装本机 SnowLuma")
            .setMessage("将安装 SnowLuma v2.4.3、Linux QQ 3.2.36 和 QQ 画面组件。初次启动后，请打开 QQ 画面登录，并在 SnowLuma 面板确认用户协议和隐私政策。")
            .setPositiveButton("确认安装", (dialog, button) -> invoke("snowluma", "install"))
            .setNeutralButton("使用远程", (dialog, button) -> showRemoteSnowLuma())
            .setNegativeButton("取消", null).show();
    }

    private void showRemoteSnowLuma() {
        ShellDialogs.builder(this, ShellDialogs.Card.REMOTE).setTitle("使用远程 SnowLuma")
            .setMessage("在 SnowLuma 面板为账号启用 OneBot v11 WebSocket 服务，然后在 KiraAI 的 QQ 适配器中填写服务地址和访问令牌。")
            .setPositiveButton("打开 KiraAI 面板", (dialog, button) -> showPanel("kira"))
            .setNegativeButton("关闭", null).show();
    }

    private void showQqScreen() {
        RuntimeStatus.Snapshot current = monitor.current();
        JSONObject bridge = RuntimeStatus.component(current.status, "snowluma");
        if (!current.live || !"snowluma".equals(bridge.optString("backend"))
                || !"ready".equals(bridge.optString("state"))) {
            toast("请先启动 SnowLuma，等待 QQ 画面就绪");
            return;
        }
        String password = initialToken("qq-screen");
        if (password.isEmpty()) {
            toast("没有找到 QQ 画面密码，请重启 SnowLuma");
            return;
        }
        LinearLayout content = ShellCards.column(this, 12);
        TextView hint = dialogCopy(content, "输入画面密码后操作 QQ 登录窗口。", 13, MUTED, 0, 8);
        addInlineAction(content, "显示画面密码", () -> {
            hint.setText(password);
            hint.setTextIsSelectable(true);
        });
        WebView screen = new WebView(this);
        screen.getSettings().setJavaScriptEnabled(true);
        screen.getSettings().setDomStorageEnabled(true);
        screen.getSettings().setAllowFileAccess(false);
        screen.getSettings().setAllowContentAccess(false);
        screen.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !qqScreenOrigin(request.getUrl());
            }
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                if (qqScreenOrigin(request.getUrl())) return null;
                return new android.webkit.WebResourceResponse("text/plain", "UTF-8", null);
            }
        });
        content.addView(screen, new LinearLayout.LayoutParams(-1, 0, 1));
        AlertDialog dialog = ShellDialogs.builder(this, ShellDialogs.Card.QQ_SCREEN).setTitle("QQ 画面")
            .setView(content).setNegativeButton("关闭", null).create();
        dialog.setOnDismissListener(ignored -> {
            screen.stopLoading();
            content.removeView(screen);
            screen.destroy();
        });
        dialog.show();
        screen.loadUrl("http://127.0.0.1:6100/vnc.html?autoconnect=true&resize=scale");
    }

    private static boolean qqScreenOrigin(Uri uri) {
        return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
            && uri.getPort() == 6100 && uri.getUserInfo() == null;
    }

    private void editEnvironment() {
        String saved = RuntimeEnvironment.DEFAULT_TEXT;
        boolean unreadable = false;
        try { saved = RuntimeEnvironment.load(this); }
        catch (Exception failure) { unreadable = true; }
        LinearLayout content = ShellCards.column(this, 20);
        LinearLayout fileBar = new LinearLayout(this);
        fileBar.setGravity(Gravity.CENTER_VERTICAL);
        fileBar.setPadding(dp(13), dp(12), dp(13), dp(12));
        fileBar.setBackground(ShellTheme.surface(this,ShellTheme.SOFT,16,Color.TRANSPARENT));
        TextView fileName = ShellCards.text(this, "environment.json", 13, ShellTheme.MUTED);
        fileName.setTypeface(Typeface.MONOSPACE);
        fileBar.addView(fileName, new LinearLayout.LayoutParams(0, -2, 1));
        TextView syntax = ShellCards.text(this, "NAME=VALUE", 10, MUTED);
        syntax.setTypeface(Typeface.MONOSPACE);
        fileBar.addView(syntax);
        content.addView(fileBar, new LinearLayout.LayoutParams(-1, -2));
        dialogCopy(content, "每行 NAME=VALUE，无需添加引号。值中的空格与等号按原样保留，# 开头的整行作为备注。", 12, MUTED, 11, 7);
        dialogCopy(content, "保存后用于两个组件新启动的进程，正在运行的组件需重启。", 12, ShellTheme.MUTED, 0, 10);
        if (unreadable) {
            dialogCopy(content, "已保存的配置无法读取。可填写并保存新配置；取消会保留原文件。", 12, ShellTheme.ACCENT, 0, 10);
        }
        EditText editor = new EditText(this);
        editor.setText(saved);
        editor.setTextSize(13);
        editor.setTextColor(INK);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setGravity(Gravity.TOP | Gravity.LEFT);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setHorizontallyScrolling(false);
        editor.setMinLines(5);
        editor.setMaxLines(9);
        editor.setSelectAllOnFocus(false);
        editor.setContentDescription("环境变量，每行 NAME=VALUE");
        content.addView(ShellFields.wrap(this, "自定义变量", editor), new LinearLayout.LayoutParams(-1, -2));
        dialogCopy(content, "编辑器内容会完整保留，保存时只校验配置格式。", 11, MUTED, 7, 3);
        dialogCopy(content, "默认 KIRA_TELEMETRY_ENABLED=0，关闭 KiraAI 遥测。", 11, ShellTheme.MUTED, 0, 6);
        dialogCopy(content, "KIRA_WEBUI_HOST=0.0.0.0：让同一网络的设备也能打开 KiraAI 面板（仍需访问令牌），默认只限本机。", 11, ShellTheme.MUTED, 0, 6);
        dialogCopy(content, "KIRA_HOST_APT_PACKAGES=ffmpeg：下次启动 KiraAI 时额外安装的系统软件包，用空格分隔。", 11, ShellTheme.MUTED, 0, 6);
        ScrollView scroll = ShellDialogs.scroll(this, content, .78f);
        AlertDialog dialog = ShellDialogs.builder(this, ShellDialogs.Card.EDITOR).setTitle("环境变量").setView(scroll)
            .setPositiveButton("保存", null).setNegativeButton("取消", null)
            .setNeutralButton("填入默认", null).create();
        dialog.setOnShowListener(ignored -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> editor.setText(RuntimeEnvironment.DEFAULT_TEXT));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                try {
                    RuntimeEnvironment.save(this, editor.getText().toString());
                    dialog.dismiss();
                    toast("已保存，对新启动的进程生效");
                } catch (IllegalArgumentException invalid) { ShellFields.error(editor, invalid.getMessage()); }
                catch (Exception failure) { ShellFields.error(editor, "保存失败，原有设置保持不变。"); }
            });
        });
        dialog.show();
    }

    private void showAbout() {
        LinearLayout content = ShellCards.column(this, 24);
        LinearLayout badge = new LinearLayout(this);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(dp(16), dp(12), dp(16), dp(12));
        badge.setBackgroundColor(Color.TRANSPARENT);
        badge.setPadding(0,dp(4),0,dp(16));
        // 关于页的标志就是 KiraAI 官方图标，和底栏、组件卡用同一张原图、同一圆角。
        View mark = ShellIcons.view(this, ShellIcons.CORE);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        mark.setContentDescription("KiraAI");
        badge.addView(mark, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout brandCopy = ShellCards.column(this, 0);
        brandCopy.setPadding(dp(14), 0, 0, 0);
        TextView brand = ShellCards.text(this, "KiraAI", 24, INK);
        brand.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        brandCopy.addView(brand);
        TextView strap = ShellCards.text(this, "本地运行 · 随时连接", 11, ShellTheme.MUTED);
        strap.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams strapParams = new LinearLayout.LayoutParams(-1, -2);
        strapParams.topMargin = dp(3);
        brandCopy.addView(strap, strapParams);
        badge.addView(brandCopy, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(badge, new LinearLayout.LayoutParams(-1, -2));
        TextView intro = dialogCopy(content, "首装内置 KiraAI " + BuildConfig.KIRA_SEED_VERSION + "。\n更新手机版会保留已安装的核心和数据。", 13, MUTED, 8, 13);
        intro.setGravity(Gravity.LEFT);
        TextView build = dialogCopy(content, "版本 " + BuildConfig.VERSION_NAME + "  ·  Build " + BuildConfig.VERSION_CODE, 12, MUTED, 0, 12);
        build.setGravity(Gravity.CENTER);
        LinearLayout versions = new LinearLayout(this);
        versions.setOrientation(LinearLayout.HORIZONTAL);
        JSONObject status = RuntimeStatus.read(this);
        for (String name : new String[]{"kira", "snowluma"}) {
            JSONObject component = RuntimeStatus.component(status, name);
            String installed = component.isNull("version") ? "" : component.optString("version");
            addVersionTile(versions, "kira".equals(name) ? "KiraAI" : "SnowLuma",
                installed.isEmpty() ? "未读取到组件版本" : installed,
                "kira".equals(name) ? BLUE : ShellTheme.SKY_INK);
        }
        content.addView(versions, new LinearLayout.LayoutParams(-1, -2));
        TextView note = dialogCopy(content, "账号登录、模型与业务配置由各自官方面板管理。", 11, MUTED, 15, 3);
        note.setGravity(Gravity.CENTER);
        dialogCopy(content,"项目主页",12,BLUE,15,4).setAccessibilityHeading(true);
        addProjectLink(content,"01","KiraAI 手机版","Android 环境与组件管理","https://github.com/fcll32/KiraAI-Android");
        addProjectLink(content,"02","KiraAI","AI 核心与官方管理面板","https://github.com/xxynet/KiraAI");
        addProjectLink(content,"03","SnowLuma","OneBot v11 QQ 桥接","https://github.com/xxynet/SnowLuma/releases/tag/v2.4.3");
        ShellDialogs.builder(this,ShellDialogs.Card.ABOUT).setTitle("关于").setView(ShellDialogs.scroll(this,content,.56f))
            .setPositiveButton("关闭",null).show();
    }

    private void addProjectLink(LinearLayout parent,String number,String name,String summary,String url) {
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12),dp(10),dp(12),dp(10));
        row.setBackground(ShellTheme.surface(this,ShellTheme.SOFT,16,Color.TRANSPARENT));
        TextView mark=ShellCards.text(this,number,11,BLUE); row.addView(mark,new LinearLayout.LayoutParams(dp(30),-2));
        LinearLayout copy=new LinearLayout(this); copy.setOrientation(LinearLayout.VERTICAL);
        TextView heading=ShellCards.text(this,name,14,INK); heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); copy.addView(heading);
        copy.addView(ShellCards.text(this,summary,11,MUTED)); row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(ShellCards.text(this,"↗",20,BLUE));
        row.setContentDescription("打开 "+name+" 项目主页"); row.setFocusable(true);
        row.setOnClickListener(view -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url))); }
            catch (RuntimeException failure) { toast("无法打开项目主页"); }
        });
        ShellDialogs.pressFeedback(row);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2); params.topMargin=dp(8); parent.addView(row,params);
    }

    private void showDeviceStatus() {
        RuntimeStatus.Snapshot current = monitor.current();
        JSONObject value = current.status;
        boolean live = current.live;
        LinearLayout content=ShellCards.column(this,20);
        ShellCards.section(content,"本机状态",RuntimeStatus.shellState(value,live),RuntimeStatus.title(value),BLUE);
        ShellCards.pair(content,"手机",Build.MANUFACTURER+" "+Build.MODEL,BLUE);
        ShellCards.pair(content,"系统","Android "+Build.VERSION.RELEASE+" · API "+Build.VERSION.SDK_INT,BLUE);
        ShellCards.pair(content,"环境",value.optString("detail","尚未启动"),BLUE);
        ShellCards.pair(content,"可用存储",RuntimeStatus.bytes(getFilesDir().getUsableSpace()),BLUE);
        JSONObject space=RuntimeStatus.readJson(new File(RuntimeStatus.directory(this), "space-preflight.json"));
        JSONArray volumes=space.optJSONArray("volumes");
        if (volumes!=null && volumes.length()>0) {
            StringBuilder estimate=new StringBuilder();
            for (int i=0;i<volumes.length();i++) {
                JSONObject volume=volumes.optJSONObject(i);
                if (volume==null) continue;
                if (estimate.length()>0) estimate.append('\n');
                estimate.append("预计需 ").append(RuntimeStatus.bytes(volume.optLong("required_bytes"))).append(" 空闲");
                if (!volume.isNull("available_bytes"))
                    estimate.append(" · 检查时可用 ").append(RuntimeStatus.bytes(volume.optLong("available_bytes")));
            }
            if (estimate.length()>0) ShellCards.pair(content,"最近空间预检",estimate.toString(),BLUE);
        }
        // R5C3: what the last start-up clean-up removed, and what it left for the user to look at.
        JSONObject retention=RuntimeStatus.readJson(new File(RuntimeStatus.directory(this), "retention-report.json"));
        if (retention.has("version")) {
            JSONArray review=retention.optJSONArray("kept_for_review");
            String summary="上次启动回收 "+RuntimeStatus.bytes(retention.optLong("reclaimed_total_bytes"));
            if (retention.optBoolean("package_caches_cleaned")) summary+="\n空间不足，已清理 APT/pip/npm 缓存";
            if (review!=null && review.length()>0) {
                summary+="\n以下 "+review.length()+" 项未自动删除，请自行确认：";
                for (int i=0;i<Math.min(3,review.length());i++) {
                    JSONObject item=review.optJSONObject(i);
                    if (item!=null) summary+="\n· "+item.optString("kind")+" / "+item.optString("name")+"（"+item.optString("reason")+"）";
                }
                if (review.length()>3) summary+="\n· 另有 "+(review.length()-3)+" 项";
            }
            if (retention.optJSONArray("errors")!=null && retention.optJSONArray("errors").length()>0) summary+="\n部分项目清理失败，下次启动重试";
            ShellCards.pair(content,"自动清理",summary,BLUE);
        }
        for (String id:new String[]{"kira","snowluma"}) {
            JSONObject component=RuntimeStatus.component(value,id);
            String description=RuntimeStatus.phase(component.optString("state","stopped"));
            if ("snowluma".equals(id)) description += snowlumaInstalled(value) ? " · 已安装" : " · 未安装";
            description += selectedComponents.contains(id) ? " · 已选择" : " · 未选择";
            boolean ready=live && "ready".equals(component.optString("state"));
            if (ready) description+=" · "+RuntimeStatus.panelHealthLabel(RuntimeStatus.panelHealth(this, component));
            String version=component.optString("version","");
            if (!version.isEmpty() && !component.isNull("version")) description+=" · "+version;
            String detail=component.optString("detail","");
            if (!detail.isEmpty() && !component.isNull("detail") && !(ready && "官方面板已就绪".equals(detail))) description+="\n"+detail;
            String error=component.optString("error","");
            if (!error.isEmpty() && !component.isNull("error") && !error.equals(detail)) description+="\n"+error;
            ShellCards.pair(content,"kira".equals(id) ? "KiraAI" : "SnowLuma",description,BLUE);
        }
        if (RuntimeStatus.requiresCleanup(this, value)) {
            dialogCopy(content,"先停止全部组件，再检查残留进程。核验通过后可手动启动。",12,MUTED,12,8);
            addInlineAction(content,"重试清理",() -> confirmCleanup(true));
            addInlineAction(content,"核验后解除",() -> confirmCleanup(false));
        }
        ShellDialogs.builder(this,ShellDialogs.Card.DEVICE).setTitle("设备状态").setView(ShellDialogs.scroll(this,content,.50f))
            .setPositiveButton("关闭",null).show();
    }

    private void confirmCleanup(boolean retry) {
        ShellDialogs.builder(this,ShellDialogs.Card.DEVICE).setTitle(retry ? "重试清理" : "核验停止状态")
            .setMessage(retry ? "将停止全部组件，并尝试清理能够确认归属的残留进程。核验通过后解除启动阻断。"
                : "将停止全部组件并检查所属进程。确认全部退出后解除启动阻断，之后可手动启动。")
            .setPositiveButton(retry ? "重试清理" : "核验并解除",(dialog,which) ->
                sendComponentCommand("all",retry ? "retry_cleanup" : "verify_cleanup"))
            .setNegativeButton("取消",null).show();
    }

    private String initialToken(String component) {
        if (!"kira".equals(component) && !"snowluma".equals(component) && !"qq-screen".equals(component)) return "";
        File file=new File(RuntimeStatus.directory(this),"initial-"+component+"-token.json");
        JSONObject record=RuntimeStatus.readJson(file);
        if(!"recorded".equals(record.optString("state"))||record.isNull("token"))return "";
        String token=record.optString("token","");return token.length()>4096?"":token;
    }

    private void showInitialToken(String component) {
        String name="kira".equals(component)?"KiraAI":"SnowLuma";
        String token=initialToken(component);
        LinearLayout content=ShellCards.column(this,20);
        ShellCards.section(content,"首次生成的记录",name+("kira".equals(component) ? " 默认令牌" : " 初始密码"),
            "仅保留首次配置时的默认值；后续修改面板令牌，不会更新这里的记录。",BLUE);
        if(token.isEmpty()) {
            dialogCopy(content,"尚未记录首次默认令牌。新安装需先完成组件准备；旧版未留下记录时，无法可靠恢复最初的值。",13,MUTED,0,10);
            dialogCopy(content,"这里不会读取您后来修改的令牌，也不会重新生成或重置面板密码。",12,BLUE,0,6);
        } else {
            TextView value=dialogCopy(content,"••••••••••••••••",14,INK,0,8);
            value.setTypeface(Typeface.MONOSPACE);value.setMinLines(2);
            value.setPadding(dp(12),dp(10),dp(12),dp(10));
            value.setBackground(ShellTheme.surface(this,ShellTheme.SOFT,16,Color.TRANSPARENT));
            value.setContentDescription("首次默认令牌已隐藏");
            Button reveal=addInlineAction(content,"显示首次默认令牌",()->{});
            final boolean[] visible={false};
            reveal.setOnClickListener(view->{
                visible[0]=!visible[0];value.setText(visible[0]?token:"••••••••••••••••");
                value.setTextIsSelectable(visible[0]);value.setContentDescription(visible[0]?null:"首次默认令牌已隐藏");
                reveal.setText(visible[0]?"隐藏令牌":"显示首次默认令牌");
            });
        }
        dialogCopy(content,"如何使用",13,BLUE,14,5).setAccessibilityHeading(true);
        dialogCopy(content,"kira".equals(component)
            ? "打开 KiraAI 面板，在令牌登录框中粘贴默认令牌。"
            : "打开 SnowLuma 面板，输入初始密码。按面板引导确认协议，并在进程列表接入已登录的 QQ。",
            12,MUTED,0,10);
        TextView note=dialogCopy(content,"如果您后来改过令牌，此处显示的默认值可能已无法登录。请使用您自己设置的新值，应用不会显示它。",12,BLUE,0,0);
        note.setPadding(dp(12),dp(10),dp(12),dp(10));note.setBackground(ShellTheme.surface(this,ShellTheme.LAVENDER_SOFT,16,Color.TRANSPARENT));
        AlertDialog dialog=ShellDialogs.builder(this,"kira".equals(component) ? ShellDialogs.Card.KIRA_TOKEN : ShellDialogs.Card.SNOWLUMA_TOKEN)
            .setTitle(name+" 首次默认令牌")
            .setView(ShellDialogs.scroll(this,content,.52f)).setPositiveButton("复制默认令牌",null).setNegativeButton("关闭",null).create();
        dialog.setOnShowListener(ignored->{Button copy=dialog.getButton(AlertDialog.BUTTON_POSITIVE);copy.setEnabled(!token.isEmpty());copy.setOnClickListener(view->copyToken(component));});
        dialog.show();
    }

    private void copyToken(String component) {
        String token=initialToken(component);
        if(token.isEmpty()){toast("没有可复制的首次默认令牌");return;}
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        ClipData clip=ClipData.newPlainText(("kira".equals(component)?"KiraAI":"SnowLuma")+" 首次默认令牌",token);
        android.os.PersistableBundle extras=new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(extras);
        clipboard.setPrimaryClip(clip);
        toast("已复制首次默认令牌；修改过后请使用您自己设置的新值");
    }

    private void showLog(String component) {
        if (!"environment".equals(component) && !"snowluma".equals(component)) return;
        boolean terminal = "snowluma".equals(component);
        LinearLayout content = ShellCards.column(this, terminal ? 10 : 18);
        dialogCopy(content, "仅显示最近一段记录，刷新不会改变日志文件。", 11, terminal ? 0xFFC9D7F8 : MUTED, 0, 11);
        LinearLayout reading = ShellCards.column(this, 12);
        reading.setPadding(dp(13), dp(11), dp(13), dp(13));
        // 日志阅读区是一张圆角卡：浅色带细边，终端色不描边；内容按圆角轮廓裁剪。
        reading.setBackground(ShellTheme.surface(this, terminal ? ShellTheme.NIGHT : ShellTheme.SURFACE, 18,
            terminal ? Color.TRANSPARENT : ShellTheme.LINE));
        reading.setClipToOutline(true);
        addLogToolbar(reading, terminal);
        View rule = new View(this);
        rule.setBackgroundColor(terminal ? 0xFF525879 : ShellTheme.LINE);
        LinearLayout.LayoutParams ruleParams = new LinearLayout.LayoutParams(-1, dp(1));
        ruleParams.topMargin = dp(10);
        ruleParams.bottomMargin = dp(2);
        reading.addView(rule, ruleParams);
        ShellLogView log = new ShellLogView(this);
        reading.addView(log, new LinearLayout.LayoutParams(-1, -2));
        content.addView(reading, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = ShellDialogs.scroll(this, content, terminal ? .66f : .38f);
        scroll.setMinimumHeight(dp(terminal ? 180 : 120));
        loadLog(component, log);
        AlertDialog dialog = ShellDialogs.builder(this, terminal ? ShellDialogs.Card.SNOWLUMA_LOG : ShellDialogs.Card.ENVIRONMENT_LOG)
            .setTitle("snowluma".equals(component) ? "SnowLuma 日志" : "环境安装日志")
            .setView(scroll).setPositiveButton("关闭", null).setNeutralButton("刷新", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            .setOnClickListener(view -> loadLog(component, log)));
        dialog.show();
    }

    private void loadLog(String component, ShellLogView log) {
        File file = RuntimeStatus.componentLog(this, RuntimeStatus.read(this), component);
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            int count = (int) Math.min(input.length(), 32768);
            byte[] bytes = new byte[count];
            input.seek(input.length() - count);
            input.readFully(bytes);
            log.setLogText(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception error) { log.setLogText("该日志暂未生成。"); }
        if ("snowluma".equals(component)) tintLogText(log, 0xFFE1E6FE);
    }

    private void batterySettings() {
        PowerManager power = getSystemService(PowerManager.class);
        boolean exempt = power.isIgnoringBatteryOptimizations(getPackageName());
        LinearLayout content = ShellCards.column(this, 20);
        LinearLayout state = new LinearLayout(this);
        state.setGravity(Gravity.CENTER_VERTICAL);
        state.setPadding(dp(15), dp(15), dp(15), dp(15));
        state.setBackground(ShellTheme.surface(this,ShellTheme.tint(ShellTheme.SKY_INK),18,ShellTheme.LINE));
        FrameLayout dial = new FrameLayout(this);
        TextView marker = ShellCards.text(this, exempt ? "✓" : "!", 19, ShellTheme.SKY_INK);
        marker.setGravity(Gravity.CENTER);
        marker.setBackgroundColor(Color.TRANSPARENT);
        dial.addView(marker, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        TextView dialCaption = ShellCards.text(this, exempt ? "已允许" : "待调整", 8, ShellTheme.SKY_INK);
        dialCaption.setGravity(Gravity.CENTER);
        dialCaption.setTypeface(Typeface.MONOSPACE);
        FrameLayout.LayoutParams dialCaptionParams = new FrameLayout.LayoutParams(dp(62), dp(16), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dialCaptionParams.bottomMargin = dp(-8);
        dial.addView(dialCaption, dialCaptionParams);
        state.addView(dial, new LinearLayout.LayoutParams(dp(64), dp(52)));
        LinearLayout statusCopy = ShellCards.column(this, 0);
        statusCopy.setPadding(dp(12), 0, 0, 0);
        TextView current = dialogCopy(statusCopy, exempt ? "后台运行已放行" : "允许持续后台运行", 19, ShellTheme.SKY_INK, 0, 3);
        current.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dialogCopy(statusCopy, exempt ? "本应用不受系统电池优化限制" : "先检查系统电池优化限制", 11, MUTED, 0, 0);
        state.addView(statusCopy, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(state, new LinearLayout.LayoutParams(-1, -2));
        dialogCopy(content,"后台运行检查",12,ShellTheme.SKY_INK,16,0).setAccessibilityHeading(true);
        addBatteryTip(content, "保留通知", "运行时请保留常驻通知，便于系统维持服务状态。");
        addBatteryTip(content, "允许后台活动", "在手机的应用管理中允许后台活动；厂商的省电策略仍可能结束运行。");
        // Android 12 起系统会结束应用派生的子进程（全机超过 32 个等），KiraAI、SnowLuma 都运行在子进程里。
        if (Build.VERSION.SDK_INT >= 34)
            addBatteryTip(content, "子进程限制", "组件常被系统结束时，可在开发者选项中打开“停用子进程限制”。");
        else if (Build.VERSION.SDK_INT >= 31) {
            LinearLayout tip = addBatteryTip(content, "子进程限制",
                "组件常被系统结束时，可能是 Android 12 起的子进程限制。本机没有开关，可在电脑上用 adb 执行（长按复制）：");
            TextView command = dialogCopy(tip, Build.VERSION.SDK_INT == 31
                ? "adb shell \"/system/bin/device_config set_sync_disabled_for_tests persistent; "
                    + "/system/bin/device_config put activity_manager max_phantom_processes 2147483647\""
                : "adb shell settings put global settings_enable_monitor_phantom_procs false", 11, INK, 6, 0);
            command.setTypeface(Typeface.MONOSPACE);
            command.setTextIsSelectable(true);
        }
        ShellDialogs.builder(this, ShellDialogs.Card.BATTERY).setTitle("后台与电池设置").setView(ShellDialogs.scroll(this, content, .44f))
            .setPositiveButton("打开系统设置", (dialog, which) -> {
                try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                catch (RuntimeException error) { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
            }).setNegativeButton("关闭", null).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (updater.result(request, result, data)) return;
        if (backups.result(request, result, data)) return;
        for (PanelDownloads downloads : panelDownloads) if (downloads.result(request, result, data)) return;
        if (request != CHOOSE_UPLOAD || upload == null) return;
        ArrayList<Uri> selected = new ArrayList<>();
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                for (int index = 0; index < Math.min(32, data.getClipData().getItemCount()); index++) {
                    Uri uri = data.getClipData().getItemAt(index).getUri();
                    if (uri != null && "content".equals(uri.getScheme())) selected.add(uri);
                }
            } else if (data.getData() != null && "content".equals(data.getData().getScheme())) selected.add(data.getData());
        }
        upload.onReceiveValue(selected.isEmpty() ? null : selected.toArray(new Uri[0]));
        upload = null;
    }

    @Override protected void onResume() {
        super.onResume();
        for (WebView panel : panelViews) panel.onResume();
        monitor.start();
    }
    @Override protected void onPause() {
        monitor.stop();
        clearNotice();
        finishPending(false);
        workspace.finishTransition();
        // 停在当前可见的一面。取消翻转后恢复缩放和点击，避免切回时卡在侧面。
        for (FrameLayout card : componentCards) {
            if (!Boolean.TRUE.equals(card.getTag())) continue;
            card.animate().cancel();
            card.setRotationY(0);
            card.setScaleX(1);
            card.setScaleY(1);
            card.setTag(Boolean.FALSE);
        }
        for (WebView panel : panelViews) panel.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }
    @Override public void onBackPressed() {
        if (onboarding.isShowing()) onboarding.close();
        else if (drawer.isOpen()) drawer.close();
        else if (pendingPanel >= 0) { finishPending(false); syncWorkspace(true); }
        else if (!showingEnvironment && web.canGoBack()) web.goBack();
        else if (!showingEnvironment) showEnvironment();
        else if (hudChoice.isSelected() && hud.collapse()) return;
        else super.onBackPressed();
    }
    @Override protected void onDestroy() {
        monitor.close();
        handler.removeCallbacks(loadTimeout);
        if (nightAnimator != null) { nightAnimator.removeAllUpdateListeners(); nightAnimator.cancel(); nightAnimator = null; }
        ShellDialogs.dispose(this);
        clearNotice();
        if (upload != null) { upload.onReceiveValue(null); upload = null; }
        updater.destroy();
        backups.destroy();
        onboarding.dispose();
        for (PanelDownloads downloads : panelDownloads) downloads.destroy();
        navigation.dispose();
        drawer.dispose();
        workspace.dispose();
        for (WebView panel : panelViews) panel.destroy();
        super.onDestroy();
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private void toast(String message) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (message.equals(noticeText) && now < nextNoticeAt) return;
        clearNotice();
        noticeText = message;
        nextNoticeAt = now + 2000;
        notice = Toast.makeText(this, message, Toast.LENGTH_SHORT);
        notice.show();
    }
    private void clearNotice() {
        if (notice != null) notice.cancel();
        notice = null; noticeText = null; nextNoticeAt = 0;
    }
}
