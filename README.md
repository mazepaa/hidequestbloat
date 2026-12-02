# QuestAlpha

Отдельный LSPosed-модуль для Quest (Horizon OS). С ShadeAlpha не связан: здесь только хуки
для `com.oculus.systemux` и `com.oculus.vrshell`.

## Что делает

- **Скрыть кнопку профиля** — прячет аватар в док-баре System UX (`profile_button_hit_target`).
- **Скрыть плашку звонка** — прячет известные id плашки звонка, не трогая полоски «—/✕» у окон
  и элемент `active_task_bar_collapsed_item_CALL`.
- **Логировать id view** — один дамп дерева view при каждом resume с тегом `QuestAlpha`, чтобы
  найти настоящие id плашки звонка.

Классы systemux/vrshell обфусцированы, поэтому модуль не ссылается на имена классов и полей:
он ловит жизненный цикл активности и ищет view по строковому id через
`Resources.getIdentifier(...)`. Это переживает обновления прошивки, пока не меняются имена id.

## Установка

1. Установить APK на гарнитуру.
2. В LSPosed/Vector включить модуль и добавить в область:
   - `com.oculus.systemux`
   - `com.oculus.vrshell`
3. Открыть QuestAlpha и выдать «Изменение системных настроек» (кнопка в приложении).
   Если разрешение выдать нельзя, переключатели попробуют сохраниться через `su`.
4. Включить нужные переключатели и перезапустить System UX (или гарнитуру).

Значения хранятся в `Settings.System`:

- `questalpha_hide_profile`
- `questalpha_hide_callbar`
- `questalpha_debug_views`

## Логи

```bash
adb logcat -s QuestAlpha
```

или журнал LSPosed. При включённом «Логировать id view» в лог попадает дерево вида:

```
QuestAlpha: --- view tree com.oculus.systemux ---
QuestAlpha:   android.widget.FrameLayout id=profile_button_hit_target vis=V 96x96
...
```

По этому дампу добавляются реальные id плашки звонка в `QuestHooks.IDS_CALL_BAR`.

## Сборка

GitHub Actions собирает debug APK на каждый push в `main` и по кнопке **Run workflow**.
Артефакт называется `QuestAlpha-<версия>-debug` (zip с APK). Debug-сборки подписываются
ключом `keystore/debug.jks`, поэтому новая версия ставится поверх предыдущей без удаления
(и без потери области модуля в LSPosed).

Локально:

```bash
./gradlew assembleDebug
```

## Статус

- Скрытие кнопки профиля — готово, ждёт проверки на гарнитуре.
- Плашка звонка — каркас: список `IDS_CALL_BAR` содержит предполагаемые имена, настоящие id
  подтверждаются логом.
- Полоски «—/✕» у окон и кнопка «Библиотека» не затрагиваются.

## Дисклеймер

Модуль вмешивается в системный UI Horizon OS. Используй на свой риск; при проблемах отключи
модуль в LSPosed и перезагрузи гарнитуру.
