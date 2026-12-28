# Security Policy

## Reporting a Vulnerability

Please report security issues and bugs through this repository's **Issues** tab (or GitHub **Private Vulnerability Reporting** under the **Security** tab if enabled).

Do **not** include personal messages, real tokens, bearer secrets, or sensitive screen dumps in public issues — use minimal redacted repro steps instead.

## Scope

Security issues relevant to Ophis include:

| Area | Examples |
| --- | --- |
| **Kotlin guardrails (`HostBridge`)** | Bypassing Global Pause, Global App Allowlist, `isPassword` blocking/redaction, or opt-in `Allow Auto-Send` |
| **Accessibility & input actions** | Unintended text capture outside trigger matching, password field leakage, or bypassing `STRONG` chat fingerprint checks on deferred sends |
| **Sandbox & storage (`ConfinedStorage`, `MemStore`)** | Path traversal, accessing `Android/data`, `Android/obb`, or app-private dirs, or writing temporary media/dumps/logs to disk (`cacheDir`) |
| **Dev Mode (`DevModeServer`)** | Binding outside `127.0.0.1`, bypassing the bearer token, or unauthenticated endpoint exposure |
| **Python engine & modules** | Adapter mode escaping read-only/scroll+gesture restrictions, `deps` installer accepting native/malicious wheels unexpectedly, or backup inclusion of excluded prefs/`python/` |
| **Logging & backups** | User text, transcripts, screenshots, or bearer tokens leaking into logs or Android backups |

## Out of Scope

- Risks inherent to sideloaded user-written Python plugins/tasks that the user explicitly installs and allows
- Issues requiring physical device access with USB debugging / root enabled
- Behavior of third-party target apps (e.g., WhatsApp UI changes or banking apps detecting enabled accessibility services)
- Social engineering attacks
