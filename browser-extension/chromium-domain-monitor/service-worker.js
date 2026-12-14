const DOMAIN_ENDPOINT = "http://127.0.0.1:8765/v1/domain";
const REFRESH_ALARM = "refresh-active-domain";
const BROWSER_IDS = new Set(["coccoc", "chrome", "edge", "brave", "opera", "vivaldi"]);

async function setStatusBadge(text, color, title) {
  await chrome.action.setBadgeText({ text });
  await chrome.action.setBadgeBackgroundColor({ color });
  await chrome.action.setTitle({ title });
}

async function sendDomain(browserId, domain) {
  const response = await fetch(DOMAIN_ENDPOINT, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ browserId, domain })
  });
  if (!response.ok) {
    throw new Error(`Local Client returned HTTP ${response.status}`);
  }
}

async function detectBrowserId() {
  const userAgent = navigator.userAgent.toLowerCase();
  if (userAgent.includes("coc_coc_browser") || userAgent.includes("coccoc")) {
    return "coccoc";
  }
  if (userAgent.includes("edg/")) {
    return "edge";
  }
  if (userAgent.includes("opr/")) {
    return "opera";
  }
  if (userAgent.includes("vivaldi")) {
    return "vivaldi";
  }
  if (navigator.brave && typeof navigator.brave.isBrave === "function"
      && await navigator.brave.isBrave()) {
    return "brave";
  }
  return "chrome";
}

function hostnameFromTabUrl(value) {
  if (typeof value !== "string") {
    return "";
  }
  try {
    const url = new URL(value);
    if (url.protocol !== "http:" && url.protocol !== "https:") {
      return "";
    }
    return url.hostname.toLowerCase().replace(/\.$/, "");
  } catch {
    return "";
  }
}

async function publishActiveDomain() {
  const { enabled = true, browserId = "" } = await chrome.storage.local.get({
    enabled: true,
    browserId: ""
  });
  if (!BROWSER_IDS.has(browserId)) {
    await setStatusBadge("SET", "#b45309", "Choose this browser's profile in the extension popup");
    return;
  }

  if (!enabled) {
    try {
      await sendDomain(browserId, "");
      await setStatusBadge("OFF", "#64748b", "Domain monitoring paused");
    } catch {
      await setStatusBadge("OFF", "#64748b", "Domain monitoring paused; Client not connected");
    }
    return;
  }

  try {
    const tabs = await chrome.tabs.query({ active: true, lastFocusedWindow: true });
    const domain = tabs.length > 0 ? hostnameFromTabUrl(tabs[0].url) : "";
    await sendDomain(browserId, domain);
    await setStatusBadge("ON", "#15803d", "Sharing active domain only with the local Client");
  } catch (error) {
    console.warn("Could not send active domain to the local Client:", error.message);
    await setStatusBadge("!", "#b45309", "Local Client is not connected; domain sharing will retry");
  }
}

async function ensureRefreshAlarm() {
  const existing = await chrome.alarms.get(REFRESH_ALARM);
  if (!existing) {
    chrome.alarms.create(REFRESH_ALARM, { periodInMinutes: 0.5 });
  }
}

chrome.runtime.onInstalled.addListener(async ({ reason }) => {
  if (reason === "install") {
    await chrome.storage.local.set({
      enabled: true,
      browserId: await detectBrowserId()
    });
  } else {
    const { browserId = "" } = await chrome.storage.local.get({ browserId: "" });
    if (!BROWSER_IDS.has(browserId)) {
      await chrome.storage.local.set({ browserId: await detectBrowserId() });
    }
  }
  await ensureRefreshAlarm();
  await publishActiveDomain();
});

chrome.runtime.onStartup.addListener(async () => {
  await ensureRefreshAlarm();
  await publishActiveDomain();
});

chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === REFRESH_ALARM) {
    void publishActiveDomain();
  }
});

chrome.tabs.onActivated.addListener(() => {
  void publishActiveDomain();
});

chrome.tabs.onUpdated.addListener((_tabId, changeInfo, tab) => {
  if (tab.active && (changeInfo.url || changeInfo.status === "complete")) {
    void publishActiveDomain();
  }
});

chrome.windows.onFocusChanged.addListener((windowId) => {
  if (windowId !== chrome.windows.WINDOW_ID_NONE) {
    void publishActiveDomain();
  }
});

chrome.storage.onChanged.addListener((changes, areaName) => {
  if (areaName !== "local") {
    return;
  }
  if (changes.browserId) {
    const previousBrowserId = changes.browserId.oldValue;
    if (BROWSER_IDS.has(previousBrowserId)) {
      void sendDomain(previousBrowserId, "").catch(() => {});
    }
    void publishActiveDomain();
  } else if (changes.enabled) {
    void publishActiveDomain();
  }
});
