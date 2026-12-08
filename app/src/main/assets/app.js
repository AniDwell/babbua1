const WAKE_WORDS = ["babbua", "babua", "babuwa", "babuaah", "बबुआ", "बबुवा"];

const splashLoader = document.getElementById("splash-loader");
const irBadge = document.getElementById("ir-badge");
const micBtn = document.getElementById("mic-btn");
const liveWaves = document.getElementById("live-waves");
const listenStatus = document.getElementById("listen-status");
const heardText = document.getElementById("heard-text");
const actionText = document.getElementById("action-text");

let isListening = false;

// --- Base IR Encoder (Standard NEC 32-bit Protocol, 38kHz) ---
// We can add Samsung/LG/Sony/Mi protocol presets next when we build the TV setup page.
function encodeNEC(hexCode) {
  const pattern = [9000, 4500];
  for (let i = 31; i >= 0; i--) {
    pattern.push(560);
    pattern.push(((hexCode >> i) & 1) ? 1690 : 560);
  }
  pattern.push(560);
  return pattern.join(",");
}

// Placeholder NEC TV codes (replace with your TV brand codes later)
const TV_CODES = {
  power: 0x20DF10EF,
  mute: 0x20DF906F,
  vol_up: 0x20DF40BF,
  vol_down: 0x20DFC03F,
  ch_up: 0x20DF00FF,
  ch_down: 0x20DF807F
};

function sendIrCommand(name, repeat = 1) {
  const hex = TV_CODES[name];
  if (!hex) return;

  const pattern = encodeNEC(hex);
  const count = Math.min(Math.max(repeat, 1), 10);

  if (window.BabbuaNative && window.BabbuaNative.hasIrEmitter()) {
    for (let i = 0; i < count; i++) {
      setTimeout(() => {
        window.BabbuaNative.transmit(38000, pattern);
      }, i * 160);
    }
    actionText.textContent = `Sent: ${name.replace("_", " ").toUpperCase()}${count > 1 ? " x" + count : ""}`;
  } else {
    actionText.textContent = `Matched "${name}" (No IR blaster detected)`;
  }
}

function processBabbuaCommand(rawText) {
  const lower = rawText.toLowerCase().trim();

  // Check if wake word "Babbua" was spoken
  const matchedWake = WAKE_WORDS.find(w => lower.includes(w));
  if (!matchedWake) {
    actionText.textContent = 'Ignored — say "Babbua" first';
    return;
  }

  // Extract everything spoken AFTER "Babbua"
  const cmd = lower.split(matchedWake).slice(1).join(" ").trim();
  const numMatch = cmd.match(/\d+/);
  const repeat = numMatch ? parseInt(numMatch[0], 10) : 1;

  if (cmd.includes("power") || cmd.includes("on") || cmd.includes("off") || cmd.includes("band") || cmd.includes("chalu")) {
    sendIrCommand("power", 1);
  } else if (cmd.includes("mute") || cmd.includes("chup")) {
    sendIrCommand("mute", 1);
  } else if (cmd.includes("volume up") || cmd.includes("louder") || cmd.includes("badha") || cmd.includes("tez")) {
    sendIrCommand("vol_up", repeat);
  } else if (cmd.includes("volume down") || cmd.includes("quieter") || cmd.includes("kam") || cmd.includes("dheere")) {
    sendIrCommand("vol_down", repeat);
  } else if (cmd.includes("channel up") || cmd.includes("next channel")) {
    sendIrCommand("ch_up", 1);
  } else if (cmd.includes("channel down") || cmd.includes("previous channel")) {
    sendIrCommand("ch_down", 1);
  } else {
    actionText.textContent = `Wake word heard! Unrecognized command: "${cmd || "..."}"`;
  }
}

// --- Native Callbacks ---
window.onBabbuaSpeech = function (text, isFinal) {
  heardText.textContent = text;
  if (isFinal) {
    processBabbuaCommand(text);
  }
};

window.onBabbuaState = function (state) {
  if (state === "listening") {
    isListening = true;
    micBtn.classList.add("active");
    liveWaves.classList.remove("paused");
    listenStatus.textContent = 'Listening... Say "Babbua" + command';
  } else if (state === "permission_denied") {
    isListening = false;
    micBtn.classList.remove("active");
    liveWaves.classList.add("paused");
    listenStatus.textContent = "Microphone permission denied";
  } else {
    isListening = false;
    micBtn.classList.remove("active");
    liveWaves.classList.add("paused");
    listenStatus.textContent = 'Tap mic & say "Babbua..."';
  }
};

// --- Button & Startup Init ---
micBtn.addEventListener("click", () => {
  if (!window.BabbuaNative) {
    actionText.textContent = "Run inside the Android APK to use mic & IR";
    return;
  }
  if (isListening) {
    window.BabbuaNative.stopListening();
  } else {
    window.BabbuaNative.startListening();
  }
});

window.addEventListener("load", () => {
  if (window.BabbuaNative && window.BabbuaNative.hasIrEmitter()) {
    irBadge.textContent = "IR Ready";
    irBadge.classList.add("ok");
  } else {
    irBadge.textContent = "No IR";
  }

  // Keep the audio-wave loading screen visible briefly, then fade out smoothly
  setTimeout(() => {
    splashLoader.classList.add("hidden");
  }, 1400);
});
