const statusElement = document.getElementById("status");
const toggleButton = document.getElementById("toggle");
const browserSelect = document.getElementById("browser");

async function refreshStatus() {
  const { enabled = true, browserId = "chrome" } = await chrome.storage.local.get({
    enabled: true,
    browserId: "chrome"
  });
  browserSelect.value = browserId;
  statusElement.textContent = enabled ? "Trạng thái: Đang bật" : "Trạng thái: Tạm dừng";
  toggleButton.textContent = enabled ? "Tạm dừng gửi domain" : "Tiếp tục gửi domain";
  toggleButton.setAttribute("aria-pressed", String(enabled));
}

browserSelect.addEventListener("change", async () => {
  await chrome.storage.local.set({ browserId: browserSelect.value });
  await refreshStatus();
});

toggleButton.addEventListener("click", async () => {
  const { enabled = true } = await chrome.storage.local.get({ enabled: true });
  await chrome.storage.local.set({ enabled: !enabled });
  await refreshStatus();
});

void refreshStatus();
