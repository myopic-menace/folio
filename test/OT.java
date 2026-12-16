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
