package com.ev.folio;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Shared look: the Discovery look (night navy, solid cards with a fine edge, aqua accent), shared with Prism and Habits. */
public final class Ui {
    public static final int BG = 0xFF0F1626;
    /** Discovery surfaces: void (fields, unselected chips), card, raised (selected), divider (outlines). */
    public static final int VOID = 0xFF0B1220, CARD = 0xFF262E45, TILE = 0xFF1A2540, RAISED = 0xFF364564, DIVIDER = 0xFF43546B;
    /** Status colours, used only to say how something stands. */
    public static final int GREEN = 0xFF5EDB8C, AMBER = 0xFFF2D3A0;
    /** Accent is a runtime setting (same choices as Habits); init() loads it. */
    public static int ACCENT = 0xFFA8E4F2;
    public static int ACCENT_DIM = 0x33A8E4F2;
    /** Text / icon colour that reads well on top of the accent (dark for light accents, white for dark ones). */
    public static int ON_ACCENT = 0xFF0F1626;
    /** Second / third background glow colors that go with the accent. */
    public static int ORB2 = 0xFFB3A4E8, ORB3 = 0xFF86DCCB;
    public static String accentKey = "cyan";
    public static final String[] ACCENTS = {"cyan", "violet", "coral", "mint", "mono", "you"};   // + "custom" (colour picker)
    public static final String[] ACCENT_NAMES = {"Aqua", "Violet", "Coral", "Mint", "Mono", "You"};
    public static final int TEXT = 0xFFF0F4FA;
    public static final int TEXT2 = 0xFFA9B5CA;
    public static final int TEXT3 = 0xFF7C8AA3;
    /** Kept names from the glass look; they now hold the Discovery solid surfaces. */
    public static final int GLASS = TILE;
    public static final int GLASS_HI = RAISED;
    public static final int STROKE = 0x1FFFFFFF;
    public static final int PANEL = 0xFA172136;
    public static final int BAR = 0xD10B1220;
    public static final int DANGER = 0xFFFFA09A;

    public static final Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    /** Headings. The phone's own font, medium and tightly spaced; switch this one line to use a bundled face instead. */
    public static final Typeface DISPLAY = MED;
    public static final float DISPLAY_SPACING = -0.02f;

