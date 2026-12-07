# 轻衡 — Android technical UI audit

| Dimension | Score | Key finding |
|---|---:|---|
| Accessibility | 2/4 | Chart labels ignore system font size; dark plot strokes miss 3:1. |
| Performance | 2/4 | Whole-history database and backup work runs on the UI thread. |
| Appearance & Theming | 2/4 | Light/dark Material schemes exist, but plot colors do not adapt. |
| Platform Conformance | 3/4 | Material controls and system Back work; expanded navigation remains phone-sized in structure. |
| Adaptivity | 1/4 | Compact landscape fullscreen chart becomes unusable at 200% font size. |
| **Total** | **10/20** | **Acceptable — significant work needed.** |

## Platform verdict

**Pass as native Android; not release-ready.** Material 3 navigation, fields, chips, and dialogs feel native. System Back exited immersive mode on the emulator. The chart, expanded shell, and export lifecycle are the exceptions that most need attention.

**Scope:** Current debug build, Android API 37 emulator, synthetic records; 400×800 at 160 dpi, compact 320×560 rotated to 560×320, and expanded 840×1000. Checked light and dark, 100% and 200% system font size, ADB swipes, and UI-tree bounds. Build passed; 14 unit tests and 5 store instrumentation tests passed. Lint reported 0 errors and 2 manifest warnings. TalkBack traversal, actual pinch gestures, hardware BLE, and device frame timing were not verified.

## Findings — 0 P0, 5 P1, 3 P2

1. **[P1 · Platform lifecycle] Export can silently produce an empty backup.** `app/src/main/java/cn/qingheng/local/MainActivity.kt:44–47,69`. On the same seeded database, saving after switching system appearance while the document picker was open produced a **0-byte** JSON file; saving without recreating the activity produced **27,733 bytes**. The returned URI outlives the Activity instance that holds `exportText`; the recreated Activity writes the empty default and takes the success path. Persist a pending request and stage the payload in app-private storage, or regenerate it by saved export type; reject a missing payload and test recreation for both JSON and CSV. **`$impeccable harden`**.
2. **[P1 · Adaptivity] Fullscreen plot collapses at large text.** `app/src/main/java/cn/qingheng/local/Trends.kt:117–127`; `app/src/main/java/cn/qingheng/local/TrendChart.kt:64–68,88`. At 560×320 dp and 200% font size the header wrapped into a tall, narrow column, the plot lost nearly all its height, and chart marks and labels overlapped the controls. Move secondary actions into an overflow or wrap them, reserve a minimum plot height, and allow short-window content to scroll. **`$impeccable adapt`** (Android font scaling and landscape).
3. **[P1 · Platform input validation] An allowed date crashes manual Save.** `app/src/main/java/cn/qingheng/local/MainActivity.kt:145,255–256,272–280`; `app/src/main/java/cn/qingheng/local/Store.kt:24,103–104`. At 70 kg, selecting 1943-11-18 in the stock picker kept Save enabled; tapping it crashed with `java.lang.IllegalArgumentException: Failed requirement.` Match the picker and inline validation to the store's timestamp rule, and keep the draft visible on rejection. **`$impeccable harden`** (recoverable validation).
4. **[P1 · Accessibility/Theming] The dark plot line and markers miss non-text contrast.** `app/src/main/java/cn/qingheng/local/Trends.kt:77,148`; `app/src/main/java/cn/qingheng/local/MainActivity.kt:215`; `app/src/main/java/cn/qingheng/local/TrendChart.kt:121–126`. Against dark card surface `#192522`, green/blue/purple are **2.98:1, 2.68:1, and 2.90:1**, below the WCAG 1.4.11 benchmark of 3:1 for graphical information needed to read the chart. Give each selectable line color paired light/dark roles and check the plot stroke, markers, and selection against the actual surface. **`$impeccable colorize`**.
5. **[P1 · Accessibility] Axis labels ignore Android font scale.** `app/src/main/java/cn/qingheng/local/TrendChart.kt:53–55,89–105`. Canvas labels are drawn at `11.dp.toPx()`, not `sp`; the 200% capture shows small plot labels alongside enlarged controls. Use scaled text and fit tick count and plot gutters to measured labels. The existing accessible reading controls are valuable, but do not replace scalable labels for low-vision users. **`$impeccable typeset`**.
6. **[P2 · Platform gestures] A vertical swipe starting on the chart does not scroll Trends.** `app/src/main/java/cn/qingheng/local/TrendChart.kt:68–76`; `app/src/main/java/cn/qingheng/local/Trends.kt:131`. A vertical swipe inside the plot left the latest-reading heading at the same position; the same swipe just beside it moved the heading up 49 px. On a compact phone this makes the actions beneath the chart harder to reach. After touch slop, only claim horizontal single-pointer movement or multi-pointer transforms; leave vertical single-pointer movement to the list. **`$impeccable adapt`**.
7. **[P2 · Adaptivity/Conformance] Expanded width is a stretched phone layout.** `app/src/main/java/cn/qingheng/local/MainActivity.kt:100–125`; `app/src/main/java/cn/qingheng/local/Trends.kt:131,148`. At 840 dp the phone bottom bar and single full-width chart card are unchanged. Use a Material navigation rail at expanded widths and constrain or split the chart and supporting content. **`$impeccable adapt`** (Material window-size navigation).
8. **[P2 · Performance] Bulk data work runs on the UI thread.** `app/src/main/java/cn/qingheng/local/MainActivity.kt:45–57,64,90–91,198–202`; `app/src/main/java/cn/qingheng/local/Store.kt:93–94,119–135`. Startup and revisions synchronously read and decode all readings; document callbacks synchronously read, parse, import, and write, and CSV queries the members table once per reading. Move database/document work off main, build the CSV member lookup once, and measure startup and backup with a large history. This is a code-proven risk, not a measured frame-time regression. **`$impeccable optimize`**.

