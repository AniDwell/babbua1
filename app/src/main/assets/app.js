const splashLoader = document.getElementById("splash-loader");
const connBadge = document.getElementById("conn-badge");
const tvIpInput = document.getElementById("tv-ip-input");
const wifiConnectBtn = document.getElementById("wifi-connect-btn");
const startBtn = document.getElementById("start-btn");
const closeBtn = document.getElementById("close-btn");
const liveWaves = document.getElementById("live-waves");
const listenStatus = document.getElementById("listen-status");
const heardText = document.getElementById("heard-text");
const actionText = document.getElementById("action-text");

// Tabs
const tabVoice = document.getElementById("tab-voice");
const tabGesture = document.getElementById("tab-gesture");
const pageVoice = document.getElementById("page-voice");
const pageGesture = document.getElementById("page-gesture");

// Gesture Elements
const camVideo = document.getElementById("cam-video");
const camCanvas = document.getElementById("cam-canvas");
const camCtx = camCanvas.getContext("2d");
const camToggleBtn = document.getElementById("cam-toggle-btn");
const gestureStatus = document.getElementById("gesture-status");
const gestureSelect = document.getElementById("gesture-action-select");
const recordGestureBtn = document.getElementById("record-gesture-btn");
const savedListEl = document.getElementById("saved-gestures-list");

let camStream = null;
let handsModel = null;
let isCamRunning = false;
let latestNormalizedPose = null;
let lastTriggerTime = 0;

// Saved custom gestures: [{ id, action, label, pose }]
let savedGestures = JSON.parse(localStorage.getItem("babbua_gestures") || "[]");

function updateBadge(wifiConnected) {
  if (wifiConnected) {
    connBadge.textContent = "Wi-Fi Ready";
    connBadge.classList.add("ok");
  } else {
    connBadge.textContent = "Not Connected";
    connBadge.classList.remove("ok");
  }
}

function setRunningUI(running) {
  if (running) {
    startBtn.disabled = true;
    closeBtn.disabled = false;
    liveWaves.classList.remove("paused");
    listenStatus.textContent = 'Running in background — say "Babbua" + command';
  } else {
    startBtn.disabled = false;
    closeBtn.disabled = true;
    liveWaves.classList.add("paused");
    listenStatus.textContent = "Stopped — tap Start Mic to run in background";
  }
}

window.onBabbuaUpdate = function (running, heard, action) {
  setRunningUI(running);
  if (heard !== null) heardText.textContent = heard;
  if (action !== null) actionText.textContent = action;
};

window.onWifiStatus = function (connected, msg) {
  updateBadge(connected);
  actionText.textContent = msg;
};

wifiConnectBtn.addEventListener("click", () => {
  const ip = tvIpInput.value.trim();
  if (!ip) {
    actionText.textContent = "Please enter your Samsung TV IP";
    return;
  }
  if (window.BabbuaNative) window.BabbuaNative.connectWifi(ip);
});

startBtn.addEventListener("click", () => {
  if (window.BabbuaNative) window.BabbuaNative.startService();
});

closeBtn.addEventListener("click", () => {
  if (window.BabbuaNative) window.BabbuaNative.closeService();
});

// --- Tab Switching ---
tabVoice.addEventListener("click", () => {
  tabVoice.classList.add("active");
  tabGesture.classList.remove("active");
  pageVoice.classList.remove("hidden");
  pageGesture.classList.add("hidden");
});

tabGesture.addEventListener("click", () => {
  tabGesture.classList.add("active");
  tabVoice.classList.remove("active");
  pageGesture.classList.remove("hidden");
  pageVoice.classList.add("hidden");
  renderSavedGestures();
});

// --- Hand Gesture Math (Normalize 21 landmarks relative to wrist & hand size) ---
function normalizeLandmarks(landmarks) {
  const wrist = landmarks[0];
  const midMcp = landmarks[9];
  const scale = Math.hypot(midMcp.x - wrist.x, midMcp.y - wrist.y) || 0.001;
  const vec = [];
  for (let i = 0; i < landmarks.length; i++) {
    vec.push((landmarks[i].x - wrist.x) / scale);
    vec.push((landmarks[i].y - wrist.y) / scale);
  }
  return vec;
}

function poseDistance(a, b) {
  let sum = 0;
  for (let i = 0; i < a.length; i++) {
    const d = a[i] - b[i];
    sum += d * d;
  }
  return Math.sqrt(sum / a.length);
}

