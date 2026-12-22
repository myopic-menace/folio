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
 * Shared look: Duskfall 2.1 (Ev's picks of Dec 22 2026 on top of the 2.0 standard). One dark palette: a still vertical
 * fade behind everything and one card everywhere (see-through #090D1B with a 145° sheen, a faint white outline and the
 * raised shadow, see {@link Glass}; over the art it has the blurred art under it, see {@link Frost}). Jost for
 * everything; titles in capitals tracked 0.16em, card titles small and mint; numbers light and white. The one sweep of
 * colour (#BAF8F0 → #B4C0FF at 55% → #E4C0F4) is kept for progress, the active marker and the main button, and
 * buttons are pills. Lists are rows in one card with thin lines. Motion is Glide: cubic-bezier(.45,.05,.25,1), content
 * rises 24dp over 900ms, 65ms between blocks, 480ms for travel, a press swells to 1.045 over 160ms and settles; no
 * ripples, flashes, bounce or anything that moves at rest. The reading pages keep their 1.1 look.
 */
public final class Ui {
    /** Duskfall has a single palette (no theme picker); the names are kept for older call sites. */
    public static final String[] PALETTES = {"duskfall"};
    public static final String[] PALETTE_NAMES = {"Duskfall"};
    public static int palette = 0;

    /** Backdrop: sky top, dusk blue (at 55%) and true black. */
    public static final int SKY_TOP = 0xFF04091A, SKY_MID = 0xFF141F38, BG = 0xFF000103;
    /** The raised surface's panel colour (rgb; the no-blur fill is {@link Glass#RAISED}). */
    public static final int PANEL_RGB = 0xFF050810;
    /** A solid surface where something must be opaque. */
    public static final int VOID = Glass.RAISED;
    public static final int CARD = Glass.RAISED, TILE = CARD, RAISED = 0x1FFFFFFF, DIVIDER = 0x1AFFFFFF;
    /** Track behind progress, sliders and rings: white 16%. */
    public static final int TRACK = 0x29FFFFFF;
    /** The accent gradient: accent 1, 2 (at 55%), 3. */
    public static final int TEAL = 0xFFBAF8F0, MINT = TEAL, BLUE = 0xFFB4C0FF, VIOLET = 0xFFE4C0F4;
    public static final int[] AURORA = {MINT, BLUE, VIOLET};
    public static final float[] AURORA_STOPS = {0f, 0.55f, 1f};
    /** Status colours: good, close, behind or error. Always paired with text or a shape. */
    public static final int GREEN = 0xFF9FFFE6, OK = GREEN, NEAR = 0xFFC3D4FF, LOW = 0xFFFFB0C8, AMBER = LOW;
    /** Soft accent text: quiet links and labels that name a thing. */
    public static final int SOFT_TEAL = 0xFFD6F6F2, MINT_SOFT = SOFT_TEAL, ACCENT = SOFT_TEAL, ACCENT_DIM = 0x33D6F6F2;
    /** Ink on the accent gradient. */
    public static final int INK = 0xFF060A14, ON_ACCENT = INK;
    public static final int ORB2 = BLUE, ORB3 = VIOLET;
    /** Content and secondary text (Duskfall has two levels; TEXT3 is kept as a name for the second). */
    public static final int TEXT = 0xFFF4F6FA, TEXT2 = 0xFFAEB6CC, TEXT3 = TEXT2;
    /** Secondary text on the art, and on frosted glass. */
    public static final int TEXT_ART = 0xFFDDE4F6, TEXT_FROST = 0xFFCBD3E8;
    public static final int GLASS = TILE, GLASS_HI = RAISED;
    /** "No edge" for surfaces (a focused field takes accent 2). */
    public static final int STROKE = 0x29FFFFFF;
    public static final int PANEL = Glass.RAISED, BAR = Glass.RAISED;
    public static final int DANGER = LOW;
    /** Corners: cards, bars and sheet tops 22, buttons full pills, fields, chips and tiles 12, checkboxes 7. The bars over a page being read keep 14. */
    public static final float R_CARD = 22, R_READER = 14, R_SHEET = 22, R_BTN = 12, R_PILL = 999, R_CHECK = 7;

    /** Jost, bundled (300 numbers, 400 titles and body, 500-600 labels and actions); init() loads it. */
    public static Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    public static Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface SEMI = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    /** Titles: Jost 400. */
    public static Typeface DISPLAY = REG;
    /** Kept names. */
    public static Typeface MONO = SEMI;
    public static final float DISPLAY_SPACING = 0f;
    public static Typeface WIDE = DISPLAY;
    /** Heading tracking: 0.16em. */
    public static final float TRACK_EM = 0.16f;
    static boolean fontsLoaded;

    static Typeface font(Context c, String file) {
        try { return Typeface.createFromAsset(c.getAssets(), "fonts/" + file); } catch (RuntimeException e) { return null; }
    }

    static void loadFonts(Context c) {
        if (fontsLoaded) return;
        Typeface l = font(c, "Jost-Light.ttf"), r = font(c, "Jost-Regular.ttf"), m = font(c, "Jost-Medium.ttf"), sb = font(c, "Jost-SemiBold.ttf");
        if (l != null) LIGHT = l;
        if (r != null) REG = r;
        if (m != null) MED = m;
        if (sb != null) SEMI = sb;
        DISPLAY = REG; MONO = SEMI; WIDE = DISPLAY;
        fontsLoaded = r != null;
    }

    /** Kept for older call sites: there is one palette. */
    public static void applyPalette(int i) { palette = 0; }

    public static int paletteIndex(String key) { return 0; }

    /**
     * Kept name. Duskfall keeps body copy, rows and labels in sentence case, as Folio's wording is written; headings and
     * buttons are set in capitals by {@link #caps}. So this returns the text unchanged.
     */
    public static String titleCase(String s) { return s; }

    /**
     * Uppercase with 0.16em tracking: headings, kickers and buttons. The text itself is set in capitals (a single-line
     * TextView drops setAllCaps), and setAllCaps covers text set later; {@link Caps} labels keep capitals whatever is set.
     */
    public static <T extends TextView> T caps(T t) {
        CharSequence c = t.getText();
        if (c != null && !(t instanceof Caps)) t.setText(c.toString().toUpperCase(java.util.Locale.getDefault()));
        t.setAllCaps(true);
        t.setLetterSpacing(TRACK_EM);
        return t;
    }

    /** A label that is always shown in capitals, however its text is set later (a count, a heading). */
    public static class Caps extends TextView {
        public Caps(Context c) { super(c); }
        @Override public void setText(CharSequence text, BufferType type) {
            String up = text == null ? null : text.toString().toUpperCase(java.util.Locale.getDefault());
            if (!(text instanceof android.text.Spanned)) { super.setText(up, type); return; }
            // an icon set into the label stays (see leading)
            android.text.SpannableString s = new android.text.SpannableString(up);
            android.text.TextUtils.copySpansFrom((android.text.Spanned) text, 0, Math.min(text.length(), up.length()), Object.class, s, 0);
            super.setText(s, type);
        }
    }

    static TextView capsText(Context c, CharSequence s, float sp, int color, Typeface tf) {
        Caps t = new Caps(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setIncludeFontPadding(false);
        t.setLetterSpacing(TRACK_EM);
        return t;
    }

    /** Tabular figures, for numbers that change. */
    public static <T extends TextView> T tabular(T t) { t.setFontFeatureSettings("tnum"); return t; }

    /** A card's or a section's title: Jost 500 at 12.5, capitals tracked 0.16em, mint. */
    public static TextView cardTitle(Context c, CharSequence s) {
        return capsText(c, s, 12.5f, MINT_SOFT, MED);
    }

    /** A sheet's or a dialog's heading: Jost 400, uppercase, tracked 0.16em, white. */
    public static TextView h2(Context c, CharSequence s, float sp) {
        return capsText(c, s, sp, TEXT, REG);
    }

    /** A content heading (a book's title on a card or sheet): Jost 500, as written. */
    public static TextView heading(Context c, CharSequence s, float sp) {
        return text(c, s, sp, TEXT, MED);
    }

    /** The screen title: Jost 400, uppercase, tracked 0.16em (21-23sp in the standard). */
    public static TextView title(Context c, CharSequence s, float sp) {
        TextView t = capsText(c, s, Math.min(sp, 23), TEXT, REG);
        t.setSingleLine(true);
        return t;
    }

    /** Text painted with the accent gradient, left to right across the words themselves (key numbers). */
    public static class AuroraText extends TextView {
        public AuroraText(Context c) { super(c); }
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            float w = getPaint().measureText(getText().toString());
            float x0 = getCompoundPaddingLeft();
            getPaint().setShader(new LinearGradient(x0, 0, x0 + Math.max(1, w), 0, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP));
        }
    }

    /** The one main action on a screen: 54dp, a pill, the accent gradient, ink label in tracked capitals. */
    public static TextView primary(Context c, String s) {
        TextView t = capsText(c, s, 15, INK, SEMI);
        t.setPadding(dp(22), 0, dp(22), 0);
        openPrimary(t);
        t.setClickable(true);
        pressable(t);
        return t;
    }

    /** Turns a button into the main action: gradient fill, ink label in capitals, and its soft accent shadow. */
    public static void openPrimary(TextView t) {
        t.setTextColor(INK);
        t.setTypeface(SEMI);
        caps(t);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(54));
        t.setMinimumHeight(dp(54));
        t.setBackground(auroraPill());
        t.setElevation(dp(10));
        if (Build.VERSION.SDK_INT >= 28) { t.setOutlineSpotShadowColor(BLUE); t.setOutlineAmbientShadowColor(BLUE); }
    }

    /** A quiet text button (Cancel, Not now): muted tracked capitals, no fill, 44dp tall. */
    public static TextView quiet(Context c, String s) {
        TextView t = capsText(c, s, 15, TEXT2, SEMI);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(44));
        t.setPadding(dp(18), 0, dp(18), 0);
        t.setClickable(true);
        t.setFocusable(true);
        pressable(t);
        return t;
    }

    /** Keeps a label on one line: when its place is narrow or the phone's text is large it gets smaller, down to the given share of its size. */
    public static <T extends TextView> T oneLine(T t, float least) {
        t.setMaxLines(1);   // not setSingleLine, which would let the line run on for ever and never shrink
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        int max = Math.max(2, Math.round(t.getTextSize())), min = Math.max(1, Math.min(max - 1, Math.round(max * least)));
        t.setAutoSizeTextTypeUniformWithConfiguration(min, max, 1, TypedValue.COMPLEX_UNIT_PX);
        return t;
    }

    /** A one-line label that says something shorter when there is no room for all of it (small screens, large text). */
    public static <T extends TextView> T orShort(final T t, final String brief) {
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        final CharSequence full = t.getText();
        t.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int tp, int r, int b, int ol, int ot, int or, int ob) {
                if (t.getLayout() == null || t.getLayout().getEllipsisCount(0) == 0) return;
                t.removeOnLayoutChangeListener(this);
                t.setContentDescription(full);
                t.post(new Runnable() { public void run() { t.setText(brief); } });
            }
        });
        return t;
    }

    /** Cells side by side whose labels all have one size: when the longest doesn't fit its cell they all get smaller together. */
    public static class Even extends LinearLayout {
        final java.util.List<TextView> labels = new java.util.ArrayList<>();
        final float sizePx, least;
        public Even(Context c, float sp, float least) {
            super(c);
            sizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics());
            this.least = least;
        }
        public void label(TextView t) {
            t.setMaxLines(1);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx);
            labels.add(t);
        }
        @Override public void removeAllViews() { super.removeAllViews(); labels.clear(); }
        @Override protected void onMeasure(int w, int h) {
            int n = Math.max(1, getChildCount());
            float cell = (MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight()) / (float) n, share = 1f;
            for (TextView t : labels) {
                Paint p = new Paint(t.getPaint());
                p.setTextSize(sizePx);
                float want = p.measureText(t.getText().toString()), room = cell - t.getPaddingLeft() - t.getPaddingRight() - 1;
                if (want > room) share = Math.min(share, room / want);
            }
            float px = (float) Math.floor(sizePx * Math.max(least, share) * 4) / 4;
            for (TextView t : labels) if (Math.abs(t.getTextSize() - px) > 0.1f) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
            super.onMeasure(w, h);
        }
    }

    /** Puts an icon in front of a centred label so that the two are centred together (a side drawable would push the label off centre). */
    public static <T extends TextView> T leading(T t, int icon, int color, float sizeDp, float gapDp) {
        Ic ic = new Ic(icon, color);
        final int size = dp(sizeDp), gap = dp(gapDp);
        ic.setBounds(0, 0, size, size);
        android.text.SpannableString s = new android.text.SpannableString("\uFFFC" + t.getText());
        s.setSpan(new android.text.style.ImageSpan(ic, android.text.style.DynamicDrawableSpan.ALIGN_CENTER) {
            @Override public int getSize(Paint p, CharSequence x, int a, int b, Paint.FontMetricsInt fm) { return size + gap; }
            @Override public void draw(Canvas c, CharSequence x, int a, int b, float left, int top, int base, int bottom, Paint p) {
                c.save();
                c.translate(left, (top + bottom - size) / 2f);
                getDrawable().draw(c);
                c.restore();
            }
        }, 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setContentDescription(t.getText());
        t.setText(s);
        return t;
    }

    /** How wide a one-line label wants to be, with its padding. */
    public static int wants(TextView t) {
        return (int) Math.ceil(t.getPaint().measureText(t.getText().toString())) + t.getPaddingLeft() + t.getPaddingRight() + dp(2);
    }

    /** A secondary button: 54dp, a pill, white 8% with a 40% white edge; colour for the label (rose for a destructive one). */
    public static TextView outline(Context c, String s, int color) {
        TextView t = capsText(c, s, 15, color, SEMI);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(54));
        t.setPadding(dp(22), 0, dp(22), 0);
        t.setBackground(glass(R_PILL, 0x14FFFFFF, color == TEXT ? 0x66FFFFFF : alpha(color, 0x99)));
        t.setClickable(true);
        t.setFocusable(true);
        pressable(t);
        return t;
    }

    /** The final step of deleting something: the main button's shape in rose with ink. Nothing else is filled with a status colour. */
    public static TextView danger(Context c, String s) {
        TextView t = capsText(c, s, 15, INK, SEMI);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(54));
        t.setPadding(dp(22), 0, dp(22), 0);
        t.setBackground(glass(R_PILL, LOW, 0));
        t.setClickable(true);
        t.setFocusable(true);
        pressable(t);
        return t;
    }

    /** Text standing on the art: a soft dark shade around the letters. */
    public static <T extends TextView> T onArt(T t) { t.setShadowLayer(dp(8), 0, dp(1), 0xD9000103); return t; }

    /** The main action's fill: the accent gradient as a pill. */
    public static Drawable auroraPill() { return new AuroraFill(R_PILL, false); }

    /** An accent-gradient fill, left to right across the shape: the main action, a chosen chip, progress. Never animated. */
    public static class AuroraFill extends Drawable {
        final float rDp;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        final RectF box = new RectF();
        int[] colors = AURORA;
        float[] stops = AURORA_STOPS;
        public AuroraFill(float radiusDp, boolean ignored) { rDp = radiusDp; }
        /** Two-stop variant (chips run accent 1 to 3). */
        public AuroraFill colors(int[] c, float[] st) { colors = c; stops = st; onBoundsChange(getBounds()); return this; }
        /** Kept for older call sites: nothing shimmers. */
        public AuroraFill shimmer() { return this; }
        @Override protected void onBoundsChange(Rect b) {
            box.set(b);
            if (!b.isEmpty()) p.setShader(new LinearGradient(b.left, 0, b.right, 0, colors, stops, Shader.TileMode.CLAMP));
        }
        @Override public void draw(Canvas c) {
            if (box.isEmpty()) return;
            float r = Math.min(dp(rDp), Math.min(box.width(), box.height()) / 2f);
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(box, r, r, p);
        }
        @Override public void getOutline(Outline o) {
            Rect b = getBounds();
            o.setRoundRect(b, Math.min(dp(rDp), Math.min(b.width(), b.height()) / 2f));
            o.setAlpha(0.45f);   // the soft accent shadow (accent 2 at 45%)
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Kept for older call sites: the main action's fill. */
    public static Drawable underline() { return auroraPill(); }

    /** The card; 22dp corners whatever older call sites ask for (12 for small things). */
    public static Drawable glassCard(float radiusDp) { return new Glass(Glass.CARD, radiusDp <= R_BTN ? R_BTN : R_CARD); }

    public static Drawable card() { return glassCard(R_CARD); }

    /** A list: rows in one card with 10% white hairlines between them, 20dp at the sides and 4dp above and below. */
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

    /** Kept name for a card's or section's title (it used to be muted for sections). */
    public static TextView kicker(Context c, String s, boolean quiet) {
        return cardTitle(c, s);
    }

    /** The line above a screen's title, on the art: 11.5sp Jost 600, capitals tracked 0.16em. */
    public static TextView overline(Context c, String s) {
        return capsText(c, s, 11.5f, TEXT_ART, SEMI);
    }

    /** A section heading row: its title on the left, a quiet note or link on the right. */
    public static LinearLayout section(Context c, String label, CharSequence right) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(32));
        TextView l = cardTitle(c, label);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView r = text(c, right == null ? "" : right, 13.5f, TEXT2, REG);
        r.setSingleLine(true);
        row.addView(r);
        box.addView(row);
        return box;
    }

    /** The mark: sixteen short rays (kept for the launch art). */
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

    /** The accent gradient across a span. */
    public static LinearGradient auroraShader(float x0, float y0, float x1, float y1) {
        return new LinearGradient(x0, y0, x1, y1, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP);
    }

    /** Progress bar: 6dp, a 16% white track, the gradient fill with round ends. Holds still. */
    public static class AuroraBar extends View {
        float value;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        final float thick;
        int pad = -1;
        LinearGradient fill;
        int fillW = -1;
        public AuroraBar(Context c, float thickDp) { super(c); thick = dp(6); }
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
            p.setColor(TRACK);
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
     * Progress ring: a 16% white track and a gradient arc with round ends from the top, no glow, and the number in
     * light Jost at the centre ("48" and a smaller muted "%" on its baseline).
     */
    public static class Ring extends View {
        float value;
        String num = "", unit = "";
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.text.TextPaint tp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG), up = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        public Ring(Context c) {
            super(c);
            track.setStyle(Paint.Style.STROKE); track.setColor(TRACK);
            arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
            tp.setColor(TEXT); tp.setTypeface(LIGHT); tp.setTextAlign(Paint.Align.LEFT); tp.setFontFeatureSettings("tnum");
            up.setColor(TEXT2); up.setTypeface(REG);
        }
        public Ring set(float v, String num, String unit) {
            value = Math.max(0, Math.min(1, v)); this.num = num; this.unit = unit == null ? "" : unit;
            setContentDescription(num + unit);
            invalidate();
            return this;
        }
        public Ring percent(float v) { return set(v, String.valueOf(Math.round(v * 100)), "%"); }
        /** The ring beside a standing cover: a thinner line close to the edge. */
        public Ring thin() { thin = true; return this; }
        boolean thin;
        /** Kept for older call sites: rings do not glow. */
        public Ring glow(boolean g) { return this; }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()), k = s / 104f;
            float sw = (thin ? 7 : 10) * k, r = (thin ? 46 : 43) * k, cx = getWidth() / 2f, cy = getHeight() / 2f;
            track.setStrokeWidth(sw);
            c.drawCircle(cx, cy, r, track);
            if (value > 0.001f) {
                arc.setStrokeWidth(sw);
                arc.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP));
                rf.set(cx - r, cy - r, cx + r, cy + r);
                c.drawArc(rf, -90, Math.max(1, 360 * value), false, arc);
            }
            float big = 30 * k, small = 15 * k;
            tp.setTextSize(big); up.setTextSize(small);
            float w1 = tp.measureText(num), w2 = unit.isEmpty() ? 0 : up.measureText(unit) + k;
            float x = cx - (w1 + w2) / 2f;
            Paint.FontMetrics fm = tp.getFontMetrics();
            float base = cy - (fm.ascent + fm.descent) / 2f;
            c.drawText(num, x, base, tp);
            if (!unit.isEmpty()) c.drawText(unit, x + w1 + k, base, up);
        }
    }

    /** Slider: an 8dp 16% white track, the gradient only before the thumb, a white 26dp thumb with a 6dp 14% white halo. */
    public static void styleSlider(SeekBar sb, int[] colors) {
        int h = dp(8);
        GradientDrawable track = new GradientDrawable();
        track.setColor(TRACK);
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
        halo.setColor(0x24FFFFFF);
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
        sb.setMinimumHeight(dp(44));
        sb.setBackground(null);
    }

    /** A choice among a few, drawn as a chip: chosen = the chip gradient with ink text, the rest quiet chips. */
    public static void styleChoice(TextView t, boolean on, float radiusDp) {
        stylePill(t, on);
    }

    /**
     * Day / Week / Month style choices: the options as text, the chosen one in white 600 over a 3dp gradient underline.
     * The underline is always 42dp long; on a change it slides under the new choice in 320ms without stretching. A tap
     * during the move starts from wherever it is. Children are the choices (TextViews).
     */
    public static class Seg extends LinearLayout {
        final Paint ind = new Paint(Paint.ANTI_ALIAS_FLAG);
        int chosen = -1;
        /** The underline's left edge; -1 until it is placed. */
        float l = -1;
        android.animation.ValueAnimator anim;
        public Seg(Context c) {
            super(c);
            setWillNotDraw(false);
            setMinimumHeight(dp(44));
        }
        public TextView add(String label) {
            TextView t = text(getContext(), label, 14, TEXT2, REG);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            LayoutParams lp = new LayoutParams(0, dp(44), 1f);
            if (getChildCount() > 0) lp.leftMargin = dp(4);
            addView(t, lp);
            pressable(t);
            return t;
        }
        @Override public void addView(View child, int index, ViewGroup.LayoutParams params) {
            if (child instanceof TextView) {
                TextView t = (TextView) child;
                t.setBackground(null);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                t.setTypeface(REG);
                t.setTextColor(TEXT2);
                if (t.getMinHeight() < dp(44)) t.setMinHeight(dp(44));
                t.setFocusable(true);
            }
            super.addView(child, index, params);
        }
        float len() { return Math.min(dp(42), getChildCount() == 0 ? dp(42) : getChildAt(0).getWidth()); }
        float target(View v) { return v.getLeft() + (v.getWidth() - len()) / 2f; }
        /** Chooses a child; the underline travels there unless this is the first placement or motion is off. */
        public void choose(int i, boolean animate) {
            if (i == chosen) return;
            int prev = chosen;
            chosen = i;
            for (int k = 0; k < getChildCount(); k++) if (getChildAt(k) instanceof TextView) {
                TextView t = (TextView) getChildAt(k);
                t.setTextColor(k == i ? TEXT : TEXT2);
                t.setTypeface(k == i ? SEMI : REG);
                t.setSelected(k == i);
            }
            final View to = getChildAt(i);
            if (to == null) return;
            if (!animate || prev < 0 || to.getWidth() == 0 || l < 0 || !Fx.motion()) { if (anim != null) anim.cancel(); l = -1; invalidate(); return; }
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(l, target(to));
            anim.setDuration(TAB);
            anim.setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0.7f, 0.2f, 1f));
            anim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator a) { l = (Float) a.getAnimatedValue(); invalidate(); }
            });
            anim.start();
        }
        @Override protected void onLayout(boolean ch, int lft, int t, int rt, int b) {
            super.onLayout(ch, lft, t, rt, b);
            if ((anim == null || !anim.isRunning()) && chosen >= 0 && chosen < getChildCount()) l = -1;
        }
        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            View to = chosen >= 0 && chosen < getChildCount() ? getChildAt(chosen) : null;
            if (to == null || to.getWidth() == 0) return;
            if (l < 0) l = target(to);
            float h = dp(3), y = to.getBottom() - h, r = l + len();
            ind.setShader(new LinearGradient(l, 0, r, 0, AURORA, AURORA_STOPS, Shader.TileMode.CLAMP));
            c.drawRoundRect(l, y, r, y + h, h / 2, h / 2, ind);
        }
    }

    /** Warm cover tones (dusk, ember, moss, clay): books stay warm and distinct from the slate UI. */
    public static final int[] COVER_TONES = {0xFF635C71, 0xFF5F5951, 0xFF4F5E57, 0xFF6E5452};

    /** The bars and the dock over a page being read. Reading pages stay as they were in Duskfall 1.1: raised, opaque, 14dp corners. */
    public static Drawable readerBar() { return new Glass(Glass.PAGE, R_READER); }

    /** A small floating pill over a page being read (page number, search hit): as in 1.1 too. */
    public static Drawable pagePill() { return new Glass(Glass.PAGE, R_BTN); }

    /** The card for things books scroll under (the selection bars, the Optimize card, the busy pill): solid, so covers never show through. */
    public static Drawable floating(float radiusDp) { return new Glass(Glass.FLOAT, radiusDp >= 999 ? R_BTN : Math.min(radiusDp, R_CARD)); }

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
    }

    /** Duskfall has one soft accent; any old accent choice reads as it. */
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

    /** Press: swells to 1.045 over 160ms, then eases back over 160ms. Returns false so clicks still fire. */
    public static void pressable(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                if (!Fx.motion()) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        // buttons swell to 1.045; wide surfaces (rows, cards) grow by at most 6dp a side so they stay inside their list
                        float k = view.getWidth() > 0 ? Math.min(1.045f, 1f + dp(12) / (float) view.getWidth()) : 1.045f;
                        view.animate().scaleX(k).scaleY(k).setDuration(PRESS).setInterpolator(floaty()).start();
                        break;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(PRESS).setInterpolator(floaty()).start();
                        break;
                }
                return false;
            }
        });
    }

    /** Glide: cubic-bezier(.45,.05,.25,1), no overshoot. */
    public static android.view.animation.Interpolator floaty() { return new android.view.animation.PathInterpolator(0.45f, 0.05f, 0.25f, 1f); }

    /** Kept names: everything uses Glide. */
    public static android.view.animation.Interpolator spring() { return floaty(); }
    public static android.view.animation.Interpolator easeOut() { return floaty(); }
    public static android.view.animation.Interpolator easeIn() { return floaty(); }

    /** Glide timings (ms): travel 480, a tab's underline 320, content rises 24dp over 900, 65 between groups (at most five steps), a press 160. */
    public static final int SLIDE = 480, TAB = 320, RISE = 900, STAGGER = 65, RISE_DP = 24, PRESS = 160, MAX_STAGGER_STEPS = 5;

    /** New content rises in from 24dp below over 900ms, 65ms after the block before it (up to 325ms). Never blocks input. */
    public static void rise(View v, int index) {
        if (!Fx.motion()) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(RISE_DP));
        v.animate().alpha(1f).translationY(0).setStartDelay((long) STAGGER * Math.min(index, MAX_STAGGER_STEPS)).setDuration(RISE).setInterpolator(floaty()).start();
    }

    /**
     * Raised surfaces draw their shadows past their own bounds, so the views holding them must not clip their children.
     * Walks a screen and turns child clipping off everywhere except in a group holding a scrolling list that draws past
     * its padding and does not fill the group (that one still has to be cut at its edge).
     */
    public static void unclip(View v) {
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        boolean keep = false;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (scroller(ch) && !((ViewGroup) ch).getClipToPadding()
                    && (ch.getLeft() > 0 || ch.getTop() > 0 || ch.getRight() < g.getWidth() || ch.getBottom() < g.getHeight())) keep = true;
        }
        if (!keep && g.getClipChildren()) g.setClipChildren(false);
        // a group also cuts its children at its own edges unless told otherwise; a scrolling list keeps that (it is its viewport)
        if (!keep && !scroller(g) && g.getClipToPadding()) g.setClipToPadding(false);
        // but Android only cuts at the padding when there is some: with none, what scrolls away would be drawn over the
        // rest of the screen (its parent no longer cuts it either), so the list gets one pixel of it
        if (scroller(g) && g.getClipToPadding() && g.getPaddingLeft() == 0 && g.getPaddingTop() == 0 && g.getPaddingRight() == 0 && g.getPaddingBottom() == 0)
            g.setPadding(0, 0, 0, 1);
        for (int i = 0; i < g.getChildCount(); i++) unclip(g.getChildAt(i));
    }

    static boolean scroller(View v) {
        return v instanceof ScrollView || v instanceof HorizontalScrollView || v instanceof AbsListView;
    }

    /** Keeps a screen unclipped as it changes (sheets, rows and bars come and go). */
    public static void keepUnclipped(final View root) {
        root.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            public void onGlobalLayout() { unclip(root); }
        });
    }

    public static int dp(float v) { return Math.round(v * density); }

    public static GradientDrawable glass(float radiusDp, int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(Math.min(radiusDp, 500)));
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

    /** A 48dp round icon button: white 12% with a 22dp line icon; the main one (accent fill asked for) takes the accent 1-2 gradient and ink. */
    public static View iconButton(Context c, int icon, int iconColor, int fill) {
        FrameLayout f = new FrameLayout(c);
        boolean main = fill == ACCENT;
        if (main) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{MINT, BLUE});
            g.setShape(GradientDrawable.OVAL);
            f.setBackground(g);
        } else f.setBackground(glassCircle());
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, main ? INK : iconColor));
        f.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(48), dp(48)));
        f.setClickable(true);
        f.setFocusable(true);
        return f;
    }

    /** The round icon button's fill: white 12%. */
    public static Drawable glassCircle() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(RAISED);
        return g;
    }

    /** A bare 22dp line icon (no circle) for bars and docks, on a 48dp touch target. */
    public static View barButton(Context c, int icon, int color) {
        FrameLayout f = new FrameLayout(c);
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(new Ic(icon, color));
        iv.setTag("icon");
        f.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setLayoutParams(new ViewGroup.LayoutParams(dp(48), dp(48)));
        f.setClickable(true);
        f.setFocusable(true);
        pressable(f);
        return f;
    }

    /** A chip: 44dp tall, 12dp corners. Chosen = accent 1 to 3 with ink 600; not chosen = white 9% with a 22% white edge. */
    public static TextView pill(Context c, String s, boolean on) {
        TextView t = text(c, s, 14, TEXT, REG);
        t.setPadding(dp(16), 0, dp(16), 0);
        t.setMinHeight(dp(44));
        t.setGravity(Gravity.CENTER);
        t.setFocusable(true);
        stylePill(t, on);
        return t;
    }

    static final int[] CHIP = {0xFFBAF8F0, 0xFFE4C0F4};
    static final float[] CHIP_STOPS = {0f, 1f};

    /** A small button inside a card (Undo, Stop, Unlink): a pill with the chip's quiet fill and a light edge. */
    public static TextView small(Context c, String s) {
        TextView t = pill(c, s, false);
        t.setBackground(smallFill(TEXT));
        return t;
    }

    public static Drawable smallFill(int color) {
        return color == TEXT ? glass(R_PILL, 0x14FFFFFF, 0x66FFFFFF) : glass(R_PILL, alpha(color, 0x1F), alpha(color, 0x99));
    }

    public static void stylePill(TextView t, boolean on) {
        t.setTextColor(on ? INK : TEXT);
        t.setTypeface(on ? SEMI : REG);
        t.setSelected(on);
        if (on) t.setBackground(new AuroraFill(R_BTN, false).colors(CHIP, CHIP_STOPS));
        else t.setBackground(glass(R_BTN, 0x17FFFFFF, 0x38FFFFFF));
    }

    /** A quiet chip that may stand on the art: the same white 9% over #090D1B at 60%, so its label reads on the brightest part. */
    public static Drawable chipOnArt() { return glass(R_BTN, 0xA22C2F3B, 0x38FFFFFF); }

    /** A field on a raised surface: 54dp, 12dp corners, muted placeholder; the edge turns accent 2 while it has focus. */
    public static void fieldGlass(final EditText et, boolean pill) {
        final Glass g = new Glass(Glass.PAGE, R_BTN);
        et.setBackground(g);
        et.setMinHeight(dp(54));
        et.setPadding(dp(18), dp(14), dp(18), dp(14));
        et.setTextColor(TEXT);
        et.setHintTextColor(TEXT2);
        et.setTypeface(REG);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        et.setHighlightColor(alpha(BLUE, 0x55));
        focusEdge(et, g);
    }

    /** Turns a surface's edge accent 2 while the field has focus. */
    public static void focusEdge(final View field, final Glass g) {
        final View.OnFocusChangeListener prev = field.getOnFocusChangeListener();
        field.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) { g.edge(has ? BLUE : 0); if (prev != null) prev.onFocusChange(v, has); }
        });
        if (field.hasFocus()) g.edge(BLUE);
    }

    /** An underline field, for inside a card or sheet: 44dp, a 1.5dp 35% white line, the accent gradient when focused. */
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
            else { p.setShader(null); p.setColor(0x59FFFFFF); }
            c.drawRect(b.left, b.bottom - h, b.right, b.bottom, p);
        }
        @Override public boolean getPadding(Rect r) { r.set(0, dp(10), 0, dp(10)); return true; }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A checkbox: 26dp, 7dp corners, a 1.5dp 50% white edge on white 6%; checked = the gradient (diagonal) with an ink tick. */
    public static Drawable checkbox(boolean on) {
        if (!on) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0x0FFFFFFF);
            g.setCornerRadius(dp(R_CHECK));
            g.setStroke(Math.max(1, dp(1.5f)), 0x80FFFFFF);
            return g;
        }
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, AURORA);
        g.setCornerRadius(dp(R_CHECK));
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
        w.setBackgroundDrawable(new Backdrop());
        WindowInsetsController ic = insets(a);
        if (ic != null) ic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        keepUnclipped(w.getDecorView());
    }

    /** Window insets controller, safe to call before setContentView (Android 17 returns no decor until it's built). */
    public static WindowInsetsController insets(Activity a) {
        Window w = a.getWindow();
        if (w == null) return null;
        w.getDecorView();   // forces the decor to exist
        try { return w.getInsetsController(); } catch (RuntimeException e) { return null; }
    }

    /**
     * A toast: a full pill in the sheet fill with an accent 1 dot, rising 24dp into place 98dp above the bottom over
     * 480ms, long enough to read (two seconds, more for a longer message). A screen with something at the bottom (a dock,
     * a progress card) says so with {@link Floor} and the toast stays above it. Inside an activity it is drawn in the
     * app; elsewhere it is the system toast.
     */
    public static void toast(Context c, String s) {
        if (!(c instanceof Activity)) { Toast.makeText(c, s, s.length() > 40 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show(); return; }
        Activity a = (Activity) c;
        View content = a.findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout)) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); return; }
        final FrameLayout host = (FrameLayout) content;
        View old = host.findViewWithTag("sk-toast");
        if (old != null) host.removeView(old);
        final LinearLayout t = new LinearLayout(a);
        t.setTag("sk-toast");
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(20), dp(13), dp(20), dp(13));
        t.setBackground(new Glass(Glass.TOAST, 999));
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        View dot = new View(a);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(MINT);
        dot.setBackground(dg);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(10), dp(10));
        dl.rightMargin = dp(12);
        t.addView(dot, dl);
        TextView tv = text(a, s, 14, TEXT, REG);
        tv.setMaxLines(3);
        t.addView(tv, new LinearLayout.LayoutParams(-2, -2));
        int navB = 0;
        WindowInsets wi = host.getRootWindowInsets();
        if (wi != null) navB = Math.max(wi.getInsets(WindowInsets.Type.navigationBars()).bottom, wi.getInsets(WindowInsets.Type.ime()).bottom);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int floor = c instanceof Floor && Sheet.current == null ? ((Floor) c).floor() : 0;
        lp.bottomMargin = Math.max(navB + dp(98), floor > 0 ? floor + dp(12) : 0);
        lp.leftMargin = lp.rightMargin = dp(24);
        t.setElevation(dp(48));
        host.addView(t, lp);
        if (Fx.motion()) {
            t.setAlpha(0f);
            t.setTranslationY(dp(RISE_DP));
            t.animate().alpha(1f).translationY(0).setDuration(SLIDE).setInterpolator(floaty()).start();
        }
        t.postDelayed(new Runnable() { public void run() {
            if (!Fx.motion()) { host.removeView(t); return; }
            t.animate().alpha(0f).translationY(dp(RISE_DP)).setDuration(SLIDE).setInterpolator(floaty())
                    .withEndAction(new Runnable() { public void run() { host.removeView(t); } }).start();
        } }, readingTime(s) + SLIDE);
    }

    /** What the bottom of a screen is taken up by, in pixels from its lower edge (0 = nothing), so toasts and undo bars stay clear of it. */
    public interface Floor { int floor(); }

    /** How long a short message stays up: 1.8 seconds, or 65ms a letter if that is longer, at most 7 seconds. */
    static int readingTime(String s) { return Math.max(1800, Math.min(7000, s == null ? 0 : s.length() * 65)); }
}
