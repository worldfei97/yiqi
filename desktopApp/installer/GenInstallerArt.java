import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Generates 24-bit BMP artwork for the Yiqi Windows MSI wizard:
 * - dialog.bmp (493x312): welcome/finish artwork
 * - banner.bmp (493x58): top header banner
 */
public class GenInstallerArt {
    private static final double[] CHECK = {240, 578, 400, 720, 490, 650, 600, 520, 758, 504};
    private static final double DOT_X = 690, DOT_Y = 414, DOT_R = 62;
    private static final double STROKE = 90, CORNER = 232;
    private static final Color BRAND_TOP = new Color(0x4F83F2);
    private static final Color BRAND_BOTTOM = new Color(0x3B66DC);
    private static final Color DOT_GOLD = new Color(0xF2C94C);

    private static void paintLogo(Graphics2D g, double x, double y, double size, boolean shadow) {
        double arc = size * (CORNER * 2 / 1024.0);
        if (shadow) {
            g.setColor(new Color(0x16, 0x2B, 0x6B, 52));
            g.fill(new RoundRectangle2D.Double(x, y + size * 0.08, size, size, arc, arc));
        }
        Graphics2D ig = (Graphics2D) g.create();
        ig.translate(x, y);
        ig.scale(size / 1024.0, size / 1024.0);
        ig.setPaint(new GradientPaint(0, 0, new Color(0x5E91FA), 0, 1024, new Color(0x3962D6)));
        ig.fill(new RoundRectangle2D.Double(0, 0, 1024, 1024, CORNER * 2, CORNER * 2));
        ig.setColor(new Color(255, 255, 255, 64));
        ig.setStroke(new BasicStroke(22f));
        ig.draw(new RoundRectangle2D.Double(11, 11, 1002, 1002, CORNER * 2 - 14, CORNER * 2 - 14));
        Path2D path = new Path2D.Double();
        path.moveTo(CHECK[0], CHECK[1]);
        path.lineTo(CHECK[2], CHECK[3]);
        path.curveTo(CHECK[4], CHECK[5], CHECK[6], CHECK[7], CHECK[8], CHECK[9]);
        ig.setColor(Color.WHITE);
        ig.setStroke(new BasicStroke((float) STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        ig.draw(path);
        ig.setColor(DOT_GOLD);
        ig.fill(new Ellipse2D.Double(DOT_X - DOT_R, DOT_Y - DOT_R, DOT_R * 2, DOT_R * 2));
        ig.dispose();
    }

    private static BufferedImage scaleDown(BufferedImage src, int w, int h) {
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    private static BufferedImage buildDialogBmp(String version) {
        int s = 2;
        int w = 493 * s, h = 312 * s, leftW = 164 * s;
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);

        g.setPaint(new GradientPaint(0, 0, new Color(0x5B8DF8), leftW, h, new Color(0x3660D4)));
        g.fillRect(0, 0, leftW, h);

        Graphics2D deco = (Graphics2D) g.create();
        deco.clipRect(0, 0, leftW, h);
        deco.setColor(new Color(255, 255, 255, 22));
        deco.fill(new Ellipse2D.Double(-50 * s, -40 * s, 180 * s, 180 * s));
        deco.setColor(new Color(255, 255, 255, 16));
        deco.fill(new Ellipse2D.Double(40 * s, 210 * s, 185 * s, 185 * s));
        deco.setColor(new Color(0xF2, 0xC9, 0x4C, 30));
        deco.fill(new Ellipse2D.Double(104 * s, 34 * s, 84 * s, 84 * s));
        deco.dispose();

        double logoSize = 78 * s;
        paintLogo(g, (leftW - logoSize) / 2.0, 74 * s, logoSize, true);

        g.setColor(Color.WHITE);
        g.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 24 * s));
        FontMetrics fmTitle = g.getFontMetrics();
        String appName = "\u610f\u6816";
        g.drawString(appName, (leftW - fmTitle.stringWidth(appName)) / 2, 188 * s);

        g.setColor(new Color(255, 255, 255, 215));
        g.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 12 * s));
        FontMetrics fmSub = g.getFontMetrics();
        String slogan = "\u610f\u6709\u6240\u6816\uff0c\u884c\u6709\u6240\u5f52"; // 意有所栖，行有所归
        g.drawString(slogan, (leftW - fmSub.stringWidth(slogan)) / 2, 212 * s);

        String ver = "v" + version;
        g.setFont(new Font("Segoe UI", Font.PLAIN, 10 * s));
        FontMetrics fmVer = g.getFontMetrics();
        int pw = fmVer.stringWidth(ver) + 20 * s;
        int ph = 20 * s;
        int px = (leftW - pw) / 2;
        int py = 264 * s;
        g.setColor(new Color(255, 255, 255, 34));
        g.fill(new RoundRectangle2D.Double(px, py, pw, ph, ph, ph));
        g.setColor(new Color(255, 255, 255, 220));
        g.drawString(ver, px + (pw - fmVer.stringWidth(ver)) / 2, py + 14 * s);

        g.setColor(new Color(0xE2E8F5));
        g.fillRect(leftW, 0, s, h);
        g.dispose();
        return scaleDown(canvas, 493, 312);
    }

    private static BufferedImage buildBannerBmp() {
        int s = 2;
        int w = 493 * s, h = 58 * s;
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setPaint(new GradientPaint(0, 0, BRAND_TOP, w, 0, BRAND_BOTTOM));
        g.fillRect(0, 0, w, 3 * s);
        g.setColor(new Color(0xE4E9F2));
        g.fillRect(0, h - s, w, s);

        double logoSize = 36 * s;
        paintLogo(g, w - logoSize - 14 * s, (h - logoSize) / 2.0 + s, logoSize, false);
        g.dispose();
        return scaleDown(canvas, 493, 58);
    }

    public static void main(String[] args) throws Exception {
        File outDir = new File(args.length > 0 ? args[0] : "build/installer");
        String version = args.length > 1 ? args[1] : "0.2.0";
        outDir.mkdirs();
        BufferedImage dialog = buildDialogBmp(version);
        BufferedImage banner = buildBannerBmp();
        ImageIO.write(dialog, "bmp", new File(outDir, "dialog.bmp"));
        ImageIO.write(banner, "bmp", new File(outDir, "banner.bmp"));
        if (args.length > 2 && "--preview".equals(args[2])) {
            ImageIO.write(dialog, "png", new File(outDir, "dialog-preview.png"));
            ImageIO.write(banner, "png", new File(outDir, "banner-preview.png"));
        }
        System.out.println("Generated installer art in " + outDir.getAbsolutePath());
    }
}
