# LOTOSI Android UI layout — 2026-12-07

Reference: the two LOTOSI UI screenshots supplied in this conversation.

## Navigation
Five persistent bottom destinations: TRANG CHỦ, KHO DỮ LIỆU, THỐNG KÊ, BÁO CÁO, CÀI ĐẶT.

## Screen roles
- Home: LOTOSI identity, prominent all-products update action, update progress, per-product/session state and A–B–C shortcut.
- Data archive: canonical archive overview, date range, SQLite/Raw Evidence storage, schedule coverage audit and saved draw history.
- Statistics: A/B/C overlap totals by product. Only aggregate fields already in DashboardUiState are displayed; the UI does not invent individual pairs or draw results.
- Reports: Neural audit, Feature Store, Feedback Replay, G3 OOS and P6 paired report status.
- Settings: separate BACKUP / SAO LƯU and RESTORE / PHỤC HỒI actions.

## Backup/Restore
- One permanent filename: LOTOSI_BACKUP.lotosi
- Fixed destination: Download/LOTOSI/
- Numeric-only password: at least 8 digits, 0–9 only.
- Backup asks for password twice; Restore asks for the same password.
- Backup replaces the one fixed backup only after new encrypted content is staged.
- Restore preserves fail-closed safeguards and never overwrites a non-empty canonical database.

## Visual language
Deep navy background, sapphire/cyan bordered cards, rounded panels, green-to-blue primary update/backup actions, clear status colors and compact five-item bottom navigation. Screenshots are visual layout references; all displayed counts and states remain bound to LOTOSI data.
