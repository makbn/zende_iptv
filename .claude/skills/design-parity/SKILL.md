---
name: design-parity
description: Keep Momentum's iPhone, Apple Watch, Android and Wear OS UIs one product — apply ios/DESIGN.md on every platform, translate only the platform idiom, and record features for the other clients in sync/. Use for any UI work on any client, when porting a screen between iOS and Android, or when a sync/ entry of kind feature or design is pending.
---

# Design parity

`ios/DESIGN.md` is the design system for every client. `android/CLAUDE.md` › Design translation maps
it onto Material 3 and Wear OS. Load `frontend-design` (and `ui-ux-pro-max` if useful) for craft.

## Building or changing a screen (any platform)

1. Follow DESIGN.md › "How a screen gets designed": capture every page of the module first with a
   one-line critique each, write a short plan (tokens, type, layout sketch, one motif), build, then
   re-capture and fix until nothing clips or overlaps at the largest text size and in dark mode.
2. Hold the binding rules: one hero per screen; colour is data only (ink, greys, one `glacier` for
   chrome); never orange; no gradients, glows or hue shadows on controls; glass/translucency only on
   floating chrome; lists are rows; one primary (ink) button per page; system text styles that scale.
3. **Porting from the other platform:** open the reference screen's view model and port its states,
   empty/error/loading cases, copy, units and ordering exactly. Same information in the same order;
   only navigation, system controls, type scale and haptics follow the host platform.
4. Run the chrome check on the diff:
   `git diff | grep -nE "SpeedScale|gradient|shadow\(color|Gradient\(|Brush\.|dynamicColor"` — every
   hit must be a chart, map, sky hero or share canvas.
5. Compare against the other platform's screenshots side by side (`screenshots/`), or ask the
   `parity-reviewer` agent.

## Recording for the other platforms

- Every user-visible change edits its line in `feature_list.md` (and its platform's column in the
  Platform status table when that changes) in the same PR.
- Shipped a user-facing feature or screen → `sync/` entry, kind `feature`, other clients `pending`
  (or `n/a` with the reason for platform-only features: CarPlay, Live Activities, Android Auto,
  tiles). Name the screens, the view model's states, the DESIGN.md sections used.
- Changed DESIGN.md or a shared token/component → kind `design`, every other client `pending`.
  Hex values and ramps must stay identical across platforms.
- Finished porting someone else's item → flip only your platform to `done` with a **Log** line
  noting any visible difference the platform forced.
