import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Deterministic high-resolution (1600x1000) screenshot generator for Equiliser DSP v2.3.0.
 * Uses real RBJ Peaking & Low-Shelf Biquad magnitude math and anti-aliased Java2D Graphics2D
 * to produce crisp documentation UI captures in docs/screenshots/01.png .. 10.png.
 */
public class GenerateScreenshots {

    private static final int W = 1600;
    private static final int H = 1000;
    private static final double[] ISO_HZ = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    private static final String[] ISO_SHORT = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

    private static Font fSansReg;
    private static Font fSansBold;
    private static Font fMono;

    public static void main(String[] args) throws Exception {
        loadFonts();
        File outDir = new File("docs/screenshots");
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new IllegalStateException("Could not create docs/screenshots");
        }

        render01MacMainAmoled(new File(outDir, "01.png"));
        render02MacMenuBarPopover(new File(outDir, "02.png"));
        render03MacThemesFrosted(new File(outDir, "03.png"));
        render04MacVisualizerCyberpunk(new File(outDir, "04.png"));
        render05MacSettingsAutoLaunch(new File(outDir, "05.png"));
        render06SafariExtensionPopup(new File(outDir, "06.png"));
        render07AndroidMainPresets(new File(outDir, "07.png"));
        render08AndroidThemesVisualizer(new File(outDir, "08.png"));
        render09AndroidEdgeLighting(new File(outDir, "09.png"));
        render10AndroidSilentBattery(new File(outDir, "10.png"));

