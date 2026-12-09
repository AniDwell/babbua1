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

// Full-Screen Gesture Elements
const camVideo = document.getElementById("cam-video");
const camCanvas = document.getElementById("cam-canvas");
const camCtx = camCanvas.getContext("2d");
const camToggleBtn = document.getElementById("cam-toggle-btn");
const camMicToggleBtn = document.getElementById("cam-mic-toggle-btn");
const camVoicePill = document.getElementById("cam-voice-pill");
const gestureStatus = document.getElementById("gesture-status");
const gestureSelect = document.getElementById("gesture-action-select");
const recordGestureBtn = document.getElementById("record-gesture-btn");
const savedListEl = document.getElementById("saved-gestures-list");

let camStream = null;
let handsModel = null;
let isCamRunning = false;
let isVoiceActive = false;
let latestNormalizedPose = null;
let lastTriggerTime = 0;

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
  isVoiceActive = running;
  if (running) {
    startBtn.disabled = true;
    closeBtn.disabled = false;
    liveWaves.classList.remove("paused");
    listenStatus.textContent = 'Running in background — say "Babbua" + command';
    camVoicePill.textContent = "Mic: ON";
    camVoicePill.classList.add("active");
  } else {
    startBtn.disabled = false;
    closeBtn.disabled = true;
    liveWaves.classList.add("paused");
    listenStatus.textContent = "Stopped — tap Start Mic to run in background";
    camVoicePill.textContent = "Mic: OFF";
    camVoicePill.classList.remove("active");
  }
}

window.onBabbuaUpdate = function (running, heard, action) {
  setRunningUI(running);
  if (heard !== null) heardText.textContent = heard;
  if (action !== null) {
    actionText.textContent = action;
    if (isCamRunning) gestureStatus.textContent = action;
  }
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

camMicToggleBtn.addEventListener("click", () => {
  if (!window.BabbuaNative) return;
  if (isVoiceActive) window.BabbuaNative.closeService();
  else window.BabbuaNative.startService();
});

// --- Tab Switching (Voice & Camera stay independent) ---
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

// --- Hand Gesture Math (Scale-invariant for close & far distance) ---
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
  camCanvas.width = camVideo.videoWidth || 640;
  camCanvas.height = camVideo.videoHeight || 480;
  camCtx.clearRect(0, 0, camCanvas.width, camCanvas.height);

  if (!results.multiHandLandmarks || results.multiHandLandmarks.length === 0) {
    latestNormalizedPose = null;
    gestureStatus.textContent = "Show hand sign (close or far)...";
    return;
  }

  const lm = results.multiHandLandmarks[0];
  latestNormalizedPose = normalizeLandmarks(lm);

  // Sharp skeleton & joint overlay
  camCtx.strokeStyle = "#00e5ff";
  camCtx.lineWidth = 2.5;
  const connections = [
    [0,1],[1,2],[2,3],[3,4],
    [0,5],[5,6],[6,7],[7,8],
    [5,9],[9,10],[10,11],[11,12],
    [9,13],[13,14],[14,15],[15,16],
    [13,17],[17,18],[18,19],[19,20],[0,17]
  ];
  for (const [a, b] of connections) {
    camCtx.beginPath();
    camCtx.moveTo(lm[a].x * camCanvas.width, lm[a].y * camCanvas.height);
    camCtx.lineTo(lm[b].x * camCanvas.width, lm[b].y * camCanvas.height);
    camCtx.stroke();
  }

  camCtx.fillStyle = "#c084fc";
  for (const pt of lm) {
    camCtx.beginPath();
    camCtx.arc(pt.x * camCanvas.width, pt.y * camCanvas.height, 4.5, 0, Math.PI * 2);
    camCtx.fill();
  }

  let bestMatch = null;
  let bestDist = 0.28; // Slightly wider tolerance for distance & angle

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
        const msg = ok ? `Sent: ${bestMatch.label}` : `Matched ${bestMatch.label} (Connect Wi-Fi)`;
        gestureStatus.textContent = msg;
        actionText.textContent = msg;
      }
    }
  } else {
    gestureStatus.textContent = "Hand locked — ready to record or match";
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
    // Higher resolution + autofocus/sharpness constraints for distance detection
    camStream = await navigator.mediaDevices.getUserMedia({
      video: {
        facingMode: { ideal: "user" },
        width: { ideal: 1280 },
        height: { ideal: 720 },
        frameRate: { ideal: 30 }
      },
      audio: false
    });

    const track = camStream.getVideoTracks()[0];
    if (track && track.applyConstraints) {
      try {
        await track.applyConstraints({
          advanced: [{ focusMode: "continuous" }, { sharpness: 100 }]
        });
      } catch (_) {}
    }

    camVideo.srcObject = camStream;
    await camVideo.play();

    if (!handsModel) {
      handsModel = new Hands({
        locateFile: (file) => `https://cdn.jsdelivr.net/npm/@mediapipe/hands/${file}`
      });
      handsModel.setOptions({
        maxNumHands: 1,
        modelComplexity: 1, // Sharper hand landmark precision from distance
        minDetectionConfidence: 0.55,
        minTrackingConfidence: 0.55
      });
      handsModel.onResults(onHandResults);
    }

    isCamRunning = true;
    camToggleBtn.textContent = "Stop Camera";
    camToggleBtn.classList.remove("primary");
    camToggleBtn.classList.add("danger");
    gestureStatus.textContent = "Sharp HD Camera Active";
    requestAnimationFrame(processCameraFrame);
  } catch (err) {
    gestureStatus.textContent = "Camera permission denied or unavailable";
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
  camToggleBtn.textContent = "Start Sharp Camera";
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
    gestureStatus.textContent = "Show hand sign clearly in camera first!";
    return;
  }
  const action = gestureSelect.value;
  const label = gestureSelect.options[gestureSelect.selectedIndex].text;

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
