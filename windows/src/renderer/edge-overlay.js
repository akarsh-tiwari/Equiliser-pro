const canvas = document.getElementById("edgeCanvas");
const ctx = canvas.getContext("2d");

let currentConfig = null;
let latestFrame = { bassEnergy: 0, vocalEnergy: 0, isPlaying: false };
let smoothedEnergy = 0;
let rafId = null;

function resize() {
  const dpr = window.devicePixelRatio || 1;
  canvas.width = Math.floor(window.innerWidth * dpr);
  canvas.height = Math.floor(window.innerHeight * dpr);
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
}
window.addEventListener("resize", resize);
resize();

function resolveColors(cfg) {
  const eg = cfg?.edgeGlow || {};
  switch (eg.colorTheme) {
    case "CYBER_CYAN": return ["#00E5FF", "#00E676"];
    case "RGB_SPECTRUM": return ["#FF2A85", "#00E5FF"];
    case "BASS_RED_GOLD": return ["#FF3D00", "#FFB300"];
    case "AMOLED_WHITE": return ["#FFFFFF", "#94A3B8"];
    case "CUSTOM": return [eg.customColor || "#00E5FF", eg.secondaryColor || "#FF2A85"];
    case "ADAPTIVE_THEME":
    default: {
      const themeMap = {
        AMOLED_PITCH_BLACK: ["#00E5FF", "#00E676"],
        FROSTED_TRANSLUCENT_GLASS: ["#38BDF8", "#34D399"],
        MIDNIGHT_CYBERPUNK_NEON: ["#FF2A85", "#00F0FF"],
        WARM_STUDIO_AMBER: ["#FFB300", "#FF6D00"],
        MINIMALIST_LIGHT_SILVER: ["#0284C7", "#10B981"],
        CUSTOM_GRADIENT: [cfg?.customAccent || "#7C4DFF", "#00E5FF"]
      };
      return themeMap[cfg?.backgroundTheme] || ["#00E5FF", "#00E676"];
    }
  }
}

function drawFrame() {
  rafId = null;
  const w = window.innerWidth;
  const h = window.innerHeight;
  ctx.clearRect(0, 0, w, h);

  const eg = currentConfig?.edgeGlow;
  if (!currentConfig?.dspEnabled || !eg?.enabled || !latestFrame.isPlaying) {
    return;
  }

  let raw = 0;
  if (eg.triggerMode === "BASS_ONLY") raw = latestFrame.bassEnergy || 0;
  else if (eg.triggerMode === "VOCALS_ONLY") raw = latestFrame.vocalEnergy || 0;
  else raw = Math.max(latestFrame.bassEnergy || 0, (latestFrame.vocalEnergy || 0) * 0.9);

  const target = Math.min(1, raw * (eg.beatSensitivity || 1.25));
  smoothedEnergy = smoothedEnergy * 0.65 + target * 0.35;
  if (smoothedEnergy < 0.015) return;

  const [c1, c2] = resolveColors(currentConfig);
  const thickness = Math.max(1, (eg.thicknessDp || 4) * (0.6 + smoothedEnergy * 0.85));
  const radius = Math.max(0, eg.cornerRadiusDp || 16);
  const spread = Math.max(0, (eg.glowSpreadDp || 18) * smoothedEnergy);
  const alpha = Math.min(1, (eg.opacity || 0.85) * (0.25 + smoothedEnergy * 0.75));

  const grad = ctx.createLinearGradient(0, 0, w, h);
  grad.addColorStop(0, c1);
  grad.addColorStop(0.5, c2);
  grad.addColorStop(1, c1);

  ctx.save();
  ctx.globalAlpha = alpha;
  ctx.strokeStyle = grad;
  ctx.lineWidth = thickness;
  ctx.shadowColor = c1;
  ctx.shadowBlur = spread;

  const inset = thickness * 0.5 + 1;
  ctx.beginPath();
  ctx.roundRect(inset, inset, Math.max(1, w - inset * 2), Math.max(1, h - inset * 2), radius);
  ctx.stroke();
  ctx.restore();

  rafId = requestAnimationFrame(drawFrame);
}

function scheduleDraw() {
  if (!rafId) {
    rafId = requestAnimationFrame(drawFrame);
  }
}

window.equiliserApi.onConfigChanged((cfg) => {
  currentConfig = cfg;
  scheduleDraw();
});

window.equiliserApi.onSpectrumFrame((frame) => {
  latestFrame = frame || { bassEnergy: 0, vocalEnergy: 0, isPlaying: false };
  scheduleDraw();
});
