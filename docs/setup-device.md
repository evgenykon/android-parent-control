# Установка на телефон ребёнка

Провижининг Device Owner — операция «один раз на чистом устройстве». После сброса повторить.

## 0. До провижининга

```bash
./tools/check-device.sh      # телефон по USB, включена отладка
```

Скрипт только читает состояние. Требования:

- 0 аккаунтов (Google/Mi не добавлены);
- ровно один пользователь (Second space и «Двойные приложения» выключены);
- `dpm list-owners` пуст.

Если аккаунт уже добавлен — **factory reset**, иначе `set-device-owner` вернёт `Not allowed to set the device owner`.

## 1. Сборка

APK приходят из GitHub Actions (локально Gradle не запускаем):

```bash
gh run download <run-id> -n parent-control-debug-apks -D dist
```

## 2. Установка и роль владельца

```bash
adb install -r dist/child/build/outputs/apk/debug/child-debug.apk
adb shell dpm set-device-owner io.github.evgenykon.parentcontrol.child/.admin.AdminReceiver
```

Успех — `Success: Device owner set to package ...`. Дальше приложение нельзя удалить, а сброс блокируется
(`DISALLOW_FACTORY_RESET` ставится позже, в политике).

## 3. Пары

1. Приложение родителя: `Адрес сервера` + `PARENT_TOKEN` → «Получить код».
2. На телефоне ребёнка: приложение «Семья» → адрес сервера + 6-значный код → «Подключить».

Код живёт 10 минут и одноразовый.

## 4. Права на устройстве

| Что | Как |
|---|---|
| Геолокация | выдаётся автоматически (Device Owner) |
| Уведомления | запрос при старте сервиса, DO может выдать сам |
| Статистика использования | Settings → Специальные возможности → Доступ к статистике → «Семья» (DO не может выдать appop) |
| Батарея | Настройки → Батарея → «Семья» → Без ограничений |
| Автозапуск HyperOS | Настройки → Приложения → «Семья» → Автозапуск |

Без двух последних пунктов HyperOS убивает сервис: расписание и лимиты перестают срабатывать.

## 5. Проверка

```bash
# сервис жив и держит сокет
adb shell dumpsys activity services io.github.evgenykon.parentcontrol.child | grep -i foreground

# установка заблокирована
adb install -r <любой.apk>        # должно упасть: INSTALL_FAILED_USER_RESTRICTED

# лимит приостанавливает приложение
adb shell dumpsys package com.example.app | grep -i suspended
```

В приложении родителя: устройство online, батарея и статистика приходят, тестовый запрос времени
одобряется автоматически, SOS появляется в «Обзор» и в уведомлении.

## Откат

`adb shell dpm remove-active-admin io.github.evgenykon.parentcontrol.child/.admin.AdminReceiver` работает
только если политика не запрещает сброс; иначе — factory reset.

## Чего ждать не стоит

- Обновления Play отдельно от новых установок: флаг `DISALLOW_INSTALL_APPS` один на всё, различает
  их только окно разрешения по времени.
- Затемнение значков штатного лаунчера: работает только наш лаунчер (HOME пинится Device Owner'ом,
  смена лаунчера блокируется).