        System.out.println("Generated 10 screenshots in " + outDir.getAbsolutePath());
    }

    private static void loadFonts() throws Exception {
        String base = "/usr/share/fonts/truetype/dejavu/";
        File r = new File(base + "DejaVuSans.ttf");
        File b = new File(base + "DejaVuSans-Bold.ttf");
        File m = new File(base + "DejaVuSansMono.ttf");
        if (r.exists() && b.exists() && m.exists()) {
            fSansReg = Font.createFont(Font.TRUETYPE_FONT, r);
            fSansBold = Font.createFont(Font.TRUETYPE_FONT, b);
            fMono = Font.createFont(Font.TRUETYPE_FONT, m);
        } else {
            fSansReg = new Font(Font.SANS_SERIF, Font.PLAIN, 14);
            fSansBold = new Font(Font.SANS_SERIF, Font.BOLD, 14);
            fMono = new Font(Font.MONOSPACED, Font.PLAIN, 14);
        }
    }

    private static Font sans(float sz) { return fSansReg.deriveFont(Font.PLAIN, sz); }
    private static Font bold(float sz) { return fSansBold.deriveFont(Font.BOLD, sz); }
    private static Font mono(float sz) { return fMono.deriveFont(Font.BOLD, sz); }

    private static Graphics2D beginCanvas(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    // Real RBJ Biquad Math matching Kotlin & Swift DSP kernels
    private static double evalCompositeDb(double hz, double[] gains, double[] qs, double bassBoostPct) {
        double fs = 48000.0;
        double sum = 0.0;
        for (int i = 0; i < ISO_HZ.length; i++) {
            double gain = gains[i];
            if (Math.abs(gain) < 0.01) continue;
            double A = Math.pow(10.0, gain / 40.0);
            double w0 = 2.0 * Math.PI * ISO_HZ[i] / fs;
            double cosW0 = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * qs[i]);
            double b0 = 1.0 + alpha * A, b1 = -2.0 * cosW0, b2 = 1.0 - alpha * A;
            double a0 = 1.0 + alpha / A, a1 = -2.0 * cosW0, a2 = 1.0 - alpha / A;
            sum += evalSectionDb(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0, hz, fs);
        }
        double shelfDb = (bassBoostPct / 100.0) * 7.5;
        if (shelfDb > 0.05) {
            double A = Math.pow(10.0, shelfDb / 40.0);
            double w0 = 2.0 * Math.PI * 85.0 / fs;
            double cosW0 = Math.cos(w0);
            double twoSqrt = 2.0 * Math.sqrt(A) * (Math.sin(w0) / (2.0 * 0.72));
            double b0 = A * ((A + 1) - (A - 1) * cosW0 + twoSqrt);
            double b1 = 2 * A * ((A - 1) - (A + 1) * cosW0);
            double b2 = A * ((A + 1) - (A - 1) * cosW0 - twoSqrt);
            double a0 = (A + 1) + (A - 1) * cosW0 + twoSqrt;
            double a1 = -2 * ((A - 1) + (A + 1) * cosW0);
            double a2 = (A + 1) + (A - 1) * cosW0 - twoSqrt;
            sum += evalSectionDb(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0, hz, fs);
        }
        return sum;
    }

    private static double evalSectionDb(double b0, double b1, double b2, double a1, double a2, double f, double fs) {
        double w = 2.0 * Math.PI * f / fs;
        double c1 = Math.cos(w), s1 = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
        double numR = b0 + b1 * c1 + b2 * c2, numI = -(b1 * s1 + b2 * s2);
        double denR = 1 + a1 * c1 + a2 * c2, denI = -(a1 * s1 + a2 * s2);
        double magSq = Math.max(1e-18, (numR * numR + numI * numI) / Math.max(1e-18, denR * denR + denI * denI));
        return 10.0 * Math.log10(magSq);
    }

    private static Color alpha(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, a)));
    }

    private static void fillRound(Graphics2D g, double x, double y, double w, double h, double r, Paint p) {
        g.setPaint(p);
        g.fill(new RoundRectangle2D.Double(x, y, w, h, r, r));
    }

    private static void drawRound(Graphics2D g, double x, double y, double w, double h, double r, Color c, float strokeW) {
        g.setColor(c);
        g.setStroke(new BasicStroke(strokeW));
        g.draw(new RoundRectangle2D.Double(x, y, w, h, r, r));
    }

    private static void drawPill(Graphics2D g, double x, double y, String text, Font font, Color fg, Color bg, Color border) {
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        double pw = fm.stringWidth(text) + 22;
        double ph = fm.getHeight() + 10;
        fillRound(g, x, y, pw, ph, ph, bg);
        if (border != null) drawRound(g, x, y, pw, ph, ph, border, 1.2f);
        g.setColor(fg);
        g.drawString(text, (float) (x + 11), (float) (y + fm.getAscent() + 5));
    }

    private static double pillWidth(Graphics2D g, String text, Font font) {
        g.setFont(font);
        return g.getFontMetrics().stringWidth(text) + 22;
    }

    private static void drawSwitch(Graphics2D g, double x, double y, boolean on, Color trackColor, Color thumbOff) {
        double w = 50, h = 28;
        fillRound(g, x, y, w, h, h, on ? trackColor : new Color(48, 56, 68));
        double tx = on ? x + w - 24 : x + 4;
        g.setColor(on ? (trackColor.getRed() + trackColor.getGreen() > 400 ? Color.BLACK : Color.WHITE) : thumbOff);
        g.fill(new Ellipse2D.Double(tx, y + 4, 20, 20));
    }

    private static void drawPowerIcon(Graphics2D g, double cx, double cy, double r, Color c) {
        g.setColor(c);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(cx - r, cy - r, r * 2, r * 2, 128, 284, Arc2D.OPEN));
        g.draw(new Line2D.Double(cx, cy - r - 1.5, cx, cy - 1));
    }

    private static void drawMacMenuBar(Graphics2D g, Color accent, boolean highlightMenuIcon) {
        g.setColor(new Color(14, 18, 26, 215));
        g.fillRect(0, 0, W, 34);
        g.setColor(new Color(255, 255, 255, 30));
        g.fillRect(0, 33, W, 1);

        // Crisp vector Apple-style rounded emblem in top-left
        g.setColor(accent);
        g.fill(new RoundRectangle2D.Double(16, 8, 18, 18, 5, 5));
        g.setColor(Color.BLACK);
        g.setFont(bold(9.5f));
        g.drawString("EQ", 18.5f, 20.5f);

        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("Equiliser DSP", 46, 22);
        g.setFont(sans(13));
        g.setColor(new Color(220, 228, 238));
        g.drawString("Engine", 162, 22);
        g.drawString("Presets", 226, 22);
        g.drawString("Themes", 296, 22);
        g.drawString("Window", 366, 22);

        // Right-side Stats-style Menu Bar items
        if (highlightMenuIcon) {
            fillRound(g, W - 280, 4, 42, 26, 8, alpha(accent, 65));
            drawRound(g, W - 280, 4, 42, 26, 8, accent, 1.3f);
        }
        // Mini waveform glyph in menu bar
        int mx = W - 270;
        g.setColor(accent);
        int[] heights = {6, 12, 16, 10, 14, 7};
        for (int i = 0; i < heights.length; i++) {
            int hh = heights[i];
            g.fillRoundRect(mx + i * 4, 17 - hh / 2, 2, hh, 2, 2);
        }

        g.setFont(mono(12));
        g.setColor(new Color(225, 232, 240));
        g.drawString("Wi-Fi", W - 222, 22);
        g.drawString("98%", W - 168, 22);
        g.drawString("Tue 4:32 PM", W - 118, 22);
    }

    private static void drawTrafficLights(Graphics2D g, double x, double y) {
        Color[] cols = {new Color(0xFF5F56), new Color(0xFFBD2E), new Color(0x27C93F)};
        for (int i = 0; i < 3; i++) {
            g.setColor(cols[i]);
            g.fill(new Ellipse2D.Double(x + i * 22, y, 13, 13));
        }
    }

    private static void drawFrequencyGraph(
        Graphics2D g, double x, double y, double w, double h,
        double[] gains, double[] qs, double bassPct,
        Color c1, Color c2, Color cardBg, Color border, boolean lightBg,
        String badgeText, int selBand
    ) {
        fillRound(g, x, y, w, h, 18, cardBg);
        drawRound(g, x, y, w, h, 18, border, 1.2f);

        g.setFont(bold(w < 580 ? 11f : 12f));
        g.setColor(lightBg ? new Color(0x42546A) : new Color(0x9BB0C4));
        String title = w < 620 ? "FREQUENCY RESPONSE" : "64-BIT vDSP REAL-TIME FREQUENCY RESPONSE (20 Hz – 20 kHz)";
        g.drawString(title, (float) (x + 18), (float) (y + 26));

        double bw = pillWidth(g, badgeText, bold(10.5f));
        drawPill(g, x + w - bw - 16, y + 10, badgeText, bold(10.5f), c2, alpha(c2, 36), alpha(c2, 120));

        double px = x + 46, py = y + 48, pw = w - 68, ph = h - 76;
        double midY = py + ph * 0.5;
        double[] dbs = {12, 6, 0, -6, -12};
        g.setFont(mono(10.5f));
        for (double db : dbs) {
            double gy = midY - (db / 15.0) * (ph * 0.45);
            g.setColor(db == 0 ? (lightBg ? new Color(0xB8C7D9) : new Color(55, 72, 92)) : (lightBg ? new Color(0xE1E9F2) : new Color(24, 34, 46)));
            g.setStroke(new BasicStroke(db == 0 ? 1.5f : 1.0f));
            g.draw(new Line2D.Double(px, gy, px + pw, gy));
            if (db == 12 || db == 0 || db == -12) {
                g.setColor(lightBg ? new Color(0x6B7F97) : new Color(0x62758A));
                String lbl = db > 0 ? "+12" : (db < 0 ? "-12" : "0dB");
                g.drawString(lbl, (float) (x + 12), (float) (gy + 4));
            }
        }

        double lnMin = Math.log(20.0), lnMax = Math.log(20000.0);
        for (int i = 0; i < ISO_HZ.length; i++) {
            double nx = (Math.log(ISO_HZ[i]) - lnMin) / (lnMax - lnMin);
            double gx = px + nx * pw;
            g.setColor(i == selBand ? alpha(c1, 80) : (lightBg ? new Color(0xE4ECF5) : new Color(22, 30, 40)));
            g.setStroke(new BasicStroke(i == selBand ? 1.6f : 0.9f));
            g.draw(new Line2D.Double(gx, py, gx, py + ph));
            g.setColor(lightBg ? new Color(0x6B7F97) : new Color(0x6C8198));
            g.drawString(ISO_SHORT[i], (float) (gx - 9), (float) (py + ph + 16));
        }

        int n = 180;
        Path2D stroke = new Path2D.Double();
        Path2D fill = new Path2D.Double();
        for (int i = 0; i < n; i++) {
            double t = (double) i / (n - 1);
            double hz = Math.exp(lnMin + t * (lnMax - lnMin));
            double db = Math.max(-14.5, Math.min(14.5, evalCompositeDb(hz, gains, qs, bassPct)));
            double gx = px + t * pw;
            double gy = midY - (db / 15.0) * (ph * 0.45);
            if (i == 0) {
                stroke.moveTo(gx, gy);
                fill.moveTo(gx, midY);
                fill.lineTo(gx, gy);
            } else {
                stroke.lineTo(gx, gy);
                fill.lineTo(gx, gy);
            }
        }
        fill.lineTo(px + pw, midY);
        fill.closePath();

        g.setPaint(new GradientPaint(0, (float) py, alpha(c1, 78), 0, (float) (py + ph), alpha(c2, 12)));
        g.fill(fill);

        g.setPaint(new GradientPaint((float) px, 0, c1, (float) (px + pw), 0, c2));
        g.setStroke(new BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(stroke);

        for (int i = 0; i < ISO_HZ.length; i++) {
            double nx = (Math.log(ISO_HZ[i]) - lnMin) / (lnMax - lnMin);
            double gx = px + nx * pw;
            double db = Math.max(-14.5, Math.min(14.5, evalCompositeDb(ISO_HZ[i], gains, qs, bassPct)));
            double gy = midY - (db / 15.0) * (ph * 0.45);
            Color nodeCol = (i < 4) ? c1 : c2;
            if (i == selBand) {
                g.setColor(alpha(nodeCol, 70));
                g.fill(new Ellipse2D.Double(gx - 10, gy - 10, 20, 20));
            }
            g.setColor(lightBg ? Color.WHITE : Color.BLACK);
            g.fill(new Ellipse2D.Double(gx - 5.5, gy - 5.5, 11, 11));
            g.setColor(nodeCol);
            g.fill(new Ellipse2D.Double(gx - 4, gy - 4, 8, 8));
        }
    }

    private static void drawFadersStrip(
        Graphics2D g, double x, double y, double w, double h,
        double[] gains, Color c1, Color c2, Color cardBg, Color elevBg, Color border, boolean lightBg, int selBand
    ) {
        fillRound(g, x, y, w, h, 18, cardBg);
        drawRound(g, x, y, w, h, 18, border, 1.2f);
        g.setFont(bold(w < 680 ? 11f : 12f));
        g.setColor(lightBg ? new Color(0x42546A) : new Color(0x9BB0C4));
        g.drawString(w < 680 ? "10-BAND PARAMETRIC EQ" : "10-BAND PARAMETRIC + GRAPHIC EQUALIZER (31 Hz – 16 kHz)", (float) (x + 18), (float) (y + 25));
        g.setFont(mono(w < 680 ? 10.5f : 11.5f));
        g.setColor(c2);
        if (w < 680) {
            g.drawString("62 Hz +3.4 dB • Q 1.05", (float) (x + w - 168), (float) (y + 25));
        } else {
            g.drawString("Selected Band: 62 Hz   Gain +3.4 dB   |   Q-BW 1.05", (float) (x + w - 375), (float) (y + 25));
        }

        double colW = (w - 36 - 9 * 10) / 10.0;
        double startX = x + 18;
        double topY = y + 40;
        double stripH = h - 54;
        for (int i = 0; i < 10; i++) {
            double cx = startX + i * (colW + 10);
            boolean sel = i == selBand;
            if (sel) {
                fillRound(g, cx, topY, colW, stripH, 12, elevBg);
                drawRound(g, cx, topY, colW, stripH, 12, alpha(c1, 110), 1.0f);
            } else {
                fillRound(g, cx, topY, colW, stripH, 12, alpha(elevBg, lightBg ? 120 : 85));
            }
            Color accent = (i < 4) ? c1 : c2;
            g.setFont(mono(11));
            g.setColor(gains[i] == 0 ? (lightBg ? new Color(0x6B7F97) : new Color(0x6C8198)) : accent);
            String gTxt = String.format("%+.1f", gains[i]);
            g.drawString(gTxt, (float) (cx + colW * 0.5 - 16), (float) (topY + 18));

            double railX = cx + colW * 0.5;
            double railY = topY + 28;
            double railH = stripH - 56;
            double centerY = railY + railH * 0.5;
            g.setColor(lightBg ? new Color(0xD2DDE8) : new Color(25, 34, 46));
            g.fill(new RoundRectangle2D.Double(railX - 3, railY, 6, railH, 6, 6));
            g.setColor(lightBg ? new Color(0x9CB0C4) : new Color(55, 74, 94));
            g.fillRect((int) (railX - 9), (int) centerY, 18, 2);

            double norm = (12.0 - gains[i]) / 24.0;
            double thumbY = railY + norm * railH;
            double topSeg = Math.min(centerY, thumbY);
            double segH = Math.max(2, Math.abs(thumbY - centerY));
            g.setColor(accent);
            g.fill(new RoundRectangle2D.Double(railX - 3, topSeg, 6, segH, 6, 6));

            if (sel) {
                g.setColor(alpha(accent, 65));
                g.fill(new Ellipse2D.Double(railX - 13, thumbY - 13, 26, 26));
            }
            g.setColor(lightBg ? Color.WHITE : Color.BLACK);
            g.fill(new Ellipse2D.Double(railX - 8, thumbY - 8, 16, 16));
            g.setColor(accent);
            g.fill(new Ellipse2D.Double(railX - 6, thumbY - 6, 12, 12));

            g.setFont(bold(11.5f));
            g.setColor(sel ? (lightBg ? new Color(0x111B27) : Color.WHITE) : (lightBg ? new Color(0x42546A) : new Color(0x8EA0B2)));
            g.drawString(ISO_SHORT[i], (float) (railX - 8), (float) (topY + stripH - 10));
        }
    }

    private static void drawVisualizerBars(Graphics2D g, double x, double y, double w, double h, Color c1, Color c2, boolean drawCanvasBox) {
        if (drawCanvasBox) {
            fillRound(g, x, y, w, h, 14, new Color(6, 9, 14));
        }
        double px = x + 12, py = y + 10, pw = w - 24, ph = h - 20;
        int bins = 32;
        double gap = 5;
        double bw = (pw - gap * (bins - 1)) / bins;
        for (int i = 0; i < bins; i++) {
            double t = (double) i / (bins - 1);
            double amp = 0.25 + 0.58 * Math.exp(-Math.pow((t - 0.14) * 3.8, 2))
                + 0.42 * Math.exp(-Math.pow((t - 0.56) * 4.5, 2))
                + 0.28 * Math.exp(-Math.pow((t - 0.85) * 5.2, 2))
                + 0.08 * Math.sin(i * 0.9);
            amp = Math.max(0.10, Math.min(0.95, amp));
            double bh = amp * ph;
            double bx = px + i * (bw + gap);
            g.setPaint(new GradientPaint(0, (float) (py + ph - bh), c1, 0, (float) (py + ph), c2));
            g.fill(new RoundRectangle2D.Double(bx, py + ph - bh, bw, bh, 4, 4));
            double peakY = py + ph - Math.min(0.98, amp + 0.06) * ph;
            g.setColor(new Color(255, 255, 255, 200));
            g.fillRect((int) bx, (int) peakY, (int) bw, 3);
        }
    }

    private static void drawCircularHalo(Graphics2D g, double x, double y, double w, double h, Color c1, Color c2) {
        fillRound(g, x, y, w, h, 14, new Color(6, 9, 14));
        double cx = x + w * 0.5, cy = y + h * 0.5;
        double baseR = Math.min(w, h) * 0.27;
        g.setColor(alpha(c1, 50));
        g.setStroke(new BasicStroke(3f));
        g.draw(new Ellipse2D.Double(cx - baseR, cy - baseR, baseR * 2, baseR * 2));
        int count = 48;
        for (int i = 0; i < count; i++) {
            double ang = (double) i / count * Math.PI * 2.0;
            double amp = 0.35 + 0.55 * Math.abs(Math.sin(i * 0.42 + 0.7)) * Math.cos(i * 0.15 + 0.4);
            double r1 = baseR + 4;
            double r2 = r1 + Math.abs(amp) * Math.min(w, h) * 0.22;
            g.setColor(i % 2 == 0 ? c1 : c2);
            g.setStroke(new BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Line2D.Double(cx + Math.cos(ang) * r1, cy + Math.sin(ang) * r1, cx + Math.cos(ang) * r2, cy + Math.sin(ang) * r2));
        }
        g.setColor(new Color(14, 20, 28));
        g.fill(new Ellipse2D.Double(cx - baseR + 6, cy - baseR + 6, (baseR - 6) * 2, (baseR - 6) * 2));
        g.setFont(bold(11));
        g.setColor(c2);
        g.drawString("60 FPS FFT", (float) (cx - 33), (float) (cy + 4));
    }

    private static void drawMacSidebar(Graphics2D g, double x, double y, double w, double h, Color sidebarBg, Color cardBg, Color border, Color c1, Color c2, boolean lightBg, int activeIdx) {
        fillRound(g, x, y, w, h, 14, sidebarBg);
        drawRound(g, x, y, w, h, 14, border, 1f);
        g.setFont(bold(14));
        g.setColor(lightBg ? new Color(0x111B27) : Color.WHITE);
        g.drawString("M-Series Presets (17)", (float) (x + 16), (float) (y + 28));

        fillRound(g, x + 14, y + 40, w - 28, 32, 9, lightBg ? Color.WHITE : new Color(255, 255, 255, 16));
        drawRound(g, x + 14, y + 40, w - 28, 32, 9, border, 1f);
        g.setFont(sans(12));
        g.setColor(lightBg ? new Color(0x6B7F97) : new Color(0x7E91A6));
        g.drawString("Search Harman, M4, 808...", (float) (x + 26), (float) (y + 60));

        String[][] presets = {
            {"M4 MacBook Air Studio Master", "Apple Silicon 4-speaker tuning"},
            {"Harman Over-Ear 2018", "Studio audiophile target curve"},
            {"AirPods Pro 2 Adaptive", "Custom AAC / Spatial balance"},
            {"Dolby Atmos Cinema Pro", "Wide sub-bass & vocal projection"},
            {"Extreme Basshead 808", "+7.5 dB punchy sub-bass shelf"},
            {"Crisp Podcast & Vocals", "Presence lift 1 kHz – 4 kHz"},
            {"Crinacle IEF Sub-Bass", "Clean neutral + tactile lows"},
            {"Electronic & EDM Festival", "Deep kick & crisp air highs"},
            {"Late Night Acoustic Warmth", "Fatigue-free midnight balance"},
            {"Studio Flat Reference", "0.0 dB bit-accurate bypass"}
        };
        double py = y + 86;
        for (int i = 0; i < presets.length; i++) {
            boolean sel = i == activeIdx;
            if (sel) {
                fillRound(g, x + 12, py, w - 24, 54, 11, alpha(c1, 36));
                drawRound(g, x + 12, py, w - 24, 54, 11, alpha(c1, 130), 1.1f);
            }
            g.setColor(sel ? c2 : alpha(c1, 50));
            g.fill(new Ellipse2D.Double(x + 22, py + 14, 8, 8));
            g.setFont(bold(12));
            g.setColor(sel ? c1 : (lightBg ? new Color(0x111B27) : new Color(0xEAF2FA)));
            g.drawString(presets[i][0], (float) (x + 38), (float) (py + 21));
            g.setFont(sans(10.5f));
            g.setColor(lightBg ? new Color(0x526478) : new Color(0x8A9BB0));
            g.drawString(presets[i][1], (float) (x + 38), (float) (py + 39));
            py += 60;
        }
        fillRound(g, x + 14, y + h - 52, (w - 36) / 2, 34, 9, alpha(c1, 30));
        fillRound(g, x + 22 + (w - 36) / 2, y + h - 52, (w - 36) / 2, 34, 9, alpha(c2, 30));
        g.setFont(bold(11));
        g.setColor(c1);
        g.drawString("Import AutoEQ", (float) (x + 24), (float) (y + h - 30));
        g.setColor(c2);
        g.drawString("Export JSON", (float) (x + 36 + (w - 36) / 2), (float) (y + h - 30));
    }

    // 1. macOS Main Equalizer UI (Pure AMOLED Pitch Black Theme)
    private static void render01MacMainAmoled(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setColor(new Color(0x030508));
        g.fillRect(0, 0, W, H);
        drawMacMenuBar(g, new Color(0x00E5FF), true);

        double wx = 44, wy = 50, ww = W - 88, wh = H - 72;
        Color c1 = new Color(0x00E5FF), c2 = new Color(0x00E676);
        Color cardBg = new Color(0x0A0E14), elev = new Color(0x121923), border = new Color(0x1E2A38);

        fillRound(g, wx, wy, ww, wh, 22, Color.BLACK);
        drawRound(g, wx, wy, ww, wh, 22, new Color(255, 255, 255, 42), 1.5f);
        drawTrafficLights(g, wx + 18, wy + 18);
        g.setFont(bold(13));
        g.setColor(new Color(0x8EA0B2));
        g.drawString("Equiliser DSP — Apple Silicon M4 Studio (Pure AMOLED Pitch Black #000000)", (float) (wx + 98), (float) (wy + 29));

        drawMacSidebar(g, wx + 18, wy + 50, 290, wh - 68, new Color(0x06090D), cardBg, border, c1, c2, false, 0);

        double dx = wx + 324, dw = ww - 344;
        // Header Card
        fillRound(g, dx, wy + 50, dw, 86, 18, cardBg);
        drawRound(g, dx, wy + 50, dw, 86, 18, border, 1.2f);
        g.setFont(bold(24));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER", (float) (dx + 20), (float) (wy + 86));
        drawPill(g, dx + 178, wy + 64, "M-SERIES vDSP ACTIVE", bold(11), c2, alpha(c2, 42), alpha(c2, 130));
        drawPill(g, dx + 365, wy + 64, "APP NAP 0.0% IDLE", bold(11), c1, alpha(c1, 36), alpha(c1, 130));
        g.setFont(sans(13));
        g.setColor(c1);
        g.drawString("MacBook Air M4 4-Speaker Array • 48 kHz   •   M4 Air Studio Master", (float) (dx + 20), (float) (wy + 118));
        drawPill(g, dx + dw - 115, wy + 72, "   DSP ON", bold(13), c1, alpha(c1, 45), c1);
        drawPowerIcon(g, dx + dw - 98, wy + 89, 6.5, c1);

        // Theme Strip
        fillRound(g, dx, wy + 150, dw, 66, 16, cardBg);
        drawRound(g, dx, wy + 150, dw, 66, 16, border, 1.1f);
        String[] themes = {"AMOLED #000", "Frosted Glass", "Cyberpunk Neon", "Studio Amber", "Clean Silver", "Custom"};
        double tx = dx + 16;
        double tw = (dw - 32 - 5 * 10) / 6.0;
        for (int i = 0; i < 6; i++) {
            boolean sel = i == 0;
            fillRound(g, tx, wy + 164, tw, 38, 10, sel ? alpha(c1, 40) : elev);
            drawRound(g, tx, wy + 164, tw, 38, 10, sel ? c1 : border, sel ? 1.5f : 1f);
            g.setFont(bold(11.5f));
            g.setColor(sel ? c1 : new Color(0xC6D4E2));
            g.drawString(themes[i], (float) (tx + 14), (float) (wy + 188));
            tx += tw + 10;
        }

        double[] gains = {3.2, 3.8, 1.5, -1.6, 0.2, 0.8, 2.4, 3.0, 2.2, 2.8};
        double[] qs = {1.10, 1.05, 1.25, 1.45, 1.41, 1.41, 1.35, 1.30, 1.41, 1.20};
        drawFrequencyGraph(g, dx, wy + 230, dw, 210, gains, qs, 18, c1, c2, cardBg, border, false, "PREAMP -2.8 dB • -0.1 dBFS SAFE", 1);
        drawFadersStrip(g, dx, wy + 454, dw, 265, gains, c1, c2, cardBg, elev, border, false, 1);

        // Bottom Visualizer Bar Preview
        fillRound(g, dx, wy + 732, dw, wh - 750, 16, cardBg);
        drawRound(g, dx, wy + 732, dw, wh - 750, 16, border, 1.1f);
        drawVisualizerBars(g, dx + 14, wy + 746, dw - 28, wh - 778, c1, c2, true);

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 2. macOS Menu Bar Popover (Stats-style Compact Controller)
    private static void render02MacMenuBarPopover(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        GradientPaint wall = new GradientPaint(0, 0, new Color(0x0B192C), W, H, new Color(0x132E3C));
        g.setPaint(wall);
        g.fillRect(0, 0, W, H);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(460, 320), 500, new float[]{0f, 1f}, new Color[]{new Color(0, 229, 255, 65), new Color(0, 0, 0, 0)}));
        g.fillRect(0, 0, W, H);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(1240, 660), 460, new float[]{0f, 1f}, new Color[]{new Color(0, 230, 150, 55), new Color(0, 0, 0, 0)}));
        g.fillRect(0, 0, W, H);

        Color c1 = new Color(0x38D4FF), c2 = new Color(0x5CE6B0);
        drawMacMenuBar(g, c1, true);

        // Background Desktop Info Badge explaining Stats Mode
        fillRound(g, 80, 120, 620, 460, 24, new Color(14, 22, 34, 210));
        drawRound(g, 80, 120, 620, 460, 24, new Color(167, 211, 255, 70), 1.4f);
        g.setFont(bold(24));
        g.setColor(Color.WHITE);
        g.drawString("macOS Stats-Style Menu Bar Controller", 112, 174);
        g.setFont(sans(15));
        g.setColor(new Color(0xB4C8DF));
        String[] lines = {
            "• Closing the Studio window (Cmd+W / Red button) automatically",
            "  calls NSApp.setActivationPolicy(.accessory) to hide the Dock icon.",
            "• Audio Engine remains silently active in the top macOS Menu Bar.",
            "• Strict App Nap drops idle CPU usage to 0.0% whenever silent.",
            "• Native SMAppService.mainApp Launch at Login supported."
        };
        for (int i = 0; i < lines.length; i++) {
            g.drawString(lines[i], 112, 224 + i * 32);
        }
        fillRound(g, 112, 412, 556, 130, 16, new Color(10, 16, 26, 200));
        drawRound(g, 112, 412, 556, 130, 16, alpha(c2, 100), 1.2f);
        g.setFont(bold(13));
        g.setColor(c2);
        g.drawString("ACTIVITY MONITOR — ENERGY & BACKGROUND STATUS", 134, 444);
        g.setFont(mono(14));
        g.setColor(Color.WHITE);
        g.drawString("CPU % (Idle) :  0.0 %   |   App Nap : Yes", 134, 478);
        g.drawString("Energy Impact:  0.0     |   Dock Icon : Hidden", 134, 508);

        // Stats-Style Floating Popover under Menu Bar icon
        double px = 860, py = 48, pw = 620, ph = 800;
        fillRound(g, px + 8, py + 10, pw, ph, 22, new Color(0, 0, 0, 120));
        fillRound(g, px, py, pw, ph, 22, new Color(18, 28, 42, 240));
        drawRound(g, px, py, pw, ph, 22, new Color(180, 220, 255, 85), 1.5f);

        // Little popover arrow at top
        Polygon tri = new Polygon(new int[]{(int) (W - 246), (int) (W - 258), (int) (W - 234)}, new int[]{36, 48, 48}, 3);
        g.setColor(new Color(18, 28, 42, 240));
        g.fill(tri);

        g.setFont(bold(22));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER DSP", (float) (px + 28), (float) (py + 46));
        g.setFont(sans(14));
        g.setColor(new Color(0x9BB2CA));
        g.drawString("MacBook Air M4 4-Speaker Array • 48 kHz", (float) (px + 28), (float) (py + 70));
        drawPill(g, px + pw - 150, py + 24, "0.0% IDLE", bold(13), c2, alpha(c2, 42), alpha(c2, 140));

        // Master toggle card
        fillRound(g, px + 24, py + 94, pw - 48, 60, 14, new Color(255, 255, 255, 14));
        g.setFont(bold(16));
        g.setColor(Color.WHITE);
        g.drawString("Master DSP Equalizer Active", (float) (px + 42), (float) (py + 130));
        drawSwitch(g, px + pw - 96, py + 110, true, c2, Color.GRAY);

        // Mini Curve & Live Meter in Popover
        double[] gains = {3.2, 3.8, 1.5, -1.6, 0.2, 0.8, 2.4, 3.0, 2.2, 2.8};
        double[] qs = {1.1, 1.05, 1.25, 1.45, 1.41, 1.41, 1.35, 1.3, 1.41, 1.2};
        drawFrequencyGraph(g, px + 24, py + 170, pw - 48, 195, gains, qs, 18, c1, c2, new Color(10, 16, 26), new Color(255, 255, 255, 32), false, "M4 AIR MASTER", 1);

        // Quick Preset Pills
        g.setFont(bold(12));
        g.setColor(new Color(0x9BB2CA));
        g.drawString("QUICK AUDIOPHILE PRESETS", (float) (px + 26), (float) (py + 392));
        String[] qp = {"M4 Studio", "Harman 2018", "AirPods Pro 2", "Basshead 808"};
        double qx = px + 24;
        for (int i = 0; i < qp.length; i++) {
            boolean sel = i == 0;
            drawPill(g, qx, py + 404, qp[i], bold(12.5f), sel ? c1 : Color.WHITE, sel ? alpha(c1, 45) : new Color(255, 255, 255, 16), sel ? c1 : new Color(255, 255, 255, 36));
            qx += pillWidth(g, qp[i], bold(12.5f)) + 10;
        }

        // Theme Row
        fillRound(g, px + 24, py + 462, pw - 48, 54, 14, new Color(255, 255, 255, 14));
        g.setFont(bold(14));
        g.setColor(new Color(0xC2D4E8));
        g.drawString("Background Theme", (float) (px + 42), (float) (py + 494));
        drawPill(g, px + pw - 235, py + 474, "Frosted Glass ▾", bold(12.5f), c1, alpha(c1, 36), alpha(c1, 120));

        // Stats toggles
        fillRound(g, px + 24, py + 532, pw - 48, 128, 14, new Color(255, 255, 255, 14));
        g.setFont(bold(15));
        g.setColor(Color.WHITE);
        g.drawString("Keep running in Menu Bar", (float) (px + 42), (float) (py + 568));
        g.setFont(sans(12));
        g.setColor(new Color(0x90A6BE));
        g.drawString("Hide Dock icon when main window closes", (float) (px + 42), (float) (py + 588));
        drawSwitch(g, px + pw - 96, py + 550, true, c1, Color.GRAY);

        g.setColor(new Color(255, 255, 255, 22));
        g.fillRect((int) (px + 42), (int) (py + 602), (int) (pw - 84), 1);

        g.setFont(bold(15));
        g.setColor(Color.WHITE);
        g.drawString("Launch at Login (SMAppService.mainApp)", (float) (px + 42), (float) (py + 634));
        drawSwitch(g, px + pw - 96, py + 615, true, c2, Color.GRAY);

        // Bottom CTA Buttons
        fillRound(g, px + 24, py + 694, pw - 190, 52, 14, c1);
        g.setFont(bold(16));
        g.setColor(Color.BLACK);
        g.drawString("Open Full Equiliser Studio", (float) (px + 115), (float) (py + 726));

        fillRound(g, px + pw - 150, py + 694, 126, 52, 14, new Color(255, 255, 255, 18));
        drawRound(g, px + pw - 150, py + 694, 126, 52, 14, new Color(255, 255, 255, 45), 1f);
        g.setColor(Color.WHITE);
        g.drawString("Quit", (float) (px + pw - 104), (float) (py + 726));

        // macOS Dock preview under accessory activation policy
        double dockW = 540, dockH = 68;
        double dx = (W - dockW) / 2, dy = H - 82;
        fillRound(g, dx, dy, dockW, dockH, 22, new Color(255, 255, 255, 34));
        drawRound(g, dx, dy, dockW, dockH, 22, new Color(255, 255, 255, 65), 1.2f);
        Color[] dockCols = {new Color(0x007AFF), new Color(0xFF3B30), new Color(0x34C759), new Color(0xAF52DE), new Color(0xFF9500), new Color(0x5AC8FA), new Color(0x8E8E93)};
        for (int i = 0; i < dockCols.length; i++) {
            fillRound(g, dx + 26 + i * 72, dy + 11, 46, 46, 12, dockCols[i]);
        }
        g.setFont(bold(11.5f));
        g.setColor(new Color(0xC8DCEB));
        g.drawString("Dock Hidden Mode Active (NSApplication.ActivationPolicy.accessory)", (float) (dx + 68), (float) (dy - 10));

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 3. macOS Background Themes Switcher & Frosted Glass Theme
    private static void render03MacThemesFrosted(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        GradientPaint bg = new GradientPaint(0, 0, new Color(0x0C1E35), W, H, new Color(0x1E1238));
        g.setPaint(bg);
        g.fillRect(0, 0, W, H);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(320, 260), 420, new float[]{0f, 1f}, new Color[]{new Color(56, 212, 255, 85), new Color(0, 0, 0, 0)}));
        g.fillRect(0, 0, W, H);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(1320, 760), 480, new float[]{0f, 1f}, new Color[]{new Color(92, 230, 176, 70), new Color(0, 0, 0, 0)}));
        g.fillRect(0, 0, W, H);

        Color c1 = new Color(0x38D4FF), c2 = new Color(0x5CE6B0);
        drawMacMenuBar(g, c1, false);

        double wx = 44, wy = 50, ww = W - 88, wh = H - 72;
        Color glassSurface = new Color(22, 34, 52, 206);
        Color cardGlass = new Color(255, 255, 255, 16);
        Color borderGlass = new Color(167, 211, 255, 65);

        fillRound(g, wx, wy, ww, wh, 22, glassSurface);
        drawRound(g, wx, wy, ww, wh, 22, borderGlass, 1.5f);
        drawTrafficLights(g, wx + 18, wy + 18);
        g.setFont(bold(13));
        g.setColor(new Color(0xCDE4FF));
        g.drawString("Equiliser DSP — Frosted macOS Translucent Glass (NSVisualEffectView Behind-Window Vibrancy)", (float) (wx + 98), (float) (wy + 29));

        drawMacSidebar(g, wx + 18, wy + 50, 280, wh - 68, new Color(255, 255, 255, 10), cardGlass, borderGlass, c1, c2, false, 1);

        double dx = wx + 314, dw = ww - 334;
        // Theme Picker Panel Showcase
        fillRound(g, dx, wy + 50, dw, 252, 18, cardGlass);
        drawRound(g, dx, wy + 50, dw, 252, 18, borderGlass, 1.3f);
        g.setFont(bold(15));
        g.setColor(Color.WHITE);
        g.drawString("CUSTOM BACKGROUND THEMES & DYNAMIC ADAPTIVE PALETTES", (float) (dx + 22), (float) (wy + 82));
        drawPill(g, dx + dw - 245, wy + 60, "Active: Frosted Glass", bold(12), c1, alpha(c1, 45), c1);

        String[][] cardThemes = {
            {"Pure AMOLED", "#000000 Battery Saver", "0x000000", "0x00E5FF"},
            {"Frosted Glass", "NSVisualEffectView Blur", "0x16263A", "0x38D4FF"},
            {"Cyberpunk Neon", "Reactive Neon Gradient", "0x150C28", "0xFF2E93"},
            {"Studio Amber", "Analog Walnut / Vinyl", "0x1C140C", "0xFFB300"},
            {"Clean Light", "Daylight Studio Silver", "0xF2F5F9", "0x0066E5"},
            {"Custom Solid/Grad", "Gradient + ColorPicker", "0x0A101D", "0x00E676"}
        };
        double cw = (dw - 44 - 5 * 12) / 6.0;
        for (int i = 0; i < 6; i++) {
            double cx = dx + 22 + i * (cw + 12);
            double cy = wy + 104;
            boolean sel = i == 1;
            Color tBg = new Color(Integer.parseInt(cardThemes[i][2].substring(2), 16));
            Color tAcc = new Color(Integer.parseInt(cardThemes[i][3].substring(2), 16));
            boolean isLt = i == 4;
            fillRound(g, cx, cy, cw, 128, 14, tBg);
            drawRound(g, cx, cy, cw, 128, 14, sel ? c1 : tAcc, sel ? 2.5f : 1.2f);
            // Mini fake EQ bars inside swatch
            for (int b = 0; b < 5; b++) {
                double bh = 18 + (b % 3) * 14;
                g.setColor(tAcc);
                g.fill(new RoundRectangle2D.Double(cx + 18 + b * 24, cy + 56 - bh, 12, bh, 4, 4));
            }
            g.setFont(bold(12.5f));
            g.setColor(isLt ? new Color(0x111B27) : Color.WHITE);
            g.drawString(cardThemes[i][0], (float) (cx + 12), (float) (cy + 88));
            g.setFont(sans(10.5f));
            g.setColor(isLt ? new Color(0x42546A) : tAcc);
            g.drawString(cardThemes[i][1], (float) (cx + 12), (float) (cy + 108));
        }

        // Custom color swatches preview bar inside Theme panel
        g.setFont(bold(12));
        g.setColor(new Color(0xB8CCE2));
        g.drawString("Custom Color Pickers & Adaptive Edge Sync:", (float) (dx + 22), (float) (wy + 266));
        Color[] sw = {Color.CYAN, new Color(0x00E676), new Color(0xFF2E93), new Color(0xFFB300), new Color(0xB84DFF), new Color(0x0066E5)};
        for (int i = 0; i < sw.length; i++) {
            g.setColor(sw[i]);
            g.fill(new Ellipse2D.Double(dx + 340 + i * 34, wy + 250, 22, 22));
            drawRound(g, dx + 340 + i * 34, wy + 250, 22, 22, 22, Color.WHITE, 1.2f);
        }
        drawPill(g, dx + dw - 295, wy + 246, "Sliders & Edge Glow Auto-Synced ✓", bold(11.5f), c2, alpha(c2, 35), alpha(c2, 120));

        double[] gains = {2.5, 3.0, 0.8, -1.2, 0.0, 1.4, 2.8, 3.2, 1.8, 2.2};
        double[] qs = {1.2, 1.15, 1.3, 1.41, 1.41, 1.41, 1.35, 1.30, 1.41, 1.2};
        drawFrequencyGraph(g, dx, wy + 318, dw, 215, gains, qs, 14, c1, c2, cardGlass, borderGlass, false, "FROSTED GLASS CURVE", 2);
        drawFadersStrip(g, dx, wy + 548, dw, wh - 566, gains, c1, c2, cardGlass, new Color(255, 255, 255, 22), borderGlass, false, 2);

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 4. macOS Live Visualizer & Frequency Response Curve (Cyberpunk Neon Theme)
    private static void render04MacVisualizerCyberpunk(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        GradientPaint bg = new GradientPaint(0, 0, new Color(0x0B0518), W, H, new Color(0x1E0836));
        g.setPaint(bg);
        g.fillRect(0, 0, W, H);
        Color c1 = new Color(0xFF2E93), c2 = new Color(0x00F0FF);
        drawMacMenuBar(g, c1, false);

        double wx = 44, wy = 50, ww = W - 88, wh = H - 72;
        Color winBg = new Color(0x0D061C), cardBg = new Color(0x160C2A), elev = new Color(0x221340), border = new Color(0x52288A);
        fillRound(g, wx, wy, ww, wh, 22, winBg);
        drawRound(g, wx, wy, ww, wh, 22, c1, 2.0f);
        drawTrafficLights(g, wx + 18, wy + 18);
        g.setFont(bold(13));
        g.setColor(new Color(0xE8C8FF));
        g.drawString("Equiliser DSP — 64-Bit vDSP Frequency Curve & ProMotion 8-Mode Spectrum Visualizer (Cyberpunk Neon)", (float) (wx + 98), (float) (wy + 29));

        double cx = wx + 24, cw = ww - 48;
        double[] gains = {4.8, 5.2, 2.4, -2.0, -0.5, 1.2, 3.6, 4.4, 3.0, 4.0};
        double[] qs = {1.10, 1.05, 1.30, 1.50, 1.41, 1.41, 1.25, 1.20, 1.35, 1.15};
        drawFrequencyGraph(g, cx, wy + 52, cw, 280, gains, qs, 25, c1, c2, cardBg, border, false, "CLEAN -3.1 dB PRE • LIMITER CATCH -0.1 dBFS", 7);

        // Large Dual Visualizer Arena
        fillRound(g, cx, wy + 348, cw, 370, 18, cardBg);
        drawRound(g, cx, wy + 348, cw, 370, 18, border, 1.3f);
        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("PROMOTION 120Hz LIVE AUDIO VISUALIZER (ACCELERATE 1024-PT vDSP FFT)", (float) (cx + 22), (float) (wy + 380));
        drawPill(g, cx + cw - 220, wy + 358, "Match Theme Palette", bold(12), c2, alpha(c2, 36), c2);

        drawVisualizerBars(g, cx + 22, wy + 398, cw * 0.58 - 22, 295, c1, c2, true);
        drawCircularHalo(g, cx + cw * 0.58 + 18, wy + 398, cw * 0.42 - 40, 295, c1, c2);

        // Mode switcher strip
        fillRound(g, cx, wy + 732, cw, wh - 750, 16, elev);
        drawRound(g, cx, wy + 732, cw, wh - 750, 16, border, 1.1f);
        g.setFont(bold(13));
        g.setColor(new Color(0xC2A8E8));
        g.drawString("8 VISUALIZER STYLES:", (float) (cx + 20), (float) (wy + 784));
        String[] styles = {"Bars", "Radial Halo", "Bass Quake", "Fluid Silk", "Mirror", "Starburst", "Retro LED", "Vocal Line"};
        double sx = cx + 215;
        for (int i = 0; i < styles.length; i++) {
            boolean sel = i == 0 || i == 1;
            drawPill(g, sx, wy + 762, styles[i], bold(12.5f), sel ? c1 : Color.WHITE, sel ? alpha(c1, 45) : new Color(255, 255, 255, 16), sel ? c1 : border);
            sx += pillWidth(g, styles[i], bold(12.5f)) + 10;
        }

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 5. macOS Settings (Menu Bar Mode, SMAppService Launch at Login & App Nap)
    private static void render05MacSettingsAutoLaunch(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setPaint(new GradientPaint(0, 0, new Color(0x0E1622), W, H, new Color(0x162436)));
        g.fillRect(0, 0, W, H);
        Color c1 = new Color(0x38D4FF), c2 = new Color(0x5CE6B0);
        drawMacMenuBar(g, c1, true);

        double wx = 70, wy = 62, ww = W - 140, wh = H - 96;
        Color card = new Color(20, 30, 44, 240), border = new Color(160, 200, 245, 70);
        fillRound(g, wx, wy, ww, wh, 22, new Color(13, 19, 28, 245));
        drawRound(g, wx, wy, ww, wh, 22, border, 1.5f);
        drawTrafficLights(g, wx + 22, wy + 20);
        g.setFont(bold(15));
        g.setColor(Color.WHITE);
        g.drawString("Equiliser DSP Settings — macOS Menu Bar Lifecycle, SMAppService Auto-Launch & App Nap", (float) (wx + 105), (float) (wy + 32));

        // Left Settings Column: Stats Menu Bar + SMAppService
        double lx = wx + 28, ly = wy + 68, colW = (ww - 76) / 2.0;
        fillRound(g, lx, ly, colW, 430, 18, card);
        drawRound(g, lx, ly, colW, 430, 18, border, 1.2f);
        g.setFont(bold(14));
        g.setColor(c1);
        g.drawString("STATS-STYLE BACKGROUND & AUTO-LAUNCH", (float) (lx + 24), (float) (ly + 36));

        fillRound(g, lx + 20, ly + 56, colW - 40, 118, 14, new Color(255, 255, 255, 14));
        g.setFont(bold(17));
        g.setColor(Color.WHITE);
        g.drawString("Keep running in Menu Bar", (float) (lx + 38), (float) (ly + 92));
        g.setFont(sans(13));
        g.setColor(new Color(0x9BB2CA));
        g.drawString("Default ON. Closing the main window with Cmd+W hides the", (float) (lx + 38), (float) (ly + 118));
        g.drawString("Dock icon via .accessory policy while keeping the EQ controller alive.", (float) (lx + 38), (float) (ly + 138));
        drawSwitch(g, lx + colW - 88, ly + 72, true, c2, Color.GRAY);

        fillRound(g, lx + 20, ly + 190, colW - 40, 118, 14, new Color(255, 255, 255, 14));
        g.setFont(bold(17));
        g.setColor(Color.WHITE);
        g.drawString("Launch at Login", (float) (lx + 38), (float) (ly + 226));
        g.setFont(sans(13));
        g.setColor(new Color(0x9BB2CA));
        g.drawString("Uses native Apple SMAppService.mainApp API to start quietly", (float) (lx + 38), (float) (ly + 252));
        g.drawString("on macOS boot inside Login Items with zero daemon bloat.", (float) (lx + 38), (float) (ly + 272));
        drawSwitch(g, lx + colW - 88, ly + 206, true, c1, Color.GRAY);

        drawPill(g, lx + 22, ly + 332, "ServiceManagement: SMAppService.mainApp.status == .enabled", mono(12), c2, alpha(c2, 32), alpha(c2, 120));
        drawPill(g, lx + 22, ly + 374, "NSApp Activation Policy: .accessory on Window Close", mono(12), c1, alpha(c1, 32), alpha(c1, 120));

        // Right Settings Column: Strict App Nap & Safari-Class Efficiency
        double rx = lx + colW + 20;
        fillRound(g, rx, ly, colW, 430, 18, card);
        drawRound(g, rx, ly, colW, 430, 18, border, 1.2f);
        g.setFont(bold(14));
        g.setColor(c2);
        g.drawString("STRICT APP NAP & APPLE SILICON M4 POWER PROFILE", (float) (rx + 24), (float) (ly + 36));

        String[][] rows = {
            {"Idle CPU Wakeups (Audio Paused)", "0.0 % CPU"},
            {"NSActivity Latency Token", "Released on Silence"},
            {"60fps UI & Visualizer Display Timer", "Suspended Immediately"},
            {"Active Convolution Engine", "64-Bit Accelerate vDSP"},
            {"Memory Footprint (Accessory Mode)", "~28 MB Compressed"}
        };
        double ryy = ly + 64;
        for (String[] row : rows) {
            fillRound(g, rx + 20, ryy, colW - 40, 56, 12, new Color(255, 255, 255, 12));
            g.setFont(sans(14));
            g.setColor(Color.WHITE);
            g.drawString(row[0], (float) (rx + 36), (float) (ryy + 34));
            drawPill(g, rx + colW - pillWidth(g, row[1], mono(12.5f)) - 34, ryy + 14, row[1], mono(12.5f), c2, alpha(c2, 30), alpha(c2, 110));
            ryy += 68;
        }

        // Bottom Card: 4-Sided Edge Glow & CoreAudio Route Preferences
        fillRound(g, lx, ly + 450, ww - 56, wh - 540, 18, card);
        drawRound(g, lx, ly + 450, ww - 56, wh - 540, 18, border, 1.2f);
        g.setFont(bold(14));
        g.setColor(new Color(0x9BB2CA));
        g.drawString("COREAUDIO PER-DEVICE PRESET MEMORY & REACTIVE NOTCHED MACBOOK BEZEL GLOW", (float) (lx + 24), (float) (ly + 482));

        String[][] devCards = {
            {"MacBook Air M4 4-Speakers", "Active • 48 kHz", "M4 Studio Master"},
            {"AirPods Pro 2 (Bluetooth)", "AAC • Auto-Switch", "AirPods Adaptive"},
            {"3.5mm High-Impedance Jack", "96 kHz Ready", "Harman Over-Ear"},
            {"Reactive Bezel Edge Glow", "Matches Theme", "Auto-Hides on Pause"}
        };
        double dw4 = (ww - 104 - 3 * 16) / 4.0;
        for (int i = 0; i < 4; i++) {
            double dxx = lx + 24 + i * (dw4 + 16);
            fillRound(g, dxx, ly + 506, dw4, 158, 14, new Color(255, 255, 255, 12));
            drawRound(g, dxx, ly + 506, dw4, 158, 14, i == 0 ? c1 : border, 1.2f);
            g.setFont(bold(14));
            g.setColor(Color.WHITE);
            g.drawString(devCards[i][0], (float) (dxx + 16), (float) (ly + 540));
            g.setFont(sans(12.5f));
            g.setColor(c1);
            g.drawString(devCards[i][1], (float) (dxx + 16), (float) (ly + 572));
            drawPill(g, dxx + 16, ly + 602, devCards[i][2], bold(12), c2, alpha(c2, 34), alpha(c2, 110));
        }

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 6. Safari Extension Popup & Web Audio EQ in Action
    private static void render06SafariExtensionPopup(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setColor(new Color(0x0B0F17));
        g.fillRect(0, 0, W, H);
        Color c1 = new Color(0x00E5FF), c2 = new Color(0x00E699);
        drawMacMenuBar(g, c1, false);

        // Safari Browser Window
        double bx = 42, by = 48, bw = W - 84, bh = H - 70;
        fillRound(g, bx, by, bw, bh, 20, new Color(0x131922));
        drawRound(g, bx, by, bw, bh, 20, new Color(255, 255, 255, 50), 1.4f);

        // Safari Chrome Top Bar
        fillRound(g, bx, by, bw, 62, 20, new Color(0x1B222E));
        drawTrafficLights(g, bx + 20, by + 23);
        fillRound(g, bx + 380, by + 13, 560, 34, 10, new Color(0x0F141C));
        drawRound(g, bx + 380, by + 13, 560, 34, 10, new Color(255, 255, 255, 32), 1f);
        g.setFont(sans(13));
        g.setColor(new Color(0xD0DCE8));
        g.drawString("youtube.com/watch?v=spatial_4k_master", (float) (bx + 495), (float) (by + 35));

        // Extension Icon Highlight in Safari Toolbar
        fillRound(g, bx + bw - 140, by + 13, 42, 34, 9, alpha(c1, 55));
        drawRound(g, bx + bw - 140, by + 13, 42, 34, 9, c1, 1.5f);
        g.setFont(bold(12));
        g.setColor(c2);
        g.drawString("EQ", (float) (bx + bw - 129), (float) (by + 35));

        // Safari Media Playback Viewport (YouTube 4K Player)
        double vx = bx + 24, vy = by + 84, vw = bw - 560, vh = 480;
        fillRound(g, vx, vy, vw, vh, 16, new Color(0x080D16));
        drawRound(g, vx, vy, vw, vh, 16, c1, 2.8f); // Active WebAudio Edge Glow around viewport
        drawVisualizerBars(g, vx + 36, vy + 76, vw - 72, 290, c1, c2, false);
        g.setFont(bold(24));
        g.setColor(Color.WHITE);
        g.drawString("Audiophile Spatial Mix — 4K HDR Audio Stream", (float) (vx + 36), (float) (vy + 414));
        g.setFont(sans(14));
        g.setColor(new Color(0x8EA5BE));
        g.drawString("Safari WebKit AudioContext • 10 Peaking Biquads + M/S Soundstage + -0.1 dBFS DynamicsCompressor", (float) (vx + 36), (float) (vy + 444));

        // Lower Safari Queue Info Card
        fillRound(g, vx, vy + 502, vw, bh - 610, 16, new Color(255, 255, 255, 10));
        drawRound(g, vx, vy + 502, vw, bh - 610, 16, new Color(255, 255, 255, 30), 1f);
        g.setFont(bold(16));
        g.setColor(c1);
        g.drawString("Manifest V3 Non-Persistent Worker — Zero Idle Battery Drain", (float) (vx + 24), (float) (vy + 542));
        g.setFont(sans(14));
        g.setColor(new Color(0xA6B8CC));
        g.drawString("• Hooks <video> & <audio> automatically across YouTube, Spotify Web, Apple Music & JioHotstar", (float) (vx + 24), (float) (vy + 576));
        g.drawString("• Suspends requestAnimationFrame edge shimmer immediately when playback pauses", (float) (vx + 24), (float) (vy + 604));
        g.drawString("• Syncs 6 Background Themes & 17 Presets directly with macOS Studio & Android JSON backup", (float) (vx + 24), (float) (vy + 632));

        // Anchored Safari Extension Glassmorphism Popup (Right)
        double px = bx + bw - 512, py = by + 68, pw = 490, ph = bh - 86;
        fillRound(g, px, py, pw, ph, 18, new Color(14, 18, 26, 245));
        drawRound(g, px, py, pw, ph, 18, new Color(255, 255, 255, 65), 1.6f);

        g.setFont(bold(20));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER", (float) (px + 22), (float) (py + 38));
        drawPill(g, px + 150, py + 17, "SAFARI vDSP ON", bold(11), c2, alpha(c2, 42), alpha(c2, 130));
        g.setFont(sans(12));
        g.setColor(new Color(0x8FA1B5));
        g.drawString("Apple Silicon WebKit Audio Engine", (float) (px + 22), (float) (py + 60));
        fillRound(g, px + pw - 58, py + 16, 40, 40, 40, alpha(c1, 42));
        drawRound(g, px + pw - 58, py + 16, 40, 40, 40, c1, 1.4f);
        drawPowerIcon(g, px + pw - 38, py + 36, 7.5, c1);

        // Preset & Theme Pickers in Popup
        fillRound(g, px + 20, py + 76, pw - 40, 36, 9, new Color(255, 255, 255, 16));
        g.setFont(sans(13));
        g.setColor(Color.WHITE);
        g.drawString("M4 MacBook Air Studio Master          ▾", (float) (px + 34), (float) (py + 99));

        fillRound(g, px + 20, py + 120, pw - 40, 36, 9, alpha(c1, 24));
        drawRound(g, px + 20, py + 120, pw - 40, 36, 9, alpha(c1, 90), 1f);
        g.setFont(bold(12.5f));
        g.setColor(c1);
        g.drawString("Theme: Frosted Translucent Glass      ▾", (float) (px + 34), (float) (py + 143));

        double[] gains = {3.2, 3.8, 1.5, -1.6, 0.2, 0.8, 2.4, 3.0, 2.2, 2.8};
        double[] qs = {1.1, 1.05, 1.25, 1.45, 1.41, 1.41, 1.35, 1.3, 1.41, 1.2};
        drawFrequencyGraph(g, px + 20, py + 168, pw - 40, 175, gains, qs, 18, c1, c2, new Color(8, 12, 18), new Color(255, 255, 255, 28), false, "-2.8 dB SAFE", 1);
        drawFadersStrip(g, px + 20, py + 355, pw - 40, 250, gains, c1, c2, new Color(255, 255, 255, 12), new Color(255, 255, 255, 22), new Color(255, 255, 255, 28), false, 1);

        // Mini Controls
        fillRound(g, px + 20, py + 618, (pw - 52) / 2, 112, 12, new Color(255, 255, 255, 12));
        g.setFont(sans(12.5f));
        g.setColor(Color.WHITE);
        g.drawString("Sub-Bass (<90Hz)    18%", (float) (px + 34), (float) (py + 646));
        fillRound(g, px + 34, py + 656, (pw - 100) / 2, 8, 8, new Color(40, 52, 66));
        fillRound(g, px + 34, py + 656, (pw - 100) / 4, 8, 8, c1);
        g.setColor(Color.WHITE);
        g.drawString("M/S Soundstage      22%", (float) (px + 34), (float) (py + 692));
        fillRound(g, px + 34, py + 702, (pw - 100) / 2, 8, 8, new Color(40, 52, 66));
        fillRound(g, px + 34, py + 702, (pw - 100) / 3, 8, 8, c2);

        double rx = px + 32 + (pw - 52) / 2;
        fillRound(g, rx, py + 618, (pw - 52) / 2, 112, 12, new Color(255, 255, 255, 12));
        drawRound(g, rx, py + 618, (pw - 52) / 2, 112, 12, new Color(255, 255, 255, 32), 1f);
        g.setFont(sans(12.5f));
        g.setColor(Color.WHITE);
        g.drawString("Auto-Preamp Guard", (float) (rx + 16), (float) (py + 648));
        g.drawString("-0.1 dBFS Limiter", (float) (rx + 16), (float) (py + 678));
        g.drawString("Safari Edge Glow", (float) (rx + 16), (float) (py + 708));
        Color[] chkCols = {c2, c2, c1};
        for (int i = 0; i < 3; i++) {
            double bx2 = rx + (pw - 52) / 2 - 34, by2 = py + 634 + i * 30;
            fillRound(g, bx2, by2, 18, 18, 5, chkCols[i]);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Line2D.Double(bx2 + 4, by2 + 9, bx2 + 8, by2 + 13));
            g.draw(new Line2D.Double(bx2 + 8, by2 + 13, bx2 + 14, by2 + 5));
        }

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // Android helper frame
    private static void drawPhoneFrame(Graphics2D g, double x, double y, double w, double h, Color screenTop, Color screenBot, Color edgeGlow1, Color edgeGlow2) {
        if (edgeGlow1 != null) {
            for (int glow = 16; glow >= 4; glow -= 4) {
                drawRound(g, x - glow * 0.5, y - glow * 0.5, w + glow, h + glow, 44, alpha(edgeGlow1, 35), 4f);
            }
        }
        fillRound(g, x - 8, y - 8, w + 16, h + 16, 46, new Color(0x1E2630));
        fillRound(g, x, y, w, h, 38, new GradientPaint(0, (float) y, screenTop, 0, (float) (y + h), screenBot));
        if (edgeGlow1 != null && edgeGlow2 != null) {
            g.setPaint(new GradientPaint((float) x, (float) y, edgeGlow1, (float) (x + w), (float) (y + h), edgeGlow2));
            g.setStroke(new BasicStroke(4.5f));
            g.draw(new RoundRectangle2D.Double(x + 2, y + 2, w - 4, h - 4, 36, 36));
        } else {
            drawRound(g, x, y, w, h, 38, new Color(255, 255, 255, 45), 1.4f);
        }
        // Punch-hole camera and clean status bar
        g.setColor(Color.BLACK);
        g.fill(new Ellipse2D.Double(x + w / 2 - 7, y + 12, 14, 14));
        g.setFont(bold(12));
        g.setColor(screenTop.getRed() > 200 ? new Color(0x111B27) : Color.WHITE);
        g.drawString("4:32", (float) (x + 24), (float) (y + 24));
        g.drawString("5G  94%", (float) (x + w - 76), (float) (y + 24));
    }

    // 7. Android Main EQ & Strong Presets Screen (AMOLED Pitch Black)
    private static void render07AndroidMainPresets(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setPaint(new GradientPaint(0, 0, new Color(0x04070B), W, H, new Color(0x0A121C)));
        g.fillRect(0, 0, W, H);
        Color c1 = new Color(0x00E5FF), c2 = new Color(0x00E676);

        // Two Android Phones Side-by-Side: Left Main Screen, Right Strong Presets Sheet
        double pw = 450, ph = 910, py = 45;
        double lx = 110, rx = 620;
        drawPhoneFrame(g, lx, py, pw, ph, Color.BLACK, Color.BLACK, null, null);
        drawPhoneFrame(g, rx, py, pw, ph, Color.BLACK, Color.BLACK, null, null);

        Color card = new Color(0x0A0E14), elev = new Color(0x121923), border = new Color(0x1B2632);

        // Left Phone: Android Main UI (AMOLED #000000)
        g.setFont(bold(22));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER", (float) (lx + 22), (float) (py + 68));
        drawPill(g, lx + 152, py + 47, "SILENT 0-NOTIF BG", bold(10), c2, alpha(c2, 38), alpha(c2, 120));
        fillRound(g, lx + pw - 62, py + 42, 42, 42, 42, alpha(c1, 40));
        drawRound(g, lx + pw - 62, py + 42, 42, 42, 42, c1, 1.5f);
        drawPowerIcon(g, lx + pw - 41, py + 63, 7.5, c1);
        g.setFont(sans(12));
        g.setColor(c1);
        g.drawString("Universal LDAC / Wired DAC / Speaker", (float) (lx + 22), (float) (py + 90));

        // Preset Header Card
        fillRound(g, lx + 18, py + 106, pw - 36, 128, 18, card);
        drawRound(g, lx + 18, py + 106, pw - 36, 128, 18, border, 1f);
        g.setFont(bold(11));
        g.setColor(new Color(0x6B8096));
        g.drawString("PRO AUDIOPHILE PRESETS (17)", (float) (lx + 32), (float) (py + 130));
        g.setFont(bold(16));
        g.setColor(c1);
        g.drawString("Harman Over-Ear 2018", (float) (lx + 32), (float) (py + 154));
        String[] chipNames = {"Harman", "808 Bass", "Cinema Pro", "V-Shape"};
        double chx = lx + 30;
        for (int i = 0; i < chipNames.length; i++) {
            boolean s = i == 0;
            drawPill(g, chx, py + 168, chipNames[i], bold(11), s ? c2 : Color.LIGHT_GRAY, s ? alpha(c2, 38) : elev, s ? c2 : border);
            chx += pillWidth(g, chipNames[i], bold(11)) + 8;
        }

        double[] gains = {3.8, 4.5, 1.8, -1.8, -0.4, 0.8, 3.0, 3.4, 1.5, 2.2};
        double[] qs = {1.1, 1.15, 1.3, 1.5, 1.41, 1.41, 1.35, 1.3, 1.41, 1.2};
        drawFrequencyGraph(g, lx + 18, py + 248, pw - 36, 200, gains, qs, 16, c1, c2, card, border, false, "-3.1 dB SAFE", 1);
        drawFadersStrip(g, lx + 18, py + 462, pw - 36, 260, gains, c1, c2, card, elev, border, false, 1);

        // Dynamics Mini Strip
        fillRound(g, lx + 18, py + 736, pw - 36, 150, 18, card);
        drawRound(g, lx + 18, py + 736, pw - 36, 150, 18, border, 1f);
        g.setFont(bold(11.5f));
        g.setColor(c2);
        g.drawString("ANTI-CLIPPING PREAMP, 4-BAND MBC & LIMITER", (float) (lx + 32), (float) (py + 764));
        g.setFont(sans(12.5f));
        g.setColor(Color.WHITE);
        g.drawString("Auto-Preamp Headroom Compensation", (float) (lx + 32), (float) (py + 798));
        drawSwitch(g, lx + pw - 86, py + 780, true, c2, Color.GRAY);
        g.drawString("Brickwall Limiter (-0.1 dBFS)", (float) (lx + 32), (float) (py + 840));
        drawSwitch(g, lx + pw - 86, py + 822, true, c2, Color.GRAY);

        // Right Phone: Strong Built-In Presets & AutoEQ Manager
        fillRound(g, rx + 18, py + 48, pw - 36, 836, 22, card);
        g.setFont(bold(18));
        g.setColor(Color.WHITE);
        g.drawString("Audiophile Presets & AutoEQ", (float) (rx + 36), (float) (py + 86));
        g.setFont(sans(12));
        g.setColor(new Color(0x8EA0B2));
        g.drawString("Universal curves auto-bind per Bluetooth / Wired / Speaker", (float) (rx + 36), (float) (py + 108));

        drawPill(g, rx + 34, py + 124, "+ Save Custom", bold(11), c1, alpha(c1, 24), c1);
        drawPill(g, rx + 170, py + 124, "AutoEQ .txt", bold(11), c2, alpha(c2, 24), c2);
        drawPill(g, rx + 298, py + 124, "JSON Backup", bold(11), Color.WHITE, elev, border);

        String[][] strongPresets = {
            {"Extreme Basshead 808", "+7.5 dB chest-thumping sub-bass + brickwall limiter"},
            {"Harman Over-Ear 2018 Target", "Audiophile reference target curve"},
            {"Dolby Atmos Cinema Pro", "Wide theatrical dialogue + deep LFE"},
            {"M4 Studio Reference Master", "Neutral clarity with crisp air sparkle"},
            {"Crinacle IEF Neutral + Sub", "Tactile 31–62 Hz lift, uncolored mids"},
            {"Electronic & EDM Festival", "Punchy club kick & shimmering hi-hats"},
            {"Crisp Podcast & Vocals", "Hyper-clear 1–4 kHz speech intelligibility"},
            {"Late Night Acoustic Warmth", "Warm zero-fatigue low-volume contour"}
        };
        double ppy = py + 172;
        for (int i = 0; i < strongPresets.length; i++) {
            boolean sel = i == 0;
            fillRound(g, rx + 32, ppy, pw - 64, 78, 14, sel ? elev : Color.BLACK);
            drawRound(g, rx + 32, ppy, pw - 64, 78, 14, sel ? c1 : border, sel ? 1.6f : 1f);
            g.setFont(bold(14));
            g.setColor(sel ? c1 : Color.WHITE);
            g.drawString((sel ? "✓  " : "") + strongPresets[i][0], (float) (rx + 48), (float) (ppy + 30));
            g.setFont(sans(11.5f));
            g.setColor(new Color(0x8FA4B8));
            g.drawString(strongPresets[i][1], (float) (rx + 48), (float) (ppy + 54));
            ppy += 88;
        }

        // Feature summary panel on far right
        double fx = 1130, fw = 400;
        fillRound(g, fx, 140, fw, 720, 22, new Color(12, 18, 28, 230));
        drawRound(g, fx, 140, fw, 720, 22, border, 1.4f);
        g.setFont(bold(22));
        g.setColor(Color.WHITE);
        g.drawString("Universal Android", (float) (fx + 28), 196);
        g.drawString("Hardware DSP", (float) (fx + 28), 224);
        String[] pts = {
            "Pure #000000 Pitch Black AMOLED",
            "32-Band Pre-EQ + 64-Band Post-EQ",
            "4-Band Multi-Band Compressor",
            "-0.1 dBFS Brickwall Peak Limiter",
            "17 Pro Built-In Presets + AutoEQ",
            "Q-Factor 0.50 .. 4.00 per Band",
            "Per-Device Auto Profile Memory"
        };
        for (int i = 0; i < pts.length; i++) {
            fillRound(g, fx + 26, 260 + i * 76, fw - 52, 58, 14, elev);
            g.setColor(i % 2 == 0 ? c1 : c2);
            g.fill(new Ellipse2D.Double(fx + 44, 284 + i * 76, 10, 10));
            g.setFont(bold(14));
            g.setColor(Color.WHITE);
            g.drawString(pts[i], (float) (fx + 66), (float) (294 + i * 76));
        }

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 8. Android Background Themes & Multi-Style Visualizer (Bar & Circular)
    private static void render08AndroidThemesVisualizer(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setPaint(new GradientPaint(0, 0, new Color(0x0B0518), W, H, new Color(0x140E26)));
        g.fillRect(0, 0, W, H);
        Color cyb1 = new Color(0xFF2E93), cyb2 = new Color(0x00F0FF);
        Color amb1 = new Color(0xFFB300), amb2 = new Color(0xFF6D3F);

        double pw = 450, ph = 910, py = 45;
        double lx = 100, mx = 610, rx = 1120;

        // Background theme picker preview
        drawPhoneFrame(g, lx, py, pw, ph, new Color(0x0B0518), new Color(0x1E0836), null, null);
        Color cardC = new Color(0x150C28), borderC = new Color(0x4A2378);
        fillRound(g, lx + 18, py + 52, pw - 36, 460, 18, cardC);
        drawRound(g, lx + 18, py + 52, pw - 36, 460, 18, borderC, 1.3f);
        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("BACKGROUND THEMES & ACCENTS", (float) (lx + 34), (float) (py + 82));

        String[] tNames = {"AMOLED #000", "Frosted Glass", "Cyberpunk Neon", "Studio Amber", "Clean Silver", "Custom"};
        double tx = lx + 32, ty = py + 100;
        double tileW = (pw - 64 - 12) / 2.0;
        Color[] dotColors = {
            new Color(0x00E5FF), new Color(0x38D4FF), new Color(0xFF2E93),
            new Color(0xFFB300), new Color(0x0066E5), new Color(0x00E676)
        };
        for (int i = 0; i < 6; i++) {
            double cx = tx + (i % 2) * (tileW + 12);
            double cy = ty + (i / 2) * 86;
            boolean sel = i == 2;
            fillRound(g, cx, cy, tileW, 74, 12, sel ? alpha(cyb1, 46) : new Color(255, 255, 255, 10));
            drawRound(g, cx, cy, tileW, 74, 12, sel ? cyb1 : borderC, sel ? 1.8f : 1f);
            g.setColor(dotColors[i]);
            g.fill(new Ellipse2D.Double(cx + 12, cy + 25, 20, 20));
            drawRound(g, cx + 12, cy + 25, 20, 20, 20, Color.WHITE, 1.1f);
            g.setFont(bold(12.5f));
            g.setColor(sel ? cyb1 : Color.WHITE);
            g.drawString(tNames[i], (float) (cx + 42), (float) (cy + 40));
        }

        g.setFont(bold(12));
        g.setColor(new Color(0xC2A8E8));
        g.drawString("CUSTOM GRADIENT & ACCENT PICKER", (float) (lx + 34), (float) (py + 388));
        Color[] sw = {cyb1, cyb2, amb1, new Color(0x00E676), new Color(0xB84DFF), new Color(0x0066E5)};
        for (int i = 0; i < sw.length; i++) {
            g.setColor(sw[i]);
            g.fill(new Ellipse2D.Double(lx + 34 + i * 52, py + 408, 32, 32));
            drawRound(g, lx + 34 + i * 52, py + 408, 32, 32, 32, Color.WHITE, i == 0 ? 2.5f : 1f);
        }
        g.setFont(sans(12));
        g.setColor(cyb2);
        g.drawString("All sliders, curves & edge glow auto-adapt ✓", (float) (lx + 34), (float) (py + 474));

        // Curve inside Cyberpunk phone
        double[] gains = {4.5, 4.8, 2.0, -1.5, 0.2, 1.4, 3.2, 3.8, 2.0, 3.0};
        double[] qs = {1.1, 1.1, 1.3, 1.45, 1.41, 1.41, 1.35, 1.3, 1.41, 1.2};
        drawFrequencyGraph(g, lx + 18, py + 528, pw - 36, 354, gains, qs, 22, cyb1, cyb2, cardC, borderC, false, "CYBERPUNK SYNC", 7);

        // Phone 2: Classic Spectrum Bars Visualizer + Warm Studio Amber Theme
        drawPhoneFrame(g, mx, py, pw, ph, new Color(0x120C06), new Color(0x1E130A), null, null);
        Color cardA = new Color(0x1C140C), borderA = new Color(0x5A3D20);
        fillRound(g, mx + 18, py + 52, pw - 36, 460, 18, cardA);
        drawRound(g, mx + 18, py + 52, pw - 36, 460, 18, borderA, 1.3f);
        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("CLASSIC SPECTRUM BARS", (float) (mx + 34), (float) (py + 82));
        drawPill(g, mx + pw - 165, py + 60, "Match Theme", bold(11), amb1, alpha(amb1, 35), amb1);
        drawVisualizerBars(g, mx + 30, py + 102, pw - 60, 290, amb1, amb2, true);
        drawPill(g, mx + 34, py + 412, "Sensitivity 1.25x", mono(11.5f), amb1, alpha(amb1, 30), amb1);
        drawPill(g, mx + 205, py + 412, "Speed 120Hz", mono(11.5f), amb2, alpha(amb2, 30), amb2);
        drawFadersStrip(g, mx + 18, py + 528, pw - 36, 354, gains, amb1, amb2, cardA, new Color(0x281C11), borderA, false, 1);

        // Phone 3: Circular Radial Halo Visualizer + Clean Silver Light Theme
        drawPhoneFrame(g, rx, py, pw, ph, new Color(0xF2F5F9), new Color(0xE4EBF3), null, null);
        Color cardL = Color.WHITE, borderL = new Color(0xC8D5E4), bl1 = new Color(0x0066E5), bl2 = new Color(0x009968);
        fillRound(g, rx + 18, py + 52, pw - 36, 460, 18, cardL);
        drawRound(g, rx + 18, py + 52, pw - 36, 460, 18, borderL, 1.3f);
        g.setFont(bold(14));
        g.setColor(new Color(0x111B27));
        g.drawString("CIRCULAR RADIAL HALO", (float) (rx + 34), (float) (py + 82));
        drawPill(g, rx + pw - 165, py + 60, "LIVE FFT 60FPS", bold(11), bl2, alpha(bl2, 32), bl2);
        drawCircularHalo(g, rx + 30, py + 102, pw - 60, 310, bl1, bl2);
        g.setFont(bold(12));
        g.setColor(new Color(0x42546A));
        g.drawString("Minimalist Light / Clean Silver Theme", (float) (rx + 36), (float) (py + 448));
        drawPill(g, rx + 36, py + 464, "Bar • Radial Halo • Quake • Silk • LED", bold(11), bl1, alpha(bl1, 24), alpha(bl1, 90));
        drawFrequencyGraph(g, rx + 18, py + 528, pw - 36, 354, gains, qs, 18, bl1, bl2, cardL, borderL, true, "CLEAN SILVER", 6);

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 9. Android 4-Sided Reactive Screen-Edge Lighting
    private static void render09AndroidEdgeLighting(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setColor(new Color(0x030408));
        g.fillRect(0, 0, W, H);
        Color c1 = new Color(0x00E5FF), c2 = new Color(0xFF2E93);

        // Centered Hero Phone with Vivid 4-Sided Reactive Screen-Edge Glow
        double pw = 490, ph = 910, px = 140, py = 45;
        drawPhoneFrame(g, px, py, pw, ph, new Color(0x05070B), Color.BLACK, c1, c2);

        Color card = new Color(0x0C1119), elev = new Color(0x141D2A), border = new Color(0x243347);
        g.setFont(bold(22));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER", (float) (px + 26), (float) (py + 70));
        drawPill(g, px + 165, py + 48, "4-SIDED EDGE GLOW ON", bold(11), c2, alpha(c2, 40), c2);

        // Circular Visualizer pulsing inside glow phone
        drawCircularHalo(g, px + 24, py + 96, pw - 48, 270, c1, c2);

        // Edge Lighting Control Card inside phone
        fillRound(g, px + 22, py + 382, pw - 44, 502, 18, card);
        drawRound(g, px + 22, py + 382, pw - 44, 502, 18, alpha(c1, 140), 1.4f);
        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("REACTIVE 4-SIDED EDGE GLOW", (float) (px + 38), (float) (py + 414));
        drawSwitch(g, px + pw - 92, py + 394, true, c2, Color.GRAY);

        g.setFont(sans(12.5f));
        g.setColor(new Color(0x9BB0C4));
        g.drawString("Overlay Over Other Apps (Auto-detaches on pause)", (float) (px + 38), (float) (py + 458));
        drawSwitch(g, px + pw - 92, py + 440, true, c1, Color.GRAY);

        g.setFont(bold(11.5f));
        g.setColor(c1);
        g.drawString("FREQUENCY TRIGGER MODE", (float) (px + 38), (float) (py + 498));
        drawPill(g, px + 36, py + 510, "Bass + Vocals ✓", bold(11.5f), c1, alpha(c1, 40), c1);
        drawPill(g, px + 178, py + 510, "Bass Only", bold(11.5f), Color.LIGHT_GRAY, elev, border);
        drawPill(g, px + 285, py + 510, "Vocals Only", bold(11.5f), Color.LIGHT_GRAY, elev, border);

        String[][] sliders = {
            {"Border Thickness", "2.6 dp", "0.45"},
            {"Neon Glow Blur Radius", "14 dp", "0.58"},
            {"Brightness / Opacity", "88 %", "0.88"},
            {"Shimmer Rotation Speed", "1.4x", "0.62"}
        };
        double sy = py + 566;
        for (int i = 0; i < sliders.length; i++) {
            g.setFont(sans(13));
            g.setColor(Color.WHITE);
            g.drawString(sliders[i][0], (float) (px + 38), (float) sy);
            g.setFont(mono(12.5f));
            g.setColor(i % 2 == 0 ? c1 : c2);
            g.drawString(sliders[i][1], (float) (px + pw - 95), (float) sy);
            fillRound(g, px + 38, sy + 10, pw - 76, 8, 8, elev);
            double frac = Double.parseDouble(sliders[i][2]);
            fillRound(g, px + 38, sy + 10, (pw - 76) * frac, 8, 8, i % 2 == 0 ? c1 : c2);
            sy += 56;
        }

        g.setFont(bold(11.5f));
        g.setColor(c2);
        g.drawString("ADAPTIVE EDGE COLOR THEME", (float) (px + 38), (float) (py + 796));
        drawPill(g, px + 36, py + 810, "Match Background Theme ✓", bold(12), c2, alpha(c2, 40), c2);
        drawPill(g, px + 266, py + 810, "RGB Spectrum", bold(12), Color.LIGHT_GRAY, elev, border);

        // Right Side Engineering Callout Card
        double ex = 720, ew = 780;
        fillRound(g, ex, 100, ew, 800, 24, card);
        drawRound(g, ex, 100, ew, 800, 24, alpha(c2, 100), 1.6f);
        g.setFont(bold(26));
        g.setColor(Color.WHITE);
        g.drawString("Hardware-Accelerated 4-Sided Edge Glow", (float) (ex + 38), 160);
        g.setFont(sans(16));
        g.setColor(c1);
        g.drawString("Theme-Synchronized SweepGradient + Physical Corner Radius Matching", (float) (ex + 38), 196);

        String[][] specs = {
            {"Theme-Adaptive SweepGradient", "Select 'Match Background Theme' to sync top/bottom/side edge lighting directly with AMOLED, Frosted Glass, Cyberpunk, Amber, or Custom colors."},
            {"Punch-Hole & Display Corner Insets", "Reads WindowInsets RoundedCorner radius on Android 12+ so the glowing perimeter hugs physical OLED curves cleanly."},
            {"0.0% Battery Suspend When Paused", "AudioPlaybackCallback + WindowManager sync detaches the overlay Panel (View.GONE) the instant audio pauses."},
            {"Sub-Bass + Vocal Split Modulation", "20–150 Hz low frequencies drive stroke width expansion; 1–8 kHz vocals accelerate sweep rotation smoothly."}
        };
        for (int i = 0; i < specs.length; i++) {
            double cy = 246 + i * 150;
            fillRound(g, ex + 36, cy, ew - 72, 128, 16, elev);
            drawRound(g, ex + 36, cy, ew - 72, 128, 16, border, 1.2f);
            g.setFont(bold(17));
            g.setColor(i % 2 == 0 ? c1 : c2);
            g.drawString(specs[i][0], (float) (ex + 58), (float) (cy + 36));
            g.setFont(sans(14));
            g.setColor(new Color(0xC8D8E8));
            int mid = specs[i][1].indexOf(" ", 64);
            if (mid > 0) {
                g.drawString(specs[i][1].substring(0, mid), (float) (ex + 58), (float) (cy + 68));
                g.drawString(specs[i][1].substring(mid + 1), (float) (ex + 58), (float) (cy + 94));
            } else {
                g.drawString(specs[i][1], (float) (ex + 58), (float) (cy + 68));
            }
        }

        g.dispose();
        ImageIO.write(img, "png", out);
    }

    // 10. Android Silent Background & Ultra-Low Battery Settings
    private static void render10AndroidSilentBattery(File out) throws Exception {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = beginCanvas(img);

        g.setPaint(new GradientPaint(0, 0, new Color(0x04070B), W, H, new Color(0x091614)));
        g.fillRect(0, 0, W, H);
        Color c1 = new Color(0x00E5FF), c2 = new Color(0x00E676);
        Color card = new Color(0x0A0E14), elev = new Color(0x111A22), border = new Color(0x1E2D36);

        // Phone 1 (Left): Android Silent Background & Ultra-Low Battery Settings Screen
        double pw = 470, ph = 910, lx = 110, py = 45;
        drawPhoneFrame(g, lx, py, pw, ph, Color.BLACK, Color.BLACK, null, null);

        fillRound(g, lx + 20, py + 52, pw - 40, 824, 20, card);
        drawRound(g, lx + 20, py + 52, pw - 40, 824, 20, border, 1.3f);
        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("SILENT BACKGROUND & ULTRA-LOW BATTERY", (float) (lx + 38), (float) (py + 88));
        drawPill(g, lx + 38, py + 104, "SILENT • 0% IDLE POWER", bold(11.5f), c2, alpha(c2, 36), c2);

        // Toggle 1
        fillRound(g, lx + 36, py + 158, pw - 72, 134, 14, elev);
        g.setFont(bold(14.5f));
        g.setColor(Color.WHITE);
        g.drawString("Keep EQ Active After Closing", (float) (lx + 52), (float) (py + 190));
        g.setFont(sans(12));
        g.setColor(new Color(0x8FA4B8));
        g.drawString("ON (Default): Silently keeps DynamicsProcessing", (float) (lx + 52), (float) (py + 218));
        g.drawString("active after Recents swipe with 0 status bar icons.", (float) (lx + 52), (float) (py + 238));
        g.drawString("Channel: IMPORTANCE_NONE • No POST_NOTIFICATIONS", (float) (lx + 52), (float) (py + 258));
        drawSwitch(g, lx + pw - 102, py + 172, true, c2, Color.GRAY);

        // Toggle 2
        fillRound(g, lx + 36, py + 310, pw - 72, 142, 14, elev);
        g.setFont(bold(14.5f));
        g.setColor(Color.WHITE);
        g.drawString("Ultra-Low Battery Idle Suspend", (float) (lx + 52), (float) (py + 342));
        g.setFont(sans(12));
        g.setColor(new Color(0x8FA4B8));
        g.drawString("ON (Default): Event-driven AudioPlaybackCallback", (float) (lx + 52), (float) (py + 370));
        g.drawString("instantly suspends DSP, visualizer & edge overlay", (float) (lx + 52), (float) (py + 390));
        g.drawString("when audio pauses (ZERO background polling loops).", (float) (lx + 52), (float) (py + 410));
        drawSwitch(g, lx + pw - 102, py + 324, true, c2, Color.GRAY);

        // Toggle 3
        fillRound(g, lx + 36, py + 470, pw - 72, 108, 14, elev);
        g.setFont(bold(14.5f));
        g.setColor(Color.WHITE);
        g.drawString("Global Output Mix (Session ID 0)", (float) (lx + 52), (float) (py + 502));
        g.setFont(sans(12));
        g.setColor(new Color(0x8FA4B8));
        g.drawString("Processes YouTube, Spotify, Chrome & system media.", (float) (lx + 52), (float) (py + 530));
        drawSwitch(g, lx + pw - 102, py + 484, true, c1, Color.GRAY);

        // Active Stream Status
        fillRound(g, lx + 36, py + 596, pw - 72, 240, 14, Color.BLACK);
        drawRound(g, lx + 36, py + 596, pw - 72, 240, 14, alpha(c2, 90), 1f);
        g.setFont(bold(12));
        g.setColor(c1);
        g.drawString("ACTIVE DSP ENGINE TELEMETRY", (float) (lx + 54), (float) (py + 628));
        g.setFont(mono(12.5f));
        g.setColor(c2);
        g.drawString("Session 0 • System Global Mix [ATTACHED]", (float) (lx + 54), (float) (py + 662));
        g.setColor(Color.WHITE);
        g.drawString("Engine    : Offload DynamicsProcessing", (float) (lx + 54), (float) (py + 694));
        g.drawString("Idle Sleep: Ultra-Low Battery 0.0%", (float) (lx + 54), (float) (py + 724));
        g.drawString("Notif Bar : Suppressed (IMPORTANCE_NONE)", (float) (lx + 54), (float) (py + 754));
        g.drawString("Recents   : Survives Task Swipe Silently ✓", (float) (lx + 54), (float) (py + 784));

        // Right Half: Android Clean Notification Shade Proof + Power Architecture Diagram
        double rx = 640, rw = 850;
        fillRound(g, rx, 60, rw, 390, 22, card);
        drawRound(g, rx, 60, rw, 390, 22, alpha(c2, 110), 1.5f);
        g.setFont(bold(20));
        g.setColor(Color.WHITE);
        g.drawString("Android Status Bar & Notification Shade — Zero Clutter", (float) (rx + 32), 110);
        g.setFont(sans(14));
        g.setColor(new Color(0x9CB2C8));
        g.drawString("POST_NOTIFICATIONS omitted + IMPORTANCE_NONE channel guarantees 0 icons & 0 shade banners.", (float) (rx + 32), 140);

        fillRound(g, rx + 32, 170, rw - 64, 240, 18, new Color(0x0F151E));
        drawRound(g, rx + 32, 170, rw - 64, 240, 18, border, 1f);
        g.setFont(bold(14));
        g.setColor(Color.WHITE);
        g.drawString("Quick Settings   •   Wi-Fi On   •   Bluetooth LDAC   •   Battery 94%", (float) (rx + 56), 206);
        fillRound(g, rx + 56, 232, rw - 112, 148, 16, new Color(0x080C12));
        g.setFont(bold(17));
        g.setColor(c2);
        g.drawString("No Persistent Equiliser Notification Shown", (float) (rx + 250), 296);
        g.setFont(sans(13.5f));
        g.setColor(new Color(0x7C92A8));
        g.drawString("YouTube / Spotify / Chrome audio stays equalized silently in background", (float) (rx + 185), 328);

        // Battery Timeline Architecture Panel
        fillRound(g, rx, 480, rw, 460, 22, card);
        drawRound(g, rx, 480, rw, 460, 22, border, 1.4f);
        g.setFont(bold(20));
        g.setColor(c1);
        g.drawString("Event-Driven AudioPlaybackCallback Power Lifecycle", (float) (rx + 32), 530);

        String[][] stages = {
            {"1. Playback Starts (YouTube / Spotify)", "AudioPlaybackCallback fires -> enables DynamicsProcessing + wakes 60fps FFT & edge glow."},
            {"2. Active Music Equalization", "32-band Pre-EQ + 4-band MBC + 64-band Post-EQ run inside AudioFlinger / Hexagon DSP offload."},
            {"3. User Pauses Audio or Closes Screen", "isAudioPlayingFlow flips false -> suspends DSP effects, stops Visualizer loop -> 0.0% idle drain."},
            {"4. Swiped Away from Android Recents", "onTaskRemoved preserves service safely when silent persistence is ON -> ready when audio resumes."}
        };
        for (int i = 0; i < stages.length; i++) {
            double sy = 560 + i * 92;
            fillRound(g, rx + 32, sy, rw - 64, 78, 14, elev);
            g.setFont(bold(14.5f));
            g.setColor(i == 2 ? c2 : c1);
            g.drawString(stages[i][0], (float) (rx + 50), (float) (sy + 28));
            g.setFont(sans(12.5f));
            g.setColor(new Color(0xC0D0E0));
            g.drawString(stages[i][1], (float) (rx + 50), (float) (sy + 54));
        }

        g.dispose();
        ImageIO.write(img, "png", out);
    }
}