function onHandResults(results) {
  camCanvas.width = camVideo.videoWidth || 320;
  camCanvas.height = camVideo.videoHeight || 240;
  camCtx.clearRect(0, 0, camCanvas.width, camCanvas.height);

  if (!results.multiHandLandmarks || results.multiHandLandmarks.length === 0) {
    latestNormalizedPose = null;
    gestureStatus.textContent = "Show hand sign...";
    return;
  }

  const lm = results.multiHandLandmarks[0];
  latestNormalizedPose = normalizeLandmarks(lm);

  // Draw purple hand points
  camCtx.fillStyle = "#a855f7";
  for (const pt of lm) {
    camCtx.beginPath();
    camCtx.arc(pt.x * camCanvas.width, pt.y * camCanvas.height, 4, 0, Math.PI * 2);
    camCtx.fill();
  }

  // Match against saved gestures
  let bestMatch = null;
  let bestDist = 0.24; // Sensitivity threshold

  for (const g of savedGestures) {
    const dist = poseDistance(latestNormalizedPose, g.pose);
    if (dist < bestDist) {
      bestDist = dist;
      bestMatch = g;
    }
  }

  if (bestMatch) {
    const now = Date.now();
    gestureStatus.textContent = `Detected: ${bestMatch.label}`;
    if (now - lastTriggerTime > 1200) {
      lastTriggerTime = now;
      if (window.BabbuaNative) {
        const ok = window.BabbuaNative.sendGestureAction(bestMatch.action);
        gestureStatus.textContent = ok
          ? `Sent: ${bestMatch.label}`
          : `Matched ${bestMatch.label} (Connect Wi-Fi)`;
      }
    }
  } else {
    gestureStatus.textContent = "Hand detected (Ready to record)";
  }
}

async function processCameraFrame() {
  if (!isCamRunning) return;
  if (camVideo.readyState >= 2 && handsModel) {
    await handsModel.send({ image: camVideo });
  }
  requestAnimationFrame(processCameraFrame);
}

async function startCamera() {
  if (typeof Hands === "undefined") {
    gestureStatus.textContent = "Internet required to load Hand AI";
    return;
  }
  try {
    camStream = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: "user", width: 320, height: 240 },
      audio: false
    });
    camVideo.srcObject = camStream;
    await camVideo.play();

    if (!handsModel) {
      handsModel = new Hands({
        locateFile: (file) => `https://cdn.jsdelivr.net/npm/@mediapipe/hands/${file}`
      });
      handsModel.setOptions({
        maxNumHands: 1,
        modelComplexity: 0,
        minDetectionConfidence: 0.65,
        minTrackingConfidence: 0.6
      });
      handsModel.onResults(onHandResults);
    }

    isCamRunning = true;
    camToggleBtn.textContent = "Stop Camera";
    camToggleBtn.classList.remove("primary");
    camToggleBtn.classList.add("danger");
    gestureStatus.textContent = "Camera Active — show hand";
    requestAnimationFrame(processCameraFrame);
  } catch (err) {
    gestureStatus.textContent = "Camera permission denied";
  }
}

function stopCamera() {
  isCamRunning = false;
  latestNormalizedPose = null;
  if (camStream) {
    camStream.getTracks().forEach((t) => t.stop());
    camStream = null;
  }
  camCtx.clearRect(0, 0, camCanvas.width, camCanvas.height);
  camToggleBtn.textContent = "Start Camera";
  camToggleBtn.classList.remove("danger");
  camToggleBtn.classList.add("primary");
  gestureStatus.textContent = "Camera Off";
}

camToggleBtn.addEventListener("click", () => {
  if (isCamRunning) stopCamera();
  else startCamera();
});

recordGestureBtn.addEventListener("click", () => {
  if (!latestNormalizedPose) {
    gestureStatus.textContent = "Hold your hand sign in camera first!";
    return;
  }
  const action = gestureSelect.value;
  const label = gestureSelect.options[gestureSelect.selectedIndex].text;

  // Replace if same action already recorded
  savedGestures = savedGestures.filter((g) => g.action !== action);
  savedGestures.push({
    id: Date.now(),
    action,
    label,
    pose: latestNormalizedPose
  });
  localStorage.setItem("babbua_gestures", JSON.stringify(savedGestures));
  gestureStatus.textContent = `Saved sign for: ${label}`;
  renderSavedGestures();
});

function renderSavedGestures() {
  if (savedGestures.length === 0) {
    savedListEl.innerHTML = `<div class="status-text">No hand signs recorded yet</div>`;
    return;
  }
  savedListEl.innerHTML = savedGestures
    .map(
      (g) => `
      <div class="saved-item">
        <span>${g.label}</span>
        <button class="del-btn" onclick="deleteGesture(${g.id})">Delete</button>
      </div>`
    )
    .join("");
}

window.deleteGesture = function (id) {
  savedGestures = savedGestures.filter((g) => g.id !== id);
  localStorage.setItem("babbua_gestures", JSON.stringify(savedGestures));
  renderSavedGestures();
};

window.addEventListener("load", () => {
  if (window.BabbuaNative) {
    const savedIp = window.BabbuaNative.getTvIp();
    if (savedIp) tvIpInput.value = savedIp;
    updateBadge(window.BabbuaNative.isWifiConnected());
    setRunningUI(window.BabbuaNative.isServiceRunning());
  }
  renderSavedGestures();

  setTimeout(() => {
    splashLoader.classList.add("hidden");
  }, 1400);
});
