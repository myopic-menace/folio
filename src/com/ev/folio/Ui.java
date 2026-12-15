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

/**
 * Shared look: Northlight (the finished Aurora: Open style on blue frosted glass, soft teal accent). Content sits straight on a teal-slate sky with no boxes,
 * titles are big wide capitals, light marks what is active, and the thick teal-blue-violet aurora appears only on
 * progress bars and sliders. Floating things (sheets, bars, the search pill) use the Afterglow glass panel.
 */
public final class Ui {
    public static final int BG = 0xFF0E1427;
    /** Aurora surfaces: sunken (fields), panel fill, tile, a lit slate, the hairline used between rows, and the edge of floating panels. */
    public static final int VOID = 0xFF131A2E, CARD = 0xFF1B243B, TILE = 0xFF1B243B, RAISED = 0xFF2A3654, DIVIDER = 0x14FFFFFF;
    /** The aurora itself: teal, blue, violet (the sleep-stage colours). The thick aurora keeps full-strength teal. */
    public static final int TEAL = 0xFF5EE9D4, BLUE = 0xFF7AA7FF, VIOLET = 0xFFA78BFA;
    public static final int[] AURORA = {TEAL, BLUE, VIOLET};
    public static final float[] AURORA_STOPS = {0f, 0.55f, 1f};
    /** Status colours, used only to say how something stands. */
    public static final int GREEN = 0xFF5EE9D4, AMBER = 0xFFE9D29C;
    /** Accent is a runtime setting (same choices as Habits); init() loads it. */
    /** Northlight soft teal: what is active or done. */
    public static final int SOFT_TEAL = 0xFF8DE3D4;
    public static int ACCENT = SOFT_TEAL;
    public static int ACCENT_DIM = 0x338DE3D4;
    /** Text / icon colour that reads well on top of the accent (dark for light accents, white for dark ones). */
    public static int ON_ACCENT = 0xFF06181D;
    /** Second / third background glow colors that go with the accent. */
    public static int ORB2 = BLUE, ORB3 = VIOLET;
    public static String accentKey = "cyan";
    public static final String[] ACCENTS = {"cyan", "violet", "coral", "mint", "mono", "you"};   // + "custom" (colour picker)
    public static final String[] ACCENT_NAMES = {"Aurora", "Violet", "Coral", "Mint", "Mono", "You"};
    public static final int TEXT = 0xFFEEF3FA;
    public static final int TEXT2 = 0xFFB4C0D1;
    public static final int TEXT3 = 0xFF93A1B5;
    /** Kept names from the older looks; they hold the Aurora surfaces. */
    public static final int GLASS = TILE;
    public static final int GLASS_HI = RAISED;
    /** Edge of blue glass: #ADCDFC at 12%. */
    public static final int STROKE = 0x1FADCDFC;
    public static final int PANEL = 0xFF182138;
    public static final int BAR = 0xF0182138;
    /** Northlight blue glass strength: surfaces at 65% over a blurred, brighter copy of what is behind. */
    public static final int GLASS_A = 0xA6;
    public static final int DANGER = 0xFFEFA8C8;

    public static final Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    /** Small capitals in the wide display face (kept name from the monospace kickers). */
    public static Typeface MONO = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** Headings: the phone's own font, medium and tightly spaced. */
    public static final Typeface DISPLAY = MED;
    public static final float DISPLAY_SPACING = -0.01f;
    /** Wide display face (Michroma, bundled) for screen titles, the app name and section labels; init() loads it. */
    public static Typeface WIDE = Typeface.create("sans-serif", Typeface.NORMAL);

