# Scan-in-place GGUF picker — CLOSED (Glenn's call)

Decision: Glenn, main chat, 7 Dec 2026 ~16:44 CST — KEEP THE SHARED FOLDER.
The scan-in-place alternative (scan local storage, use GGUF files where they are,
no copy into a shared folder) is CLOSED.

Consequences:
- PR #158 (squash merge 708d2f90, hardened status quo D9–D13) STANDS — no revisit.
- The hold placed 7 Dec ~16:36 CST (no further GGUF builds/merges until Glenn
  chose between shared-folder and scan-in-place) is RELEASED.
- Further GGUF work proceeds on the shared-folder path (Documents/.Sovereign_GGUFs)
  under the standing merge rule (CI green on head + MERGEABLE/CLEAN, squash,
  prune only after confirming).
- Remaining GGUF work is device-legged (T1/T2/T7) and phase-2 mechanism 2
  (gated on T3–T6) — nothing further to build from the VM right now.
- Do not re-propose scan-in-place, and do not re-propose the root path
  (closed 6 Dec 22:13 CST).
