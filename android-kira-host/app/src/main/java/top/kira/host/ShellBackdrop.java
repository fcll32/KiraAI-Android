package top.kira.host;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Static generated shimmer. It never intercepts input or runs a decoration loop. */
final class ShellBackdrop extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint sky = new Paint(Paint.DITHER_FLAG);
    private final Matrix imageMatrix=new Matrix();
    private Bitmap wallpaper;
    private final Paint blit = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect viewport = new Rect();
    private boolean hud;
    private Bitmap aurora;

    void setHud(boolean enabled) {
        if (hud == enabled) return;
        hud = enabled;
        if (enabled && aurora == null) aurora = backdrop();
        if (!enabled) prepareClassic(getWidth(), getHeight());
        invalidate();
    }

    // Draw once on demand. The layered curves are a wallpaper, independent of progress and polling.
    private Bitmap backdrop() {
        // Cap the decorative bitmap at ~2.7 MiB even on a high-density display.
        Bitmap picture = Bitmap.createBitmap(576, 1200, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        canvas.scale(576 / 390f, 1200 / 810f);
        Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        brush.setShader(new LinearGradient(65, 0, 285, 810,
            new int[]{0xFFE9F1FE, 0xFFD9E8FF, 0xFFD3CAFF, 0xFF9DB9FB},
            new float[]{0, .37f, .67f, 1}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, 390, 810, brush);
        brush.setShader(new RadialGradient(345, 362, 363, 0xDDFFF6F4, 0x00FFF6F4, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, 390, 810, brush);
        ribbon(canvas, brush);
        wave(canvas, brush, 455, 476, 570, 274, 0x9BFDFBFF, 0x667AD5FF, 0x00684FEF);
        wave(canvas, brush, 371, 547, 323, 610, 0x99FFF8FF, 0x969F9FFA, 0x31BA9FFF);
        wave(canvas, brush, 644, 655, 360, 470, 0xB7FFFFFF, 0x9885BFFF, 0x0A958EFF);
        wave(canvas, brush, 571, 443, 769, 581, 0xBDDDDFFF, 0xA68B80ED, 0x4DDBCDFF);
        wave(canvas, brush, 580, 754, 568, 500, 0x9FFAF9FF, 0x8093BCFC, 0x80C9D9FF);
        wave(canvas, brush, 678, 492, 815, 652, 0xB7FFFBFF, 0x889492ED, 0x9BDCD8FF);
        return picture;
    }

    private static void ribbon(Canvas c, Paint p) {
        // Thin, crossing strands, baked into the same bitmap as the lower waves.
        Path curve = new Path();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(.72f);
        p.setShader(new LinearGradient(0, 0, 390, 0,
            new int[]{0xFF9F96FB, 0xFFFFFFFF, 0xFF95C7FF, 0xFFFFFFFF},
            new float[]{0, .33f, .65f, 1}, Shader.TileMode.CLAMP));
        for (int i = 0; i <= 80; i++) {
            float t = i / 80f;
            curve.rewind();
            curve.moveTo(-8, 258 + 175*t);
            curve.cubicTo(132, 226 + 210*t, 255, 573 - 339*t, 398, 393 - 161*t);
            p.setAlpha((int)(110 * Math.sin(Math.PI * t)));
            c.drawPath(curve, p);
        }
        p.setAlpha(255);
    }

    private static void wave(Canvas c, Paint p, float y, float a, float b, float end,
                             int crest, int body, int base) {
        Path path = new Path();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setShader(null);
        for (int i = 0; i < 42; i++) {
            float t = i / 41f;
            path.rewind();
            path.moveTo(-8, y + 95*t);
            path.cubicTo(132, a + 38*t, 252, b + 130*t, 398, end + 74*t);
            p.setColor(ShellTheme.blend(crest, body, t));
            p.setAlpha(Math.round(175 * (1 - t) * (1 - t)));
            c.drawPath(path, p);
        }
        path.rewind();
        path.moveTo(-8, y);
        path.cubicTo(132, a, 252, b, 398, end);
        path.lineTo(398, 812);
        path.lineTo(-8, 812);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setAlpha(255);
        p.setShader(new LinearGradient(0, y, 390, end,
            new int[]{body, base, body}, null, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
    }

    ShellBackdrop(Context context) {
        super(context);setClickable(false);setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        // 只给背景层调色。保留原图的云雾和微光，压低粉色与高光对比，不影响卡片、图标和夜间遮罩。
        paint.setColorFilter(new ColorMatrixColorFilter(new float[] {
            .22f, .50f, .04f, 0, 54,
            .10f, .50f, .10f, 0, 65,
            .08f, .23f, .11f, 0, 145,
               0,    0,    0, 1, 0
        }));
    }
    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
        super.onSizeChanged(width,height,oldWidth,oldHeight);
        viewport.set(0, 0, width, height);
        if (!hud) prepareClassic(width, height);
    }
    private void prepareClassic(int width, int height) {
        if (width < 1 || height < 1) return;
        if (wallpaper == null) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            wallpaper = BitmapFactory.decodeResource(getResources(), R.drawable.shell_shimmer_background, options);
            if (wallpaper == null) return;
        }
        // 右上角透一点浅蓝，主色仍是雾紫。只在窗口尺寸变化时计算。
        sky.setShader(new RadialGradient(width*.97f, height*.08f, Math.min(width, height)*.93f,
            0xAAA7DCFF, 0x00A7DCFF, Shader.TileMode.CLAMP));
        float scale=Math.max(width/(float)wallpaper.getWidth(),height/(float)wallpaper.getHeight());
        imageMatrix.setScale(scale,scale);
        imageMatrix.postTranslate((width-wallpaper.getWidth()*scale)*.5f,(height-wallpaper.getHeight()*scale)*.5f);
    }
    @Override protected void onDraw(Canvas canvas) {
        if (hud) {
            canvas.drawBitmap(aurora, null, viewport, blit);
            return;
        }
        canvas.drawColor(ShellTheme.DAY_STATUS);
        if(wallpaper!=null)canvas.drawBitmap(wallpaper,imageMatrix,paint);
        if (sky.getShader() != null) canvas.drawPaint(sky);
    }
    /** Kept for deterministic screenshot probes; no perpetual decoration animator is created. */
    private void stopAnimator() {animate().cancel();setAlpha(1);}
    @Override protected void onDetachedFromWindow(){stopAnimator();super.onDetachedFromWindow();}
}
