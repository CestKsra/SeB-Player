# SeB 0.9.44 — scrollbar fix (Web + Desktop, everywhere)

- The white native scrollbar strip is gone. Root cause: only `.screen`
  had a styled thumb, its track stayed the browser default (white), and
  later layers overrode the phone "hide scrollbar" rule.
- Now every scrollable surface — page, screens, menus, sheets, Watch
  Party chat, lists, textareas — shares one slim 8px dark pill thumb on
  a fully transparent track/corner, accent-coloured on hover/press,
  in both themes, Arabic and English.
- Phones and touch devices (<=760px or coarse pointer): scrollbar
  hidden entirely, scrolling unchanged.
- Applies to Web and Desktop alike (shared `seb-layout.css`, loaded last).
