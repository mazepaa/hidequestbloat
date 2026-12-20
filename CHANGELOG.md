# Changelog

## 1.4.22

- Dock: pinned apps slider 3–10 (was 5–8); new recent apps slider 3–5.
- Dock: recent/dynamic list capped via DynamicAppsViewModel.A0V filter.
- Dock: system_status_view uses WRAP_CONTENT so the bar expands with icon count.
- Док: закреплённые 3–10, недавние 3–5; список recent ограничивается фильтром A0V.
- Док: system_status_view на WRAP_CONTENT — панель расширяется по числу иконок.

## 1.4.21

- Dock: stop freezing system_status_view to a fixed pixel width so the bar expands and contracts with the pinned-app count instead of shoving icons left or right.
- Library remap: long-press opens the stock Library reliably via performClick pass-through when the stock OnClickListener is missing after a bar rebuild.
- Док: больше не фиксируется pixel-ширина system_status_view — панель расширяется и сжимается по числу закреплённых приложений, иконки не уезжают влево/вправо.
- Remap «Библиотеки»: удержание стабильно открывает стоковую библиотеку через pass-through performClick, если stock OnClickListener пропал после пересборки панели.
