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
 * Shared look: Skyglass (Ev's standard from Dec 2026). Dark sky with a faint blue glow at the top left and a violet
 * glow at the bottom right, everything on frosted glass (white sheen over deep navy, a 26% white edge), Sora for
 * headings and numbers, Inter for the rest, and one light: the aurora (mint, blue, violet, left to right) on the
 * main action, progress, the current choice and the screen headline. Pressing dips to 96% and springs back; no ripples.
 */
public final class Ui {
    public static final int BG = 0xFF050814, SKY_TOP = 0xFF080C1C;
    /** Glass fill (rgba(8,14,40,.42)), the sheet glass, a lit slate for chosen things, and the hairline between rows. */
    public static final int VOID = 0xFF0B1124, CARD = 0x6B080E28, TILE = 0x6B080E28, RAISED = 0x29FFFFFF, DIVIDER = 0x1FFFFFFF;
    /** The aurora itself: mint, blue, violet. */
    public static final int TEAL = 0xFF35E0A6, MINT = TEAL, BLUE = 0xFF6FA8FF, VIOLET = 0xFFA98BFF;
    public static final int[] AURORA = {MINT, BLUE, VIOLET};
    public static final float[] AURORA_STOPS = {0f, 0.5f, 1f};
    /** Status colours, used only to say how something stands: good, close, behind. */
    public static final int GREEN = 0xFF7FEBC6, OK = GREEN, NEAR = 0xFF9CC3FF, LOW = 0xFFFFA9C4, AMBER = LOW;
    /** Soft mint: quiet links and labels that name a thing. */
    public static final int SOFT_TEAL = 0xFF9FE8D2, MINT_SOFT = SOFT_TEAL;
    /** Skyglass has one light, so the accent is fixed (the old accent setting is ignored). */
    public static int ACCENT = SOFT_TEAL;
    public static int ACCENT_DIM = 0x339FE8D2;
    /** Dark ink for text and icons on the aurora. */
    public static final int INK = 0xFF04101F;
    public static int ON_ACCENT = INK;
    public static int ORB2 = BLUE, ORB3 = VIOLET;
    public static String accentKey = "cyan";
    public static final String[] ACCENTS = {"cyan"};
    public static final String[] ACCENT_NAMES = {"Aurora"};
    public static final int TEXT = 0xFFFFFFFF;
    public static final int TEXT2 = 0xFFC6CFE6;
    public static final int TEXT3 = 0xFFAEB8D0;
    /** Kept names from the older looks. */
    public static final int GLASS = TILE;
    public static final int GLASS_HI = RAISED;
    /** Edge of glass: white at 26%. */
    public static final int STROKE = 0x42FFFFFF;
    public static final int PANEL = 0xFF131A33;
    public static final int BAR = 0xF0131A33;
    /** Sheet glass strength over a blurred screen. */
    public static final int GLASS_A = 0xB8;
    public static final int DANGER = LOW;

    /** Inter (body) and Sora (headings, numbers), bundled; init() loads them. Test code may set them first. */
    public static Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    public static Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface SEMI = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface LIGHT = REG;
    public static Typeface SORA = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface SORA_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    /** Kept names: small labels and the old wide face now use Inter and Sora. */
    public static Typeface MONO = SEMI;
    public static Typeface DISPLAY = SORA;
    public static final float DISPLAY_SPACING = 0f;
    public static Typeface WIDE = SORA;
    static boolean fontsLoaded;

    static Typeface font(Context c, String file, int weight) {
        try {
            Typeface t = new Typeface.Builder(c.getAssets(), "fonts/" + file).setFontVariationSettings("'wght' " + weight).build();
            return t != null ? t : null;
        } catch (RuntimeException e) { return null; }
    }

    static void loadFonts(Context c) {
        if (fontsLoaded) return;
        Typeface r = font(c, "Inter.ttf", 400), m = font(c, "Inter.ttf", 500), sb = font(c, "Inter.ttf", 600);
        Typeface so = font(c, "Sora.ttf", 600), sob = font(c, "Sora.ttf", 700);
        if (r != null) REG = r;
        if (m != null) MED = m;
        if (sb != null) SEMI = sb;
        if (so != null) SORA = so;
        if (sob != null) SORA_BOLD = sob;
        LIGHT = REG; MONO = SEMI; DISPLAY = SORA; WIDE = SORA;
        fontsLoaded = r != null;
    }

    /** Title Case for headings, buttons and row labels: small words stay lower case unless they come first. */
    public static String titleCase(String s) {
        if (s == null || s.isEmpty()) return s;
        String[] w = s.split(" ", -1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < w.length; i++) {
            String x = w[i];
            if (i > 0) b.append(' ');
            if (x.isEmpty()) continue;
            String low = x.toLowerCase(java.util.Locale.ROOT);
            boolean small = i > 0 && SMALL.contains(low);
            int k = 0;
            while (k < x.length() && !Character.isLetterOrDigit(x.charAt(k))) k++;
            if (small || k >= x.length() || x.equals(low) == false && Character.isUpperCase(x.charAt(k))) b.append(small ? low : x);
            else b.append(x, 0, k).append(Character.toUpperCase(x.charAt(k))).append(x.substring(k + 1));
        }
        return b.toString();
    }
    static final java.util.Set<String> SMALL = new java.util.HashSet<>(java.util.Arrays.asList(
            "a", "an", "and", "as", "at", "but", "by", "for", "in", "nor", "of", "on", "or", "per", "the", "to", "vs"));

    /** A heading in Sora (card titles, sheet titles). */
    public static TextView heading(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, TEXT, SORA);
        return t;
    }

    /** The screen headline: Sora Bold in Title Case, filled with the aurora. */
    public static TextView title(Context c, CharSequence s, float sp) {
        AuroraText t = new AuroraText(c);
        t.setText(titleCase(s.toString()));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(SORA_BOLD);
        t.setIncludeFontPadding(false);
        t.setTextColor(TEXT);
        t.setSingleLine(true);
        t.setLetterSpacing(-0.01f);
        return t;
    }

    /** Text painted with the aurora, left to right across the words themselves. */
    public static class AuroraText extends TextView {
        public AuroraText(Context c) { super(c); }
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            float w = getPaint().measureText(getText().toString());
            float x0 = getCompoundPaddingLeft();
            getPaint().setShader(new LinearGradient(x0, 0, x0 + Math.max(1, w), 0, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP));
        }
    }

    /** The one main action on a screen: a full pill filled with the aurora, dark ink label. */
    public static TextView primary(Context c, String s) {
        TextView t = text(c, titleCase(s), 15, INK, SEMI);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(24), 0, dp(24), 0);
        t.setMinHeight(dp(52));
        openPrimary(t);
        t.setClickable(true);
        pressable(t);
        return t;
    }

    /** Turns a button into the main action: aurora fill, ink label, a soft blue glow under it. */
    public static void openPrimary(TextView t) {
        t.setTextColor(INK);
        t.setTypeface(SEMI);
        t.setGravity(Gravity.CENTER);
        if (t.getMinHeight() < dp(48)) t.setMinHeight(dp(52));
        t.setBackground(auroraPill());
        t.setElevation(dp(8));
        if (Build.VERSION.SDK_INT >= 28) { t.setOutlineSpotShadowColor(BLUE); t.setOutlineAmbientShadowColor(BLUE); }
    }

    /** A pill filled with the aurora, with a faint lit line along its top. */
    public static Drawable auroraPill() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, AURORA);
        g.setCornerRadius(dp(999));
        GradientDrawable hi = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x40FFFFFF, 0x00FFFFFF, 0x00FFFFFF});
        hi.setCornerRadius(dp(999));
        return new LayerDrawable(new Drawable[]{g, hi});
    }

    /** Kept for older call sites: the aurora pill. */
    public static Drawable underline() { return auroraPill(); }

    /** Frosted glass card: white sheen over deep navy, a 26% white edge, 14dp corners. */
    public static Drawable glassCard(float radiusDp) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(CARD);
        base.setCornerRadius(dp(radiusDp));
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x24FFFFFF, 0x08FFFFFF, 0x08FFFFFF});
        sheen.setCornerRadius(dp(radiusDp));
        sheen.setStroke(Math.max(1, dp(1)), STROKE);
        return new LayerDrawable(new Drawable[]{base, sheen});
    }

    public static Drawable card() { return glassCard(14); }

    /** A glass list: rows stacked inside one card with hairlines between them. */
    public static LinearLayout glassList(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(glassCard(14));
        l.setPadding(dp(16), dp(2), dp(16), dp(2));
        GradientDrawable line = new GradientDrawable();
        line.setColor(DIVIDER);
        line.setSize(1, Math.max(1, dp(1)));
        l.setDividerDrawable(line);
        l.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        return l;
    }

    /** A small label: Inter semibold caps, spaced 0.16em (soft mint for a label that names a thing, muted for a section). */
    public static TextView kicker(Context c, String s, boolean quiet) {
        TextView t = text(c, s.toUpperCase(java.util.Locale.ROOT), 11, quiet ? TEXT2 : MINT_SOFT, SEMI);
        t.setLetterSpacing(0.16f);
        return t;
    }

    /** A section heading row: card title (Sora 19, white) on the left, a quiet note or link on the right. */
    public static LinearLayout section(Context c, String label, CharSequence right) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(32));
        TextView l = heading(c, titleCase(label), 19);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView r = text(c, right == null ? "" : right, 13, TEXT2, REG);
        r.setSingleLine(true);
        row.addView(r);
        box.addView(row);
        return box;
    }

    /** The aurora mark: sixteen short rays (kept for the launch art). */
    public static class Mark extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        public Mark(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) / 24f, cx = getWidth() / 2f, cy = getHeight() / 2f;
            p.setColor(MINT_SOFT);
            p.setStrokeWidth(1.25f * s);
            for (int i = 0; i < 16; i++) {
                double a = i / 16.0 * Math.PI * 2;
                float r0 = 1.6f * s, r1 = (i % 2 == 1 ? 7.2f : 10.2f) * s;
                c.drawLine(cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0, cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, p);
            }
        }
    }

    /** Aurora gradient across a span (mint, blue, violet). */
    public static LinearGradient auroraShader(float x0, float y0, float x1, float y1) {
        return new LinearGradient(x0, y0, x1, y1, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP);
    }

    /** Progress bar: a 14% white track with the aurora fill, full pill ends, no glow. */
    public static class AuroraBar extends View {
        float value;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        final float thick;
        int pad = -1;
        public AuroraBar(Context c, float thickDp) { super(c); thick = dp(thickDp); }
        public void setValue(float v) { value = Math.max(0f, Math.min(1f, v)); invalidate(); }
        /** Space above and below the bar (default 8dp each). */
        public AuroraBar tight(int padDp) { pad = dp(padDp); requestLayout(); return this; }
        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Math.round(thick + (pad < 0 ? dp(16) : 2 * pad)));
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), cy = getHeight() / 2f, r = thick / 2f;
            p.setShader(null);
            p.setColor(0x24FFFFFF);
            rf.set(0, cy - r, w, cy + r);
            c.drawRoundRect(rf, r, r, p);
            if (value <= 0f) return;
            float fw = Math.max(thick, w * value);
            rf.set(0, cy - r, fw, cy + r);
            p.setColor(0xFFFFFFFF);   // a shader takes the paint's alpha
            p.setShader(auroraShader(0, 0, w, 0));
            c.drawRoundRect(rf, r, r, p);
        }
    }

    /**
     * Progress ring: a 14% white track and an aurora arc with round ends, starting at the top, with the number in
     * Sora at the centre ("48" and a small muted "%"). The hero ring glows.
     */
    public static class Ring extends View {
        float value;
        String num = "", unit = "";
        boolean glow = true;
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.text.TextPaint tp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG), up = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        public Ring(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_SOFTWARE, null);   // the glow is a shadow layer
            track.setStyle(Paint.Style.STROKE); track.setColor(0x24FFFFFF);
            arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
            tp.setColor(TEXT); tp.setTypeface(SORA); tp.setTextAlign(Paint.Align.LEFT);
            up.setColor(TEXT2); up.setTypeface(SORA);
        }
        public Ring set(float v, String num, String unit) { value = Math.max(0, Math.min(1, v)); this.num = num; this.unit = unit == null ? "" : unit; invalidate(); return this; }
        public Ring percent(float v) { return set(v, String.valueOf(Math.round(v * 100)), "%"); }
        public Ring glow(boolean g) { glow = g; invalidate(); return this; }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()), k = s / 104f;
            float sw = (glow ? 12 : 9) * k, r = (glow ? 41 : 43) * k, cx = getWidth() / 2f, cy = getHeight() / 2f;
            track.setStrokeWidth(sw);
            c.drawCircle(cx, cy, r, track);
            if (value > 0.001f) {
                arc.setStrokeWidth(sw);
                arc.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP));
                if (glow) arc.setShadowLayer(8 * k, 0, 0, 0xCC6FA8FF); else arc.clearShadowLayer();
                rf.set(cx - r, cy - r, cx + r, cy + r);
                c.drawArc(rf, -90, Math.max(1, 360 * value), false, arc);
            }
            float big = (unit.isEmpty() ? 30 : 26) * k, small = 15 * k;
            tp.setTextSize(big); up.setTextSize(small);
            float w1 = tp.measureText(num), w2 = unit.isEmpty() ? 0 : up.measureText(unit) + k;
            float x = cx - (w1 + w2) / 2f;
            Paint.FontMetrics fm = tp.getFontMetrics();
            float base = cy - (fm.ascent + fm.descent) / 2f;
            c.drawText(num, x, base, tp);
            if (!unit.isEmpty()) c.drawText(unit, x + w1 + k, base, up);
        }
    }

    /** Slider: an 8dp track, aurora up to the thumb and empty after it, a white 26dp thumb with a soft halo. */
    public static void styleSlider(SeekBar sb, int[] colors) {
        int h = dp(8);
        GradientDrawable track = new GradientDrawable();
        track.setColor(0x24FFFFFF);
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
        GradientDrawable halo = new GradientDrawable();
        halo.setShape(GradientDrawable.OVAL);
        halo.setColor(0x2EFFFFFF);
        halo.setSize(dp(38), dp(38));
        GradientDrawable knob = new GradientDrawable();
        knob.setShape(GradientDrawable.OVAL);
        knob.setColor(0xFFFFFFFF);
        LayerDrawable th = new LayerDrawable(new Drawable[]{halo, knob});
        th.setLayerInset(1, dp(6), dp(6), dp(6), dp(6));
        sb.setThumb(th);
        sb.setSplitTrack(false);
        sb.setMinHeight(h);
        sb.setMaxHeight(h);
        sb.setBackground(null);
    }

    /** A choice among a few (the segmented look): the chosen one sits on a lit glass pill, white; the rest are muted. */
    public static void styleChoice(TextView t, boolean on, float radiusDp) {
        t.setTextColor(on ? TEXT : TEXT2);
        t.setTypeface(MED);
        t.setBackground(on ? glass(999, 0x29FFFFFF, 0x4DFFFFFF) : glass(999, 0x0FFFFFFF, 0));
    }

    /** Warm cover tones (dusk, ember, moss, clay): books stay warm and distinct from the slate UI. */
    public static final int[] COVER_TONES = {0xFF635C71, 0xFF5F5951, 0xFF4F5E57, 0xFF6E5452};

    /** Sheet glass for floating things (bars, the resume pill, the search pill): a brighter sheen over deeper navy. */
    public static Drawable frost(float radiusDp) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(0xEB0E1430);
        base.setCornerRadius(dp(radiusDp));
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x2EFFFFFF, 0x0FFFFFFF, 0x0FFFFFFF});
        sheen.setCornerRadius(dp(radiusDp));
        sheen.setStroke(Math.max(1, dp(1)), STROKE);
        return new LayerDrawable(new Drawable[]{base, sheen});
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
        loadFonts(c);
        accentKey = "cyan";
        ACCENT = SOFT_TEAL;
        ACCENT_DIM = alpha(ACCENT, 0x33);
        ON_ACCENT = INK;
        ORB2 = BLUE; ORB3 = VIOLET;
    }

    /** Skyglass has one accent; any saved choice reads as it. */
    public static int accentColor(Context c, String key) { return SOFT_TEAL; }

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

    /** Press: dips to 96% and springs back. Returns false so clicks still fire. */
    public static void pressable(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(spring()).start();
                        break;
                }
                return false;
            }
        });
    }

    /** The Skyglass spring, cubic-bezier(.3,1.35,.45,1): a small overshoot. */
    public static android.view.animation.Interpolator spring() { return new android.view.animation.PathInterpolator(0.3f, 1.35f, 0.45f, 1f); }

    /** Smooth "emphasized decelerate" curve used for things coming on screen. */
    public static android.view.animation.Interpolator easeOut() { return new android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f); }
    public static android.view.animation.Interpolator easeIn() { return new android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f); }
    public static int dp(float v) { return Math.round(v * density); }

    public static GradientDrawable glass(float radiusDp, int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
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

    /** Skyglass never flashes on press: the content is used as it is (the press is a dip, see pressable). */
    public static Drawable ripple(Drawable content, float radiusDp) { return content; }

    public static TextView text(Context c, CharSequence s, float sp, int color, Typeface tf) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** A 44dp round glass button with a line icon; the main action (accent fill asked for) is filled with the aurora. */
    public static View iconButton(Context c, int icon, int iconColor, int fill) {
        FrameLayout f = new FrameLayout(c);
        boolean main = fill == ACCENT;
        if (main) { GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, AURORA); g.setShape(GradientDrawable.OVAL); f.setBackground(g); }
        else f.setBackground(glassCircle());
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, main ? INK : iconColor == TEXT ? TEXT : iconColor));
        f.addView(iv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(44), dp(44)));
        f.setClickable(true);
        return f;
    }

    public static Drawable glassCircle() {
        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.OVAL);
        base.setColor(CARD);
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x24FFFFFF, 0x08FFFFFF, 0x08FFFFFF});
        sheen.setShape(GradientDrawable.OVAL);
        sheen.setStroke(Math.max(1, dp(1)), STROKE);
        return new LayerDrawable(new Drawable[]{base, sheen});
    }

    /** A bare line icon (no circle) for bars and docks. */
    public static View barButton(Context c, int icon, int color) {
        FrameLayout f = new FrameLayout(c);
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, color));
        iv.setTag("icon");
        f.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(46), dp(46)));
        f.setClickable(true);
        pressable(f);
        return f;
    }

    /** A chip: a 40dp pill. Chosen = aurora fill with ink text; not chosen = faint glass with a 30% white edge. */
    public static TextView pill(Context c, String s, boolean on) {
        TextView t = text(c, s, 14, TEXT, MED);
        t.setPadding(dp(16), 0, dp(16), 0);
        t.setMinHeight(dp(40));
        t.setGravity(Gravity.CENTER);
        stylePill(t, on);
        return t;
    }

    public static void stylePill(TextView t, boolean on) {
        t.setTextColor(on ? INK : TEXT);
        if (on) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, AURORA);
            g.setCornerRadius(dp(999));
            t.setBackground(g);
        } else t.setBackground(glass(999, 0x0FFFFFFF, 0x4DFFFFFF));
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
     * Skyglass glow backdrop: near-black navy with a faint blue glow top left and a faint violet glow bottom right.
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
            // Skyglass glow backdrop: sky top #080C1C to sky #050814, a faint blue glow from the top left corner
            // (90% of the width, 55% of the height) and a faint violet glow from the bottom right (80%, 50%)
            p.setShader(new LinearGradient(0, 0, 0, h, SKY_TOP, BG, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            soft(c, p, 0, 0, w * 0.9f, h * 0.55f, 0x383C5AFF);
            soft(c, p, w, h, w * 0.8f, h * 0.5f, 0x2E825AFF);
            p.setShader(null);
        }
        /** CSS radial-gradient(rx ry at x y, color, transparent 70%). */
        static void soft(Canvas c, Paint p, float x, float y, float rx, float ry, int color) {
            p.setShader(new RadialGradient(0, 0, 1f, new int[]{color, alpha(color, (color >>> 24) / 2), alpha(color, 0)}, new float[]{0f, 0.35f, 0.7f}, Shader.TileMode.CLAMP));
            c.save();
            c.translate(x, y);
            c.scale(rx, ry);
            c.drawRect(-1, -1, 1, 1, p);
            c.restore();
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
