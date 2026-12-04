# 1.2.7 (45)
CarPlay candidate in clock visibility picker, optional list of installed apps without launcher activity, manual package entry and foreground transition diagnostics. No new permissions or polling. Exact package matching unchanged; CarPlay foreground behavior requires in-car validation. Backup compatibility remains queued.

Revision 2026-12-03: Home overlay label, independent visibility of time/date in floating overlay, separate manual color and shadow settings for date and time, copy date text color and shadow from time. Other shadow copy buttons retain clock-only source. Legacy time keys retained; date shadow initialized from prior common shadow. New keys included in backups. Auto contrast, overall opacity, widget visibility, CarPlay and media behavior unchanged. versionName 1.2.7, versionCode 45.

Temperature shadow revision: independent shadow for exterior and cabin temperature indicators (icon and text), width, blur, X/Y and color; each can copy the clock shadow. Disabled by default, cached mask, padding for shadows, backup keys registered. Sensor polling, other indicators and version 1.2.7 (45) unchanged.

Media settings: removed the sample preview view, its stored reference and periodic style/size refresh; actual floating media strip and all settings retained. Temperature shadows and backup keys included. Version 1.2.7 (45).

Help revision: offline native nine-chapter manual and ? button between author support and minimize settings; no new permissions, services or changes to overlays/preferences. Version 1.2.7 (45).

Visibility revision: nine independent per-package bits; conditional journal entry; themed accordion with summary icons; legacy blacklist migration and backward subset, cached rule map, existing foreground cadence, touch-safe hidden windows, help and backup schema updated. CarPlay detector unchanged. Version 1.2.7 (45).

CarPlay hiding confirmed by users. See [CHANGELOG.md](CHANGELOG.md) for the consolidated changes.
