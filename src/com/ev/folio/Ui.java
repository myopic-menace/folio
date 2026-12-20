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
 * Shared look: Moonglass (Ev's standard from Dec 19 2026, replacing Skyglass). A night sky with orbit rings and passing
 * comets, everything on Frosted Satin glass (a 21% white edge and an inner line 6dp inside every card), Bai Jamjuree
 * for everything, and one light: the palette gradient (first colour to third, left to right) on the main action,
 * progress, the current choice and the screen headline. Three palettes: Selenite (default), Moonstone and Holo; they
 * change only the colours. Motion floats (cubic-bezier(.45,.05,.25,1), no overshoot). Pressing dips to 96% and eases
 * back; no ripples, no flash.
 */
public final class Ui {
    /** The three palettes, in the order Settings shows them. */
    public static final String[] PALETTES = {"selenite", "moonstone", "holo"};
    public static final String[] PALETTE_NAMES = {"Selenite", "Moonstone", "Holo"};
    // per palette: sky top, sky, glow 1, glow 2, muted text, ink, accent 1, 2, 3, soft accent, panel rgb, star
    static final int[][] PAL = {
            {0xFF0A0D16, 0xFF06070D, 0x1F8CE6EB, 0x1ADCB4FF, 0xFFC6CDE0, 0xFF0B0E1C, 0xFFBDF5EE, 0xFFB4C0FF, 0xFFE3C2F2, 0xFFD6F6F2, 0xFF0E1220, 0xFFE8EEFF},
            {0xFF0A0E18, 0xFF05070D, 0x2196BEFF, 0x17D2C8FF, 0xFFC3CCE0, 0xFF0A1020, 0xFFD8E8FF, 0xFFA9C4FF, 0xFFC9B8FF, 0xFFDCE7FF, 0xFF0C1222, 0xFFE1EBFF},
            {0xFF0B0C14, 0xFF07080D, 0x1C78FFDC, 0x1CFF96DC, 0xFFC9CDE0, 0xFF0D0B18, 0xFF9FFFE6, 0xFFC3B5FF, 0xFFFFC2E6, 0xFFCFFFF2, 0xFF10121E, 0xFFF0F0FF}};
    public static int palette = 0;

    public static int BG = 0xFF06070D, SKY_TOP = 0xFF0A0D16, GLOW1 = 0x1F8CE6EB, GLOW2 = 0x1ADCB4FF, STAR = 0xFFE8EEFF;
    /** The glass panel colour (rgb; alpha set where it is used). */
    public static int PANEL_RGB = 0xFF0E1220;
    /** A solid stand-in for glass where nothing can be blurred, a lit slate for chosen things, and the hairline between rows. */
    public static int VOID = 0xFF111522;
    public static final int CARD = 0xA00E1220, TILE = CARD, RAISED = 0x29FFFFFF, DIVIDER = 0x1FFFFFFF;
    /** The palette gradient: accent 1, 2, 3. */
    public static int TEAL = 0xFFBDF5EE, MINT = TEAL, BLUE = 0xFFB4C0FF, VIOLET = 0xFFE3C2F2;
    public static int[] AURORA = {MINT, BLUE, VIOLET};
    public static final float[] AURORA_STOPS = {0f, 0.5f, 1f};
    /** Status colours, used only to say how something stands: good, close, behind. The same in every palette. */
    public static final int GREEN = 0xFF9FFFE6, OK = GREEN, NEAR = 0xFFC3D4FF, LOW = 0xFFFFB0C8, AMBER = LOW;
    /** Soft accent: quiet links and labels that name a thing. */
    public static int SOFT_TEAL = 0xFFD6F6F2, MINT_SOFT = SOFT_TEAL;
    public static int ACCENT = SOFT_TEAL;
    public static int ACCENT_DIM = 0x33D6F6F2;
    /** Dark ink for text and icons on the palette gradient. */
    public static int INK = 0xFF0B0E1C;
    public static int ON_ACCENT = INK;
    public static int ORB2 = BLUE, ORB3 = VIOLET;
    public static final int TEXT = 0xFFFFFFFF;
    public static int TEXT2 = 0xFFC6CDE0;
    public static final int TEXT3 = 0xFFAEB8D0;
    /** Kept names from the older looks. */
    public static final int GLASS = TILE;
    public static final int GLASS_HI = RAISED;
    /** Edge of glass: white at 21%. */
    public static final int STROKE = 0x36FFFFFF;
    public static int PANEL = 0xFF111522;
    public static int BAR = 0xF0111522;
    public static final int DANGER = LOW;
    /** Corners: cards and fields 22, the bottom bar 40, sheets 34 at the top. */
    public static final float R_CARD = 22, R_NAV = 40, R_SHEET = 34;

    /** Bai Jamjuree, bundled; init() loads it. Test code may set these first. */
    public static Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    public static Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface SEMI = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface LIGHT = REG;
    /** Headlines and numbers: Bai Jamjuree 600. */
    public static Typeface DISPLAY = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** Kept names: small labels and the old wide face. */
    public static Typeface MONO = SEMI;
    public static final float DISPLAY_SPACING = 0f;
    public static Typeface WIDE = DISPLAY;
    static boolean fontsLoaded;

    static Typeface font(Context c, String file) {
        try { return Typeface.createFromAsset(c.getAssets(), "fonts/" + file); } catch (RuntimeException e) { return null; }
    }

    static void loadFonts(Context c) {
        if (fontsLoaded) return;
        Typeface r = font(c, "BaiJamjuree-Regular.ttf"), m = font(c, "BaiJamjuree-Medium.ttf"), sb = font(c, "BaiJamjuree-SemiBold.ttf");
        if (r != null) REG = r;
        if (m != null) MED = m;
        if (sb != null) { SEMI = sb; DISPLAY = sb; }
        LIGHT = REG; MONO = SEMI; WIDE = DISPLAY;
        fontsLoaded = r != null;
    }

    /** Applies one of the three palettes (0 Selenite, 1 Moonstone, 2 Holo); anything else reads as Selenite. */
    public static void applyPalette(int i) {
        if (i < 0 || i >= PAL.length) i = 0;
        palette = i;
        int[] v = PAL[i];
        SKY_TOP = v[0]; BG = v[1]; GLOW1 = v[2]; GLOW2 = v[3]; TEXT2 = v[4]; INK = v[5];
        MINT = TEAL = v[6]; BLUE = v[7]; VIOLET = v[8]; SOFT_TEAL = MINT_SOFT = v[9]; PANEL_RGB = v[10]; STAR = v[11];
        AURORA = new int[]{MINT, BLUE, VIOLET};
        ACCENT = SOFT_TEAL; ACCENT_DIM = alpha(ACCENT, 0x33); ON_ACCENT = INK; ORB2 = BLUE; ORB3 = VIOLET;
    }

    public static int paletteIndex(String key) {
        for (int i = 0; i < PALETTES.length; i++) if (PALETTES[i].equals(key)) return i;
        return 0;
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

    /** A heading in Bai Jamjuree 600 (card titles, sheet titles). */
    public static TextView heading(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, TEXT, DISPLAY);
        return t;
    }

    /** The screen headline: Bai Jamjuree 600 in Title Case, filled with the palette gradient. */
    public static TextView title(Context c, CharSequence s, float sp) {
        AuroraText t = new AuroraText(c);
        t.setText(titleCase(s.toString()));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(DISPLAY);
        t.setIncludeFontPadding(false);
        t.setTextColor(TEXT);
        t.setSingleLine(true);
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

    /** The one main action on a screen: a 56dp pill filled with the palette gradient, dark ink label, shimmering. */
    public static TextView primary(Context c, String s) {
        TextView t = text(c, titleCase(s), 15, INK, SEMI);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(24), 0, dp(24), 0);
        t.setMinHeight(dp(56));
        openPrimary(t);
        t.setClickable(true);
        pressable(t);
        return t;
    }

    /** Turns a button into the main action: palette fill, ink label, a soft accent-2 glow under it. */
    public static void openPrimary(TextView t) {
        t.setTextColor(INK);
        t.setTypeface(SEMI);
        t.setGravity(Gravity.CENTER);
        if (t.getMinHeight() < dp(48)) t.setMinHeight(dp(56));
        t.setBackground(auroraPill());
        t.setElevation(dp(8));
        if (Build.VERSION.SDK_INT >= 28) { t.setOutlineSpotShadowColor(BLUE); t.setOutlineAmbientShadowColor(BLUE); }
    }

    /** The main action: a pill filled with the palette gradient, a 50% white line just inside its top, and the shimmer. */
    public static Drawable auroraPill() { return new AuroraFill(999, true).shimmer(); }

    /**
     * A palette fill: the gradient first colour to third, left to right, across the shape. Used for the main action,
     * a chosen chip and progress. Only the main action has the shimmer sweeping over it every 3.2s (a 110° band of 55%
     * white); chips and bars hold still, so a screen at rest does not keep redrawing.
     */
    public static class AuroraFill extends Drawable {
        final float rDp;
        final boolean topLine;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), sh = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF box = new RectF();
        boolean shimmer;
        public AuroraFill(float radiusDp, boolean topLine) { rDp = radiusDp; this.topLine = topLine; }
        /** Lets the shimmer sweep across it (the main action only). */
        public AuroraFill shimmer() { shimmer = true; Fx.register(this, Fx.SHIMMER); return this; }
        @Override public boolean setVisible(boolean visible, boolean restart) {
            boolean changed = super.setVisible(visible, restart);
            if (visible && shimmer) Fx.wake();
            return changed;
        }
        @Override protected void onBoundsChange(Rect b) {
            box.set(b);
            p.setShader(new LinearGradient(b.left, 0, b.right, 0, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP));
        }
        @Override public void draw(Canvas c) {
            if (box.isEmpty()) return;
            float r = Math.min(dp(rDp), Math.min(box.width(), box.height()) / 2f);
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(box, r, r, p);
            if (shimmer) Fx.shimmer(c, box, r, r, sh);
            if (topLine) {
                sh.setShader(new LinearGradient(0, box.top, 0, box.top + Math.max(dp(3), r * 0.7f), 0x80FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                sh.setStyle(Paint.Style.STROKE);
                sh.setStrokeWidth(Math.max(1, dp(1)));
                float px = Math.max(1, dp(1)) * 1.5f;
                c.drawRoundRect(box.left + px, box.top + px, box.right - px, box.bottom - px, r - px, r - px, sh);
                sh.setStyle(Paint.Style.FILL);
                sh.setShader(null);
            }
        }
        @Override public void getOutline(Outline o) {
            Rect b = getBounds();
            o.setRoundRect(b, Math.min(dp(rDp), Math.min(b.width(), b.height()) / 2f));
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Kept for older call sites: the aurora pill. */
    public static Drawable underline() { return auroraPill(); }

    /** Frosted Satin glass card with the inner line; the corner is 22dp whatever older call sites ask for. */
    public static Drawable glassCard(float radiusDp) { return new Glass(Glass.CARD, Math.max(radiusDp, R_CARD)); }

    public static Drawable card() { return glassCard(R_CARD); }

    /** A glass list: rows stacked inside one card with hairlines between them. */
    public static LinearLayout glassList(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(glassCard(R_CARD));
        l.setPadding(dp(20), dp(4), dp(20), dp(4));
        GradientDrawable line = new GradientDrawable();
        line.setColor(DIVIDER);
        line.setSize(1, Math.max(1, dp(1)));
        l.setDividerDrawable(line);
        l.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        return l;
    }

    /** A small label: semibold caps, spaced 0.16em (soft accent for a label that names a thing, muted for a section). */
    public static TextView kicker(Context c, String s, boolean quiet) {
        TextView t = text(c, s.toUpperCase(java.util.Locale.ROOT), 11, quiet ? TEXT2 : MINT_SOFT, SEMI);
        t.setLetterSpacing(0.16f);
        return t;
    }

    /** A section heading row: card title (19, white) on the left, a quiet note or link on the right. */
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

    /** Progress bar: a 14% white track with the palette fill, full pill ends, no glow. It holds still. */
    public static class AuroraBar extends View {
        float value;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        final float thick;
        int pad = -1;
        LinearGradient fill;
        int fillW = -1;
        public AuroraBar(Context c, float thickDp) { super(c); thick = dp(thickDp); }
        public void setValue(float v) {
            v = Math.max(0f, Math.min(1f, v));
            if (v == value) return;
            value = v;
            invalidate();
        }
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
            if (fill == null || fillW != getWidth()) { fill = auroraShader(0, 0, w, 0); fillW = getWidth(); }
            p.setShader(fill);
            c.drawRoundRect(rf, r, r, p);
        }
    }

    /**
     * Progress ring: a 14% white track and a palette arc with round ends, starting at the top, with the number in
     * Bai Jamjuree 600 at the centre ("48" and a small muted "%"). The hero ring glows.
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
            // the glow is a shadow layer, drawn by the GPU since Android 9 (no software layer to redraw on the CPU)
            track.setStyle(Paint.Style.STROKE); track.setColor(0x24FFFFFF);
            arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
            tp.setColor(TEXT); tp.setTypeface(DISPLAY); tp.setTextAlign(Paint.Align.LEFT);
            up.setColor(TEXT2); up.setTypeface(DISPLAY);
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
                if (glow) arc.setShadowLayer(8 * k, 0, 0, alpha(BLUE, 0x95)); else arc.clearShadowLayer();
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

    /**
     * A segmented switch whose highlight slides: a glass pill holding the choices, and one lit pill (16% white, a 30%
     * white edge) that glides to the chosen one in 0.7s with no overshoot. Children are the choices (TextViews).
     */
    public static class Seg extends LinearLayout {
        final GradientDrawable ind = glass(999, 0x29FFFFFF, 0x4DFFFFFF);
        int chosen = -1;
        float x, w;
        android.animation.ValueAnimator anim;
        public Seg(Context c) {
            super(c);
            setPadding(dp(5), dp(5), dp(5), dp(5));
            setBackground(new Glass(Glass.FLOAT, 999).inner(false));
            setWillNotDraw(false);
        }
        public TextView add(String label) {
            TextView t = text(getContext(), label, 14, TEXT2, MED);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            LayoutParams lp = new LayoutParams(0, dp(40), 1f);
            if (getChildCount() > 0) lp.leftMargin = dp(4);
            addView(t, lp);
            pressable(t);
            return t;
        }
        /** Chooses a child; slides the highlight there unless this is the first placement. */
        public void choose(int i, boolean animate) {
            if (i == chosen) return;
            int prev = chosen;
            chosen = i;
            for (int k = 0; k < getChildCount(); k++) if (getChildAt(k) instanceof TextView) ((TextView) getChildAt(k)).setTextColor(k == i ? TEXT : TEXT2);
            final View to = getChildAt(i);
            if (to == null) return;
            if (!animate || prev < 0 || to.getWidth() == 0 || !Fx.motion()) { x = -1; invalidate(); return; }
            final float fx = x, fw = w;
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(700);
            anim.setInterpolator(floaty());
            anim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    float f = (Float) a.getAnimatedValue();
                    x = fx + (to.getLeft() - fx) * f;
                    w = fw + (to.getWidth() - fw) * f;
                    invalidate();
                }
            });
            anim.start();
            Fx.spark(to);
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            super.onLayout(ch, l, t, r, b);
            if ((anim == null || !anim.isRunning()) && chosen >= 0 && chosen < getChildCount()) x = -1;
        }
        @Override protected void dispatchDraw(Canvas c) {
            View to = chosen >= 0 && chosen < getChildCount() ? getChildAt(chosen) : null;
            if (to != null) {
                if (x < 0) { x = to.getLeft(); w = to.getWidth(); }
                ind.setBounds(Math.round(x), to.getTop(), Math.round(x + w), to.getBottom());
                ind.draw(c);
            }
            super.dispatchDraw(c);
        }
    }

    /** Warm cover tones (dusk, ember, moss, clay): books stay warm and distinct from the slate UI. */
    public static final int[] COVER_TONES = {0xFF635C71, 0xFF5F5951, 0xFF4F5E57, 0xFF6E5452};

    /** Glass for floating things (bars, the dock, the resume pill, the search pill): denser, so pages never show through. */
    public static Drawable frost(float radiusDp) { return new Glass(Glass.FLOAT, radiusDp); }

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
        applyPalette(paletteIndex(c.getSharedPreferences("folio", Context.MODE_PRIVATE).getString("palette", "selenite")));
    }

    /** Moonglass has one light per palette; any old accent choice reads as it. */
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

    /** Press: dips to 96% and eases back, 0.3s each way on the float curve. Returns false so clicks still fire. */
    public static void pressable(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(300).setInterpolator(floaty()).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(floaty()).start();
                        break;
                }
                return false;
            }
        });
    }

    /** The Moonglass float, cubic-bezier(.45,.05,.25,1): slow and weightless, no overshoot. */
    public static android.view.animation.Interpolator floaty() { return new android.view.animation.PathInterpolator(0.45f, 0.05f, 0.25f, 1f); }

    /** Kept name: Moonglass has no spring, so this is the float. */
    public static android.view.animation.Interpolator spring() { return floaty(); }

    /** Things coming on screen and leaving it: the float. */
    public static android.view.animation.Interpolator easeOut() { return floaty(); }
    public static android.view.animation.Interpolator easeIn() { return floaty(); }

    /** Motion timings (ms): a highlight slides in 700, new content rises 34dp over 1100, 60 between blocks. */
    public static final int SLIDE = 700, RISE = 1100, STAGGER = 60, RISE_DP = 34;

    /** New content rises in: from 34dp below and clear, over 1.1s, after the given number of blocks. */
    public static void rise(View v, int index) {
        if (!Fx.motion()) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(RISE_DP));
        v.animate().alpha(1f).translationY(0).setStartDelay((long) STAGGER * Math.min(index, 6)).setDuration(RISE).setInterpolator(floaty()).start();
    }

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

    /**
     * Sets a single-line label that changes often (page numbers, percentages) without making the whole screen measure
     * itself again: nothing happens when the text is the same, and a label sized to its text keeps its width (it only
     * ever grows), which TextView can update by redrawing alone. Its text keeps to the side it started on.
     */
    public static void setTextSteady(TextView t, CharSequence s) {
        if (android.text.TextUtils.equals(t.getText(), s)) return;
        ViewGroup.LayoutParams lp = t.getLayoutParams();
        if (lp != null && lp.width == ViewGroup.LayoutParams.WRAP_CONTENT && t.getWidth() > 0) {
            int need = (int) Math.ceil(t.getPaint().measureText(s, 0, s.length())) + t.getCompoundPaddingLeft() + t.getCompoundPaddingRight();
            int g = t.getGravity(), hg = g & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK;
            if (hg == Gravity.START || hg == Gravity.LEFT) t.setGravity((g & ~Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) | Gravity.END);
            boolean fixed = t.getMaxWidth() > 0 && t.getMinWidth() == t.getMaxWidth();
            int w = fixed ? t.getMaxWidth() : t.getWidth();
            // grow when the text needs it; give back room only when a lot is left over (one measure either way)
            if (!fixed || need > w || need < w - dp(24)) t.setWidth(!fixed || need > w ? Math.max(need, w) : need);
        }
        t.setText(s);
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

    /** A 44dp round glass button with a line icon; the main action (accent fill asked for) is filled with the aurora. */
    public static View iconButton(Context c, int icon, int iconColor, int fill) {
        FrameLayout f = new FrameLayout(c);
        boolean main = fill == ACCENT;
        if (main) f.setBackground(new AuroraFill(999, false));
        else f.setBackground(glassCircle());
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, main ? INK : iconColor == TEXT ? TEXT : iconColor));
        f.addView(iv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(44), dp(44)));
        f.setClickable(true);
        return f;
    }

    public static Drawable glassCircle() { return new Glass(Glass.CIRCLE, 0); }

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

    /** A chip: a 40dp pill. Chosen = palette fill with ink text and the shimmer; not chosen = 6% white with a 30% white edge. */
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
        if (on) t.setBackground(new AuroraFill(999, false));
        else t.setBackground(glass(999, 0x0FFFFFFF, 0x4DFFFFFF));
    }

    /**
     * A text field on glass (search is a full pill, a box field has 22dp corners): 56dp tall, muted placeholder, and
     * the edge turns accent 2 while it has focus.
     */
    public static void fieldGlass(final EditText et, boolean pill) {
        final Glass g = new Glass(Glass.CARD, pill ? 999 : R_CARD).inner(false);
        et.setBackground(g);
        et.setMinHeight(dp(56));
        et.setPadding(dp(18), dp(14), dp(18), dp(14));
        et.setTextColor(TEXT);
        et.setHintTextColor(TEXT2);
        et.setTypeface(REG);
        et.setHighlightColor(alpha(BLUE, 0x55));
        focusEdge(et, g);
    }

    /** Turns a glass's edge accent 2 while the field has focus. */
    public static void focusEdge(final View field, final Glass g) {
        final View.OnFocusChangeListener prev = field.getOnFocusChangeListener();
        field.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) { g.edge(has ? BLUE : STROKE); if (prev != null) prev.onFocusChange(v, has); }
        });
        if (field.hasFocus()) g.edge(BLUE);
    }

    /** An underline field, for inside a card or sheet: 44dp, a 1.5dp 40% white line, the palette gradient when focused. */
    public static void underline(final EditText et) {
        final Underline u = new Underline();
        et.setBackground(u);
        et.setMinHeight(dp(44));
        et.setPadding(0, dp(10), 0, dp(10));
        et.setTextColor(TEXT);
        et.setHintTextColor(TEXT2);
        et.setTypeface(REG);
        et.setHighlightColor(alpha(BLUE, 0x55));
        final View.OnFocusChangeListener prev = et.getOnFocusChangeListener();
        et.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) { u.focused = has; u.invalidateSelf(); if (prev != null) prev.onFocusChange(v, has); }
        });
        u.focused = et.hasFocus();
    }

    static class Underline extends Drawable {
        boolean focused;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float h = dp(1.5f);
            if (focused) { p.setColor(0xFFFFFFFF); p.setShader(auroraShader(b.left, 0, b.right, 0)); }
            else { p.setShader(null); p.setColor(0x66FFFFFF); }
            c.drawRect(b.left, b.bottom - h, b.right, b.bottom, p);
        }
        @Override public boolean getPadding(Rect r) { r.set(0, dp(10), 0, dp(10)); return true; }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A checkbox: 26dp, 9dp corners, a 55% white edge on 6% white; checked = the palette (diagonal) with an ink tick. */
    public static Drawable checkbox(boolean on) {
        if (!on) return glass(9, 0x0FFFFFFF, 0x8CFFFFFF);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, AURORA);
        g.setCornerRadius(dp(9));
        Ic tick = new Ic(Ic.CHECK, INK);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{g, tick});
        ld.setLayerInset(1, dp(4), dp(4), dp(4), dp(4));
        return ld;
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
        w.setBackgroundDrawable(new Backdrop(a instanceof LibraryActivity));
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

    /**
     * A toast: a glass pill with a palette dot that slides up near the bottom for about two seconds. Inside an activity
     * it is drawn in the app (so it wears Moonglass); elsewhere it falls back to the system toast.
     */
    public static void toast(Context c, String s) {
        if (!(c instanceof Activity)) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); return; }
        Activity a = (Activity) c;
        View content = a.findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout)) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); return; }
        final FrameLayout host = (FrameLayout) content;
        View old = host.findViewWithTag("sk-toast");
        if (old != null) host.removeView(old);
        final LinearLayout t = new LinearLayout(a);
        t.setTag("sk-toast");
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(18), dp(12), dp(20), dp(12));
        t.setBackground(new Glass(Glass.FLOAT, 999).noGlare());
        View dot = new View(a);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(MINT);
        dot.setBackground(dg);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(10), dp(10));
        dl.rightMargin = dp(12);
        t.addView(dot, dl);
        TextView tv = text(a, s, 14, TEXT, MED);
        tv.setMaxLines(3);
        t.addView(tv, new LinearLayout.LayoutParams(-2, -2));
        int navB = 0;
        WindowInsets wi = host.getRootWindowInsets();
        if (wi != null) navB = Math.max(wi.getInsets(WindowInsets.Type.navigationBars()).bottom, wi.getInsets(WindowInsets.Type.ime()).bottom);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = navB + dp(98);
        lp.leftMargin = lp.rightMargin = dp(24);
        t.setElevation(dp(48));
        host.addView(t, lp);
        t.setAlpha(0f);
        t.setTranslationY(dp(30));
        t.animate().alpha(1f).translationY(0).setDuration(SLIDE).setInterpolator(floaty()).start();
        t.postDelayed(new Runnable() { public void run() {
            t.animate().alpha(0f).translationY(dp(30)).setDuration(SLIDE).setInterpolator(floaty())
                    .withEndAction(new Runnable() { public void run() { host.removeView(t); } }).start();
        } }, 1800 + SLIDE);
    }
}