## Patterns and strengths

- The shared Material shell handles common controls well; the custom chart needs explicit scale, contrast, and gesture rules. The current hierarchy applies `safeDrawing` insets rather than placing controls directly beneath system bars.
- Keyed lazy lists protect record rendering. The chart offers first/previous/next/last buttons and a live-region readout, so reviewing a point does not require tapping or dragging the plot. Preserve both.
- Activity recreation is a test gap for document flows. Add recreation and file-content assertions, not just a successful picker return.

## Recommended actions

1. **[P1] `$impeccable harden`** — Fix JSON/CSV export across recreation and align date validation with storage.
2. **[P1→P2] `$impeccable adapt`** — Restore the fullscreen plot at 200% text, then fix vertical gesture handoff and expanded navigation.
3. **[P1] `$impeccable colorize` and `$impeccable typeset`** — Add theme-specific plot contrast and adaptive axis typography.
4. **[P2] `$impeccable optimize`** — Move bulk I/O off the main thread and profile representative history sizes.
5. **`$impeccable polish`** — Verify the fixes in compact/expanded windows, both themes, and with TalkBack, then re-run the audit.

## Fix verification

The scores and source references above describe the pre-fix baseline. The eight findings were addressed as follows:

| Finding | Change and regression check |
|---|---|
| 1. Empty export | Persist the chosen format in Activity state and generate the payload before opening the destination stream. Changed appearance while the system picker was open for both formats: JSON (27,733 bytes) and CSV (8,140 bytes) each parsed as 121 readings. |
| 2. Date crash | Use the storage timestamp boundary in the picker and form. On the emulator the year list stopped at 1970 rather than allowing 1943; saving 70 kg with a valid date displayed the new reading. A database test also covers rejecting an out-of-range timestamp on both add and update. |
| 3. Fullscreen collapse | At 560×320 dp and 200% text, the plot retained a 173 dp canvas and the selected reading was visible below it. A vertical swipe exposed all four record controls; system Back exited fullscreen. |
| 4. Dark chart contrast | Green, blue, and purple now measure 9.26:1, 8.14:1, and 8.35:1 on the dark chart card; all exceed 3:1 on the fullscreen background too. |
| 5. Fixed axis type | Axis labels use system-scaled sp, measured gutters, and spacing-aware ticks. Verified at 100% and 200% in emulator captures. |
| 6. Vertical gesture capture | A swipe beginning inside the phone plot moved the latest-reading heading up 49 px. Tapping and horizontal scrubbing also changed the selected reading. |
| 7. Stretched expanded shell | Verified the Material navigation rail and a centered, width-limited chart column at 840 dp. |
| 8. Synchronous bulk I/O | Initial and refreshed snapshots, import, and export use the IO dispatcher. CSV builds a single member lookup; an instrumentation test covers assigned/unassigned names and quoting. Large-history frame timing was not measured. |

Android API 37 emulator: debug build, 14 unit tests, and 7 database instrumentation tests passed. Lint: 0 errors, 2 existing manifest warnings. TalkBack traversal, two-finger pinch, and physical-device performance were not verified.
