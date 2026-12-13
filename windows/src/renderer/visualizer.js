export function resolvePaletteColors(paletteId, themeAccentPrimary, themeAccentSecondary) {
  switch (paletteId) {
    case "CYAN_EMERALD":
      return ["#00E5FF", "#00E676"];
    case "NEON_PURPLE_PINK":
      return ["#7C4DFF", "#FF2A85"];
    case "FIRE_GOLD":
      return ["#FF6D00", "#FFD600"];
    case "ADAPTIVE_ACCENT":
      return ["#38BDF8", "#818CF8"];
    case "MATCH_THEME":
    default:
      return [themeAccentPrimary || "#00E5FF", themeAccentSecondary || "#00E676"];
  }
}

export class VisualizerRenderer {
  constructor(canvas) {
    this.canvas = canvas;
    this.ctx = canvas.getContext("2d");
    this.smoothBins = new Float32Array(32);
    this.peakBins = new Float32Array(32);
    this.smoothBass = 0;
    this.particles = Array.from({ length: 36 }, (_, i) => ({
      angle: (i / 36) * Math.PI * 2,
      radius: 0.15 + (i % 5) * 0.08,
      speed: 0.008 + (i % 4) * 0.004
    }));
  }

  resize() {
    const rect = this.canvas.getBoundingClientRect();
    if (!rect.width || !rect.height) return;
    const dpr = window.devicePixelRatio || 1;
    this.canvas.width = Math.floor(rect.width * dpr);
    this.canvas.height = Math.floor(rect.height * dpr);
    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  render(frame, style, paletteColors, paused, idleLabel = "") {
    const rect = this.canvas.getBoundingClientRect();
    const w = rect.width || this.canvas.clientWidth || 600;
    const h = rect.height || this.canvas.clientHeight || 150;
    const ctx = this.ctx;
    ctx.clearRect(0, 0, w, h);

    const rawBins = Array.isArray(frame?.bins) && frame.bins.length ? frame.bins : new Array(32).fill(0);
    const [c1, c2] = paletteColors;
    const grad = ctx.createLinearGradient(0, 0, w, 0);
    grad.addColorStop(0, c1);
    grad.addColorStop(1, c2);

    if (paused || !frame?.isPlaying) {
      for (let i = 0; i < 32; i++) {
        this.smoothBins[i] *= 0.72;
        this.peakBins[i] *= 0.72;
      }
      ctx.save();
      ctx.strokeStyle = c1;
      ctx.globalAlpha = 0.28;
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.moveTo(12, h * 0.5);
      ctx.lineTo(w - 12, h * 0.5);
      ctx.stroke();
      ctx.fillStyle = "#8E9BAE";
      ctx.font = "600 11px Segoe UI, sans-serif";
      ctx.textAlign = "center";
      const msg = idleLabel || (paused ? "Visualizer paused (Power Saver)" : "Idle — waiting for Windows audio playback");
      ctx.fillText(msg, w * 0.5, h * 0.5 - 10);
      ctx.restore();
      return;
    }

    for (let i = 0; i < 32; i++) {
      const target = Math.max(0, Math.min(1, Number(rawBins[i]) || 0));
      const alpha = target > this.smoothBins[i] ? 0.52 : 0.24;
      this.smoothBins[i] += alpha * (target - this.smoothBins[i]);
      if (this.smoothBins[i] >= this.peakBins[i]) {
        this.peakBins[i] = this.smoothBins[i];
      } else {
        this.peakBins[i] = Math.max(0, this.peakBins[i] - 0.012);
      }
    }
    this.smoothBass += 0.35 * ((frame.bassEnergy || 0) - this.smoothBass);

    switch (style) {
      case "CIRCULAR_HALO":
        this.drawCircularHalo(ctx, w, h, this.smoothBins, c1, c2, this.smoothBass);
        break;
      case "SUB_BASS_EARTHQUAKE":
        this.drawBassQuake(ctx, w, h, this.smoothBins, grad, this.smoothBass);
        break;
      case "BEZIER_FLUID_WAVE":
        this.drawBezierWave(ctx, w, h, this.smoothBins, grad, c1);
        break;
      case "MIRROR_SYMMETRICAL":
        this.drawMirrorBars(ctx, w, h, this.smoothBins, grad);
        break;
      case "PARTICLE_STARBURST":
        this.drawStarburst(ctx, w, h, this.smoothBins, c1, c2, this.smoothBass);
        break;
      case "RETRO_LED_VU":
        this.drawRetroLed(ctx, w, h, this.smoothBins, c1, c2);
        break;
      case "MINIMAL_VOCAL_LINE":
        this.drawMinimalVocalLine(ctx, w, h, this.smoothBins, grad);
        break;
      case "CLASSIC_BARS":
      default:
        this.drawClassicBars(ctx, w, h, this.smoothBins, this.peakBins, grad, c2);
        break;
    }
  }

  drawClassicBars(ctx, w, h, bins, peaks, grad, peakColor) {
    const n = bins.length;
    const gap = 4;
    const barW = Math.max(3, (w - gap * (n + 1)) / n);
    ctx.fillStyle = grad;
    for (let i = 0; i < n; i++) {
      const val = Math.max(0.03, Math.min(1, bins[i]));
      const bh = val * (h - 22);
      const x = gap + i * (barW + gap);
      const y = h - 10 - bh;
      ctx.beginPath();
      ctx.roundRect(x, y, barW, bh, 3);
      ctx.fill();
    }
    ctx.fillStyle = peakColor;
    for (let i = 0; i < n; i++) {
      const ph = Math.max(0.04, Math.min(1, peaks[i])) * (h - 22);
      const x = gap + i * (barW + gap);
      const py = Math.max(4, h - 12 - ph);
      ctx.fillRect(x, py, barW, 2);
    }
  }

  drawMirrorBars(ctx, w, h, bins, grad) {
    const n = bins.length;
    const gap = 4;
    const barW = Math.max(3, (w - gap * (n + 1)) / n);
    const cy = h * 0.5;
    ctx.fillStyle = grad;
    for (let i = 0; i < n; i++) {
      const val = Math.max(0.04, Math.min(1, bins[i]));
      const bh = val * (h * 0.44);
      const x = gap + i * (barW + gap);
      ctx.beginPath();
      ctx.roundRect(x, cy - bh, barW, bh * 2, 3);
      ctx.fill();
    }
  }

  drawRetroLed(ctx, w, h, bins, c1, c2) {
    const n = bins.length;
    const cols = n;
    const rows = 10;
    const gapX = 4;
    const gapY = 3;
    const cellW = Math.max(3, (w - gapX * (cols + 1)) / cols);
    const cellH = Math.max(3, (h - 16 - gapY * (rows - 1)) / rows);
    for (let i = 0; i < cols; i++) {
      const lit = Math.round(Math.max(0, Math.min(1, bins[i])) * rows);
      const x = gapX + i * (cellW + gapX);
      for (let r = 0; r < rows; r++) {
        const y = h - 8 - (r + 1) * cellH - r * gapY;
        ctx.fillStyle = r < lit ? (r > 7 ? "#FF2A85" : r > 4 ? c2 : c1) : "rgba(255,255,255,0.06)";
        ctx.fillRect(x, y, cellW, cellH);
      }
    }
  }

  drawCircularHalo(ctx, w, h, bins, c1, c2, bass) {
    const cx = w * 0.5;
    const cy = h * 0.5;
    const baseR = Math.min(w, h) * 0.26 + bass * 8;
    const n = bins.length;
    ctx.save();
    for (let i = 0; i < n; i++) {
      const angle = (i / n) * Math.PI * 2 - Math.PI * 0.5;
      const len = 6 + bins[i] * (Math.min(w, h) * 0.2);
      const x1 = cx + Math.cos(angle) * baseR;
      const y1 = cy + Math.sin(angle) * baseR;
      const x2 = cx + Math.cos(angle) * (baseR + len);
      const y2 = cy + Math.sin(angle) * (baseR + len);
      ctx.strokeStyle = i % 2 === 0 ? c1 : c2;
      ctx.lineWidth = 3;
      ctx.lineCap = "round";
      ctx.beginPath();
      ctx.moveTo(x1, y1);
      ctx.lineTo(x2, y2);
      ctx.stroke();
    }
    ctx.restore();
  }

  drawBezierWave(ctx, w, h, bins, grad, c1) {
    const n = bins.length;
    ctx.save();
    ctx.beginPath();
    ctx.moveTo(0, h * 0.85);
    for (let i = 0; i < n; i++) {
      const x = (i / (n - 1)) * w;
      const y = h * 0.85 - bins[i] * (h * 0.68);
      if (i === 0) ctx.lineTo(x, y);
      else {
        const px = ((i - 1) / (n - 1)) * w;
        const py = h * 0.85 - bins[i - 1] * (h * 0.68);
        const mx = (px + x) * 0.5;
        ctx.quadraticCurveTo(px, py, mx, (py + y) * 0.5);
      }
    }
    ctx.strokeStyle = grad;
    ctx.lineWidth = 2.6;
    ctx.stroke();
    ctx.lineTo(w, h);
    ctx.lineTo(0, h);
    ctx.closePath();
    ctx.fillStyle = c1;
    ctx.globalAlpha = 0.14;
    ctx.fill();
    ctx.restore();
  }

  drawBassQuake(ctx, w, h, bins, grad, bass) {
    const cy = h * 0.5;
    const amp = (0.25 + bass * 0.75) * (h * 0.42);
    ctx.save();
    ctx.beginPath();
    for (let i = 0; i < bins.length; i++) {
      const x = (i / (bins.length - 1)) * w;
      const sign = i % 2 === 0 ? 1 : -1;
      const y = cy + sign * bins[i] * amp;
      if (i === 0) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    }
    ctx.strokeStyle = grad;
    ctx.lineWidth = 3;
    ctx.stroke();
    ctx.restore();
  }

  drawMinimalVocalLine(ctx, w, h, bins, grad) {
    const cy = h * 0.55;
    ctx.save();
    ctx.beginPath();
    for (let i = 0; i < bins.length; i++) {
      const x = (i / (bins.length - 1)) * w;
      const y = cy - bins[i] * (h * 0.36);
      if (i === 0) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    }
    ctx.strokeStyle = grad;
    ctx.lineWidth = 2.2;
    ctx.stroke();
    ctx.restore();
  }

  drawStarburst(ctx, w, h, bins, c1, c2, bass) {
    const cx = w * 0.5;
    const cy = h * 0.5;
    const maxR = Math.min(w, h) * 0.44;
    ctx.save();
    for (let i = 0; i < this.particles.length; i++) {
      const p = this.particles[i];
      p.angle += p.speed * (1 + bass * 2.5);
      const energy = bins[i % bins.length] || 0;
      const r = (p.radius + energy * 0.65) * maxR;
      const x = cx + Math.cos(p.angle) * r;
      const y = cy + Math.sin(p.angle) * r;
      ctx.fillStyle = i % 2 === 0 ? c1 : c2;
      ctx.beginPath();
      ctx.arc(x, y, 2 + energy * 4, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.restore();
  }
}
