import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import * as esbuild from "esbuild";
import JavaScriptObfuscator from "javascript-obfuscator";
import { createPackageWithOptions } from "@electron/asar";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const winRoot = path.resolve(__dirname, "..");
const distApp = path.join(winRoot, "dist-app");
const distDir = path.join(winRoot, "dist");

function obfuscateBundle(code, { target = "node", selfDefend = false } = {}) {
  const res = JavaScriptObfuscator.obfuscate(code, {
    compact: true,
    identifierNamesGenerator: "hexadecimal",
    renameGlobals: false,
    controlFlowFlattening: true,
    controlFlowFlatteningThreshold: 0.45,
    deadCodeInjection: true,
    deadCodeInjectionThreshold: 0.18,
    stringArray: true,
    stringArrayEncoding: ["base64"],
    stringArrayRotate: true,
    stringArrayShuffle: true,
    stringArrayThreshold: 0.75,
    selfDefending: selfDefend,
    disableConsoleOutput: true,
    sourceMap: false,
    target
  });
  return res.getObfuscatedCode();
}

function copyDirRecursive(src, dest) {
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyDirRecursive(s, d);
    else fs.copyFileSync(s, d);
  }
}

function assertZeroMapsOrPdbs(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      assertZeroMapsOrPdbs(full);
    } else if (entry.name.endsWith(".map") || entry.name.endsWith(".pdb")) {
      throw new Error(`Disallowed debug artifact in production bundle: ${full}`);
    }
  }
}

async function buildJsTarget({ entry, outFile, platform, format, external = [], targetEnv, selfDefend = false }) {
  const result = await esbuild.build({
    entryPoints: [entry],
    bundle: true,
    platform,
    format,
    external,
    minify: true,
    sourcemap: false,
    legalComments: "none",
    drop: ["console", "debugger"],
    logOverride: format === "cjs" ? { "empty-import-meta": "silent" } : {},
    write: false
  });
  const minified = result.outputFiles[0].text;
  const obfuscated = obfuscateBundle(minified, { target: targetEnv, selfDefend });
  fs.mkdirSync(path.dirname(outFile), { recursive: true });
  fs.writeFileSync(outFile, obfuscated, "utf8");
  execFileSync(process.execPath, ["--check", outFile], { stdio: "pipe" });
}

async function main() {
  fs.rmSync(distApp, { recursive: true, force: true });
  fs.mkdirSync(distDir, { recursive: true });

  const nativeBinSrc = path.join(winRoot, "build", "Release", "wasapi_dsp.node");
  if (fs.existsSync(nativeBinSrc) && process.platform !== "win32") {
    try {
      execFileSync("strip", ["-x", nativeBinSrc], { stdio: "pipe" });
    } catch {
    }
  }

  await buildJsTarget({
    entry: path.join(winRoot, "src/main/main.mjs"),
    outFile: path.join(distApp, "src/main/main.cjs"),
    platform: "node",
    format: "cjs",
    external: ["electron"],
    targetEnv: "node",
    selfDefend: false
  });

  await buildJsTarget({
    entry: path.join(winRoot, "src/main/preload.cjs"),
    outFile: path.join(distApp, "src/main/preload.cjs"),
    platform: "node",
    format: "cjs",
    external: ["electron"],
    targetEnv: "node",
    selfDefend: false
  });

  await buildJsTarget({
    entry: path.join(winRoot, "src/renderer/app.js"),
    outFile: path.join(distApp, "src/renderer/app.js"),
    platform: "browser",
    format: "iife",
    targetEnv: "browser-no-eval",
    selfDefend: true
  });

  await buildJsTarget({
    entry: path.join(winRoot, "src/renderer/edge-overlay.js"),
    outFile: path.join(distApp, "src/renderer/edge-overlay.js"),
    platform: "browser",
    format: "iife",
    targetEnv: "browser-no-eval",
    selfDefend: true
  });

  const cssRaw = fs.readFileSync(path.join(winRoot, "src/renderer/styles.css"), "utf8");
  const cssMin = await esbuild.transform(cssRaw, {
    loader: "css",
    minify: true,
    sourcemap: false,
    legalComments: "none"
  });
  fs.writeFileSync(path.join(distApp, "src/renderer/styles.css"), cssMin.code, "utf8");

  for (const htmlFile of ["index.html", "edge-overlay.html", "splash.html"]) {
    fs.copyFileSync(
      path.join(winRoot, "src/renderer", htmlFile),
      path.join(distApp, "src/renderer", htmlFile)
    );
  }

  copyDirRecursive(path.join(winRoot, "assets"), path.join(distApp, "assets"));

  if (fs.existsSync(nativeBinSrc)) {
    const destNode = path.join(distApp, "build/Release/wasapi_dsp.node");
    fs.mkdirSync(path.dirname(destNode), { recursive: true });
    fs.copyFileSync(nativeBinSrc, destNode);
  }

  const rootPkg = JSON.parse(fs.readFileSync(path.join(winRoot, "package.json"), "utf8"));
  const prodPkg = {
    name: rootPkg.name,
    version: rootPkg.version,
    buildVersion: rootPkg.buildVersion || "3",
    description: rootPkg.description,
    main: "src/main/main.cjs",
    private: true
  };
  fs.writeFileSync(path.join(distApp, "package.json"), JSON.stringify(prodPkg, null, 2), "utf8");

  assertZeroMapsOrPdbs(distApp);

  const asarOut = path.join(distDir, "app.asar");
  await createPackageWithOptions(distApp, asarOut, {
    unpack: "{*.node,**/*.ogg,**/*.ico,**/*.png,**/*.json}"
  });

  assertZeroMapsOrPdbs(distDir);

  console.log(JSON.stringify({
    status: "OK",
    version: rootPkg.version,
    buildVersion: rootPkg.buildVersion || "3",
    asarArchive: asarOut,
    asarBytes: fs.statSync(asarOut).size,
    nativeAddonBundled: fs.existsSync(nativeBinSrc),
    sourceMaps: 0
  }));
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
