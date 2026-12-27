import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const safariDir = path.resolve(__dirname, "..");
const repoRoot = path.resolve(safariDir, "..");
const winRequire = createRequire(path.join(repoRoot, "windows", "package.json"));
const safariRequire = createRequire(import.meta.url);

function requireBuildDependency(name) {
  try {
    return winRequire(name);
  } catch (error) {
    if (error?.code !== "MODULE_NOT_FOUND") throw error;
    return safariRequire(name);
  }
}

const esbuild = requireBuildDependency("esbuild");
const JavaScriptObfuscator = requireBuildDependency("javascript-obfuscator");

const srcDir = path.join(safariDir, "src");
const extDir = path.join(safariDir, "extension");
const studioDir = path.join(safariDir, "studio");
const releasesDir = path.join(repoRoot, "releases");
const extensionOnly = process.argv.includes("--extension-only");

function obfuscateCode(code, { isModule = false, selfDefend = false } = {}) {
  const result = JavaScriptObfuscator.obfuscate(code, {
    compact: true,
    identifierNamesGenerator: "hexadecimal",
    renameGlobals: false,
    controlFlowFlattening: true,
    controlFlowFlatteningThreshold: 0.35,
    deadCodeInjection: true,
    deadCodeInjectionThreshold: 0.12,
    stringArray: true,
    stringArrayEncoding: ["base64"],
    stringArrayRotate: true,
    stringArrayShuffle: true,
    stringArrayThreshold: 0.75,
    unicodeEscapeSequence: false,
    selfDefending: selfDefend,
    disableConsoleOutput: true,
    sourceMap: false,
    target: "browser-no-eval",
    ignoreImports: isModule
  });
  return result.getObfuscatedCode();
}

async function bundleAndObfuscate({ entry, outFile, format = "esm", selfDefend = false }) {
  const bundled = await esbuild.build({
    entryPoints: [entry],
    bundle: true,
    format,
    platform: "browser",
    target: ["safari17"],
    charset: "utf8",
    minify: true,
    sourcemap: false,
    legalComments: "none",
    drop: ["console", "debugger"],
    write: false
  });
  const minifiedJs = bundled.outputFiles[0].text;
  const obfuscatedJs = obfuscateCode(minifiedJs, { isModule: format === "esm", selfDefend });
  fs.writeFileSync(outFile, obfuscatedJs, "utf8");
  execFileSync(process.execPath, ["--check", outFile], { stdio: "pipe" });
}

function readCanonicalVersion() {
  return fs.readFileSync(path.join(repoRoot, "VERSION"), "utf8").trim();
}

function packageReleaseZip(version) {
  fs.mkdirSync(releasesDir, { recursive: true });
  const zipPath = path.join(releasesDir, `Equiliser-Pro-v${version}-Safari-Extension.zip`);
  if (fs.existsSync(zipPath)) {
    fs.unlinkSync(zipPath);
  }
  execFileSync(
    "zip",
    [
      "-r",
      zipPath,
      "extension",
      "studio",
      "ENABLE_IN_SAFARI.txt",
      "-x",
      "*.map",
      "*.DS_Store"
    ],
    { cwd: safariDir, stdio: "pipe" }
  );
  return zipPath;
}

async function main() {
  for (const dir of [extDir, studioDir]) {
    for (const f of fs.readdirSync(dir)) {
      if (f.endsWith(".map")) {
        fs.unlinkSync(path.join(dir, f));
      }
    }
  }

  const expectedVersion = readCanonicalVersion();
  const manifestPath = path.join(safariDir, "manifest.json");
  const extensionManifestPath = path.join(extDir, "manifest.json");
  const manifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
  if (manifest.version !== expectedVersion) {
    throw new Error(`Expected safari/manifest.json version === "${expectedVersion}", got "${manifest.version}"`);
  }
  fs.copyFileSync(manifestPath, extensionManifestPath);

  await bundleAndObfuscate({
    entry: path.join(srcDir, "content_dsp.js"),
    outFile: path.join(extDir, "content_dsp.js"),
    format: "iife",
    selfDefend: true
  });

  await bundleAndObfuscate({
    entry: path.join(srcDir, "popup.js"),
    outFile: path.join(extDir, "popup.js"),
    format: "esm",
    selfDefend: false
  });

  await bundleAndObfuscate({
    entry: path.join(srcDir, "background.js"),
    outFile: path.join(extDir, "background.js"),
    format: "esm",
    selfDefend: false
  });

  await bundleAndObfuscate({
    entry: path.join(safariDir, "shared", "dsp_core.mjs"),
    outFile: path.join(extDir, "dsp_core.mjs"),
    format: "esm",
    selfDefend: false
  });

  if (!extensionOnly) {
    await bundleAndObfuscate({
      entry: path.join(studioDir, "studio.src.js"),
      outFile: path.join(studioDir, "studio.min.js"),
      format: "iife",
      selfDefend: true
    });
  }

  const cssRaw = fs.readFileSync(path.join(srcDir, "popup.css"), "utf8");
  const cssMin = await esbuild.transform(cssRaw, {
    loader: "css",
    minify: true,
    sourcemap: false,
    legalComments: "none"
  });
  fs.writeFileSync(path.join(extDir, "popup.css"), cssMin.code, "utf8");
  fs.copyFileSync(path.join(srcDir, "popup.html"), path.join(extDir, "popup.html"));

  const mapFiles = [];
  function scanMaps(dir) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory() && entry.name !== "node_modules") scanMaps(full);
      else if (entry.name.endsWith(".map")) mapFiles.push(full);
    }
  }
  scanMaps(safariDir);
  if (mapFiles.length > 0) {
    throw new Error(`Unexpected source map files generated: ${mapFiles.join(", ")}`);
  }

  const zipOut = extensionOnly ? null : packageReleaseZip(expectedVersion);

  console.log(JSON.stringify({
    status: "OK",
    version: manifest.version,
    extensionBundles: ["background.js", "content_dsp.js", "popup.js", "dsp_core.mjs", "popup.css", "popup.html"],
    studioBundle: extensionOnly ? null : "studio/studio.min.js",
    releaseArchive: zipOut ? path.relative(repoRoot, zipOut) : null,
    sourceMaps: 0
  }));
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
