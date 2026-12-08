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

function updateBadge(wifiConnected) {
  const hasIr = window.BabbuaNative && window.BabbuaNative.hasIrEmitter();
  if (wifiConnected) {
    connBadge.textContent = "Wi-Fi Ready";
    connBadge.classList.add("ok");
  } else if (hasIr) {
    connBadge.textContent = "IR Ready";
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
  if (window.BabbuaNative) {
    window.BabbuaNative.connectWifi(ip);
  }
});

startBtn.addEventListener("click", () => {
  if (window.BabbuaNative) window.BabbuaNative.startService();
});

closeBtn.addEventListener("click", () => {
  if (window.BabbuaNative) window.BabbuaNative.closeService();
});

window.addEventListener("load", () => {
  if (window.BabbuaNative) {
    const savedIp = window.BabbuaNative.getTvIp();
    if (savedIp) tvIpInput.value = savedIp;
    updateBadge(window.BabbuaNative.isWifiConnected());
    setRunningUI(window.BabbuaNative.isServiceRunning());
  }

  setTimeout(() => {
    splashLoader.classList.add("hidden");
  }, 1400);
});
