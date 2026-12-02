# HideQuestBloat

Отдельный LSPosed-модуль для Meta Quest (Horizon OS). Репозиторий — `hidequestbloat`.
С ShadeAlpha не связан: только хуки для `com.oculus.systemux` и `com.oculus.vrshell`.

Пакет приложения — `dev.hidequestbloat`. Это первый публичный релиз 1.0.0: если на
гарнитуре остался старый `dev.questalpha`, его нужно удалить и заново включить модуль
в LSPosed.

## Возможности

- **Скрыть аватар в док-баре.** Прячется вся группа профиля: `profile_photo`, `profile_button`,
  `profile_button_hit_target` и no-id `CardView`-подложка. Слот не остаётся пустым — часы
  занимают освободившуюся ширину, пилюля получает отступ 10 dp от закруглённого края дока.
- **Кнопка «Библиотека».** Тап открывает Lightning Launcher
  (`com.threethan.launcher.metastore/com.threethan.LightningLauncher`), удержание — штатную
  библиотеку Horizon OS. Переключатель в настройках, по умолчанию включён.
- **Батарея в процентах.** Рядом с иконкой батареи появляется `%`; можно скрыть саму иконку
  и оставить только процент.
- **Скрыть счётчик непрочитанных.** Отдельно скрывает бейдж `notifications_badge` на кнопке уведомлений, не скрывая саму кнопку.
- **Скрыть кнопку уведомлений** и **скрыть passthrough** — отдельные переключатели, как у
  профиля: группа скрывается целиком, полоски «—/✕» не затрагиваются.
- **Лимит иконок в доке.** Штатный pin-store ограничен 5 приложениями; модуль позволяет
  выбрать от 5 до 8 закреплённых приложений в настройках (по умолчанию 8).
- **Скрытие 4 предустановленных иконок.** Из динамического списка дока убираются
  `com.oculus.browser`, `com.oculus.store`, `messenger_system_app`, `share_system_app`
  (у них `canUserUnpin:false`, обычным способом их не убрать).
- **Скрыть плашку звонка (каркас).** Прячет известные id плашки, не трогая полоски «—/✕»
  у окон и `active_task_bar_collapsed_item_CALL`.
- **Дамп view для отладки.** Один дамп дерева id при resume и throttled-дамп при изменениях
  layout с тегом `HideQuestBloat` — по нему подтверждаются id плашки звонка.

Классы systemux/vrshell обфусцированы, поэтому модуль не ссылается на имена классов и полей:
жизненный цикл ловится через `Instrumentation`/`Activity`, view ищутся по строковому id через
`Resources.getIdentifier(...)`, а pin-store — по форме интерфейса и dex. Это переживает
обновления прошивки, пока не меняются имена id и форма интерфейса.

## Требования

- Quest 3 / 3S (проверено на Quest 3S, Horizon OS build `3697600032300610`).
- **Root от Singularity.** Модуль не даёт root. На Quest используется временный root
  от Singularity Magisk (`com.singularity.magisk`).
- Magisk/Zygisk + LSPosed 1.9.x (или совместимый форк).

### Root от Singularity

1. Установить Singularity Magisk и поднять root (на тестовой гарнитуре — временный root,
   который нужно запускать после каждой перезагрузки).
2. Включить Zygisk.
3. Установить LSPosed (`zygisk_lsposed`) и включить его.
4. Без поднятого root LSPosed не инжектит модуль — сначала root, потом System UX.

## Установка

1. Поднять root от Singularity (см. выше).
2. Установить APK на гарнитуру (debug-подпись, ставится поверх предыдущих версий).
3. В LSPosed/Vector включить модуль и добавить в область:
   - `com.oculus.systemux`
   - `com.oculus.vrshell`
4. Открыть HideQuestBloat и выдать «Изменение системных настроек» (кнопка в приложении).
   Без разрешения переключатели пробуют записать через `su`.
5. Включить нужные переключатели и нажать **«Перезапустить System UX»** в приложении
   (или перезагрузить гарнитуру). Кнопка работает через `su`, поэтому root должен быть поднят.

### Переключатели и ключи `Settings.System`

| Переключатель | Ключ | По умолчанию |
|---|---|---|
| Скрыть кнопку профиля | `questalpha_hide_profile` | выкл |
| Батарея в процентах | `questalpha_battery_percent` | выкл |
| Скрыть иконку батареи | `questalpha_hide_battery_icon` | выкл |
| Скрыть кнопку уведомлений | `questalpha_hide_notifications` | выкл |
| Скрыть passthrough | `questalpha_hide_passthrough` | выкл |
| Скрыть плашку звонка | `questalpha_hide_callbar` | выкл |
| Кнопка «Библиотека» | `questalpha_library_remap` | вкл |
| Логировать id view | `questalpha_debug_views` | выкл |

Служебные значения:

- `questalpha_dock_inset` — отступ пилюли часов в dp (по умолчанию 10, 0–40);
- список скрытых системных приложений пока задан в коде (четыре пакета); лимит пинов настраивается в приложении (5–8, по умолчанию 8).

## Логи

```bash
adb logcat -s HideQuestBloat
```

или журнал LSPosed. Полезные строки:

```
HideQuestBloat: library clicks hooked
HideQuestBloat: library armed on attach
HideQuestBloat: long press -> stock library
HideQuestBloat: pin dex implementers=1
HideQuestBloat: dock pin limit 5 -> 8
HideQuestBloat: dynamic pins filtered
```

## Сборка и релизы

Всё собирается в GitHub Actions, локальный SDK не нужен:

- push в `main` → debug APK в артефактах;
- push тега `v*` → сборка и публикация GitHub Release с APK;
- ручной запуск → **Run workflow**.

Артефакт и файл релиза называются `HideQuestBloat-<версия>-debug`.

Debug-сборки подписываются ключом `keystore/debug.jks`, поэтому новая версия ставится поверх
предыдущей без удаления и без потери области модуля в LSPosed. Это debug-ключ, не для релизной
подписи в Store.

## Ограничения

- Имена id и форма pin-store могут измениться в новой прошивке Horizon OS — тогда нужен
  повторный дамп/подбор.
- Плашка звонка: настоящие id ещё подтверждаются логом, список `IDS_CALL_BAR` — кандидаты.
- Список скрытых системных приложений пока захардкожен; отдельный редактор списка можно добавить позже.
- Lightning Launcher должен быть установлен (пакет `com.threethan.launcher.metastore`).

## Благодарности

Значительная часть возможностей HideQuestBloat повторяет или адаптирует идеи и подходы
[Quest-UX-Patcher](https://github.com/Lumince/Quest-UX-Patcher) от Lumince: расширение лимита
закреплённых приложений, работа со списком элементов дока, скрытие системных кнопок,
отображение заряда батареи и перезапуск системных панелей. Реализация HideQuestBloat
развивается отдельно; за основу отдельных решений и исследование поведения System UX
указан исходный проект. Спасибо Lumince за проделанную работу.

## Дисклеймер

Модуль вмешивается в системный UI Horizon OS. Используй на свой риск; при проблемах отключи
модуль в LSPosed и перезагрузи гарнитуру.
