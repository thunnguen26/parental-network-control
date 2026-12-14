# Chromium domain monitor extension

This Manifest V3 extension supports Cốc Cốc, Chrome, Edge, Brave, Opera, and Vivaldi. Install it separately in every browser you want to monitor. Each browser stores its own domain stream so a background browser cannot overwrite the foreground browser's domain.

The extension sends only the hostname of the active HTTP/HTTPS tab to the Parental Control Client running on the same PC. It does not send page contents, URL paths, fragments, or query strings.

## Install

1. Start the paired Parental Control Client on this PC.
2. Open the browser's extensions page (for Cốc Cốc, `coccoc://extensions`) and enable **Developer mode**.
3. If the older Cốc Cốc-only extension is installed, remove that unpacked extension first.
4. Choose **Load unpacked** and select this `chromium-domain-monitor` folder.
5. Review and confirm the requested permissions in that browser. The `tabs` permission reads active-tab URL metadata; network access is limited to the Client's loopback address.
6. Open the extension popup and confirm its browser profile is correct. The profile is detected automatically where possible and can be changed manually.
7. Confirm the extension badge shows **ON**. The popup can pause or resume domain sharing at any time.

The Client listens only on `127.0.0.1:8765`; no LAN firewall rule or server IP configuration is required for this bridge. A `!` badge means the local Client is unavailable; the extension retries automatically. Install and confirm permissions separately in each Chromium browser.
