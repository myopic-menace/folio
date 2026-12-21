package com.ev.folio;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Line icons drawn in code on a 24-unit grid. */
public class Ic extends Drawable {
    public static final int BACK = 1, PLUS = 2, SEARCH = 3, TOC = 4, BOOKMARK = 5, BOOKMARK_ON = 6, TEXT = 7,
            CLOSE = 8, MOON = 9, MORE = 10, TRASH = 11, CHECK = 12, SORT = 13, BOOK = 14, NOTE = 15, PDF = 16, UNDO = 17, FOLDER = 18, GEAR = 19, REFRESH = 20, EYE = 21, CHEVRON = 22, EDIT = 23, LAYERS = 24, STAR = 25, STAR_ON = 26, UP = 27, DOWN = 28, EYE_OFF = 29, SEARCH_DOC = 30, HIGHLIGHT = 31, SUN = 32, ROTATE = 33, CROP = 34, BACKUP = 35, LIST = 36, SPARK = 37, MINUS = 38, COPY = 39;

    final int type;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path path = new Path();

    public Ic(int type, int color) {
        this.type = type;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setColor(int c) { p.setColor(c); invalidateSelf(); }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 24f;
        c.save();
        c.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2);
        c.scale(s, s);
        p.setStrokeWidth(2.1f * 24f / 22f);   // Duskfall: 2.1 at 22dp
        p.setStyle(Paint.Style.STROKE);
        path.reset();
        switch (type) {
            case BACK: path.moveTo(15, 5); path.lineTo(8, 12); path.lineTo(15, 19); break;
            case PLUS: path.moveTo(12, 5); path.lineTo(12, 19); path.moveTo(5, 12); path.lineTo(19, 12); break;
            case SEARCH: c.drawCircle(10.5f, 10.5f, 6, p); path.moveTo(15, 15); path.lineTo(20, 20); break;
            case TOC:
                for (int i = 0; i < 3; i++) { float y = 7 + i * 5; c.drawCircle(5, y, .6f, p); path.moveTo(9, y); path.lineTo(20, y); }
                break;
            case BOOKMARK_ON:
                p.setStyle(Paint.Style.FILL_AND_STROKE);
            case BOOKMARK:
                path.moveTo(7, 4); path.lineTo(17, 4); path.lineTo(17, 20); path.lineTo(12, 16); path.lineTo(7, 20); path.close(); break;
            case TEXT: {
                Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
                t.setColor(p.getColor());
                t.setTypeface(Typeface.create("serif", Typeface.NORMAL));
                t.setTextSize(17);
                c.drawText("A", 2, 19, t);
                t.setTextSize(12.5f);
                c.drawText("a", 13.5f, 19, t);
                break;
            }
            case CLOSE: path.moveTo(6, 6); path.lineTo(18, 18); path.moveTo(18, 6); path.lineTo(6, 18); break;
            case MOON:
                path.addCircle(12, 12, 8, Path.Direction.CW);
                Path cut = new Path(); cut.addCircle(16, 8, 7, Path.Direction.CW);
                path.op(cut, Path.Op.DIFFERENCE);
                break;
            case MORE:
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(6, 12, 1.6f, p); c.drawCircle(12, 12, 1.6f, p); c.drawCircle(18, 12, 1.6f, p);
                break;
            case TRASH:
                path.moveTo(4, 7); path.lineTo(20, 7); path.moveTo(9, 7); path.lineTo(9, 4.5f); path.lineTo(15, 4.5f); path.lineTo(15, 7);
                path.moveTo(6, 7); path.lineTo(7, 20); path.lineTo(17, 20); path.lineTo(18, 7);
                break;
            case CHECK: path.moveTo(5, 12.5f); path.lineTo(10, 17); path.lineTo(19, 7); break;
            case SORT: path.moveTo(4, 7); path.lineTo(20, 7); path.moveTo(7, 12); path.lineTo(17, 12); path.moveTo(10, 17); path.lineTo(14, 17); break;
            case BOOK:
                path.moveTo(12, 6); path.cubicTo(9, 4, 6, 4, 3, 5); path.lineTo(3, 19); path.cubicTo(6, 18, 9, 18, 12, 20);
                path.cubicTo(15, 18, 18, 18, 21, 19); path.lineTo(21, 5); path.cubicTo(18, 4, 15, 4, 12, 6); path.lineTo(12, 20);
                break;
            case NOTE:
                path.moveTo(6, 3); path.lineTo(14, 3); path.lineTo(19, 8); path.lineTo(19, 21); path.lineTo(6, 21); path.close();
                path.moveTo(14, 3); path.lineTo(14, 8); path.lineTo(19, 8);
                path.moveTo(9, 13); path.lineTo(16, 13); path.moveTo(9, 17); path.lineTo(14, 17);
                break;
            case PDF:
                path.moveTo(6, 3); path.lineTo(14, 3); path.lineTo(19, 8); path.lineTo(19, 21); path.lineTo(6, 21); path.close();
                path.moveTo(14, 3); path.lineTo(14, 8); path.lineTo(19, 8);
                break;
            case FOLDER:
                path.moveTo(3, 7); path.cubicTo(3, 5.9f, 3.9f, 5, 5, 5); path.lineTo(9.5f, 5); path.lineTo(11.5f, 7.5f); path.lineTo(19, 7.5f);
                path.cubicTo(20.1f, 7.5f, 21, 8.4f, 21, 9.5f); path.lineTo(21, 17); path.cubicTo(21, 18.1f, 20.1f, 19, 19, 19);
                path.lineTo(5, 19); path.cubicTo(3.9f, 19, 3, 18.1f, 3, 17); path.close();
                break;
            case GEAR: {
                c.drawCircle(12, 12, 3, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * 2 * i / 8;
                    path.moveTo((float) (12 + Math.cos(a) * 6.2), (float) (12 + Math.sin(a) * 6.2));
                    path.lineTo((float) (12 + Math.cos(a) * 8.6), (float) (12 + Math.sin(a) * 8.6));
                }
                c.drawCircle(12, 12, 6.2f, p);
                break;
            }
            case REFRESH:
                path.addArc(new RectF(4.5f, 4.5f, 19.5f, 19.5f), 0, 312); path.lineTo(19.5f, 8.7f);
                path.moveTo(19.5f, 4.2f); path.lineTo(19.5f, 8.7f); path.lineTo(15, 8.7f);
                break;
            case EYE:
                path.moveTo(2.5f, 12); path.cubicTo(5, 7, 8.5f, 5.5f, 12, 5.5f); path.cubicTo(15.5f, 5.5f, 19, 7, 21.5f, 12);
                path.cubicTo(19, 17, 15.5f, 18.5f, 12, 18.5f); path.cubicTo(8.5f, 18.5f, 5, 17, 2.5f, 12); path.close();
                c.drawCircle(12, 12, 3, p);
                break;
            case EDIT:
                path.moveTo(4, 20); path.lineTo(4.6f, 16.4f); path.lineTo(15.5f, 5.5f); path.lineTo(18.5f, 8.5f); path.lineTo(7.6f, 19.4f); path.close();
                path.moveTo(13.5f, 7.5f); path.lineTo(16.5f, 10.5f);
                break;
            case LAYERS:
                path.moveTo(12, 4); path.lineTo(21, 8.5f); path.lineTo(12, 13); path.lineTo(3, 8.5f); path.close();
                path.moveTo(3, 12.5f); path.lineTo(12, 17); path.lineTo(21, 12.5f);
                path.moveTo(3, 16.5f); path.lineTo(12, 21); path.lineTo(21, 16.5f);
                break;
            case SPARK: {
                float[] pts = {12, 2.8f, 14.1f, 9.9f, 21.2f, 12, 14.1f, 14.1f, 12, 21.2f, 9.9f, 14.1f, 2.8f, 12, 9.9f, 9.9f};
                for (int i = 0; i < pts.length; i += 2) { if (i == 0) path.moveTo(pts[i], pts[i + 1]); else path.lineTo(pts[i], pts[i + 1]); }
                path.close();
                break;
            }
            case STAR_ON:
                p.setStyle(Paint.Style.FILL_AND_STROKE);
            case STAR:
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / 5;
                    float r = i % 2 == 0 ? 8.5f : 3.8f;
                    float x = (float) (12 + Math.cos(a) * r), y = (float) (12.6f + Math.sin(a) * r);
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                break;
            case UP: path.moveTo(6, 15); path.lineTo(12, 9); path.lineTo(18, 15); break;
            case MINUS: path.moveTo(5, 12); path.lineTo(19, 12); break;
            case DOWN: path.moveTo(6, 9); path.lineTo(12, 15); path.lineTo(18, 9); break;
            case EYE_OFF:
                path.moveTo(2.5f, 12); path.cubicTo(5, 7, 8.5f, 5.5f, 12, 5.5f); path.cubicTo(15.5f, 5.5f, 19, 7, 21.5f, 12);
                path.cubicTo(19, 17, 15.5f, 18.5f, 12, 18.5f); path.cubicTo(8.5f, 18.5f, 5, 17, 2.5f, 12); path.close();
                path.moveTo(4, 4); path.lineTo(20, 20);
                break;
            case SEARCH_DOC:
                c.drawCircle(10.5f, 10.5f, 6, p); path.moveTo(15, 15); path.lineTo(20, 20);
                path.moveTo(8, 9); path.lineTo(13, 9); path.moveTo(8, 12); path.lineTo(11.5f, 12);
                break;
            case HIGHLIGHT:
                path.moveTo(5, 19); path.lineTo(19, 19);
                path.moveTo(8, 15); path.lineTo(9, 11); path.lineTo(16, 4); path.lineTo(19, 7); path.lineTo(12, 14); path.close();
                break;
            case SUN:
                c.drawCircle(12, 12, 4, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * 2 * i / 8;
                    path.moveTo((float) (12 + Math.cos(a) * 7), (float) (12 + Math.sin(a) * 7));
                    path.lineTo((float) (12 + Math.cos(a) * 9), (float) (12 + Math.sin(a) * 9));
                }
                break;
            case ROTATE:
                path.addRoundRect(new RectF(7, 3, 17, 21), 2, 2, Path.Direction.CW);
                path.moveTo(10.5f, 18); path.lineTo(13.5f, 18);
                break;
            case CROP:
                path.moveTo(6, 3); path.lineTo(6, 18); path.lineTo(21, 18);
                path.moveTo(3, 6); path.lineTo(18, 6); path.lineTo(18, 21);
                break;
            case BACKUP:
                path.moveTo(7, 18); path.cubicTo(4, 18, 3, 16, 3, 14); path.cubicTo(3, 11.5f, 5, 10, 7, 10.2f);
                path.cubicTo(7.8f, 7, 10, 5.5f, 12.5f, 5.5f); path.cubicTo(16, 5.5f, 18, 8, 18, 11); path.cubicTo(20, 11.2f, 21, 13, 21, 14.5f);
                path.cubicTo(21, 16.5f, 19.5f, 18, 17, 18);
                path.moveTo(12, 19.5f); path.lineTo(12, 11.5f); path.moveTo(9.5f, 14); path.lineTo(12, 11.5f); path.lineTo(14.5f, 14);
                break;
            case LIST:
                path.moveTo(4, 7); path.lineTo(20, 7); path.moveTo(4, 12); path.lineTo(20, 12); path.moveTo(4, 17); path.lineTo(14, 17);
                break;
            case COPY:
                path.addRoundRect(new RectF(9, 9, 20, 20), 2, 2, Path.Direction.CW);
                path.moveTo(5.8f, 15); path.cubicTo(4.8f, 15, 4, 14.2f, 4, 13.2f); path.lineTo(4, 5.8f); path.cubicTo(4, 4.8f, 4.8f, 4, 5.8f, 4);
                path.lineTo(13.2f, 4); path.cubicTo(14.2f, 4, 15, 4.8f, 15, 5.8f);
                break;
            case CHEVRON: path.moveTo(9, 6); path.lineTo(15, 12); path.lineTo(9, 18); break;
            case UNDO: path.moveTo(9, 6); path.lineTo(4, 11); path.lineTo(9, 16); path.moveTo(4, 11); path.lineTo(15, 11); path.cubicTo(18, 11, 20, 13, 20, 16); path.lineTo(20, 18); break;
        }
        c.drawPath(path, p);
        c.restore();
    }

    @Override public int getIntrinsicWidth() { return -1; }
    @Override public int getIntrinsicHeight() { return -1; }
    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
