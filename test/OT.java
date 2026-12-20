package com.ev.folio;
import java.io.*; import java.awt.image.BufferedImage; import javax.imageio.*; import javax.imageio.stream.*; import java.awt.*;
public class OT {
  static class Img implements EpubOptimizer.Images {
    public byte[] recode(byte[] src, int maxW, int maxH, boolean jpeg, int q) {
      try {
        BufferedImage im = ImageIO.read(new ByteArrayInputStream(src)); if (im == null) return null;
        double sc = Math.min(1.0, Math.min(maxW / (double) im.getWidth(), maxH / (double) im.getHeight()));
        int w = Math.max(1, (int) Math.round(im.getWidth() * sc)), h = Math.max(1, (int) Math.round(im.getHeight() * sc));
        BufferedImage o = new BufferedImage(w, h, jpeg ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = o.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        if (jpeg) { g.setColor(Color.WHITE); g.fillRect(0, 0, w, h); }
        g.drawImage(im, 0, 0, w, h, null); g.dispose();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (jpeg) { ImageWriter wr = ImageIO.getImageWritersByFormatName("jpeg").next(); ImageWriteParam pa = wr.getDefaultWriteParam(); pa.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); pa.setCompressionQuality(q / 100f);
          wr.setOutput(new MemoryCacheImageOutputStream(bo)); wr.write(null, new IIOImage(o, null, null), pa); wr.dispose(); }
        else ImageIO.write(o, "png", bo);
        return bo.toByteArray();
      } catch (Exception e) { return null; }
    }
    public boolean usesAlpha(byte[] src) {
      try { BufferedImage im = ImageIO.read(new ByteArrayInputStream(src)); if (im == null || !im.getColorModel().hasAlpha()) return false;
        for (int y = 0; y < im.getHeight(); y += 3) for (int x = 0; x < im.getWidth(); x += 3) if ((im.getRGB(x, y) >>> 24) < 250) return true; return false;
      } catch (Exception e) { return false; }
    }
    public int[] look(byte[] src) {
      try { BufferedImage im = ImageIO.read(new ByteArrayInputStream(src)); if (im == null) return null;
        int sample = 1; while (Math.max(im.getWidth(), im.getHeight()) / (sample * 2) >= 400) sample *= 2;
        int w = im.getWidth() / sample, h = im.getHeight() / sample; int[] px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = im.getRGB(x * sample, y * sample);
        return EpubTune.look(px);
      } catch (Exception e) { return null; }
    }
    public int[] pixels(byte[] src, int[] wh) {
      try { BufferedImage im = ImageIO.read(new ByteArrayInputStream(src)); if (im == null) return null;
        int w = im.getWidth(), h = im.getHeight(); wh[0] = w; wh[1] = h; int[] px = new int[w * h];
        java.awt.image.ColorModel cm = im.getColorModel();
        if (cm.getColorSpace().getType() == java.awt.color.ColorSpace.TYPE_GRAY && !(cm instanceof java.awt.image.IndexColorModel)) {
          // ImageIO's grey is linear light and getRGB would brighten it: read the stored levels as a phone does
          java.awt.image.Raster r = im.getRaster(); int bands = r.getNumBands();
          int gmax = (1 << cm.getComponentSize(0)) - 1, amax = bands > 1 ? (1 << cm.getComponentSize(1)) - 1 : 1;
          int[] row = new int[w * bands];
          for (int y = 0; y < h; y++) {
            r.getPixels(0, y, w, 1, row);
            for (int x = 0; x < w; x++) {
              int g = row[x * bands] * 255 / gmax, al = bands > 1 ? row[x * bands + 1] * 255 / amax : 255;
              px[y * w + x] = (al << 24) | (g << 16) | (g << 8) | g;
            }
          }
          return px;
        }
        im.getRGB(0, 0, w, h, px, 0, w);
        return px;
      } catch (Exception e) { return null; }
    }
  }
  public static void main(String[] a) throws Exception {
    File in = new File(a[0]), out = new File(a[1]);
    EpubOptimizer.Options o = new EpubOptimizer.Options(); o.fileName = a.length > 2 ? a[2] : in.getName(); o.force = a.length > 3;
    long t = System.currentTimeMillis();
    EpubOptimizer.Report r = EpubOptimizer.run(in, out, o, new Img());
    System.out.println("== " + in.getName() + " (" + (System.currentTimeMillis() - t) + " ms) changed=" + r.changed);
    for (String l : r.lines()) System.out.println("   " + l);
    if (!r.pages.isEmpty()) System.out.println("   pages: " + r.pages);
  }
}
