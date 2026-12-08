const splashLoader = document.getElementById("splash-loader");
const irBadge = document.getElementById("ir-badge");
const startBtn = document.getElementById("start-btn");
const closeBtn = document.getElementById("close-btn");
const liveWaves = document.getElementById("live-waves");
const listenStatus = document.getElementById("listen-status");
const heardText = document.getElementById("heard-text");
const actionText = document.getElementById("action-text");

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

startBtn.addEventListener("click", () => {
  if (window.BabbuaNative) {
    window.BabbuaNative.startService();
  }
});

closeBtn.addEventListener("click", () => {
  if (window.BabbuaNative) {
    window.BabbuaNative.closeService();
  }
});

window.addEventListener("load", () => {
  if (window.BabbuaNative) {
    if (window.BabbuaNative.hasIrEmitter()) {
      irBadge.textContent = "IR Ready";
      irBadge.classList.add("ok");
    } else {
      irBadge.textContent = "No IR";
    }
    setRunningUI(window.BabbuaNative.isServiceRunning());
  }

  setTimeout(() => {
    splashLoader.classList.add("hidden");
  }, 1400);
});
