# MM-P1 decision: FFmpeg build policy (closes MM-D3)

Status: **recommendation adopted as written, awaiting Glenn's ratification.**
No code in this PR — the decision record is the deliverable.

## The decision

Tagger = GPL build (`full+gpl`, deliberate under GPLv3); every other Glenn
app = LGPL build + MediaCodec for H.264, or the app inherits GPLv3.

## Source and scope

- Source: multimedia audit #20, §MM-P1 (record the FFmpeg build policy;
  closes MM-D3). The recommendation is adopted verbatim from the audit —
  this is a ratification of a recorded recommendation, not a fresh design.
- Citations the audit requires: notes C-M5/D6, and Pack 5's `-buildconf`
  check as the future CI gate *if* a build ever lands.
- No FFmpeg ships in LexiForge today (the only FFmpeg in the tree is the
  build-host `imageio-ffmpeg` binary, LC-m12); there is no code change, no
  dependency change, and no CI change in this PR. The policy binds the
  *next* native media dependency, whenever one is proposed.
- Sequencing: MM-P1 is first among the audio decisions; it gates MM-P7
  (ASR-consumer decision), MM-P9 (mic FGS), and MM-P10 (native capture)
  only in the sense that any of those that ever bundles FFmpeg must follow
  this policy. The next audit that touches a native media dependency must
  cite this record.

## If Glenn disagrees

If Glenn picks a different policy (e.g. GPL everywhere, or a per-app
election), this file is amended to record the pick with its reasons; the
audit's recommendation is then recorded as superseded, not deleted.
