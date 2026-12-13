import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

/**
 * Generates high-resolution vector SVGs and PNG UI previews in docs/assets/ for Equiliser Pro v1.0.0.
 */
public class GenerateAssetsAndPreviews {

    private static Font fSansReg;
    private static Font fSansBold;
    private static Font fMono;

    public static void main(String[] args) throws Exception {
        loadFonts();
        File outDir = new File("docs/assets");
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new IllegalStateException("Failed to create docs/assets");
        }

        writeAppIconSvg(new File(outDir, "app-icon.svg"));
        renderAppIconPng(new File(outDir, "app-icon.png"));
        writeHeroBannerSvg(new File(outDir, "hero-banner.svg"));
        renderHeroBannerPng(new File(outDir, "hero-banner.png"));
        renderPreviewAndroidEqCall(new File(outDir, "preview-android-eq-call.png"));
        renderPreviewVisualizerModes(new File(outDir, "preview-visualizer-modes.png"));
        renderPreviewEdgeCustomizer(new File(outDir, "preview-edge-customizer.png"));
        renderPreviewMacOsMenuBar(new File(outDir, "preview-macos-menubar.png"));

        System.out.println("Generated docs/assets deliverables cleanly.");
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

    private static Graphics2D begin(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    private static void fillRound(Graphics2D g, double x, double y, double w, double h, double r, Paint p) {
        g.setPaint(p);
        g.fill(new RoundRectangle2D.Double(x, y, w, h, r, r));
    }

    private static void strokeRound(Graphics2D g, double x, double y, double w, double h, double r, Color c, float sw) {
        g.setColor(c);
        g.setStroke(new BasicStroke(sw));
        g.draw(new RoundRectangle2D.Double(x, y, w, h, r, r));
    }

    private static void pill(Graphics2D g, String text, int x, int y, Color bg, Color fg, Color border) {
        g.setFont(bold(13));
        FontMetrics fm = g.getFontMetrics();
        int pw = fm.stringWidth(text) + 22;
        int ph = 28;
        fillRound(g, x, y, pw, ph, ph, bg);
        if (border != null) strokeRound(g, x, y, pw, ph, ph, border, 1.2f);
        g.setColor(fg);
        g.drawString(text, x + 11, y + 19);
    }

    private static void writeUtf8(File f, String content) throws Exception {
        try (FileWriter fw = new FileWriter(f, StandardCharsets.UTF_8)) {
            fw.write(content);
        }
    }

    private static void writeAppIconSvg(File out) throws Exception {
        String svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">
              <defs>
                <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
                  <stop offset="0%" stop-color="#05080D"/>
                  <stop offset="100%" stop-color="#000000"/>
                </linearGradient>
                <linearGradient id="neon" x1="0" y1="0" x2="1" y2="0">
                  <stop offset="0%" stop-color="#00E5FF"/>
                  <stop offset="50%" stop-color="#00E676"/>
                  <stop offset="100%" stop-color="#D500F9"/>
                </linearGradient>
              </defs>
              <rect width="512" height="512" rx="112" fill="url(#bg)"/>
              <rect x="22" y="22" width="468" height="468" rx="96" fill="none" stroke="url(#neon)" stroke-width="5" opacity="0.85"/>
              <path d="M 78 292 C 132 162, 198 370, 256 244 C 314 118, 378 338, 434 214"
                    fill="none" stroke="url(#neon)" stroke-width="18" stroke-linecap="round"/>
              <rect x="140" y="138" width="22" height="236" rx="11" fill="#182230"/>
              <circle cx="151" cy="198" r="22" fill="#00E5FF"/>
              <rect x="245" y="112" width="22" height="288" rx="11" fill="#182230"/>
              <circle cx="256" cy="244" r="22" fill="#00E676"/>
              <rect x="350" y="138" width="22" height="236" rx="11" fill="#182230"/>
              <circle cx="361" cy="296" r="22" fill="#D500F9"/>
            </svg>
            """;
        writeUtf8(out, svg);
    }

    private static void renderAppIconPng(File out) throws Exception {
        BufferedImage img = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = begin(img);
        fillRound(g, 0, 0, 512, 512, 112, Color.BLACK);
        GradientPaint borderGrad = new GradientPaint(0, 0, new Color(0x00E5FF), 512, 512, new Color(0xD500F9));
        g.setPaint(borderGrad);
        g.setStroke(new BasicStroke(6f));
        g.draw(new RoundRectangle2D.Double(22, 22, 468, 468, 96, 96));

        int[] xs = {151, 256, 361};
        int[] thumbYs = {198, 244, 296};
        Color[] cols = {new Color(0x00E5FF), new Color(0x00E676), new Color(0xD500F9)};
        for (int i = 0; i < 3; i++) {
            fillRound(g, xs[i] - 11, 126, 22, 260, 22, new Color(0x141D28));
            fillRound(g, xs[i] - 11, Math.min(thumbYs[i], 256), 22, Math.abs(thumbYs[i] - 256) + 12, 22, cols[i]);
        }

        Path2D curve = new Path2D.Double();
        curve.moveTo(78, 292);
        curve.curveTo(132, 162, 198, 370, 256, 244);
        curve.curveTo(314, 118, 378, 338, 434, 214);
        g.setPaint(new GradientPaint(78, 200, new Color(0x00E5FF), 434, 240, new Color(0x00E676)));
        g.setStroke(new BasicStroke(16f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(curve);

        for (int i = 0; i < 3; i++) {
            g.setColor(cols[i]);
            g.fill(new Ellipse2D.Double(xs[i] - 22, thumbYs[i] - 22, 44, 44));
            g.setColor(Color.BLACK);
            g.fill(new Ellipse2D.Double(xs[i] - 8, thumbYs[i] - 8, 16, 16));
        }

        g.dispose();
        ImageIO.write(img, "PNG", out);
    }

    private static void writeHeroBannerSvg(File out) throws Exception {
        String svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="1600" height="520" viewBox="0 0 1600 520">
              <defs>
                <linearGradient id="bgHero" x1="0" y1="0" x2="1" y2="1">
                  <stop offset="0%" stop-color="#02050A"/>
                  <stop offset="55%" stop-color="#060D16"/>
                  <stop offset="100%" stop-color="#0B0618"/>
                </linearGradient>
                <linearGradient id="accentGrad" x1="0" y1="0" x2="1" y2="0">
                  <stop offset="0%" stop-color="#00E5FF"/>
                  <stop offset="50%" stop-color="#00E676"/>
                  <stop offset="100%" stop-color="#FF2E93"/>
                </linearGradient>
              </defs>
              <rect width="1600" height="520" rx="28" fill="url(#bgHero)"/>
              <rect x="6" y="6" width="1588" height="508" rx="24" fill="none" stroke="url(#accentGrad)" stroke-width="3" opacity="0.72"/>
              <path d="M 880 390 C 980 210, 1080 420, 1180 245 C 1275 80, 1380 350, 1520 190"
                    fill="none" stroke="url(#accentGrad)" stroke-width="7" stroke-linecap="round"/>
              <text x="80" y="180" fill="#FFFFFF" font-family="DejaVu Sans, sans-serif" font-size="68" font-weight="700">EQUILISER PRO v1.0.0</text>
              <text x="80" y="236" fill="#9BB3C9" font-family="DejaVu Sans, sans-serif" font-size="28">Audiophile Android API 35 DSP + Apple Silicon M4 Menu Bar Companion</text>
              <text x="80" y="316" fill="#00E5FF" font-family="DejaVu Sans Mono, monospace" font-size="21">R8 Full Mode  |  AES-256-GCM Vault  |  VoIP Call Clarity DSP  |  SMAppService M4</text>
            </svg>
            """;
        writeUtf8(out, svg);
    }

    private static void renderHeroBannerPng(File out) throws Exception {
        BufferedImage img = new BufferedImage(1600, 520, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = begin(img);

        GradientPaint bg = new GradientPaint(0, 0, new Color(0x02050A), 1600, 520, new Color(0x0E071B));
        fillRound(g, 0, 0, 1600, 520, 28, bg);
        g.setPaint(new GradientPaint(0, 0, new Color(0x00E5FF), 1600, 0, new Color(0xFF2E93)));
        g.setStroke(new BasicStroke(3.5f));
        g.draw(new RoundRectangle2D.Double(6, 6, 1588, 508, 24, 24));

        // Decorative background equalizer spectrum bars on right side
        Color[] colors = {new Color(0x00E5FF), new Color(0x00E676), new Color(0x7C4DFF), new Color(0xFF2E93)};
        int[] heights = {110, 185, 245, 290, 210, 155, 235, 315, 260, 195, 145, 220, 280, 240, 175, 130};
        for (int i = 0; i < heights.length; i++) {
            int bx = 910 + i * 38;
            int bh = heights[i];
            int by = 430 - bh;
            Color c = colors[i % colors.length];
            fillRound(g, bx, by, 24, bh, 12, new Color(c.getRed(), c.getGreen(), c.getBlue(), 75));
        }

        // Smooth RBJ-style bezier curve on right
        Path2D curve = new Path2D.Double();
        curve.moveTo(890, 340);
        curve.curveTo(1000, 170, 1110, 390, 1220, 220);
        curve.curveTo(1320, 85, 1420, 315, 1525, 175);
        g.setPaint(new GradientPaint(890, 200, new Color(0x00E5FF), 1525, 200, new Color(0x00E676)));
        g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(curve);

        // Mini badge + headline on left
        pill(g, "PLAY STORE READY • R8 OBFUSCATED", 76, 86, new Color(0x0D2430), new Color(0x00E5FF), new Color(0x00E5FF));
        pill(g, "APPLE SILICON M4 • ZERO IDLE CPU", 386, 86, new Color(0x0D261B), new Color(0x00E676), new Color(0x00E676));

        g.setFont(bold(66));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER PRO", 76, 205);

        g.setFont(bold(24));
        g.setColor(new Color(0xB2C6D9));
        g.drawString("10-Band Audiophile DSP • Call Clarity Voice Boost • M4 Menu Bar", 76, 256);

        g.setFont(sans(17));
        g.setColor(new Color(0x7D93A8));
        g.drawString("AES-256-GCM KeyStore • Zero Network Privacy • 5 Visualizer Modes", 76, 302);

        String[] specs = {"API 35 Target", "18 Synced Presets", "0.0% Idle Suspend", "2.5s Audio Preview"};
        int sx = 76;
        for (String sp : specs) {
            fillRound(g, sx, 360, 185, 58, 14, new Color(0x101822));
            strokeRound(g, sx, 360, 185, 58, 14, new Color(0x233447), 1.3f);
            g.setFont(bold(15));
            g.setColor(Color.WHITE);
            g.drawString(sp, sx + 18, 395);
            sx += 198;
        }

        g.dispose();
        ImageIO.write(img, "PNG", out);
    }

    private static void renderPreviewAndroidEqCall(File out) throws Exception {
        BufferedImage img = new BufferedImage(1600, 1000, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = begin(img);
        fillRound(g, 0, 0, 1600, 1000, 0, new Color(0x03060A));

        g.setFont(bold(34));
        g.setColor(Color.WHITE);
        g.drawString("Android Play Store Production Build — Call Clarity DSP & Instant Preview", 70, 74);
        g.setFont(sans(19));
        g.setColor(new Color(0x8FA6BC));
        g.drawString("Automatic VoIP / Cellular detection (<150 Hz cut + 1–4 kHz vocal lift), 2.5s studio audio loop, & tactile pop feedback", 70, 108);

        // Phone Card Left: Call Clarity Active + Header
        fillRound(g, 70, 150, 700, 780, 28, new Color(0x080D14));
        strokeRound(g, 70, 150, 700, 780, 28, new Color(0x00E676), 2.5f);

        pill(g, "CALL CLARITY ACTIVE", 104, 186, new Color(0x0A2A1A), new Color(0x00E676), new Color(0x00E676));
        pill(g, "AES-256-GCM LOCKED", 320, 186, new Color(0x0C2232), new Color(0x00E5FF), new Color(0x00E5FF));

        g.setFont(bold(26));
        g.setColor(Color.WHITE);
        g.drawString("WhatsApp / VoIP Call Detected", 104, 260);
        g.setFont(sans(17));
        g.setColor(new Color(0x95ABC0));
        g.drawString("Auto-switched to Call Clarity & Voice Boost • Restores music preset on call end", 104, 290);

        // 10 Call EQ sliders
        double[] callGains = {-8.5, -6.5, -3.5, -1.2, 1.0, 3.2, 4.6, 4.2, 1.0, -2.0};
        String[] labels = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};
        fillRound(g, 104, 326, 632, 340, 18, new Color(0x0D151F));
        strokeRound(g, 104, 326, 632, 340, 18, new Color(0x1E2E40), 1.2f);
        g.setColor(new Color(0x223344));
        g.drawLine(126, 496, 714, 496);

        for (int i = 0; i < 10; i++) {
            int cx = 148 + i * 58;
            double v = callGains[i];
            int thumbY = (int) (496 - (v / 12.0) * 100);
            fillRound(g, cx - 4, 386, 8, 220, 8, new Color(0x192534));
            Color col = v >= 0 ? new Color(0x00E676) : new Color(0xFF5252);
            fillRound(g, cx - 4, Math.min(thumbY, 496), 8, Math.abs(thumbY - 496), 8, col);
            g.setColor(col);
            g.fill(new Ellipse2D.Double(cx - 10, thumbY - 10, 20, 20));
            g.setFont(mono(12));
            g.drawString(String.format("%+.1f", v), cx - 18, 368);
            g.setColor(new Color(0xC0D2E2));
            g.drawString(labels[i], cx - 10, 646);
        }

        // 2.5s Preview Bar
        fillRound(g, 104, 692, 632, 206, 18, new Color(0x0D151F));
        strokeRound(g, 104, 692, 632, 206, 18, new Color(0x00E5FF), 1.5f);
        g.setFont(bold(20));
        g.setColor(Color.WHITE);
        g.drawString("2.5s Studio Preset Audio Preview & Tactile Pop", 128, 734);
        pill(g, "STOP PREVIEW (DSP LOOP ACTIVE)", 128, 758, new Color(0x082A2F), new Color(0x00E5FF), new Color(0x00E5FF));
        pill(g, "UI POP SOUND: ON", 460, 758, new Color(0x162434), new Color(0xE0F2FF), new Color(0x324B66));
        g.setFont(sans(14));
        g.setColor(new Color(0x8FA6BC));
        g.drawString("Auditions any preset live via DynamicsProcessing with zero external audio needed.", 128, 828);
        g.drawString("Tactile SoundPool pop SFX & haptic feedback controlled from the top header.", 128, 858);

        // Right Column: Security & Zero-Blank Splash Card
        fillRound(g, 810, 150, 720, 780, 28, new Color(0x080D14));
        strokeRound(g, 810, 150, 720, 780, 28, new Color(0x283A4E), 1.8f);

        g.setFont(bold(26));
        g.setColor(new Color(0x00E5FF));
        g.drawString("Play Store Hardening & Runtime Shield", 848, 205);

        String[][] rows = {
            {"R8 Full Mode Obfuscation", "android.enableR8.fullMode=true + -repackageclasses 'o' + log stripping"},
            {"Hardware KeyStore Vault", "AES-256-GCM encryption via KeyProperties.PURPOSE_ENCRYPT/DECRYPT"},
            {"Runtime Integrity Guard", "Release SHA-256 cert pinning + Frida / Xposed / tracer defense"},
            {"Zero-Blank SplashScreen", "Theme.Equiliser.Splash on pure #000000 AMOLED canvas"},
            {"Signed Release Artifacts", "Equiliser-Pro-v1.0.0-release.apk + Play Store .aab bundle"},
            {"Prominent Permission Disclosure", "In-app rationale before RECORD_AUDIO / Overlay requests"}
        };
        int ry = 250;
        for (String[] row : rows) {
            fillRound(g, 848, ry, 644, 96, 14, new Color(0x0D1520));
            strokeRound(g, 848, ry, 644, 96, 14, new Color(0x1E2F42), 1.2f);
            g.setFont(bold(18));
            g.setColor(new Color(0x00E676));
            g.drawString("VERIFIED  " + row[0], 872, ry + 36);
            g.setFont(sans(15));
            g.setColor(new Color(0xB8CBDC));
            g.drawString(row[1], 872, ry + 66);
            ry += 110;
        }

        g.dispose();
        ImageIO.write(img, "PNG", out);
    }

    private static void renderPreviewVisualizerModes(File out) throws Exception {
        BufferedImage img = new BufferedImage(1600, 1000, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = begin(img);
        fillRound(g, 0, 0, 1600, 1000, 0, new Color(0x020408));

        g.setFont(bold(34));
        g.setColor(Color.WHITE);
        g.drawString("5 Selectable Real-Time FFT Visualizer Designs", 70, 74);
        g.setFont(sans(19));
        g.setColor(new Color(0x8FA6BC));
        g.drawString("Hardware FFT session capture with automatic idle suspend (0.0% background draw when music pauses)", 70, 108);

        String[] titles = {
            "1. Dynamic Frequency Bars",
            "2. Circular Radial Pulse",
            "3. Layered Fluid Waveform",
            "4. Mirror Symmetrical Spectrum",
            "5. LED Studio VU Matrix"
        };
        int[][] boxes = {
            {70, 150, 468, 365},
            {566, 150, 468, 365},
            {1062, 150, 468, 365},
            {70, 548, 710, 382},
            {820, 548, 710, 382}
        };

        for (int idx = 0; idx < 5; idx++) {
            int bx = boxes[idx][0], by = boxes[idx][1], bw = boxes[idx][2], bh = boxes[idx][3];
            fillRound(g, bx, by, bw, bh, 22, new Color(0x080D14));
            strokeRound(g, bx, by, bw, bh, 22, new Color(0x213144), 1.6f);
            g.setFont(bold(20));
            g.setColor(new Color(0x00E5FF));
            g.drawString(titles[idx], bx + 24, by + 40);

            int cx = bx + 24, cy = by + 64, cw = bw - 48, ch = bh - 88;
            fillRound(g, cx, cy, cw, ch, 16, new Color(0x03060A));

            if (idx == 0) {
                for (int i = 0; i < 20; i++) {
                    int h = (int) (45 + 165 * Math.abs(Math.sin(i * 0.42 + 0.7)));
                    int x = cx + 16 + i * 20;
                    g.setPaint(new GradientPaint(x, cy + ch - h, new Color(0x00E5FF), x, cy + ch, new Color(0x00E676)));
                    g.fill(new RoundRectangle2D.Double(x, cy + ch - h - 14, 13, h, 8, 8));
                }
            } else if (idx == 1) {
                int centerX = cx + cw / 2, centerY = cy + ch / 2;
                g.setColor(new Color(0x00E5FF));
                g.setStroke(new BasicStroke(4f));
                g.draw(new Ellipse2D.Double(centerX - 62, centerY - 62, 124, 124));
                g.setStroke(new BasicStroke(3f));
                for (int a = 0; a < 36; a++) {
                    double rad = a * (Math.PI * 2.0 / 36.0);
                    double len = 68 + 48 * Math.abs(Math.sin(a * 0.6));
                    g.setColor(a % 2 == 0 ? new Color(0x00E676) : new Color(0xD500F9));
                    g.drawLine(
                        (int) (centerX + Math.cos(rad) * 62),
                        (int) (centerY + Math.sin(rad) * 62),
                        (int) (centerX + Math.cos(rad) * len),
                        (int) (centerY + Math.sin(rad) * len)
                    );
                }
            } else if (idx == 2) {
                Path2D p = new Path2D.Double();
                p.moveTo(cx + 12, cy + ch * 0.65);
                p.curveTo(cx + cw * 0.3, cy + 30, cx + cw * 0.65, cy + ch - 20, cx + cw - 12, cy + ch * 0.45);
                g.setPaint(new GradientPaint(cx, cy, new Color(0x00E5FF), cx + cw, cy, new Color(0xFF2E93)));
                g.setStroke(new BasicStroke(5f));
                g.draw(p);
            } else if (idx == 3) {
                int midY = cy + ch / 2;
                for (int i = 0; i < 28; i++) {
                    int h = (int) (22 + 95 * Math.abs(Math.cos(i * 0.38)));
                    int x = cx + 22 + i * 22;
                    g.setColor(i % 3 == 0 ? new Color(0x00E676) : new Color(0x00E5FF));
                    g.fill(new RoundRectangle2D.Double(x, midY - h, 14, h * 2, 8, 8));
                }
            } else {
                for (int c = 0; c < 18; c++) {
                    int lit = (int) (3 + 7 * Math.abs(Math.sin(c * 0.55)));
                    for (int r = 0; r < 10; r++) {
                        int lx = cx + 24 + c * 34;
                        int ly = cy + ch - 26 - r * 24;
                        Color lc = r < lit ? (r >= 8 ? new Color(0xFF5252) : r >= 6 ? new Color(0xFFB300) : new Color(0x00E676)) : new Color(0x141D28);
                        fillRound(g, lx, ly, 26, 17, 4, lc);
                    }
                }
            }
        }

        g.dispose();
        ImageIO.write(img, "PNG", out);
    }

    private static void renderPreviewEdgeCustomizer(File out) throws Exception {
        BufferedImage img = new BufferedImage(1600, 1000, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = begin(img);
        fillRound(g, 0, 0, 1600, 1000, 0, new Color(0x020307));

        // Glowing 4-sided frame around entire canvas preview
        g.setPaint(new GradientPaint(0, 0, new Color(0x00E5FF), 1600, 1000, new Color(0xFF2E93)));
        g.setStroke(new BasicStroke(18f));
        g.draw(new RoundRectangle2D.Double(24, 24, 1552, 952, 64, 64));

        g.setFont(bold(34));
        g.setColor(Color.WHITE);
        g.drawString("4-Sided Edge-Lighting Customizer Sheet", 80, 96);
        g.setFont(sans(19));
        g.setColor(new Color(0x9BB2C7));
        g.drawString("2/3-Stop Gradients • Split Bass vs Vocal Channels • Corner Radius Matching • Blur Spread (0–28 dp)", 80, 130);

        fillRound(g, 80, 175, 1440, 745, 26, new Color(0x0A1018));
        strokeRound(g, 80, 175, 1440, 745, 26, new Color(0x233447), 1.6f);

        pill(g, "CUSTOM 3-STOP GRADIENT", 120, 212, new Color(0x0E2433), new Color(0x00E5FF), new Color(0x00E5FF));
        pill(g, "BASS vs VOCAL SPLIT", 380, 212, new Color(0x2B1024), new Color(0xFF2E93), new Color(0xFF2E93));
        pill(g, "CORNER RADIUS: 32 dp", 620, 212, new Color(0x0B271A), new Color(0x00E676), new Color(0x00E676));

        // Live Border Preview Strip inside sheet
        fillRound(g, 120, 275, 1360, 120, 28, new Color(0x04070B));
        g.setPaint(new GradientPaint(120, 275, new Color(0x00E5FF), 1480, 395, new Color(0x00E676)));
        g.setStroke(new BasicStroke(8f));
        g.draw(new RoundRectangle2D.Double(124, 279, 1352, 112, 26, 26));
        g.setFont(bold(22));
        g.setColor(Color.WHITE);
        g.drawString("Live 4-Sided Border Geometry & Blur Preview", 160, 342);

        String[][] sliders = {
            {"Border Thickness", "4.8 dp", "0.52"},
            {"Corner Radius Match", "32 dp", "0.66"},
            {"Neon Glow Blur Spread", "20 dp", "0.71"},
            {"Opacity / Brightness", "92%", "0.88"},
            {"Beat Pulse Sensitivity", "1.45x", "0.55"},
            {"Shimmer Flow Speed", "1.6x", "0.62"}
        };
        int y = 435;
        for (int i = 0; i < sliders.length; i++) {
            int colX = (i % 2 == 0) ? 120 : 820;
            int rowY = y + (i / 2) * 145;
            fillRound(g, colX, rowY, 660, 118, 16, new Color(0x101925));
            g.setFont(bold(18));
            g.setColor(Color.WHITE);
            g.drawString(sliders[i][0], colX + 22, rowY + 40);
            g.setFont(mono(18));
            g.setColor(new Color(0x00E5FF));
            g.drawString(sliders[i][1], colX + 540, rowY + 40);
            fillRound(g, colX + 22, rowY + 72, 616, 12, 12, new Color(0x1C2B3D));
            double frac = Double.parseDouble(sliders[i][2]);
            int fillW = (int) (616 * frac);
            fillRound(g, colX + 22, rowY + 72, fillW, 12, 12, i % 2 == 0 ? new Color(0x00E5FF) : new Color(0x00E676));
            g.setColor(Color.WHITE);
            g.fill(new Ellipse2D.Double(colX + 22 + fillW - 11, rowY + 67, 22, 22));
        }

        g.dispose();
        ImageIO.write(img, "PNG", out);
    }

    private static void renderPreviewMacOsMenuBar(File out) throws Exception {
        BufferedImage img = new BufferedImage(1600, 1000, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = begin(img);
        GradientPaint desktopBg = new GradientPaint(0, 0, new Color(0x0A1322), 1600, 1000, new Color(0x1D0E2E));
        fillRound(g, 0, 0, 1600, 1000, 0, desktopBg);

        // macOS Menu Bar top strip
        fillRound(g, 0, 0, 1600, 44, 0, new Color(0xCC0C1119, true));
        g.setFont(bold(16));
        g.setColor(Color.WHITE);
        g.drawString("Finder    File    Edit    View    Window    Help", 36, 28);
        pill(g, "EQ PRO  |  M4 AIR", 1180, 8, new Color(0x00E5FF), Color.BLACK, null);
        g.setFont(bold(15));
        g.setColor(Color.WHITE);
        g.drawString("Wed 1:30 PM", 1410, 28);

        // Centered Menu Bar Popover Window
        int px = 490, py = 74, pw = 620, ph = 850;
        fillRound(g, px, py, pw, ph, 24, new Color(0xE8080C12, true));
        strokeRound(g, px, py, pw, ph, 24, new Color(0x00E5FF), 2.2f);

        g.setFont(bold(26));
        g.setColor(Color.WHITE);
        g.drawString("EQUILISER PRO", px + 30, py + 54);
        pill(g, "M4 SILICON • LSUIElement", px + 260, py + 30, new Color(0x0B262E), new Color(0x00E5FF), new Color(0x00E5FF));

        g.setFont(sans(16));
        g.setColor(new Color(0x98AFC4));
        g.drawString("Output: MacBook Air M4 Speakers • CoreAudio AVAudioUnitEQ", px + 30, py + 86);

        fillRound(g, px + 30, py + 114, pw - 60, 150, 16, new Color(0x0E1622));
        Path2D curve = new Path2D.Double();
        curve.moveTo(px + 50, py + 215);
        curve.curveTo(px + 180, py + 140, px + 340, py + 235, px + pw - 50, py + 150);
        g.setPaint(new GradientPaint(px + 50, py + 150, new Color(0x00E5FF), px + pw - 50, py + 150, new Color(0x00E676)));
        g.setStroke(new BasicStroke(4f));
        g.draw(curve);

        // 10 faders inside popover
        double[] m4Gains = {1.4, 3.8, 1.2, -1.8, -0.8, 0.8, 2.4, 2.6, 1.8, 2.6};
        String[] labels = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};
        fillRound(g, px + 30, py + 286, pw - 60, 310, 16, new Color(0x0E1622));
        for (int i = 0; i < 10; i++) {
            int cx = px + 68 + i * 54;
            int ty = (int) (py + 440 - (m4Gains[i] / 12.0) * 95);
            fillRound(g, cx - 3, py + 335, 6, 205, 6, new Color(0x1E2D40));
            fillRound(g, cx - 3, Math.min(ty, py + 440), 6, Math.abs(ty - (py + 440)), 6, new Color(0x00E5FF));
            g.setColor(new Color(0x00E5FF));
            g.fill(new Ellipse2D.Double(cx - 8, ty - 8, 16, 16));
            g.setFont(mono(11));
            g.drawString(labels[i], cx - 10, py + 570);
        }

        // Dynamics + Footer
        fillRound(g, px + 30, py + 618, pw - 60, 120, 16, new Color(0x0E1622));
        g.setFont(bold(16));
        g.setColor(Color.WHITE);
        g.drawString("Apple DynamicsProcessor Limiter (-0.1 dBFS)", px + 52, py + 654);
        g.setFont(sans(15));
        g.setColor(new Color(0x00E676));
        g.drawString("Zero-Idle Tap Suspension: removeTap(onBus: 0) active when closed", px + 52, py + 686);
        g.setColor(new Color(0x98AFC4));
        g.drawString("SMAppService.mainApp: Launch at Login Enabled", px + 52, py + 716);

        pill(g, "IMPORT JSON", px + 30, py + 768, new Color(0x162230), Color.WHITE, new Color(0x324B66));
        pill(g, "EXPORT JSON", px + 160, py + 768, new Color(0x162230), Color.WHITE, new Color(0x324B66));
        pill(g, "ZERO DOCK CLUTTER", px + 390, py + 768, new Color(0x0B261B), new Color(0x00E676), new Color(0x00E676));

        g.dispose();
        ImageIO.write(img, "PNG", out);
    }
}
