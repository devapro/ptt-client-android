# Optional simplified (child) mode

On Android and Desktop, the lock icon on the main screen opens optional setup. Set a local four-digit PIN and choose whether to activate simplified mode. The normal interface remains available by default, with no mandatory onboarding. Existing relay configuration, credentials and active channel remain unchanged.

Simplified mode keeps the current channel and PTT available, hides settings, history, channel and volume controls, and removes the app's disconnect action. The adult PIN unlocks the full interface. The mode survives restarts; the PIN verifier is salted PBKDF2, not a stored plaintext PIN.

This is protection against accidental in-app changes, not a security boundary or OS parental control. Android and JVM Desktop are supported; iOS currently leaves the feature unavailable. OS-level controls (including stopping the app) are outside its scope.

This contribution was adapted from a working family fork with AI assistance. It intentionally excludes deployment-specific relay defaults, branding, build secrets and later audio/channel features. The isolated adaptation requires fresh CI and manual testing, including Android notification/widget behavior, reconnects and mode transitions.
