(() => {
  const native = window.JarvisNative || null;

  const state = {
    jarvisState: "SLEEPING",
    audioLevel: 0,
    smoothedLevel: 0,
    rotation: 0,
    activeConfirmId: null,
    snapshot: null
  };

  const el = {
    subtitle: document.getElementById("status-subtitle"),
    brandDot: document.getElementById("brand-dot"),
    orbState: document.getElementById("orb-state-text"),
    orbHint: document.getElementById("orb-hint-text"),
    partial: document.getElementById("partial-transcript"),
    feed: document.getElementById("chat-feed"),
    textInput: document.getElementById("text-input"),
    pillWake: document.getElementById("pill-wake"),
    pillVision: document.getElementById("pill-vision"),
    pillTouch: document.getElementById("pill-touch"),
    pillKey: document.getElementById("pill-key"),
    confirmModal: document.getElementById("confirm-modal"),
    confirmRisk: document.getElementById("confirm-risk"),
    confirmTitle: document.getElementById("confirm-title"),
    confirmDetail: document.getElementById("confirm-detail"),
    toast: document.getElementById("toast")
  };

  // Holographic Circular Visualizer
  const canvas = document.getElementById("jarvis-orb");
  const ctx = canvas.getContext("2d");

  function statePalette(st) {
    const accent = getComputedStyle(document.documentElement).getPropertyValue("--cyan").trim() || "#00E5FF";
    const secondary = getComputedStyle(document.documentElement).getPropertyValue("--cyan-soft").trim() || "#38BDF8";
    switch (st) {
      case "LISTENING": return { primary: accent, secondary, speed: 0.032 };
      case "THINKING": return { primary: "#F59E0B", secondary: accent, speed: 0.055 };
      case "SPEAKING": return { primary: accent, secondary: "#10B981", speed: 0.026 };
      case "CONFIRMING": return { primary: "#F59E0B", secondary: "#EF4444", speed: 0.04 };
      case "ERROR": return { primary: "#EF4444", secondary: "#F59E0B", speed: 0.01 };
      default: return { primary: accent, secondary, speed: 0.008 };
    }
  }

  function renderOrb() {
    const w = canvas.width;
    const h = canvas.height;
    const cx = w / 2;
    const cy = h / 2;
    ctx.clearRect(0, 0, w, h);

    const pal = statePalette(state.jarvisState);
    state.smoothedLevel += (state.audioLevel - state.smoothedLevel) * 0.25;
    state.rotation += pal.speed + state.smoothedLevel * 0.03;

    const baseR = 92 + state.smoothedLevel * 18;

    // Outer ambient glow
    const grad = ctx.createRadialGradient(cx, cy, baseR * 0.35, cx, cy, baseR * 1.45);
    grad.addColorStop(0, "rgba(0, 229, 255, 0.16)");
    grad.addColorStop(1, "rgba(0, 229, 255, 0)");
    ctx.fillStyle = grad;
    ctx.beginPath();
    ctx.arc(cx, cy, baseR * 1.45, 0, Math.PI * 2);
    ctx.fill();

    // Segmented rotating arc-reactor rings
    ctx.save();
    ctx.translate(cx, cy);
    ctx.rotate(state.rotation);
    ctx.strokeStyle = pal.primary;
    ctx.lineWidth = 3;
    for (let i = 0; i < 4; i++) {
      const a0 = (i * Math.PI) / 2 + 0.14;
      const a1 = a0 + Math.PI / 2 - 0.28;
      ctx.beginPath();
      ctx.arc(0, 0, baseR + 12, a0, a1);
      ctx.stroke();
    }
    ctx.restore();

    ctx.save();
    ctx.translate(cx, cy);
    ctx.rotate(-state.rotation * 1.35);
    ctx.strokeStyle = pal.secondary;
    ctx.lineWidth = 2;
    for (let i = 0; i < 6; i++) {
      const a0 = (i * Math.PI) / 3 + 0.1;
      const a1 = a0 + Math.PI / 3 - 0.22;
      ctx.beginPath();
      ctx.arc(0, 0, baseR - 2, a0, a1);
      ctx.stroke();
    }
    ctx.restore();

    // Dynamic radial audio bars
    const bars = 48;
    const now = performance.now() * 0.004;
    for (let i = 0; i < bars; i++) {
      const ang = (i / bars) * Math.PI * 2;
      const wave = Math.sin(now + i * 0.55) * 0.5 + 0.5;
      const barLen = 4 + state.smoothedLevel * 22 * (0.45 + wave * 0.8);
      const r0 = baseR - 14;
      const r1 = r0 - barLen;
      ctx.strokeStyle = pal.primary;
      ctx.globalAlpha = 0.45 + state.smoothedLevel * 0.55;
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.moveTo(cx + Math.cos(ang) * r0, cy + Math.sin(ang) * r0);
      ctx.lineTo(cx + Math.cos(ang) * r1, cy + Math.sin(ang) * r1);
      ctx.stroke();
    }
    ctx.globalAlpha = 1;

    // Inner core circle
    ctx.strokeStyle = pal.primary;
    ctx.lineWidth = 1.5;
    ctx.beginPath();
    ctx.arc(cx, cy, baseR - 36, 0, Math.PI * 2);
    ctx.stroke();

    requestAnimationFrame(renderOrb);
  }
  requestAnimationFrame(renderOrb);

  function appendMessage(role, text) {
    const div = document.createElement("div");
    div.className = `msg ${role}`;
    div.textContent = text;
    el.feed.appendChild(div);
    el.feed.scrollTop = el.feed.scrollHeight;
  }

  function showToast(msg) {
    el.toast.textContent = msg;
    el.toast.classList.remove("hidden");
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => el.toast.classList.add("hidden"), 2600);
  }

  function updateStateUi(st, label, statusText) {
    state.jarvisState = st;
    el.orbState.textContent = label || st;
    el.subtitle.textContent = statusText || label || st;
    el.orbHint.textContent =
      st === "SPEAKING" ? "Tap orb to interrupt" :
      st === "LISTENING" ? "Listening... say 'Go to sleep' anytime" :
      st === "THINKING" ? "Reasoning & executing tools..." :
      "Say \"Hey Jarvis\" or tap";
  }

  function renderSnapshot(snap) {
    state.snapshot = snap;
    updateStateUi(snap.state, snap.stateLabel, "");

    const p = snap.permissions || {};
    const s = snap.settings || {};
    applyUiPreferences(s);

    el.pillWake.textContent = snap.wakeModelReady ? "WAKE: READY" : "WAKE: MODEL";
    el.pillWake.className = `pill ${snap.wakeModelReady && p.microphone ? "ok" : "warn"}`;

    el.pillVision.textContent = p.screenVision ? "VISION: ON" : "VISION: OFF";
    el.pillVision.className = `pill ${p.screenVision ? "ok" : ""}`;

    el.pillTouch.textContent = p.accessibility ? "TOUCH: ON" : "TOUCH: OFF";
    el.pillTouch.className = `pill ${p.accessibility ? "ok" : ""}`;

    el.pillKey.textContent = s.hasApiKey ? `BRAIN: ${s.provider.toUpperCase()}` : "BRAIN: NO KEY";
    el.pillKey.className = `pill ${s.hasApiKey ? "ok" : "warn"}`;

    // Populate chat history if feed is empty
    if (el.feed.children.length === 0 && Array.isArray(snap.history)) {
      if (snap.history.length === 0) {
        appendMessage("system", "JARVIS online. Say \"Hey Jarvis\" or tap Listen. Configure your API key in SYS if needed.");
      } else {
        snap.history.forEach((m) => appendMessage(m.role, m.text));
      }
    }

    // Populate settings form
    document.getElementById("set-provider").value = s.provider || "gemini";
    document.getElementById("set-model").value = s.model || "";
    document.getElementById("set-baseurl").value = s.openAiBaseUrl || "";
    document.getElementById("openai-url-wrap").classList.toggle("hidden", s.provider !== "openai_compat");
    document.getElementById("key-status-tag").textContent = s.hasApiKey ? "KEY SAVED" : "MISSING";
    document.getElementById("set-language").value = s.preferredLanguage || "bilingual_hi_en";
    document.getElementById("set-mood").value = s.moodName || "classic_jarvis";
    document.getElementById("mood-badge").textContent = (s.moodName || "classic_jarvis").replace("_", " ").toUpperCase();
    document.getElementById("set-sfx").checked = s.soundEffectsEnabled !== false;

    const voiceSelect = document.getElementById("set-voice");
    const voices = Array.isArray(s.availableVoices) ? s.availableVoices : [];
    voiceSelect.innerHTML = `<option value="">Auto (British JARVIS + Hindi)</option>`;
    voices.forEach((v) => {
      const opt = document.createElement("option");
      opt.value = v;
      opt.textContent = v;
      voiceSelect.appendChild(opt);
    });
    if (s.preferredVoiceName) voiceSelect.value = s.preferredVoiceName;

    document.getElementById("set-wakeword").checked = !!s.wakeWordEnabled;
    document.getElementById("set-continuous").checked = !!s.continuousConversation;
    document.getElementById("set-speak").checked = !!s.speakResponses;

    document.getElementById("wake-model-status").textContent = snap.wakeModelReady
      ? "Offline Vosk wake-word model is installed and ready."
      : "Not downloaded yet (~40 MB). Required for offline 'Hey Jarvis' wake word.";

    renderMemories(snap.memories || []);
    renderTasks(snap.tasks || []);
  }

  function applyUiPreferences(settings) {
    const allowedThemes = ["cyan", "emerald", "violet", "amber", "ice"];
    const allowedDensities = ["compact", "comfortable", "spacious"];
    const theme = allowedThemes.includes(settings.uiTheme) ? settings.uiTheme : "cyan";
    const density = allowedDensities.includes(settings.uiDensity) ? settings.uiDensity : "comfortable";
    document.documentElement.dataset.theme = theme;
    document.body.dataset.density = density;
    renderCustomFeatures(Array.isArray(settings.customFeatures) ? settings.customFeatures : []);
  }

  function renderCustomFeatures(features) {
    const section = document.getElementById("custom-features-section");
    const list = document.getElementById("custom-features-list");
    list.textContent = "";
    section.classList.toggle("hidden", features.length === 0);

    features.slice(0, 8).forEach((feature) => {
      if (!feature || !feature.id || !feature.name) return;
      const button = document.createElement("button");
      button.type = "button";
      button.className = "custom-feature-btn";
      const title = document.createElement("span");
      title.className = "custom-feature-title";
      title.textContent = String(feature.name).slice(0, 32);
      const detail = document.createElement("span");
      detail.className = "custom-feature-detail";
      detail.textContent = String(feature.description || "Tap to run").slice(0, 100);
      button.append(title, detail);
      button.addEventListener("click", () => {
        if (native) native.runCustomFeature(String(feature.id));
      });
      list.appendChild(button);
    });
  }

  function renderMemories(memories) {
    const list = document.getElementById("memory-list");
    list.innerHTML = "";
    if (memories.length === 0) {
      list.innerHTML = `<div class="muted">No persistent memories saved yet.</div>`;
      return;
    }
    memories.forEach((m) => {
      const card = document.createElement("div");
      card.className = "item-card";
      card.innerHTML = `
        <div>
          <div class="item-meta">${escapeHtml(m.category)} #${m.id}</div>
          <div class="item-title">${escapeHtml(m.title)}</div>
          <div class="item-desc">${escapeHtml(m.content)}</div>
        </div>
        <button class="icon-btn" data-del-mem="${m.id}">DEL</button>
      `;
      card.querySelector("[data-del-mem]").onclick = () => native && native.deleteMemory(m.id);
      list.appendChild(card);
    });
  }

  function renderTasks(tasks) {
    const list = document.getElementById("task-list");
    list.innerHTML = "";
    if (tasks.length === 0) {
      list.innerHTML = `<div class="muted">No reminders, tasks, or notes saved.</div>`;
      return;
    }
    tasks.forEach((t) => {
      const card = document.createElement("div");
      card.className = "item-card";
      card.innerHTML = `
        <div>
          <div class="item-meta">${escapeHtml(t.kind)} ${t.completed ? "(DONE)" : ""}</div>
          <div class="item-title" style="${t.completed ? "text-decoration:line-through;opacity:0.6" : ""}">${escapeHtml(t.title)}</div>
          ${t.details ? `<div class="item-desc">${escapeHtml(t.details)}</div>` : ""}
        </div>
        <div style="display:flex;gap:4px">
          <button class="icon-btn" data-tog="${t.id}">${t.completed ? "UNDO" : "DONE"}</button>
          <button class="icon-btn" data-del="${t.id}">DEL</button>
        </div>
      `;
      card.querySelector("[data-tog]").onclick = () => native && native.toggleTask(t.id, !t.completed);
      card.querySelector("[data-del]").onclick = () => native && native.deleteTask(t.id);
      list.appendChild(card);
    });
  }

  function escapeHtml(str) {
    return String(str || "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;");
  }

  // Native -> WebView Event Router
  window.JarvisUI = {
    onNativeEvent(eventName, payload) {
      switch (eventName) {
        case "snapshot":
          renderSnapshot(payload);
          break;
        case "state":
          updateStateUi(payload.state, payload.label, payload.statusText);
          break;
        case "audio":
          state.audioLevel = Number(payload.level) || 0;
          break;
        case "partial":
          el.partial.textContent = payload.text || "";
          break;
        case "chat":
          appendMessage(payload.role, payload.text);
          break;
        case "confirm_request":
          state.activeConfirmId = payload.requestId;
          el.confirmRisk.textContent = `RISK: ${(payload.riskLevel || "medium").toUpperCase()}`;
          el.confirmTitle.textContent = payload.title || "Confirm Action";
          el.confirmDetail.textContent = payload.detail || "";
          el.confirmModal.classList.remove("hidden");
          break;
        case "confirm_resolved":
          el.confirmModal.classList.add("hidden");
          state.activeConfirmId = null;
          break;
        case "wake_progress": {
          const wrap = document.getElementById("wake-progress-wrap");
          const bar = document.getElementById("wake-progress-bar");
          const txt = document.getElementById("wake-model-status");
          txt.textContent = payload.message || "";
          wrap.classList.toggle("hidden", payload.ready || payload.percent === 0);
          bar.style.width = `${payload.percent || 0}%`;
          break;
        }
        case "toast":
          showToast(payload.message || "");
          break;
        case "mood":
          document.getElementById("mood-badge").textContent = (payload.mood || "classic_jarvis").replace("_", " ").toUpperCase();
          document.getElementById("set-mood").value = payload.mood || "classic_jarvis";
          showToast(`Mood changed: ${payload.mood}`);
          break;
      }
    }
  };

  // UI Event Bindings
  document.getElementById("orb-tap-area").onclick = () => native && native.wakeOrInterrupt();
  document.getElementById("btn-wake").onclick = () => native && native.wakeOrInterrupt();
  document.getElementById("btn-sleep").onclick = () => native && native.goToSleep();
  document.getElementById("btn-stop").onclick = () => native && native.stopOperation();

  function submitText() {
    const val = el.textInput.value.trim();
    if (!val) return;
    el.textInput.value = "";
    if (native) native.sendText(val);
    else appendMessage("system", "Android bridge unavailable (preview mode).");
  }
  document.getElementById("btn-send").onclick = submitText;
  el.textInput.addEventListener("keydown", (e) => {
    if (e.key === "Enter") submitText();
  });

  document.getElementById("btn-approve").onclick = () => {
    if (native && state.activeConfirmId) native.resolveConfirmation(state.activeConfirmId, true);
    el.confirmModal.classList.add("hidden");
  };
  document.getElementById("btn-deny").onclick = () => {
    if (native && state.activeConfirmId) native.resolveConfirmation(state.activeConfirmId, false);
    el.confirmModal.classList.add("hidden");
  };

  // Telemetry pill shortcuts
  el.pillVision.onclick = () => native && native.toggleScreenVision();
  el.pillTouch.onclick = () => native && native.openAccessibilitySettings();
  el.pillWake.onclick = () => document.getElementById("drawer-settings").classList.remove("hidden");
  el.pillKey.onclick = () => document.getElementById("drawer-settings").classList.remove("hidden");

  // Drawers
  document.getElementById("btn-memory").onclick = () => {
    native && native.requestSnapshot();
    document.getElementById("drawer-memory").classList.remove("hidden");
  };
  document.getElementById("btn-settings").onclick = () => {
    native && native.requestSnapshot();
    document.getElementById("drawer-settings").classList.remove("hidden");
  };
  document.querySelectorAll("[data-close]").forEach((btn) => {
    btn.onclick = () => document.getElementById(btn.getAttribute("data-close")).classList.add("hidden");
  });

  document.getElementById("set-provider").onchange = (e) => {
    const val = e.target.value;
    document.getElementById("openai-url-wrap").classList.toggle("hidden", val !== "openai_compat");
    const modelInput = document.getElementById("set-model");
    if (val === "gemini") modelInput.value = "gemini-2.5-flash";
    if (val === "claude") modelInput.value = "claude-sonnet-4-20250514";
    if (val === "openai_compat") modelInput.value = "llama-3.3-70b-versatile";
  };

  document.getElementById("btn-save-settings").onclick = () => {
    const payload = {
      provider: document.getElementById("set-provider").value,
      model: document.getElementById("set-model").value,
      openAiBaseUrl: document.getElementById("set-baseurl").value,
      apiKey: document.getElementById("set-apikey").value,
      preferredLanguage: document.getElementById("set-language").value,
      moodName: document.getElementById("set-mood").value,
      preferredVoiceName: document.getElementById("set-voice").value,
      soundEffectsEnabled: document.getElementById("set-sfx").checked,
      wakeWordEnabled: document.getElementById("set-wakeword").checked,
      continuousConversation: document.getElementById("set-continuous").checked,
      speakResponses: document.getElementById("set-speak").checked
    };
    document.getElementById("set-apikey").value = "";
    native && native.saveSettings(JSON.stringify(payload));
  };

  document.getElementById("btn-test-voice").onclick = () => native && native.testJarvisVoice();

  document.getElementById("btn-add-memory").onclick = () => {
    const cat = document.getElementById("mem-category").value;
    const title = document.getElementById("mem-title").value.trim();
    const content = document.getElementById("mem-content").value.trim();
    if (!title || !content) return showToast("Enter memory title and details");
    native && native.addMemory(cat, title, content);
    document.getElementById("mem-title").value = "";
    document.getElementById("mem-content").value = "";
  };

  document.getElementById("btn-clear-chat").onclick = () => {
    el.feed.innerHTML = "";
    native && native.clearConversation();
    showToast("Conversation history cleared");
  };

  document.getElementById("btn-download-wake").onclick = () => native && native.downloadWakeModel();
  document.getElementById("btn-perm-core").onclick = () => native && native.requestPermissions();
  document.getElementById("btn-perm-vision").onclick = () => native && native.toggleScreenVision();
  document.getElementById("btn-perm-access").onclick = () => native && native.openAccessibilitySettings();
  document.getElementById("btn-perm-battery").onclick = () => native && native.requestBatteryExemption();

  if (native) {
    native.requestSnapshot();
  }
})();
