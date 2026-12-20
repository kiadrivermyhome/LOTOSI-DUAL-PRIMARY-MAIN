# LOTOSI APK — Shared UI Design Standard

**Approved baseline:** LOTOSI v1.0.2 neon-navy mockup, approved 2026-12-20.  
**Scope:** Android APK presentation layer only.

## Visual language

- Main canvas: midnight navy (#030B1D) with a subtle deeper-blue gradient. Do not use pearl-white or light application backgrounds.
- Header and navigation surfaces: deep navy (#041634).
- Cards and elevated panels: sapphire/navy gradients with a visible cyan outline.
- Primary actions: bright cyan-to-sapphire gradient, white bold text and rounded corners.
- Typography: white primary text (#F5F9FF), pale-blue secondary text (#BED2EA), muted text that remains readable against navy.
- System status/navigation bars and dialogs use the same dark palette.

## Semantic colors

| Role | Color | Usage |
|---|---|---|
| A — match 3 numbers | Cyan | A labels, pills, chart series |
| B — match 4 numbers | Gold/yellow | B labels, pills, chart series |
| C — match 5 numbers | Violet | C labels, pills, chart series |
| Success | Green | Saved/verified state |
| Pending/warning | Gold | Waiting or incomplete state |
| Error/conflict | Red | Rejected or conflicting state |

A/B/C colors are reserved for their match categories and must remain consistent across tables, charts, summaries and result badges.

## Layout and component rules

- Use rounded cards with a cyan border, dark-blue gradient fill and clear separation between sections.
- Use the same spacing, corner radii, typography hierarchy and button treatment across Home, Data Archive, Statistics, Reports and Settings.
- Keep the existing phone-friendly bottom navigation and all existing page content/controls. The approved mockup defines the visual style; it does not authorize removing or changing working product functionality.
- Tables and charts stay on dark surfaces with high-contrast labels and clear grid/axis lines.
- Dialogs, date pickers, form controls and system bars must not fall back to a pearl-white/light theme.
- Keep the app version visible in the brand header.

## Non-visual invariants

This standard changes presentation only. Do not alter:
- lottery algorithms, AI models, weights, parameters or training logic;
- Data Pool schemas, source quorum, data admission rules or draw history;
- synchronization behavior, network requests, storage, workflows or release controls;
- existing screen actions, navigation destinations or product capabilities.

The canonical token definitions live in `app/src/main/java/com/lotosi/app/presentation/LOTOSIUiTheme.kt`. All renderer destinations must consume those shared tokens rather than introducing independent palettes.
