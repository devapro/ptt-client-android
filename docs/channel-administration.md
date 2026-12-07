# Channel administration client

Companion to server channel-administration PR. HTTPS/WSS and relay token required. Catalog refreshed on main screen every 30 seconds; admin editor and enabled-channel picker. PINs retained in memory only, scoped to relay URL, TLS fingerprint and token; no persistent vault or offline catalog. Existing numeric selector remains available; server enforces disabled channels. Review retry and credential lifecycle, localization, narrow layout and TLS behavior before release. No family deployment configuration.
