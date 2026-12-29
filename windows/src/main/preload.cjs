const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("equiliserApi", {
  getInitialState: () => ipcRenderer.invoke("equiliser:get-state"),
  updateConfig: (partialOrFull) => ipcRenderer.invoke("equiliser:update-config", partialOrFull),
  selectPreset: (presetId) => ipcRenderer.invoke("equiliser:select-preset", presetId),
  createCustomPreset: (name, subtitle) => ipcRenderer.invoke("equiliser:create-custom-preset", { name, subtitle }),
  updateCustomPreset: (presetId, updates) => ipcRenderer.invoke("equiliser:update-custom-preset", { presetId, updates }),
  deleteCustomPreset: (presetId) => ipcRenderer.invoke("equiliser:delete-custom-preset", presetId),
  bindEndpointPreset: (device, presetId, autoEqProfileId) =>
    ipcRenderer.invoke("equiliser:bind-endpoint-preset", { device, presetId, autoEqProfileId }),
  unbindEndpointPreset: (deviceKey) => ipcRenderer.invoke("equiliser:unbind-endpoint-preset", deviceKey),
  setPerAppEqProfile: (exeName, presetId) =>
    ipcRenderer.invoke("equiliser:set-per-app-eq", { exeName, presetId }),
  sleepTimerAction: (action, minutes) =>
    ipcRenderer.invoke("equiliser:sleep-timer", { action, minutes }),
  importPresetOrBackup: (rawText, fileName) =>
    ipcRenderer.invoke("equiliser:import-any", { rawText, fileName }),
  importAutoEq: (rawText, fileName) => ipcRenderer.invoke("equiliser:import-autoeq", { rawText, fileName }),
  exportEqPro: () => ipcRenderer.invoke("equiliser:export-eqpro"),
  exportGraphicEq: () => ipcRenderer.invoke("equiliser:export-graphic-eq"),
  exportBackupJson: () => ipcRenderer.invoke("equiliser:export-backup"),
  importBackupJson: (rawJson) => ipcRenderer.invoke("equiliser:import-backup", rawJson),
  loadHearingProfileJson: () => ipcRenderer.invoke("equiliser:load-hearing-profile"),
  saveHearingProfileJson: (rawJson) => ipcRenderer.invoke("equiliser:save-hearing-profile", rawJson),
  loadAiRulesJson: () => ipcRenderer.invoke("equiliser:load-ai-rules"),
  saveAiRulesJson: (rawJson) => ipcRenderer.invoke("equiliser:save-ai-rules", rawJson),
  loadEqProJson: () => ipcRenderer.invoke("equiliser:load-eqpro-json"),
  saveEqProJson: (rawJson) => ipcRenderer.invoke("equiliser:save-eqpro-json"),
  aiAction: (action, payload) => ipcRenderer.invoke("equiliser:ai-action", { action, payload }),
  earHealthReset: () => ipcRenderer.invoke("equiliser:ear-health-reset"),
  watchPartySync: (timestamps) => ipcRenderer.invoke("equiliser:watch-party-sync", timestamps),
  lanStartServer: (port) => ipcRenderer.invoke("equiliser:lan-start-server", port),
  lanStopServer: () => ipcRenderer.invoke("equiliser:lan-stop-server"),
  qrEncodePreset: (preset) => ipcRenderer.invoke("equiliser:qr-encode-preset", preset),
  qrDecodePreset: (rawQr) => ipcRenderer.invoke("equiliser:qr-decode-preset", rawQr),
  cloudEncryptBackup: (passphrase) => ipcRenderer.invoke("equiliser:cloud-encrypt-backup", passphrase),
  cloudDecryptBackup: (envelopeJson, passphrase) =>
    ipcRenderer.invoke("equiliser:cloud-decrypt-backup", envelopeJson, passphrase),
  communityAction: (action, payload) => ipcRenderer.invoke("equiliser:community-action", { action, payload }),
  engagementAction: (action) => ipcRenderer.invoke("equiliser:engagement-action", action),
  listAudioDevices: () => ipcRenderer.invoke("equiliser:list-devices"),
  listAppSessions: () => ipcRenderer.invoke("equiliser:list-app-sessions"),
  setAppSessionVolume: (pid, volume, muted) =>
    ipcRenderer.invoke("equiliser:set-app-session-volume", { pid, volume, muted }),
  setWindowAction: (action) => ipcRenderer.invoke("equiliser:window-action", action),
  checkUpdates: (preferredChannel = "nsis") => ipcRenderer.invoke("equiliser:check-updates", preferredChannel),
  getUpdateStatus: () => ipcRenderer.invoke("equiliser:get-update-status"),
  setUpdatePrefs: (prefs) => ipcRenderer.invoke("equiliser:set-update-prefs", prefs),
  installVerifiedUpdate: (installer, silent = false) =>
    ipcRenderer.invoke("equiliser:install-verified-update", { installer, silent }),
  reportPreviewAudio: (frame) => ipcRenderer.send("equiliser:preview-spectrum", frame),
  onConfigChanged: (cb) => {
    const handler = (_e, cfg) => cb(cfg);
    ipcRenderer.on("equiliser:config-changed", handler);
    return () => ipcRenderer.removeListener("equiliser:config-changed", handler);
  },
  onSpectrumFrame: (cb) => {
    const handler = (_e, frame) => cb(frame);
    ipcRenderer.on("equiliser:spectrum-frame", handler);
    return () => ipcRenderer.removeListener("equiliser:spectrum-frame", handler);
  },
  onPowerState: (cb) => {
    const handler = (_e, state) => cb(state);
    ipcRenderer.on("equiliser:power-state", handler);
    return () => ipcRenderer.removeListener("equiliser:power-state", handler);
  },
  onRuntimeStatus: (cb) => {
    const handler = (_e, status) => cb(status);
    ipcRenderer.on("equiliser:runtime-status", handler);
    return () => ipcRenderer.removeListener("equiliser:runtime-status", handler);
  },
  onShowWhatsNew: (cb) => {
    const handler = () => cb();
    ipcRenderer.on("equiliser:show-whats-new", handler);
    return () => ipcRenderer.removeListener("equiliser:show-whats-new", handler);
  },
  onUpdateAvailable: (cb) => {
    const handler = (_e, info) => cb(info);
    ipcRenderer.on("equiliser:update-available", handler);
    return () => ipcRenderer.removeListener("equiliser:update-available", handler);
  }
});