    /** A heading in the display face. */
    public static TextView heading(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, TEXT, DISPLAY);
        t.setLetterSpacing(DISPLAY_SPACING);
        return t;
    }

    /** A screen title: big wide capitals, spaced out (Open style). */
    public static TextView title(Context c, CharSequence s, float sp) {
        TextView t = text(c, s.toString().toUpperCase(java.util.Locale.ROOT), sp, 0xFFF6F9FC, WIDE);
        t.setLetterSpacing(0.16f);
        t.setSingleLine(true);
        return t;
    }

    /** The one main action on a screen, Open style: no box, white label over a teal hairline that fades out. */
    public static TextView primary(Context c, String s) {
        TextView t = text(c, s, 15.5f, TEXT, MED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(12), dp(18), dp(12));
        openPrimary(t);
        t.setClickable(true);
        pressable(t);
        return t;
    }

    /** Turns a button into the Open primary: white label, teal underline that fades to the right. */
    public static void openPrimary(TextView t) {
        t.setTextColor(0xFFF6F9FC);
        t.setBackground(ripple(underline(), 14));
    }

    /** A 1.5dp teal line along the bottom edge, fading from full teal to faint. */
    public static Drawable underline() {
        GradientDrawable line = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{ACCENT, alpha(ACCENT, 0x26)});
        LayerDrawable ld = new LayerDrawable(new Drawable[]{line});
        ld.setLayerHeight(0, Math.max(2, dp(1.5f)));
        ld.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        return ld;
    }

    /** Open style has no boxes: a "card" is see-through, so content sits straight on the sky. */
    public static GradientDrawable card() { return glass(20, 0, 0); }

    /** A section label: small wide capitals, generously spaced (teal for a label that names a thing, soft white for a section). */
    public static TextView kicker(Context c, String s, boolean quiet) {
        TextView t = text(c, s.toUpperCase(java.util.Locale.ROOT), 9.5f, quiet ? 0xFFE3E9F2 : ACCENT, WIDE);
        t.setLetterSpacing(0.3f);
        return t;
    }

    /** A section heading row, Open style: wide spaced label on the left, a quiet note on the right, a hairline under both. */
    public static LinearLayout section(Context c, String label, CharSequence right) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = kicker(c, label, true);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView r = text(c, right == null ? "" : right, 12.5f, TEXT2, REG);
        r.setSingleLine(true);
        row.addView(r);
        box.addView(row);
        View line = new View(c);
        line.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        ll.topMargin = dp(10);
        box.addView(line, ll);
        return box;
    }

    /** The aurora mark: sixteen short rays in teal, long and short in turn (the app bar's emblem). */
    public static class Mark extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        public Mark(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) / 24f, cx = getWidth() / 2f, cy = getHeight() / 2f;
            p.setColor(ACCENT);
            p.setStrokeWidth(1.25f * s);
            for (int i = 0; i < 16; i++) {
                double a = i / 16.0 * Math.PI * 2;
                float r0 = 1.6f * s, r1 = (i % 2 == 1 ? 7.2f : 10.2f) * s;
                c.drawLine(cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0, cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, p);
            }
        }
    }

    /** Aurora gradient across a span (teal, blue, violet). */
    public static LinearGradient auroraShader(float x0, float y0, float x1, float y1) {
        return new LinearGradient(x0, y0, x1, y1, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP);
    }

    /** Thick aurora progress bar (Vivid's bar on the Open base): a faint track with a glowing teal-blue-violet fill. */
    public static class AuroraBar extends View {
        float value;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        final float thick;
        public AuroraBar(Context c, float thickDp) { super(c); thick = dp(thickDp); setLayerType(LAYER_TYPE_SOFTWARE, null); }
        public void setValue(float v) { value = Math.max(0f, Math.min(1f, v)); invalidate(); }
        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Math.round(thick + dp(16)));
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), cy = getHeight() / 2f, r = thick / 2f;
            p.setShader(null);
            p.clearShadowLayer();
            p.setColor(0x1FFFFFFF);
            rf.set(0, cy - r, w, cy + r);
            c.drawRoundRect(rf, r, r, p);
            if (value <= 0f) return;
            float fw = Math.max(thick, w * value);
            rf.set(0, cy - r, fw, cy + r);
            p.setShader(auroraShader(0, 0, fw, 0));
            p.setShadowLayer(dp(6), 0, 0, alpha(BLUE, 0x8C));
            c.drawRoundRect(rf, r, r, p);
            p.clearShadowLayer();
        }
    }

    /** Thick aurora slider: a 6dp track with the aurora fill and a lit white knob with a violet halo. Pass colors to tint it (e.g. warmth). */
    public static void styleSlider(SeekBar sb, int[] colors) {
        int h = dp(6);
        GradientDrawable track = new GradientDrawable();
        track.setColor(0x1FFFFFFF);
        track.setCornerRadius(h / 2f);
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors == null ? AURORA : colors);
        fill.setCornerRadius(h / 2f);
        ClipDrawable clip = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{track, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        for (int i = 0; i < 2; i++) { ld.setLayerHeight(i, h); ld.setLayerGravity(i, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL); }
        sb.setProgressTintList(null);
        sb.setProgressBackgroundTintList(null);
        sb.setThumbTintList(null);
        sb.setProgressDrawable(ld);
        int halo = colors == null ? VIOLET : colors[colors.length - 1];
        GradientDrawable knob = new GradientDrawable();
        knob.setShape(GradientDrawable.OVAL);
        knob.setColor(0xFFF4F1FF);
        knob.setStroke(dp(3), alpha(halo, 0x66));
        knob.setSize(dp(21), dp(21));
        sb.setThumb(knob);
        sb.setSplitTrack(false);
        sb.setMinHeight(h);
        sb.setMaxHeight(h);
    }

    /** A selected/unselected choice in a row of options: teal-lit when chosen (tint, edge, teal label), a hairline outline when not. */
    public static void styleChoice(TextView t, boolean on, float radiusDp) {
        t.setTextColor(on ? ACCENT : TEXT2);
        t.setBackground(ripple(on ? glass(radiusDp, alpha(ACCENT, 0x1A), alpha(ACCENT, 0x80)) : glass(radiusDp, 0, STROKE), radiusDp));
    }

    /** Warm cover tones (dusk, ember, moss, clay): books stay warm and distinct from the slate UI. */
    public static final int[] COVER_TONES = {0xFF635C71, 0xFF5F5951, 0xFF4F5E57, 0xFF6E5452};

    /**
     * Afterglow glass for the few floating things (selection and undo bars, the search pill): the deep teal-slate
     * of the Discovery OS window, lighter at the top left, with a soft sheen and a faint ice edge. Android can't
     * blur what is behind a view on every phone, so the fill is nearly opaque.
     */
    public static Drawable frost(float radiusDp) {
        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xEB222D44, 0xEB1B243B, 0xEB131A2E});
        base.setCornerRadius(dp(radiusDp));
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x0FFFFFFF, 0x03FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(dp(radiusDp));
        sheen.setStroke(Math.max(1, dp(1)), STROKE);
        return new android.graphics.drawable.LayerDrawable(new Drawable[]{base, sheen});
    }

    static int blend(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    static float density = 3f;

    public static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        try { WIDE = Typeface.createFromAsset(c.getAssets(), "fonts/Michroma-Regular.ttf"); MONO = WIDE; } catch (RuntimeException e) { /* keep the system face */ }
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
            default: ORB2 = BLUE; ORB3 = VIOLET; break;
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
            default: return SOFT_TEAL;   // "cyan" key kept so saved choices still load; it is Northlight's soft teal now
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
    public static int onColor(int c) { return luminance(c) > 0.33f ? 0xFF06181D : 0xFFFFFFFF; }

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
        // Open style: no circle. The main action (accent fill asked for) shows as a teal icon instead.
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(0xFFFFFFFF);
        f.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), null, mask));
        boolean main = fill == ACCENT;
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, main ? ACCENT : iconColor == TEXT ? 0xFFDFE6F0 : iconColor));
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
        TextView t = text(c, s, 13.5f, on ? ACCENT : 0xFFCAD4E5, MED);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setGravity(Gravity.CENTER);
        stylePill(t, on);
        return t;
    }

    public static void stylePill(TextView t, boolean on) {
        // Open chip: no fill. Chosen = teal label with a lit hairline edge; not chosen = soft label, faint edge
        t.setTextColor(on ? ACCENT : 0xFFC3CEDC);
        t.setBackground(ripple(glass(999, on ? alpha(ACCENT, 0x14) : 0, on ? alpha(ACCENT, 0x8C) : STROKE), 999));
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

    /**
     * Afterglow backdrop: teal-slate at the top (lighter at the top left) fading to night blue, with one soft,
     * out-of-focus band of aurora light across the upper third: teal on the left, blue and violet to the right.
     * Painted once per size into a bitmap, so scrolling costs nothing.
     */
    public static class BgDrawable extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        int lw, lh;
        Bitmap cache;
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            if (cache == null || b.width() != lw || b.height() != lh) {
                lw = b.width(); lh = b.height();
                // paint at half size and scale up: the backdrop is all soft gradients
                int w = Math.max(1, lw / 2), h = Math.max(1, lh / 2);
                if (cache != null) cache.recycle();
                cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                paint(new Canvas(cache), w, h);
            }
            p.setShader(null);
            c.drawBitmap(cache, null, b, p);
        }
        static void paint(Canvas c, int w, int h) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            // Northlight blue: #243149 at the top left, #171F38 at the top right, night blue #0E1427 below
            p.setShader(new LinearGradient(0, 0, 0, h * 0.82f, new int[]{0xFF1E2841, 0xFF171F38, 0xFF0E1427}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            // the lighter corner at the top left
            glow(c, p, 0, 0, w * 0.95f, h * 0.32f, 0xFF243149, 0.85f);
            // the band of light, scattered wide as if seen through frosted glass
            glow(c, p, w * 0.22f, h * 0.30f, w * 0.95f, h * 0.19f, TEAL, 0.20f);
            glow(c, p, w * 0.55f, h * 0.27f, w * 0.85f, h * 0.13f, blend(TEAL, BLUE, 0.45f), 0.11f);
            glow(c, p, w * 0.92f, h * 0.29f, w * 0.85f, h * 0.19f, blend(BLUE, VIOLET, 0.55f), 0.19f);
            glow(c, p, w * 0.45f, h * 0.36f, w * 0.65f, h * 0.10f, TEAL, 0.06f);
            // light from behind the glass, low on the screen: blue-violet at the right, teal-blue at the left
            glow(c, p, w * 0.88f, h * 0.92f, w * 0.64f, h * 0.25f, blend(BLUE, VIOLET, 0.3f), 0.08f);
            glow(c, p, 0, h * 0.71f, w * 0.42f, h * 0.28f, blend(TEAL, BLUE, 0.75f), 0.035f);
            // the frost lifts the top a little
            p.setShader(new LinearGradient(0, 0, 0, h * 0.34f, new int[]{0x12B4C8FF, 0x03B4C8FF}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.34f, p);
            p.setShader(null);
            p.setColor(0x03B4C8FF);
            c.drawRect(0, h * 0.34f, w, h, p);
        }
        /** A soft elliptical glow (radial gradient stretched to rx by ry). */
        static void glow(Canvas c, Paint p, float x, float y, float rx, float ry, int color, float gain) {
            int a = Math.round(255 * gain);
            p.setShader(new RadialGradient(0, 0, 1f, new int[]{alpha(color, a), alpha(color, Math.round(a * 0.45f)), alpha(color, 0)}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.save();
            c.translate(x, y);
            c.scale(rx, ry);
            c.drawCircle(0, 0, 1f, p);
            c.restore();
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
