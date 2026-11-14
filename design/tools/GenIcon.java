import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * 意栖图标生成器：与 design/icon.svg 同一几何，产出桌面端资源。
 * 用法：java GenIcon <仓库根目录>
 * 产物：desktopApp/icons/yiqi.ico（16/24/32/48/64/256，未压缩 32bpp DIB，注意字节序 B,G,R,A）、
 *       desktopApp/src/main/resources/icon/{icon-64,tray-32}.png、design/icon-512.png（预览，不入仓）。
 */
public class GenIcon {
    // —— 几何（1024 设计坐标，与 design/icon.svg 一致，改动需同步 SVG 与 Android 矢量）——
    static final double[] CHECK = {240, 578, 400, 720, 490, 650, 600, 520, 758, 504}; // M L C
    static final double DOT_X = 690, DOT_Y = 414, DOT_R = 62;
    static final double STROKE = 90, CORNER = 232;
    static final Color BG_TOP = new Color(0x4F83F2), BG_BOTTOM = new Color(0x3E68DE);
    static final Color YELLOW = new Color(0xF2C94C);

    static BufferedImage render(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 1024.0, size / 1024.0);
        g.setPaint(new GradientPaint(0, 0, BG_TOP, 0, 1024, BG_BOTTOM));
        g.fill(new RoundRectangle2D.Double(0, 0, 1024, 1024, CORNER * 2, CORNER * 2));
        Path2D check = new Path2D.Double();
        check.moveTo(CHECK[0], CHECK[1]);
        check.lineTo(CHECK[2], CHECK[3]);
        check.curveTo(CHECK[4], CHECK[5], CHECK[6], CHECK[7], CHECK[8], CHECK[9]);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke((float) STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(check);
        g.setColor(YELLOW);
        g.fill(new Ellipse2D.Double(DOT_X - DOT_R, DOT_Y - DOT_R, DOT_R * 2, DOT_R * 2));
        g.dispose();
        return img;
    }

    /** 单张位图编码成 32bpp DIB（BITMAPINFOHEADER + 自底向上 BGRA + 全零 AND 掩码）。 */
    static byte[] encodeDib(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        int andRow = ((w + 31) / 32) * 4;
        int xorLen = w * 4 * h, andLen = andRow * h;
        ByteBuffer buf = ByteBuffer.allocate(40 + xorLen + andLen).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(40).putInt(w).putInt(h * 2).putShort((short) 1).putShort((short) 32)
                .putInt(0).putInt(xorLen + andLen).putInt(0).putInt(0).putInt(0).putInt(0);
        for (int y = h - 1; y >= 0; y--) {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                // p 是 ARGB；DIB 32bpp 小端要求字节序 B,G,R,A
                buf.put((byte) p).put((byte) (p >> 8)).put((byte) (p >> 16)).put((byte) (p >>> 24));
            }
        }
        for (int i = 0; i < andLen; i++) buf.put((byte) 0);
        return buf.array();
    }

    static byte[] encodePng(BufferedImage img) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** ICO 条目：全部用未压缩 32bpp DIB——jpackage/WiX/Explorer/.NET 兼容最稳。 */
    static void writeIco(File out, int[] sizes) throws Exception {
        List<Integer> allSizes = new ArrayList<>();
        List<byte[]> datas = new ArrayList<>();
        for (int s : sizes) { allSizes.add(s); datas.add(encodeDib(render(s))); }
        int count = allSizes.size();
        int offset = 6 + 16 * count;
        ByteBuffer dir = ByteBuffer.allocate(offset).order(ByteOrder.LITTLE_ENDIAN);
        dir.putShort((short) 0).putShort((short) 1).putShort((short) count);
        for (int i = 0; i < count; i++) {
            int s = allSizes.get(i);
            dir.put((byte) (s >= 256 ? 0 : s)).put((byte) (s >= 256 ? 0 : s)).put((byte) 0).put((byte) 0)
                    .putShort((short) 1).putShort((short) 32)
                    .putInt(datas.get(i).length).putInt(offset);
            offset += datas.get(i).length;
        }
        try (FileOutputStream f = new FileOutputStream(out)) {
            f.write(dir.array());
            for (byte[] d : datas) f.write(d);
        }
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args.length > 0 ? args[0] : ".");
        File resIcon = new File(root, "desktopApp/src/main/resources/icon");
        File icoDir = new File(root, "desktopApp/icons");
        resIcon.mkdirs();
        icoDir.mkdirs();
        ImageIO.write(render(64), "png", new File(resIcon, "icon-64.png"));
        ImageIO.write(render(32), "png", new File(resIcon, "tray-32.png"));
        ImageIO.write(render(512), "png", new File(root, "design/icon-512.png"));
        writeIco(new File(icoDir, "yiqi.ico"), new int[]{16, 24, 32, 48, 64, 256});
        System.out.println("yiqi icon assets generated: icons/yiqi.ico + resources/icon/*.png");
    }
}
