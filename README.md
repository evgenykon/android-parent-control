# android-parent-control

Родительский контроль для Redmi (HyperOS) — свой аналог Family Link.

```
Ребёнок: DPC-приложение (Device Owner) ──WebSocket──> API (Fastify + Redis Streams + Postgres/PostGIS) <──WS/REST── Приложение родителя
```

Google-сервисы не используются: push-канал — собственный WebSocket, карта — внешняя ссылка.
Подробности: `docs/architecture.md` (данные, дебаунс, retention), `docs/protocol.md` (WS/REST).

## Возможности MVP

| Функция | Механизм |
|---|---|
| Лимит времени на приложение | `UsageStatsManager` + `DevicePolicyManager.setPackagesSuspended` |
| Режимы BLOCK / LIMIT / FREE | правила в `app_rules`, применяются политикой |
| Запрос времени ребёнком | ≤ 30 мин — авто-грант + уведомление родителю, больше — аппрув |
| Блокировка установки приложений | `DISALLOW_INSTALL_APPS` + `DISALLOW_INSTALL_UNKNOWN_SOURCES` |
| Разрешение установки на TTL | снятие ограничения на N минут по команде родителя |
| Геолокация + история | `LocationManager` → отчёт на сервер, PostGIS, дебаунс, retention 30 дней |
| Время сброса суточных лимитов | `reset_time` в политике |
| Лаунчер с затемнением значков | своё приложение-лаунчер, HOME пинится через DO |
| Кнопка помощи | событие `alert` (SOS) → уведомление родителю |
| Экран родителя | статистика, запросы в инбоксе, режимы приложений, гео и история, тревоги |

## Структура

```
android/            Gradle-проект (child DPC + parent + shared)
  shared/           протокол (kotlinx.serialization), общий для обоих приложений
  child/            DPC-приложение ребёнка
  parent/           приложение родителя (Compose)
server/             Fastify + Redis в Docker
docs/protocol.md    протокол и API
.github/workflows/  сборка APK и smoke-тест сервера
```

## Сборка и проверка

Локально Gradle не запускается — APK собирает GitHub Actions:

```
gh run watch $(gh run list --workflow=Android --limit=1 --json databaseId -q '.[0].databaseId')
gh run download <run-id> -n parent-control-debug-apks -D dist
```

Установка на телефон ребёнка (обязателен factory reset, см. `docs/setup-device.md`):

```
adb install -r dist/child-debug.apk
adb shell dpm set-device-owner io.github.evgenykon.parentcontrol.child/.admin.AdminReceiver
```

Сервер:

```
cd server && docker compose up -d --build
```

## Ограничения

- Слот Device Owner один. Свой DPC = нет адресного Play-whitelist; установка регулируется окном разрешения.
- `set-device-owner` требует чистого устройства: 0 аккаунтов, 1 пользователь, без Second space / dual apps.
- HyperOS: DPC нужно включить автозапуск и снять ограничения батареи, иначе расписание и service умирают.
- Карты: без Google Maps SDK — координаты + ссылка на Яндекс.Карты.