    /** A heading in the display face. */
    public static TextView heading(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, TEXT, DISPLAY);
        t.setLetterSpacing(DISPLAY_SPACING);
        return t;
    }

    /** The one main action on a screen: an aqua pill with dark text. */
    public static TextView primary(Context c, String s) {
        TextView t = text(c, s, 14.5f, ON_ACCENT, MED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(10), dp(18), dp(10));
        t.setBackground(ripple(glass(999, ACCENT, 0), 999));
        t.setClickable(true);
        pressable(t);
        return t;
    }

    /** A Discovery card: solid navy, fine light edge, 16dp corners. */
    public static GradientDrawable card() { return glass(16, CARD, STROKE); }

    static float density = 3f;

    public static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        String key = c.getSharedPreferences("folio", Context.MODE_PRIVATE).getString("accent", "cyan");
        accentKey = key;
        ACCENT = accentColor(c, key);
        ACCENT_DIM = alpha(ACCENT, 0x33);
        ON_ACCENT = onColor(ACCENT);
        switch (key) {
            case "violet": ORB2 = 0xFF3DDCFF; ORB3 = 0xFFFF8A80; break;
            case "coral": ORB2 = 0xFFA78BFA; ORB3 = 0xFFFCD34D; break;
            case "mint": ORB2 = 0xFF7DD3FC; ORB3 = 0xFFA78BFA; break;
            case "mono": ORB2 = 0xFF8C96AA; ORB3 = 0xFF5E6678; break;
            case "you": ORB2 = Build.VERSION.SDK_INT >= 31 ? c.getColor(android.R.color.system_accent2_300) : 0xFF7B5CFF;
                ORB3 = Build.VERSION.SDK_INT >= 31 ? c.getColor(android.R.color.system_accent3_300) : 0xFF3DDCFF; break;
            case "custom": {
                float[] hsv = new float[3];
                Color.colorToHSV(ACCENT, hsv);
                ORB2 = Color.HSVToColor(new float[]{(hsv[0] + 50) % 360, Math.max(0.35f, hsv[1]), Math.max(0.7f, hsv[2])});
                ORB3 = Color.HSVToColor(new float[]{(hsv[0] + 310) % 360, Math.max(0.35f, hsv[1]), Math.max(0.7f, hsv[2])});
                break;
            }
            default: ORB2 = 0xFFB3A4E8; ORB3 = 0xFF86DCCB; break;
        }
    }

    public static int accentColor(Context c, String key) {
        switch (key) {
            case "violet": return 0xFFB9A4FF;
            case "coral": return 0xFFFF9C8F;
            case "mint": return 0xFF7DEBC0;
            case "mono": return 0xFFE4E9F2;
            case "you": return Build.VERSION.SDK_INT >= 31 ? c.getColor(android.R.color.system_accent1_200) : 0xFF3DDCFF;
            case "custom": return 0xFF000000 | c.getSharedPreferences("folio", Context.MODE_PRIVATE).getInt("accent_custom", 0xFF3DDCFF);
            default: return 0xFFA8E4F2;   // "cyan" key kept so saved choices still load; it is Discovery aqua now
        }
    }

    public static int alpha(int color, int a) { return (color & 0x00FFFFFF) | (a << 24); }

    /** Relative luminance 0..1 (sRGB). */
    public static float luminance(int c) {
        float r = ch((c >> 16) & 255), g = ch((c >> 8) & 255), b = ch(c & 255);
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }
    static float ch(int v) { float x = v / 255f; return x <= 0.03928f ? x / 12.92f : (float) Math.pow((x + 0.055f) / 1.055f, 2.4f); }

    /** Dark ink on light colours, white on dark ones. */
    public static int onColor(int c) { return luminance(c) > 0.33f ? 0xFF0F1626 : 0xFFFFFFFF; }

    /** Lift a colour toward white until it reads on the near-black background. */
    public static int readableOnDark(int c) {
        int out = c;
        for (int i = 0; i < 12 && luminance(out) < 0.22f; i++) {
            int r = (out >> 16) & 255, g = (out >> 8) & 255, b = out & 255;
            out = 0xFF000000 | ((r + (255 - r) / 5) << 16) | ((g + (255 - g) / 5) << 8) | (b + (255 - b) / 5);
        }
        return out;
    }

    /** "#RRGGBB" */
    public static String hex(int c) { return String.format(java.util.Locale.ROOT, "#%06X", c & 0xFFFFFF); }

    /** "r,g,b" for CSS rgba(). */
    public static String rgb(int c) { return ((c >> 16) & 255) + "," + ((c >> 8) & 255) + "," + (c & 255); }

    /** Mix toward black (0..1) — readable accent on light reader themes. */
    public static int darken(int c, float f) {
        int r = (int) (((c >> 16) & 255) * (1 - f)), g = (int) (((c >> 8) & 255) * (1 - f)), b = (int) ((c & 255) * (1 - f));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Gentle shrink while pressed. Returns false so clicks still fire. */
    public static void pressable(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(110).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
                        break;
                }
                return false;
            }
        });
    }

    /** Smooth "emphasized decelerate" curve used for things coming on screen. */
    public static android.view.animation.Interpolator easeOut() { return new android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f); }
    public static android.view.animation.Interpolator easeIn() { return new android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f); }
    public static int dp(float v) { return Math.round(v * density); }

    public static GradientDrawable glass(float radiusDp, int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(0.8f)), stroke);
        return g;
    }

    public static GradientDrawable glassTop(float radiusDp, int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        float r = dp(radiusDp);
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        if (stroke != 0) g.setStroke(Math.max(1, dp(0.8f)), stroke);
        return g;
    }

    public static Drawable ripple(Drawable content, float radiusDp) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), content, mask);
    }

    public static TextView text(Context c, CharSequence s, float sp, int color, Typeface tf) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static View iconButton(Context c, int icon, int iconColor, int fill) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        boolean solid = fill == ACCENT;
        g.setColor(solid ? fill : 0x00000000);
        if (!solid) g.setStroke(Math.max(1, dp(1)), DIVIDER);
        f.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), g, null));
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, iconColor));
        f.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(44), dp(44)));
        f.setClickable(true);
        return f;
    }

    /** A flat icon (no circle) for toolbars. */
    public static View barButton(Context c, int icon, int color) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(0xFFFFFFFF);
        f.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), null, mask));
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, color));
        iv.setTag("icon");
        f.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(46), dp(46)));
        f.setClickable(true);
        return f;
    }

    public static TextView pill(Context c, String s, boolean on) {
        TextView t = text(c, s, 13.5f, on ? TEXT : 0xFFCAD4E5, MED);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setGravity(Gravity.CENTER);
        stylePill(t, on);
        return t;
    }

    public static void stylePill(TextView t, boolean on) {
        // Discovery "pick": raised with an aqua edge when chosen, void with a divider edge when not
        t.setTextColor(on ? TEXT : 0xFFCAD4E5);
        t.setBackground(ripple(glass(999, on ? RAISED : VOID, on ? ACCENT : DIVIDER), 999));
    }

    public static void edgeToEdge(Activity a) {
        Window w = a.getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        w.setAttributes(lp);
        w.setBackgroundDrawable(new BgDrawable());
        WindowInsetsController ic = insets(a);
        if (ic != null) ic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
    }

    /** Window insets controller, safe to call before setContentView (Android 17 returns no decor until it's built). */
    public static WindowInsetsController insets(Activity a) {
        Window w = a.getWindow();
        if (w == null) return null;
        w.getDecorView();   // forces the decor to exist
        try { return w.getInsetsController(); } catch (RuntimeException e) { return null; }
    }

    public static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); }

    /** Night sky: darkest at the top, a soft navy glow top-right and a few faint stars (Discovery's installer sky). */
    public static class BgDrawable extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int lw, lh;
        LinearGradient sky;
        RadialGradient glow;
        float[] stars;
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() != lw || b.height() != lh) {
                lw = b.width(); lh = b.height();
                sky = new LinearGradient(0, 0, 0, lh, new int[]{0xFF0B1220, 0xFF0F1626, 0xFF151D33}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
                glow = new RadialGradient(lw * .9f, 0, Math.max(lw, lh) * .55f, 0xA022305A, 0x0022305A, Shader.TileMode.CLAMP);
                stars = new float[40 * 3];
                long seed = 7;
                for (int i = 0; i < 40; i++) {
                    seed = seed * 16807 % 2147483647; stars[i * 3] = lw * (seed / 2147483647f);
                    seed = seed * 16807 % 2147483647; stars[i * 3 + 1] = lh * 0.3f * (seed / 2147483647f);
                    seed = seed * 16807 % 2147483647; stars[i * 3 + 2] = seed / 2147483647f;
                }
            }
            p.setShader(sky); c.drawRect(b, p);
            p.setShader(glow); c.drawRect(b, p);
            p.setShader(null);
            for (int i = 0; i < 40; i++) {
                float k = stars[i * 3 + 2];
                p.setColor(alpha(0xFFD3EFF7, (int) (40 + 110 * k)));
                c.drawCircle(stars[i * 3], stars[i * 3 + 1], dp(0.4f + 0.8f * k), p);
            }
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
